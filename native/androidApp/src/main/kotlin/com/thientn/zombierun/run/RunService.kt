package com.thientn.zombierun.run

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.location.LocationServices
import com.thientn.zombierun.MainActivity
import com.thientn.zombierun.R
import com.thientn.zombierun.core.FEEDBACK_CONFIG
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.SessionView
import com.thientn.zombierun.core.SmoothedFix
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.core.WatchCommand
import com.thientn.zombierun.core.fmt_dist
import com.thientn.zombierun.core.fmt_time
import com.thientn.zombierun.i18n.AppStr
import com.thientn.zombierun.i18n.app
import com.thientn.zombierun.i18n.kindName
import com.thientn.zombierun.voice.VoicePlayer
import com.thientn.zombierun.wear.WearBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/**
 * Dịch vụ nền trước cho một phiên chạy. Phiên (GPS → mô phỏng zombie → giọng nói → lưu trữ) là core SessionManager
 * trong RunRepository; dịch vụ chỉ:
 * - giữ tiến trình sống (foreground location|health) và bật GPS/giọng nói,
 * - chọn chế độ GPS thích ứng (LocationPolicy: REALTIME / BATCHED / PAUSED_LOW / STILL_LOW) theo SessionView, màn hình
 *   bật/tắt và Activity Recognition (đứng yên),
 * - gọi RunRepository.tickIfNeeded() khi cần (watchdog thích ứng: mỗi giây khi Mock GPS / mất GPS; khi mẫu GPS tới
 *   đúng hạn thì chỉ thức lúc mẫu kế tiếp bị trễ, tối đa [MAX_TICK_GAP_MS] một lần cho giới hạn chờ), xem [startLoops],
 * - bíp radar (chỉ khi RUNNING, bật bíp và có zombie trong approachM; hẹn đúng tiếng bíp kế tiếp theo nhịp Geiger và
 *   hẹn lại khi khoảng cách đổi, không vòng cố định),
 * - cập nhật thông báo từ SessionView, và tự dừng khi phiên kết thúc (ENDED) hoặc bị huỷ (IDLE).
 * Chỉ khởi động từ UI (không cần ACCESS_BACKGROUND_LOCATION). Không wake lock: khi màn hình tắt, CPU chỉ thức khi Fused
 * Location giao mẫu (mỗi 1 s, hoặc mỗi 4 s ở BATCHED); vòng tick/radar là Handler nên không tự đánh thức máy.
 *
 * START_STICKY: bị hệ thống/OEM giết giữa phiên thì được khởi động lại với intent null → [handleRestart].
 */
class RunService : Service() {
    private var voice: VoicePlayer? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())

    // Watchdog tick (xem startLoops). Thời điểm theo SystemClock.elapsedRealtime().
    private var loopsRunning = false
    private var lastFixSeen: SmoothedFix? = null
    private var lastFixRealtime = 0L
    private var lastTickRealtime = 0L
    private val tickRunnable = Runnable { onTick() }

    // Radar (xem updateRadar).
    private var radarRunning = false
    private val radarRunnable = Runnable { onRadar() }
    private var viewJob: Job? = null
    private var stillJob: Job? = null
    private var screenOn = true
    private var screenReceiver: BroadcastReceiver? = null
    private var windDownJob: Job? = null

    /** Đồng hồ Wear OS (nếu có): chỉ bật trong lúc có phiên, xem WearBridge. */
    private var wear: WearBridge? = null

    /** Đã gọi start_session / try_resume: từ đây phase IDLE/ENDED nghĩa là phiên đã xong. */
    private var sessionActive = false
    private var starting = false
    private var windingDown = false
    private var destroyed = false

    private var lastNotifyRealtime = 0L

    // Trạng thái của thông báo đang hiện (so từng trường, không dựng chuỗi khoá mỗi SessionView).
    private var notifiedPhase: SessionPhase? = null
    private var notifiedPause: com.thientn.zombierun.core.PauseReason? = null
    private var notifiedGps: com.thientn.zombierun.core.GpsStatus? = null
    private var notifiedDist10 = -1
    private var notifiedNear10 = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        RunRepository.init(this)
        com.thientn.zombierun.sync.SyncManager.init(applicationContext) // đẩy lần chạy lên cloud khi kết thúc, kể cả lúc UI đã đóng
        createChannel()
        screenOn = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        registerScreenReceiver()
        viewJob = serviceScope.launch {
            RunRepository.view.collect { v -> if (v != null) onView(v) }
        }
        stillJob = serviceScope.launch {
            ActivityTransitions.still.collect {
                if (sessionActive) {
                    RunRepository.applyLocationPolicy(screenOn, it)
                    rescheduleTick() // chế độ GPS có thể đã đổi: hạn chờ mẫu kế tiếp đổi theo
                }
            }
        }
    }

    /** Màn hình bật = có thể đang nhìn bản đồ / màn hình khoá → REALTIME; tắt → cho phép gom mẫu. */
    private fun registerScreenReceiver() {
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val on = intent.action == Intent.ACTION_SCREEN_ON
                if (on == screenOn) return
                screenOn = on
                if (!sessionActive) return
                RunRepository.applyLocationPolicy(screenOn, ActivityTransitions.still.value)
                rescheduleTick()
                // Màn hình tắt thì thông báo chỉ cập nhật khi pha đổi: làm mới ngay khi người dùng nhìn lại.
                if (on) RunRepository.view.value?.let { updateNotification(it) }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(r, filter)
            }
            screenReceiver = r
        } catch (e: RuntimeException) {
            Log.w(TAG, "Không đăng ký được receiver màn hình", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRun(mock = intent.getBooleanExtra(EXTRA_MOCK, false))
            ACTION_RESUME_SAVED -> resumeSaved()
            ACTION_PAUSE, ACTION_RESUME, ACTION_STOP -> {
                // Nút trên thông báo; không có phiên (ví dụ thông báo cũ sau khi tiến trình bị giết) thì dừng.
                if (!sessionActive && !starting) {
                    stopSelf()
                } else {
                    when (intent?.action) {
                        ACTION_PAUSE -> RunRepository.pause()
                        ACTION_RESUME -> RunRepository.resume()
                        else -> RunRepository.finish()
                    }
                }
            }
            null -> handleRestart()
            // Action lạ: không có phiên hợp lệ để tiếp tục.
            else -> if (!sessionActive && !starting) stopSelf()
        }
        // Bị giết giữa phiên (OEM, thiếu bộ nhớ) → hệ thống khởi động lại với intent null. Dừng bằng stopSelf thì không.
        return START_STICKY
    }

    /**
     * Khởi động lại sau khi tiến trình bị giết (START_STICKY, intent null). RunRepository.init đã đọc phiên dở dang
     * (core lưu mỗi 5 s và mỗi lần tạm dừng/tiếp tục). Nếu còn mới (≤ [AUTO_RESUME_MAX_AGE_MS]):
     * - Android ≤ 10: khôi phục ngay trong dịch vụ (try_resume → PAUSED, thông báo có nút Tiếp tục).
     * - Android 11+: dịch vụ vị trí khởi động từ nền không có quyền vị trí "khi đang dùng" (và Android 12+ cấm
     *   startForeground từ nền), nên chỉ đăng thông báo "phiên bị gián đoạn"; chạm vào mở app, UI hỏi Tiếp tục
     *   (RunRepository.saved). Phiên vẫn được giữ tới StoreConfig.resumeMaxAgeMin.
     * Không có quyền vị trí (bị thu hồi) hoặc không có phiên: dừng, không crash.
     */
    private fun handleRestart() {
        if (sessionActive || starting || isLive()) return
        val snap = RunRepository.saved.value
        val ageMs = snap?.let { System.currentTimeMillis() - it.savedAt }
        if (snap == null || ageMs == null || ageMs !in 0..AUTO_RESUME_MAX_AGE_MS || !hasLocationPermission()) {
            stopSelf()
            return
        }
        Log.i(TAG, "Khởi động lại sau khi bị giết, phiên lưu cách đây ${ageMs / 1000} s")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            resumeSaved()
        } else {
            postInterruptedNotification()
            stopSelf()
        }
    }

    private fun isLive(): Boolean = when (RunRepository.phase()) {
        SessionPhase.ARMING, SessionPhase.RUNNING, SessionPhase.PAUSED -> true
        else -> false
    }

    @SuppressLint("MissingPermission") // lastLocation: đã kiểm tra hasLocationPermission(); SecurityException vẫn được bắt
    private fun startRun(mock: Boolean) {
        if (isLive() || starting) {
            goForeground() // bấm Bắt đầu hai lần: giữ phiên hiện tại
            return
        }
        if (!hasLocationPermission()) {
            Log.w(TAG, "Thiếu quyền vị trí, không bắt đầu phiên")
            abortStart()
            return
        }
        // Phải gọi startForeground trong vài giây sau startForegroundService.
        if (!goForeground()) {
            stopSelf()
            return
        }
        cancelWindDown()
        attachVoice()
        if (!mock) {
            beginSession(mock = false, start = null)
            return
        }
        // Mock GPS: bắt đầu ở vị trí đã biết gần nhất (không có thì CONFIG.map.defaultCenter).
        starting = true
        try {
            val task = LocationServices.getFusedLocationProviderClient(this).lastLocation
            task.addOnSuccessListener { loc -> beginSession(true, loc?.let { LatLng(it.latitude, it.longitude) }) }
            task.addOnFailureListener { beginSession(true, null) }
        } catch (e: RuntimeException) {
            beginSession(true, null)
        }
    }

    private fun beginSession(mock: Boolean, start: LatLng?) {
        starting = false
        // lastLocation trả về sau khi dịch vụ đã bị huỷ: không mở phiên không có dịch vụ giữ.
        if (destroyed || windingDown || isLive()) return
        RunRepository.startSession(mock, start)
        sessionActive = true
        startWear()
        if (!mock) ActivityTransitions.start(this)
        startLoops()
        updateNotification(RunRepository.view.value)
    }

    private fun resumeSaved() {
        if (isLive()) {
            goForeground()
            return
        }
        if (!hasLocationPermission()) {
            Log.w(TAG, "Thiếu quyền vị trí, không khôi phục phiên")
            abortStart()
            return
        }
        if (!goForeground()) {
            stopSelf()
            return
        }
        cancelWindDown()
        attachVoice()
        if (!RunRepository.tryResume()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        sessionActive = true
        startWear()
        if (RunRepository.view.value?.mock != true) ActivityTransitions.start(this)
        startLoops()
        updateNotification(RunRepository.view.value)
    }

    private fun startWear() {
        val w = wear ?: WearBridge(this, serviceScope, ::onWatchCommand).also { wear = it }
        w.start()
        RunRepository.view.value?.let { w.onView(it) }
    }

    /**
     * Lệnh từ đồng hồ: cùng đường với nút Tạm dừng / Tiếp tục / Kết thúc trên thông báo; USE_* = dùng vật phẩm EXP
     * (RunRepository.useItem, core tự kiểm pha / EXP / hồi chiêu). Trả kết quả dùng vật phẩm (null với lệnh khác) để
     * WearBridge báo lý do thất bại lên đồng hồ.
     */
    private fun onWatchCommand(cmd: WatchCommand): com.thientn.zombierun.core.ItemResult? {
        if (!sessionActive) return null
        val item = cmd.item
        if (item != null) return RunRepository.useItem(item)
        when (cmd) {
            WatchCommand.PAUSE -> RunRepository.pause()
            WatchCommand.RESUME -> RunRepository.resume()
            WatchCommand.END -> RunRepository.finish()
            else -> Unit
        }
        return null
    }

    private fun attachVoice() {
        val v = voice ?: VoicePlayer(applicationContext, RunRepository.prefs.value.lang.id).also { voice = it }
        RunRepository.attachVoice(v)
    }

    /**
     * Watchdog gọi RunRepository.tickIfNeeded() (session.tick: watchdog GPS, bước Mock GPS, bước mô phỏng khi mất GPS,
     * giới hạn chờ ARMING/PAUSED). Trước đây là vòng 1 s cố định: 60 lần thức main thread/phút suốt phiên, dù khi mẫu
     * GPS tới đều thì tickIfNeeded bỏ qua gần như mọi lần (khi nhạc đang phát CPU không ngủ, nên mỗi lần đều thật sự
     * chạy). Giờ là một Runnable trên Handler, hẹn theo thời điểm tuyệt đối ([nextTickAt]):
     * - Mock GPS / chưa có mẫu nào / mẫu đã trễ quá deliveryGap + biên: mỗi giây như cũ (bước mô phỏng khi mất GPS).
     * - Mẫu tới đúng hạn: thức đúng lúc mẫu kế tiếp bị coi là trễ (cùng ngưỡng với RunRepository.tickIfNeeded); mỗi
     *   mẫu mới (SessionView mới) đẩy hạn ra sau, nên khi GPS đều thì vòng này không tự thức, trừ lần kiểm tra giới hạn
     *   chờ mỗi [MAX_TICK_GAP_MS].
     * - STILL_LOW (không giao mẫu, tickIfNeeded không làm gì ngoài giới hạn chờ): mỗi [MAX_TICK_GAP_MS].
     * Ước tính (phiên 30 phút, GPS tốt): 1800 → ~120 lần thức của vòng tick. Hẹn lại (removeCallbacks + postDelayed)
     * không đánh thức CPU và không cấp phát.
     */
    private fun startLoops() {
        val now = SystemClock.elapsedRealtime()
        loopsRunning = true
        // Như RunRepository (lastGoodFixRealtime = 0 khi bắt đầu / khôi phục): mẫu cũ còn trong tracker không tính, tick
        // mỗi giây tới khi có mẫu mới.
        lastFixSeen = RunRepository.tracker.last()
        lastFixRealtime = 0L
        lastTickRealtime = now
        handler.removeCallbacks(tickRunnable)
        handler.postDelayed(tickRunnable, TICK_MS)
    }

    private fun stopLoops() {
        loopsRunning = false
        handler.removeCallbacks(tickRunnable)
    }

    private fun onTick() {
        if (!loopsRunning) return
        val now = SystemClock.elapsedRealtime()
        lastTickRealtime = now
        noteFix(now)
        RunRepository.tickIfNeeded()
        rescheduleTick()
    }

    /** Mẫu GPS hợp lệ mới (cùng phép so tracker.last() mà RunRepository dùng cho lastGoodFixRealtime)? */
    private fun noteFix(now: Long) {
        val f = RunRepository.tracker.last()
        if (f != null && f !== lastFixSeen) {
            lastFixSeen = f
            lastFixRealtime = now
        }
    }

    /** Hẹn lại tick theo trạng thái hiện tại; gọi được nhiều lần (thời điểm tuyệt đối, không trôi). */
    private fun rescheduleTick() {
        if (!loopsRunning) return
        val now = SystemClock.elapsedRealtime()
        noteFix(now)
        val delayMs = (nextTickAt() - now).coerceAtLeast(MIN_TICK_DELAY_MS)
        handler.removeCallbacks(tickRunnable)
        handler.postDelayed(tickRunnable, delayMs)
    }

    private fun nextTickAt(): Long {
        val everySecond = lastTickRealtime + TICK_MS
        val v = RunRepository.view.value
        if (v == null || v.mock || lastFixRealtime == 0L) return everySecond
        val idleCheck = lastTickRealtime + MAX_TICK_GAP_MS
        val mode = RunRepository.locationMode
        if (mode == LocationMode.STILL_LOW) return idleCheck
        // Cùng ngưỡng với RunRepository.tickIfNeeded (deliveryGapMs + TICK_GRACE_MS 2,5 s), cộng chút dư để không thức
        // sớm vài ms rồi bị bỏ qua.
        val fixLate = lastFixRealtime + mode.deliveryGapMs + FIX_GRACE_MS
        if (SystemClock.elapsedRealtime() >= fixLate) return everySecond // GPS trễ / mất: mỗi giây như cũ
        return minOf(fixLate, idleCheck)
    }

    private fun radarWanted(v: SessionView?): Boolean {
        val d = v?.nearest?.distanceM ?: return false
        return v.phase == SessionPhase.RUNNING && d <= FEEDBACK_CONFIG.approachM && RunRepository.prefs.value.beep
    }

    /**
     * Bật/tắt radar theo SessionView: chỉ chạy khi [radarWanted]. Khoảng cách chỉ đổi khi có SessionView mới (zombie chỉ
     * di chuyển ở mỗi bước mô phỏng), nên mỗi view hẹn lại đúng tiếng bíp kế tiếp; giữa hai view không cần thức.
     */
    private fun updateRadar(v: SessionView) {
        val want = sessionActive && radarWanted(v)
        if (!want) {
            stopRadar()
            return
        }
        if (!radarRunning) {
            radarRunning = true
            onRadar() // bíp ngay nếu đã tới lúc (như vòng cũ)
            return
        }
        scheduleRadar(v)
    }

    private fun stopRadar() {
        radarRunning = false
        handler.removeCallbacks(radarRunnable)
    }

    private fun onRadar() {
        if (!radarRunning) return
        val cur = RunRepository.view.value
        if (!sessionActive || !radarWanted(cur)) {
            stopRadar()
            return
        }
        RunRepository.feedback.radarTick(RunRepository.clock(), cur?.nearest?.distanceM, RunRepository.coach.is_speaking)
        scheduleRadar(cur)
    }

    private fun scheduleRadar(v: SessionView?) {
        val d = v?.nearest?.distanceM
        val wait = RunRepository.feedback.nextRadarDelayMs(RunRepository.clock(), d, RunRepository.coach.is_speaking)
        handler.removeCallbacks(radarRunnable)
        handler.postDelayed(radarRunnable, wait)
    }

    private fun onView(v: SessionView) {
        if (!sessionActive) return
        // Trước windDown: trạng thái ENDED / IDLE cuối cùng vẫn được gửi để đồng hồ hiện kết quả và tự dừng.
        wear?.onView(v)
        when (v.phase) {
            SessionPhase.ENDED, SessionPhase.IDLE -> windDown()
            else -> {
                RunRepository.applyLocationPolicy(screenOn, ActivityTransitions.still.value)
                rescheduleTick()
                updateRadar(v)
                maybeUpdateNotification(v)
            }
        }
    }

    /** Phiên xong: dừng vòng lặp, chờ đọc xong câu kết thúc (tối đa vài giây) rồi dừng dịch vụ. */
    private fun windDown() {
        if (windingDown) return
        windingDown = true
        sessionActive = false
        stopLoops()
        stopRadar()
        ActivityTransitions.stop(this)
        wear?.stop()
        windDownJob = serviceScope.launch {
            val until = SystemClock.elapsedRealtime() + END_SPEECH_MAX_MS
            delay(300)
            while (RunRepository.voiceBusy() && SystemClock.elapsedRealtime() < until) delay(250)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun cancelWindDown() {
        windDownJob?.cancel()
        windDownJob = null
        windingDown = false
    }

    /**
     * Android 15+: chỉ gọi cho loại dịch vụ có giới hạn thời gian (dataSync, mediaProcessing, shortService). Dịch vụ này
     * là location|health nên không bị giới hạn; phòng hờ: tạm dừng (core lưu phiên) rồi dừng trong vài giây như yêu cầu,
     * phiên được chốt ở onDestroy và vào lịch sử.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "onTimeout fgsType=$fgsType")
        if (RunRepository.phase() == SessionPhase.RUNNING) RunRepository.pause()
        RunRepository.persistNow()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Vuốt app khỏi Gần đây: phiên tiếp tục chạy (dịch vụ nền trước, stopWithTask = false). Lưu phiên phòng OEM giết. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (sessionActive) RunRepository.persistNow()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        destroyed = true
        stopLoops()
        stopRadar()
        viewJob?.cancel()
        stillJob?.cancel()
        screenReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "unregisterReceiver", e)
            }
        }
        screenReceiver = null
        ActivityTransitions.stop(this)
        // Bị hệ thống / người dùng dừng giữa chừng: chốt phiên để UI hiện kết quả.
        if (sessionActive) RunRepository.onServiceDestroyed()
        sessionActive = false
        // Gửi trạng thái chốt (ENDED) cho đồng hồ trước khi tắt cầu nối.
        RunRepository.view.value?.let { wear?.onView(it) }
        wear?.stop()
        wear = null
        RunRepository.feedback.release()
        RunRepository.detachVoice()
        voice?.release()
        voice = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------------ thông báo

    /**
     * Huỷ một lần khởi động bằng startForegroundService (thiếu quyền vị trí...). Dừng khi chưa từng gọi startForeground
     * làm hệ thống đánh crash app ("Context.startForegroundService() did not then call Service.startForeground()"), nên
     * vẫn lên foreground bằng loại được phép rồi gỡ ngay. Chỉ dùng cho ACTION_START / ACTION_RESUME_SAVED.
     */
    private fun abortStart() {
        goForeground(withLocation = hasLocationPermission())
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun goForeground(withLocation: Boolean = true): Boolean {
        val notification = buildNotification(RunRepository.view.value)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, foregroundTypes(withLocation))
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: RuntimeException) {
            // SecurityException (thiếu quyền tiên quyết) hoặc ForegroundServiceStartNotAllowedException.
            Log.e(TAG, "startForeground thất bại", e)
            false
        }
    }

    /**
     * location (trừ khi [withLocation] = false: Android 14+ cấm loại location khi thiếu quyền vị trí); health chỉ khi đã
     * có ACTIVITY_RECOGNITION (điều kiện của loại health từ Android 14).
     */
    private fun foregroundTypes(withLocation: Boolean = true): Int {
        var types = if (withLocation || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            0
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
        ) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        }
        return types
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.run_channel_name), NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        nm.createNotificationChannel(channel)
    }

    /** Thông báo (kêu, tự huỷ khi chạm) rằng phiên bị hệ thống dừng; chạm mở app để Tiếp tục. */
    private fun postInterruptedNotification() {
        val lang = RunRepository.prefs.value.lang
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            val ch = NotificationChannel(ALERT_CHANNEL_ID, InterruptedText.CHANNEL.text(lang), NotificationManager.IMPORTANCE_DEFAULT)
            nm.createNotificationChannel(ch)
            val openApp = PendingIntent.getActivity(
                this, 3,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = Notification.Builder(this, ALERT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle(InterruptedText.TITLE.text(lang))
                .setContentText(InterruptedText.BODY.text(lang))
                .setStyle(Notification.BigTextStyle().bigText(InterruptedText.BODY.text(lang)))
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_WORKOUT)
                .build()
            nm.notify(INTERRUPTED_NOTIFICATION_ID, n) // thiếu POST_NOTIFICATIONS: hệ thống bỏ qua, không crash
        } catch (e: RuntimeException) {
            Log.w(TAG, "Không đăng được thông báo gián đoạn", e)
        }
    }

    private enum class InterruptedText(val vi: String, val ja: String, val en: String) {
        CHANNEL("Cảnh báo phiên chạy", "ランの通知", "Run alerts"),
        TITLE("Phiên chạy bị gián đoạn", "ランが中断されました", "Run interrupted"),
        BODY(
            "Hệ thống đã dừng Run or Rot. Phiên đã được lưu: chạm để mở và chọn Tiếp tục. Xem hướng dẫn pin trong Cài đặt để tránh lặp lại.",
            "システムが Run or Rot を停止しました。ランは保存済みです。タップして開き、「再開」を選んでください。再発防止は設定のバッテリーガイドを参照。",
            "The system stopped Run or Rot. Your run is saved: tap to open and choose Continue. See the battery guide in Settings to prevent this.",
        ),
        ;

        fun text(lang: Lang): String = when (lang) {
            Lang.VI -> vi
            Lang.JA -> ja
            Lang.EN -> en
        }
    }

    /**
     * Cập nhật thông báo khi pha / quãng đường (10 m) / zombie gần nhất (10 m) đổi, hoặc mỗi 15 s.
     * Màn hình tắt (không ai thấy thông báo): chỉ khi pha / lý do tạm dừng (/ trạng thái GPS lúc ARMING) đổi, để không bắt SystemUI
     * vẽ lại vài giây một lần; bật màn hình thì làm mới ngay (xem registerScreenReceiver).
     * Thời gian còn lại tự đếm nhờ chronometer của hệ thống.
     */
    private fun maybeUpdateNotification(v: SessionView) {
        // Trạng thái GPS chỉ hiện trong thông báo lúc ARMING: lúc chạy, GPS chập chờn (OK ↔ WEAK) không vẽ lại thông báo.
        val changed = v.phase != notifiedPhase || v.pauseReason != notifiedPause ||
            (v.phase == SessionPhase.ARMING && v.gps != notifiedGps) ||
            (screenOn && (dist10(v) != notifiedDist10 || near10(v) != notifiedNear10))
        if (changed || (screenOn && SystemClock.elapsedRealtime() - lastNotifyRealtime >= 15_000)) updateNotification(v)
    }

    private fun dist10(v: SessionView): Int = (v.distanceM / 10).toInt()

    private fun near10(v: SessionView): Int = v.nearest?.let { (it.distanceM / 10).toInt() } ?: -1

    private fun updateNotification(v: SessionView?) {
        if (windingDown) return
        lastNotifyRealtime = SystemClock.elapsedRealtime()
        notifiedPhase = v?.phase
        notifiedPause = v?.pauseReason
        notifiedGps = v?.gps
        notifiedDist10 = v?.let { dist10(it) } ?: -1
        notifiedNear10 = v?.let { near10(it) } ?: -1
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(v))
    }

    private fun buildNotification(v: SessionView?): Notification {
        val i18n = RunRepository.i18n
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val phase = v?.phase ?: SessionPhase.ARMING
        val paused = phase == SessionPhase.PAUSED
        // Mất quyền vị trí giữa lúc chạy: core đã tự tạm dừng (PauseReason.PERMISSION).
        val lostLocation = paused && v?.pauseReason == com.thientn.zombierun.core.PauseReason.PERMISSION
        val status = when (phase) {
            SessionPhase.PAUSED -> if (v?.pauseReason == com.thientn.zombierun.core.PauseReason.AUTO) i18n.t(StrKey.autoPaused) else i18n.t(StrKey.paused)
            SessionPhase.RUNNING -> i18n.app(AppStr.RUNNING)
            else -> i18n.t(StrKey.armingTitle)
        }
        val nearest = v?.nearest?.let { n ->
            i18n.t(
                StrKey.nearest,
                mapOf("kind" to i18n.kindName(n.kind), "m" to n.distanceM.roundToLong(), "dir" to i18n.dir_text(n.dir)),
            )
        } ?: i18n.t(StrKey.nearestNone)
        val text = when {
            v == null -> i18n.t(StrKey.gpsWaiting)
            phase == SessionPhase.ARMING -> v.fix?.let { i18n.t(StrKey.armingAccuracy, mapOf("m" to it.accuracy.roundToLong())) }
                ?: i18n.t(StrKey.gpsWaiting)
            lostLocation -> i18n.app(AppStr.LOCATION_LOST)
            paused -> "${fmt_time(v.elapsedS)} · ${fmt_dist(v.distanceM)}"
            else -> "${fmt_dist(v.distanceM)} · $nearest"
        }
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation) // TODO: icon riêng của app
            .setContentTitle("${i18n.t(StrKey.appName)} · $status")
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_WORKOUT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        if (phase == SessionPhase.RUNNING && v != null) {
            // Thời gian còn lại do hệ thống tự đếm ngược (không cần timer trong app).
            builder.setUsesChronometer(true).setChronometerCountDown(true).setShowWhen(true)
                .setWhen(System.currentTimeMillis() + (v.remainingS * 1000).toLong())
            builder.addAction(action(ACTION_PAUSE, i18n.t(StrKey.pause), 1))
        } else {
            builder.setUsesChronometer(false).setShowWhen(false)
            if (paused) builder.addAction(action(ACTION_RESUME, i18n.t(StrKey.resume), 1))
            if (lostLocation) builder.addAction(grantLocationAction(i18n.app(AppStr.LOCATION_GRANT)))
        }
        if (phase == SessionPhase.RUNNING || paused) builder.addAction(action(ACTION_STOP, i18n.t(StrKey.end), 2))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }

    /** Nút "Cấp quyền": mở trang thông tin ứng dụng trong Cài đặt hệ thống (Quyền › Vị trí) để cấp lại quyền vị trí. */
    private fun grantLocationAction(title: String): Notification.Action {
        val pi = PendingIntent.getActivity(
            this, 3,
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Action.Builder(null as Icon?, title, pi).build()
    }

    private fun action(action: String, title: String, requestCode: Int): Notification.Action {
        val pi = PendingIntent.getService(
            this, requestCode,
            Intent(this, RunService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Action.Builder(null as Icon?, title, pi).build()
    }

    companion object {
        private const val TAG = "RunService"
        private const val CHANNEL_ID = "run"
        private const val ALERT_CHANNEL_ID = "run_alerts"
        private const val NOTIFICATION_ID = 1
        private const val INTERRUPTED_NOTIFICATION_ID = 2
        private const val TICK_MS = 1000L

        /** Tick ít nhất mỗi chừng này khi GPS đều / STILL_LOW: giới hạn chờ ARMING/PAUSED tính bằng phút. */
        private const val MAX_TICK_GAP_MS = 15_000L

        /** RunRepository.TICK_GRACE_MS (2,5 s) + 50 ms dư. */
        private const val FIX_GRACE_MS = 2_550L
        private const val MIN_TICK_DELAY_MS = 20L

        /** Tự khôi phục sau khi bị giết chỉ khi phiên được lưu trong 10 phút gần đây (lâu hơn: để người dùng chọn). */
        private const val AUTO_RESUME_MAX_AGE_MS = 10 * 60_000L
        private const val END_SPEECH_MAX_MS = 8_000L

        const val ACTION_START = "com.thientn.zombierun.action.START"
        const val ACTION_RESUME_SAVED = "com.thientn.zombierun.action.RESUME_SAVED"
        const val ACTION_PAUSE = "com.thientn.zombierun.action.PAUSE"
        const val ACTION_RESUME = "com.thientn.zombierun.action.RESUME"
        const val ACTION_STOP = "com.thientn.zombierun.action.STOP"
        const val EXTRA_MOCK = "mock"

        /** Chỉ gọi từ UI khi người dùng bấm Bắt đầu (app đang ở foreground). mock = Mock GPS (thử trong nhà). */
        fun start(context: Context, mock: Boolean) {
            context.startForegroundService(
                Intent(context, RunService::class.java).setAction(ACTION_START).putExtra(EXTRA_MOCK, mock),
            )
        }

        /** Khôi phục phiên dở dang (nút Tiếp tục ở màn hình chính). */
        fun resumeSaved(context: Context) {
            context.startForegroundService(Intent(context, RunService::class.java).setAction(ACTION_RESUME_SAVED))
        }

        /** Pause/Resume/Stop từ thông báo: dịch vụ đã chạy nên dùng startService thường. */
        fun send(context: Context, action: String) {
            context.startService(Intent(context, RunService::class.java).setAction(action))
        }
    }
}
