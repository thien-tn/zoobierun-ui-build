// Dịch vụ nền trước (location|health) cho phiên chạy ĐỘC LẬP trên đồng hồ (không cần điện thoại). Cùng vòng đời với
// RunService của điện thoại (androidApp run/RunService.kt), dùng chung RunRepository của :runtime:
// - bắt đầu (GPS thật hoặc Mock GPS), chờ GPS (ARMING) rồi tự đếm ngược 3-2-1 khi có mẫu hợp lệ, khôi phục phiên dở;
// - vòng 1 s RunRepository.tickIfNeeded(); chọn chế độ GPS (LocationPolicy) theo màn hình bật/tắt + app có hiển thị;
// - radar: thay tiếng bíp Geiger bằng nhịp rung ngắn (Haptics.tick) theo core beep_interval_ms;
// - giọng đọc (VoicePlayer) chỉ khi có loa / tai nghe (AudioOut) và bật "Giọng đọc"; không thì chỉ rung;
// - nhịp tim (HeartRateMonitor) chỉ khi RUNNING và đang nhìn (màn hình sáng + app hiển thị): solo chỉ HIỂN THỊ nhịp
//   tim, không lưu, nên cảm biến tắt khi không ai xem (tiết kiệm pin); thông báo + Ongoing Activity (RunNotifier);
// - dựng WatchState (watch_state_from_view) cho UI → cùng màn hình radar / điều khiển / kết quả với chế độ companion;
// - tự dừng khi phiên kết thúc (ENDED) hoặc bị huỷ (IDLE).
// Chỉ bật từ MainActivity khi người dùng bấm Bắt đầu (app đang hiển thị → được phép bật dịch vụ vị trí). Không wake lock.
package com.thientn.zombierun.wear

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.thientn.zombierun.core.AlertLevel
import com.thientn.zombierun.core.FEEDBACK_CONFIG
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.Radar
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionEvent
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.SessionView
import com.thientn.zombierun.core.SimEvent
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.core.ThreatLevel
import com.thientn.zombierun.core.WatchEvent
import com.thientn.zombierun.core.WatchState
import com.thientn.zombierun.core.beep_interval_ms
import com.thientn.zombierun.core.vibration_pattern
import com.thientn.zombierun.core.watch_state_from_view
import com.thientn.zombierun.run.RunRepository
import com.thientn.zombierun.run.RuntimeProfile
import com.thientn.zombierun.run.vibrationKind
import com.thientn.zombierun.voice.VoicePlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class SoloRunService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var voice: VoicePlayer? = null
    private var loopsJob: Job? = null
    private var radarJob: Job? = null
    private var viewJob: Job? = null
    private var eventsJob: Job? = null
    private var uiJob: Job? = null
    private var windDownJob: Job? = null
    private var screenOn = true
    private var screenReceiver: BroadcastReceiver? = null
    private val hr by lazy { HeartRateMonitor(this, scope) }

    /** Nhịp Geiger của core (lastBeepAt) cho rung radar; riêng với RunFeedback (đã tắt tiếng trên đồng hồ). */
    private val radar = Radar()

    /** Không rung radar trong lúc mẫu rung của sự kiện đang chạy (rung mới sẽ cắt mẫu đang chạy). */
    private var hapticQuietUntil = 0L

    /** Đã gọi startSession / tryResume: từ đây phase IDLE/ENDED nghĩa là phiên đã xong. */
    private var sessionActive = false
    private var starting = false
    private var windingDown = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        RunRepository.init(this, RuntimeProfile.WATCH)
        RunRepository.feedback.sounds = false // đồng hồ: không bíp, rung thay tiếng
        WatchRepository.setSoloServiceRunning(true)
        screenOn = getSystemService(PowerManager::class.java)?.isInteractive ?: true
        registerScreenReceiver()
        viewJob = scope.launch {
            RunRepository.view.collect { v -> if (v != null) onView(v) }
        }
        eventsJob = scope.launch {
            RunRepository.events.collect { onSessionEvent(it) }
        }
        uiJob = scope.launch {
            // App hiện / ẩn: chọn lại chế độ GPS (đang nhìn radar → REALTIME).
            WatchRepository.uiVisibleFlow.collect { if (sessionActive) applyPolicy() }
        }
    }

    /** Màn hình tắt / ambient → cho phép gom mẫu GPS khi zombie ở xa (LocationPolicy). */
    private fun registerScreenReceiver() {
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val on = intent.action == Intent.ACTION_SCREEN_ON
                if (on == screenOn) return
                screenOn = on
                if (sessionActive) applyPolicy()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        try {
            ContextCompat.registerReceiver(this, r, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            screenReceiver = r
        } catch (e: RuntimeException) {
            Log.w(TAG, "registerReceiver failed", e)
        }
    }

    /** "Đang xem" = màn hình sáng VÀ app đang hiển thị (mặt đồng hồ che app thì không cần GPS thời gian thực). */
    private fun applyPolicy(phase: SessionPhase = RunRepository.view.value?.phase ?: SessionPhase.IDLE) {
        // Không có Activity Recognition trên đồng hồ (không xin thêm quyền): deviceStill = false.
        RunRepository.applyLocationPolicy(screenOn && WatchRepository.uiVisible, false)
        updateHeartRate(phase)
    }

    /** Nhịp tim chỉ để hiện trên radar: đo khi RUNNING và có người nhìn; còn lại tắt cảm biến. */
    private fun updateHeartRate(phase: SessionPhase) {
        if (sessionActive && phase == SessionPhase.RUNNING && screenOn && WatchRepository.uiVisible) hr.start() else hr.stop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRun(mock = intent.getBooleanExtra(EXTRA_MOCK, false))
            ACTION_RESUME_SAVED -> resumeSaved()
            null -> handleRestart()
            else -> if (!sessionActive && !starting) stopSelf()
        }
        return START_STICKY
    }

    /**
     * Khởi động lại sau khi tiến trình bị giết (START_STICKY, intent null). Đồng hồ là Android 11+: dịch vụ vị trí bật
     * từ nền không có quyền vị trí "khi đang dùng" (và Android 12+ cấm startForeground từ nền), nên như điện thoại:
     * chỉ đăng thông báo "phiên bị gián đoạn"; chạm vào mở app, màn hình chờ có nút Tiếp tục (RunRepository.saved).
     */
    private fun handleRestart() {
        if (sessionActive || starting || isLive()) return
        val snap = RunRepository.saved.value
        val ageMs = snap?.let { System.currentTimeMillis() - it.savedAt }
        if (snap != null && ageMs != null && ageMs in 0..AUTO_RESUME_MAX_AGE_MS && hasLocationPermission()) {
            Log.i(TAG, "restarted after kill, run saved ${ageMs / 1000} s ago")
            val t = WearText.forLang(RunRepository.prefs.value.lang)
            RunNotifier.showInterrupted(this, t.interruptedTitle, t.interruptedBody)
        }
        stopSelf()
    }

    private fun isLive(): Boolean = isActivePhase(RunRepository.phase().id)

    @SuppressLint("MissingPermission") // lastLocation: đã kiểm tra hasLocationPermission(); SecurityException vẫn được bắt
    private fun startRun(mock: Boolean) {
        if (isLive() || starting) {
            goForeground() // bấm Bắt đầu hai lần: giữ phiên hiện tại
            return
        }
        if (!hasLocationPermission()) {
            Log.w(TAG, "no location permission, not starting")
            stopSelf()
            return
        }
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
        // Mock GPS: bắt đầu ở vị trí đã biết gần nhất (không có thì CONFIG.map.defaultCenter), như điện thoại.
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
        if (windingDown || isLive()) return
        RunRepository.startSession(mock, start)
        sessionActive = true
        startLoops()
        RunRepository.view.value?.let { onView(it) }
    }

    private fun resumeSaved() {
        if (isLive()) {
            goForeground()
            return
        }
        if (!hasLocationPermission() || !goForeground()) {
            stopSelf()
            return
        }
        cancelWindDown()
        attachVoice()
        if (!RunRepository.tryResume()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        sessionActive = true
        startLoops()
        RunRepository.view.value?.let { onView(it) }
    }

    /** Giọng đọc chỉ khi có loa / tai nghe và người dùng bật "Giọng đọc"; không thì AudioCoach không có backend (im). */
    private fun attachVoice() {
        if (AudioOut.available(this) && RunRepository.prefs.value.voice) {
            val v = voice ?: VoicePlayer(applicationContext, RunRepository.prefs.value.lang.id).also { voice = it }
            RunRepository.attachVoice(v)
        } else {
            RunRepository.detachVoice()
            voice?.release()
            voice = null
        }
    }

    /** Nhịp 1 s gọi RunRepository.tickIfNeeded() (Handler trên main thread, không tự đánh thức máy). */
    private fun startLoops() {
        loopsJob?.cancel()
        loopsJob = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                RunRepository.tickIfNeeded()
            }
        }
    }

    private fun onView(v: SessionView) {
        if (!sessionActive) return
        val lang = RunRepository.prefs.value.lang
        val ws = watch_state_from_view(v, lang)
        when (v.phase) {
            SessionPhase.ENDED -> {
                WatchRepository.setSolo(ws, v.result?.result)
                if (!windingDown) syncHistory(v)
                windDown(ws, v.result?.result)
            }
            SessionPhase.IDLE -> {
                WatchRepository.setSolo(null)
                windDown(null, null)
            }
            else -> {
                WatchRepository.setSolo(ws)
                applyPolicy(v.phase) // gồm cả nhịp tim (updateHeartRate)
                updateRadar(v)
                RunNotifier.showOngoing(this, ws)
                // GPS thật: có mẫu hợp lệ thì tự đếm ngược 3-2-1 (Mock GPS: RunRepository tự đếm). Gọi lại không sao.
                if (v.phase == SessionPhase.ARMING && !v.mock && v.fix != null) RunRepository.startCountdown()
            }
        }
    }

    private fun onSessionEvent(e: SessionEvent) {
        if (!sessionActive && !windingDown) return
        val kind = vibrationKind(e) ?: return
        // Rung do RunRepository (RunFeedback) lo; ở đây chỉ hiện câu ngắn và nhường chỗ cho mẫu rung.
        val pattern = vibration_pattern(kind)
        if (pattern != null) hapticQuietUntil = SystemClock.elapsedRealtime() + pattern.sum()
        WatchRepository.onEvent(WatchEvent(kind, eventMessage(e)))
    }

    /** Câu ngắn đã dịch (giống WearBridge của điện thoại). */
    private fun eventMessage(e: SessionEvent): String? {
        val i18n = RunRepository.i18n
        return when (e) {
            is SessionEvent.Sim -> when (val s = e.event) {
                is SimEvent.IntersectionWarning -> i18n.t(StrKey.threatWarning, mapOf("n" to 1))
                is SimEvent.ZombieNear -> i18n.t(if (s.level == AlertLevel.DANGER) StrKey.threatDanger else StrKey.threatApproach)
                is SimEvent.SpeedUp -> i18n.t(StrKey.threatDanger)
                else -> null
            }
            is SessionEvent.RunEnd -> i18n.t(
                when (e.result) {
                    RunResult.SURVIVED -> StrKey.resultSurvived
                    RunResult.CAUGHT -> StrKey.resultCaught
                    RunResult.ABORTED -> StrKey.resultAborted
                },
            )
            else -> null
        }
    }

    // ------------------------------------------------------------------ radar: nhịp rung thay tiếng bíp

    private fun radarWanted(v: SessionView?): Boolean {
        val d = v?.nearest?.distanceM ?: return false
        val p = RunRepository.prefs.value
        return v.phase == SessionPhase.RUNNING && d <= FEEDBACK_CONFIG.approachM && p.beep && p.vibrate
    }

    /** Chỉ chạy khi có zombie trong approachM; hẹn đúng lúc nhịp kế tiếp (core beep_interval_ms), tối đa 500 ms. */
    private fun updateRadar(v: SessionView) {
        if (!sessionActive || !radarWanted(v)) {
            radarJob?.cancel()
            radarJob = null
            return
        }
        if (radarJob?.isActive == true) return
        radarJob = scope.launch {
            while (isActive) {
                val cur = RunRepository.view.value
                if (!radarWanted(cur)) break
                val d = cur?.nearest?.distanceM
                val now = RunRepository.clock()
                val quietMs = hapticQuietUntil - SystemClock.elapsedRealtime()
                val hz = radar.radar_tick(now, d, quietMs > 0)
                if (hz != null) Haptics.tick(this@SoloRunService, strong = hz == FEEDBACK_CONFIG.beepFreqHz.danger)
                val wait = if (quietMs > 0) {
                    quietMs
                } else {
                    val iv = beep_interval_ms(d)?.toLong() ?: RADAR_MAX_WAIT_MS
                    radar.lastBeepAt + iv - now
                }
                delay(wait.coerceIn(RADAR_MIN_WAIT_MS, RADAR_MAX_WAIT_MS))
            }
        }
    }

    // ------------------------------------------------------------------ kết thúc

    /** Phiên xong: dừng vòng lặp / cảm biến, chờ đọc xong câu kết thúc (tối đa vài giây) rồi dừng dịch vụ. */
    private fun windDown(ended: WatchState?, result: RunResult?) {
        if (windingDown) return
        windingDown = true
        sessionActive = false
        loopsJob?.cancel()
        loopsJob = null
        radarJob?.cancel()
        radarJob = null
        hr.stop()
        windDownJob = scope.launch {
            val until = SystemClock.elapsedRealtime() + END_SPEECH_MAX_MS
            delay(300)
            while (RunRepository.voiceBusy() && SystemClock.elapsedRealtime() < until) delay(250)
            ServiceCompat.stopForeground(this@SoloRunService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            if (ended != null) {
                val t = WearText.forId(ended.lang)
                RunNotifier.showResult(this@SoloRunService, ended, resultTitle(ended, t, result))
            } else {
                RunNotifier.cancelOngoing(this@SoloRunService)
            }
            stopSelf()
        }
    }

    /** Phiên vừa chốt (đã lưu vào lịch sử đồng hồ) → DataItem cho điện thoại (RunSync). Mock GPS cũng gửi (có cờ mock). */
    private fun syncHistory(v: SessionView) {
        RunSync.push(applicationContext, v.result, RunRepository.runs.value)
    }

    private fun cancelWindDown() {
        windDownJob?.cancel()
        windDownJob = null
        windingDown = false
    }

    /** Android 15+: chỉ cho loại dịch vụ có giới hạn thời gian; phòng hờ như điện thoại. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "onTimeout fgsType=$fgsType")
        if (RunRepository.phase() == SessionPhase.RUNNING) RunRepository.pause()
        RunRepository.persistNow()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (sessionActive) RunRepository.persistNow()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        loopsJob?.cancel()
        radarJob?.cancel()
        viewJob?.cancel()
        eventsJob?.cancel()
        uiJob?.cancel()
        screenReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "unregisterReceiver", e)
            }
        }
        screenReceiver = null
        // Bị hệ thống / người dùng dừng giữa chừng: chốt phiên để UI hiện kết quả.
        if (sessionActive) {
            RunRepository.onServiceDestroyed()
            val v = RunRepository.view.value
            if (v != null && v.phase == SessionPhase.ENDED) {
                WatchRepository.setSolo(watch_state_from_view(v, RunRepository.prefs.value.lang), v.result?.result)
                syncHistory(v)
            } else {
                WatchRepository.setSolo(null)
            }
            RunNotifier.cancelOngoing(this)
        }
        sessionActive = false
        hr.stop()
        RunRepository.feedback.release()
        RunRepository.detachVoice()
        voice?.release()
        voice = null
        scope.cancel()
        WatchRepository.setSoloServiceRunning(false)
        super.onDestroy()
    }

    private fun hasLocationPermission(): Boolean = hasLocationPermission(this)

    // ------------------------------------------------------------------ thông báo

    /** location luôn có; health chỉ khi đã có quyền nhịp tim (điều kiện của loại health từ Android 14). */
    private fun goForeground(): Boolean {
        val s = WatchRepository.solo.value?.takeIf { isActivePhase(it.ph) } ?: WatchState(
            ph = SessionPhase.ARMING.id,
            el = 0,
            rem = 0,
            dist = 0,
            th = ThreatLevel.NONE.id,
            lang = RunRepository.prefs.value.lang.id,
        )
        val notification = RunNotifier.buildOngoing(this, s)
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (RunController.hasHeartRatePermission(this)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        return try {
            ServiceCompat.startForeground(this, RunNotifier.ONGOING_ID, notification, types)
            true
        } catch (e: RuntimeException) {
            // SecurityException (thiếu quyền tiên quyết) hoặc ForegroundServiceStartNotAllowedException.
            Log.e(TAG, "startForeground failed", e)
            false
        }
    }

    companion object {
        private const val TAG = "SoloRunService"
        private const val TICK_MS = 1000L
        private const val AUTO_RESUME_MAX_AGE_MS = 10 * 60_000L
        private const val END_SPEECH_MAX_MS = 8_000L
        private const val RADAR_MIN_WAIT_MS = 100L
        private const val RADAR_MAX_WAIT_MS = 500L

        const val ACTION_START = "com.thientn.zombierun.wear.action.SOLO_START"
        const val ACTION_RESUME_SAVED = "com.thientn.zombierun.wear.action.SOLO_RESUME_SAVED"
        const val EXTRA_MOCK = "mock"

        fun hasLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

        /** Chỉ gọi từ MainActivity khi người dùng bấm Bắt đầu (app đang hiển thị). mock = Mock GPS (bản debug / thử). */
        fun start(context: Context, mock: Boolean): Boolean = startWith(
            context,
            Intent(context, SoloRunService::class.java).setAction(ACTION_START).putExtra(EXTRA_MOCK, mock),
        )

        /** Khôi phục phiên dở dang (nút Tiếp tục ở màn hình chờ). */
        fun resumeSaved(context: Context): Boolean =
            startWith(context, Intent(context, SoloRunService::class.java).setAction(ACTION_RESUME_SAVED))

        private fun startWith(context: Context, intent: Intent): Boolean = try {
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (e: IllegalStateException) {
            Log.w(TAG, "startForegroundService not allowed: ${e.message}")
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "startForegroundService denied: ${e.message}")
            false
        }
    }
}
