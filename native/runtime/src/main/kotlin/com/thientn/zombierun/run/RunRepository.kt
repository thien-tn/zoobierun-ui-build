package com.thientn.zombierun.run

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.thientn.zombierun.core.AlertLog
import com.thientn.zombierun.core.AudioCoach
import com.thientn.zombierun.core.EngineOverrides
import com.thientn.zombierun.core.GpsMockConfig
import com.thientn.zombierun.core.GpsTracker
import com.thientn.zombierun.core.I18n
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.ItemResult
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.LocationSource
import com.thientn.zombierun.core.OverpassFetcher
import com.thientn.zombierun.core.PauseReason
import com.thientn.zombierun.core.Prefs
import com.thientn.zombierun.core.RawFix
import com.thientn.zombierun.core.RoadLog
import com.thientn.zombierun.core.RoadNetwork
import com.thientn.zombierun.core.RunConfig
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.Scheduler
import com.thientn.zombierun.core.SessionConfig
import com.thientn.zombierun.core.SessionEvent
import com.thientn.zombierun.core.SessionManager
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.SessionSnapshot
import com.thientn.zombierun.core.SessionView
import com.thientn.zombierun.core.Store
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.core.ZombieEngine
import com.thientn.zombierun.core.archive_snapshot
import com.thientn.zombierun.core.default_prefs
import com.thientn.zombierun.core.game_settings
import com.thientn.zombierun.i18n.AppStr
import com.thientn.zombierun.i18n.app
import com.thientn.zombierun.net.OverpassHttpFetcher
import com.thientn.zombierun.platform.HandlerScheduler
import com.thientn.zombierun.platform.SharedPrefsKV
import com.thientn.zombierun.voice.ClipSpeechBackend
import com.thientn.zombierun.voice.VoicePlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.random.Random

/**
 * Kho dùng chung giữa RunService và UI, một tiến trình, một phiên. Giữ core SessionManager và các cộng tác viên của nó:
 * GpsTracker (của session, nguồn FusedLocationSource), RoadNetwork, ZombieEngine, AudioCoach, I18n, Store, Scheduler.
 * MỌI hàm gọi trên main thread (SessionManager không an toàn đa luồng; scope tải đường cũng là main).
 *
 * Luồng dữ liệu (LoopMode.EVENT):
 * - FusedLocationSource → session.tracker.feed_raw (tức session.on_fix) → mỗi mẫu hợp lệ chạy một bước mô phỏng.
 * - RunService gọi [tick] ~1 Hz → session.tick(nowMs): watchdog GPS, bước Mock GPS, bước mô phỏng khi mất GPS.
 * - session.onUpdate → [view] (StateFlow<SessionView>); session.onEvent → rung + [events].
 * UI chỉ đọc [view] bằng collectAsStateWithLifecycle (không vẽ gì khi màn hình tắt). Bắt đầu phiên qua RunService.
 * Gọi [init] trước khi dùng (MainActivity.onCreate và RunService.onCreate; gọi lại không sao).
 */
object RunRepository {
    private const val TAG = "RunRepository"

    private val _prefs = MutableStateFlow(default_prefs(navLanguage = Locale.getDefault().toLanguageTag()))
    val prefs: StateFlow<Prefs> = _prefs.asStateFlow()

    private val _view = MutableStateFlow<SessionView?>(null)

    /** Ảnh chụp session.get_view(); null trước [init]. */
    val view: StateFlow<SessionView?> = _view.asStateFlow()

    private val _events = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<SessionEvent> = _events.asSharedFlow()

    /** Đếm ngược trước begin_run(): 3, 2, 1, rồi 0 = "Chạy!"; null = không đếm. */
    private val _countdown = MutableStateFlow<Int?>(null)
    val countdown: StateFlow<Int?> = _countdown.asStateFlow()

    /** Lịch sử chạy (store.list_runs(), mới nhất trước). */
    private val _runs = MutableStateFlow<List<RunRecord>>(emptyList())
    val runs: StateFlow<List<RunRecord>> = _runs.asStateFlow()

    /** Phiên dở dang có thể khôi phục (hỏi khi mở app). */
    private val _saved = MutableStateFlow<SessionSnapshot?>(null)
    val saved: StateFlow<SessionSnapshot?> = _saved.asStateFlow()

    /** Thông báo ngắn một lần cho UI (ví dụ khôi phục thất bại); UI gọi [clearNotice] sau khi hiện. */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    /** Nhịp tim (bpm) mới nhất do đồng hồ gửi (WearBridge); null = không có đồng hồ / chưa đo / phiên đã xong. */
    private val _heartRate = MutableStateFlow<Int?>(null)
    val heartRate: StateFlow<Int?> = _heartRate.asStateFlow()

    /** WearBridge (main thread): bpm mới từ đồng hồ, hoặc null để xoá khi phiên kết thúc / ngắt kết nối. */
    fun setHeartRate(bpm: Int?) {
        _heartRate.value = bpm
    }

    /**
     * Ví EXP bền vững (Store "zr.exp"), gồm cả EXP kiếm được trong phiên đang chạy bằng GPS thật (core cộng trực tiếp;
     * phiên Mock GPS không cộng). Home / màn hình chạy đọc giá trị này; SessionView.rewards.wallet là bản trong phiên.
     */
    private val _wallet = MutableStateFlow(0)
    val wallet: StateFlow<Int> = _wallet.asStateFlow()

    /** Bản debug (android:debuggable): cho phép [debugGrantExp] (chụp màn hình CI cần EXP để thử vật phẩm). */
    var debuggable: Boolean = false
        private set

    /** Tốc độ Mock GPS đang chọn (m/s). */
    private val _mockSpeed = MutableStateFlow(GpsMockConfig.speedMps)
    val mockSpeed: StateFlow<Double> = _mockSpeed.asStateFlow()

    /** Đồng hồ của core; ghim theo mẫu GPS khi đưa mẫu gom vào core (xem SessionClock). */
    private val sessionClock = SessionClock()

    /** Đồng hồ của core (ms epoch, cùng gốc với RawFix.timestamp và Store). */
    val clock: () -> Long = { sessionClock.now() }

    /** Scope sống suốt tiến trình, trên main thread (khớp ngữ nghĩa đơn luồng của bản TS). */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** setTimeout của core: Handler trên main looper. */
    val scheduler: Scheduler = HandlerScheduler()

    /** Ngôn ngữ đi theo prefs.lang (dịch vụ, giọng nói, thông báo). UI dùng instance riêng theo prefs.lang. */
    val i18n: I18n = I18n(_prefs.value.lang)

    /** Hàng đợi giọng nói. Backend (clip qua VoicePlayer) gắn khi RunService chạy: xem [attachVoice]. */
    val coach: AudioCoach = AudioCoach(scheduler)

    val runConfig: RunConfig get() = sessionConfig.run
    private val sessionConfig = SessionConfig() // loopMode = EVENT

    lateinit var store: Store
        private set
    lateinit var roadNetwork: RoadNetwork
        private set
    lateinit var session: SessionManager
        private set
    lateinit var feedback: RunFeedback
        private set

    /** GPS của session (nguồn FusedLocationSource hoặc Mock GPS). */
    val tracker: GpsTracker get() = session.tracker

    private var initialized = false

    /** Chỉ cho test: lớp mạng Overpass thay cho OverpassHttpFetcher (không gọi mạng thật). Đặt trước [init]. */
    internal var overpassFetcherOverride: OverpassFetcher? = null
    private lateinit var location: FusedLocationSource
    /** Thông số pin theo loại thiết bị (đặt ở [init]). */
    var profile: RuntimeProfile = RuntimeProfile.PHONE
        private set
    private var locationPolicy = LocationPolicy()

    /** SystemClock.elapsedRealtime() lúc core nhận mẫu GPS hợp lệ gần nhất (0 = chưa có). */
    private var lastGoodFixRealtime = 0L
    private var voice: VoicePlayer? = null
    private var countdownJob: Job? = null
    private var autoCountdownTried = false

    /** Pha / lý do tạm dừng của view gần nhất và lúc (elapsedRealtime) chúng bắt đầu: cho giới hạn chờ ở [tickIfNeeded]. */
    private var lastPhase: SessionPhase? = null
    private var lastPauseReason: PauseReason? = null
    private var phaseSinceRealtime = 0L

    fun init(context: Context, profile: RuntimeProfile = RuntimeProfile.detect(context)) {
        if (initialized) return
        initialized = true
        val app = context.applicationContext
        this.profile = profile
        locationPolicy = LocationPolicy(profile.autoPauseProbeAfterMs)
        debuggable = (app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        store = Store(SharedPrefsKV(app), clock)
        val p = store.read_saved_prefs(Locale.getDefault().toLanguageTag())
        _prefs.value = p
        i18n.set_lang(p.lang)
        roadNetwork = RoadNetwork(
            fetcher = overpassFetcherOverride ?: OverpassHttpFetcher(File(app.cacheDir, "overpass"), onLog = { Log.d(TAG, it) }),
            onLog = { e: RoadLog -> Log.d(TAG, e.toString()) },
            scope = appScope,
        )
        coach.init_audio(null, clock, ::logAlert)
        coach.set_muted(!p.voice)
        feedback = RunFeedback(app) { _prefs.value }

        location = FusedLocationSource(app, sessionClock)
        location.onRawFix = ::onRawFix
        // Bọc nguồn vị trí: ghi lại lúc core chấp nhận mẫu (tracker.last() đổi) để tick 1 Hz biết khi nào không cần chạy.
        val trackedSource = LocationSource { onFix, onError, spec ->
            location.watch(
                { raw ->
                    val before = session.tracker.last()
                    onFix(raw)
                    if (session.tracker.last() !== before) lastGoodFixRealtime = SystemClock.elapsedRealtime()
                },
                onError,
                spec,
            )
        }
        // Zombie engine đọc đồ thị đường đã tải (RoadNetwork.load_area do session gọi quanh vị trí người chạy).
        val engine = ZombieEngine(graphProvider = roadNetwork::get_graph)
        val rnd = Random(System.currentTimeMillis())
        session = SessionManager(
            engine = engine,
            audio = coach,
            store = store,
            i18n = i18n,
            now = clock,
            roadNetwork = roadNetwork,
            scope = appScope,
            locationSource = trackedSource,
            cfg = sessionConfig,
            engineOpts = EngineOverrides(rng = { rnd.nextDouble() }),
            onUpdate = ::publishView,
            onLog = { e -> Log.d(TAG, e.toString()) },
            onEvent = ::onSessionEvent,
        )
        // Ví EXP bền vững: core giữ trong phiên (cộng EXP / trừ khi dùng vật phẩm), app nạp lúc mở và lưu lại khi đổi.
        val storedExp = store.read_exp_wallet()
        session.set_wallet(storedExp)
        _wallet.value = storedExp
        // Phiên dở dang quá hạn khôi phục (resume_snapshot xoá nó): đưa vào lịch sử thay vì bỏ mất. Giải mã snapshot một
        // lần (trước đây load_session + resume_session giải mã hai lần, tới 5000 điểm, trên main thread lúc mở app).
        val stored = store.load_session()
        _saved.value = store.resume_snapshot(stored)
        if (stored != null && _saved.value == null) archive_snapshot(store, stored)
        publishView()
        // Đồng hồ (wearApp MainActivity) đọc RunRepository.runs.value ngay sau init để gửi bù lịch sử lên điện thoại:
        // giữ đọc đồng bộ ở đó. Điện thoại: đọc nền.
        if (app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_WATCH)) {
            _runs.value = store.list_runs()
        } else {
            loadRunsInBackground()
        }
    }

    /**
     * Lịch sử (tới 50 phiên × 300 điểm) đọc + giải mã ngoài main thread để không làm chậm khung hình đầu: chỉ Home
     * (dòng thống kê) và Lịch sử cần nó. Nếu trong lúc đó main thread đã ghi [_runs] (phiên kết thúc, nhập từ đồng hồ...)
     * thì giữ giá trị mới đó, bỏ kết quả nền. SharedPreferences an toàn đa luồng; Store.list_runs chỉ đọc.
     */
    private fun loadRunsInBackground() {
        val before = _runs.value
        appScope.launch {
            val loaded = try {
                kotlinx.coroutines.withContext(Dispatchers.IO) { store.list_runs() }
            } catch (e: Exception) {
                Log.w(TAG, "Không đọc được lịch sử", e)
                return@launch
            }
            if (_runs.value === before) _runs.value = loaded
        }
    }

    /**
     * Phiên dở dang sắp bị bỏ (ván mới, không tiếp tục, không khôi phục được): lưu vào lịch sử với kết quả ABORTED (như
     * khi bấm Kết thúc), để quãng đường đã chạy trước khi app bị hệ thống dừng không biến mất.
     */
    private fun archiveSaved(snap: SessionSnapshot?) {
        if (snap != null && archive_snapshot(store, snap)) _runs.value = store.list_runs()
    }

    // ------------------------------------------------------------------ dữ liệu cho UI

    private fun publishView() {
        if (!::session.isInitialized) return
        val v = session.get_view()
        _view.value = v
        if (v.phase != lastPhase || v.pauseReason != lastPauseReason) {
            lastPhase = v.phase
            lastPauseReason = v.pauseReason
            phaseSinceRealtime = SystemClock.elapsedRealtime()
        }
        if (v.phase == SessionPhase.ARMING) {
            // Mock GPS không cần chờ tín hiệu: tự đếm ngược khi đã có mẫu (như map_ui.ts).
            if (v.mock && session.gps_ready() && session.roads_ready() && !autoCountdownTried) {
                autoCountdownTried = true
                startCountdown()
            }
        } else {
            autoCountdownTried = false
        }
    }

    private fun onSessionEvent(e: SessionEvent) {
        // Rung theo sự kiện (on_session_event của map_ui.ts). Chạy cả khi tắt màn hình.
        val kind = vibrationKind(e)
        if (kind != null) feedback.vibrate(kind) else rewardVibration(e)?.let { feedback.vibratePattern(it) }
        when (e) {
            is SessionEvent.ExpGained, is SessionEvent.ItemUsed -> persistWallet()
            is SessionEvent.RunEnd -> {
                persistWallet()
                _runs.value = store.list_runs()
                _saved.value = null
                _heartRate.value = null
                onLocalDataChanged?.invoke()
            }
            // Mất quyền vị trí: core đã tự tạm dừng; báo người dùng (UI hiện notice, RunService đổi thông báo).
            is SessionEvent.LocationLost -> _notice.value = i18n.app(AppStr.LOCATION_LOST)
            else -> Unit
        }
        _events.tryEmit(e)
    }

    /** Lưu ví EXP của core vào Store (chỉ khi đổi: ~mỗi 100 m, mỗi lần dùng vật phẩm, cuối phiên). */
    private fun persistWallet() {
        val w = session.get_wallet()
        if (w == _wallet.value) return
        _wallet.value = w
        store.write_exp_wallet(w)
    }

    /**
     * Dùng vật phẩm (nút trên màn hình chạy). Core kiểm tra pha / đủ EXP / hồi chiêu / mục tiêu; OK thì core phát
     * SessionEvent.ItemUsed (rung + lưu ví ở [onSessionEvent]). View được phát lại ngay để nút đổi trạng thái tức thì.
     */
    fun useItem(kind: ItemKind): ItemResult {
        if (!initialized) return ItemResult.NOT_RUNNING
        val r = session.use_item(kind)
        if (r == ItemResult.OK) persistWallet()
        publishView()
        return r
    }

    /** CHỈ bản debug (chụp màn hình CI): cộng [n] EXP vào ví. Bản phát hành: không làm gì. */
    fun debugGrantExp(n: Int) {
        if (!initialized || !debuggable || n <= 0) return
        session.set_wallet(session.get_wallet() + n)
        persistWallet()
        publishView()
    }

    fun clearNotice() {
        _notice.value = null
    }

    // ------------------------------------------------------------------ prefs / ngôn ngữ

    fun updatePrefs(transform: (Prefs) -> Prefs) {
        val old = _prefs.value
        val p = transform(old)
        if (p == old) return
        _prefs.value = p
        if (initialized) store.save_prefs(p)
        onPrefsChanged?.invoke(old, p)
        if (p.lang != old.lang) {
            i18n.set_lang(p.lang)
            coach.flush_alerts()
        }
        if (p.lang != old.lang || p.voicePacks != old.voicePacks) voice?.setVoice(p.lang.id, p.voicePacks[p.lang])
        if (p.voice != old.voice) coach.set_muted(!p.voice)
    }

    fun setLanguage(lang: Lang) = updatePrefs { it.copy(lang = lang) }

    // ------------------------------------------------------------------ giọng nói

    /** RunService gắn VoicePlayer làm backend của AudioCoach (clip AI thu sẵn, gói mặc định theo ngôn ngữ). */
    fun attachVoice(player: VoicePlayer) {
        voice = player
        val p = _prefs.value
        player.setVoice(p.lang.id, p.voicePacks[p.lang])
        coach.init_audio(ClipSpeechBackend(player), clock, ::logAlert)
        coach.set_muted(!_prefs.value.voice)
    }

    /** Gọi trước VoicePlayer.release(). */
    fun detachVoice() {
        voice = null
        coach.init_audio(null, clock, ::logAlert)
        coach.set_muted(!_prefs.value.voice)
    }

    /** Còn câu đang đọc / đang chờ? (để dịch vụ chờ đọc xong câu kết thúc rồi mới dừng). */
    fun voiceBusy(): Boolean {
        val s = coach.get_audio_state()
        return s.speaking != null || s.queue.isNotEmpty()
    }

    private fun logAlert(e: AlertLog) {
        Log.d(TAG, e.toString())
    }

    // ------------------------------------------------------------------ vòng đời phiên (main thread)

    fun phase(): SessionPhase = if (::session.isInitialized) session.get_phase() else SessionPhase.IDLE

    // ------------------------------------------------------------------ pin: chế độ GPS + nhịp tick

    /** Chế độ xin vị trí hiện tại (để RunService / chẩn đoán). */
    val locationMode: LocationMode get() = if (initialized) location.mode else LocationMode.REALTIME

    /**
     * RunService gọi khi SessionView / màn hình / trạng thái đứng yên (AR) đổi: chọn LocationMode (có trễ) và xin lại vị
     * trí chỉ khi chế độ đổi. Mock GPS không dùng Fused Location nên bỏ qua.
     */
    fun applyLocationPolicy(screenOn: Boolean, deviceStill: Boolean) {
        if (!initialized) return
        val v = _view.value ?: return
        if (v.mock) return
        location.setMode(locationPolicy.evaluate(v, screenOn, deviceStill, SystemClock.elapsedRealtime()))
    }

    private fun resetLocationPolicy() {
        locationPolicy.reset()
        location.setMode(LocationMode.REALTIME)
        lastGoodFixRealtime = 0L
    }

    /** Mẫu thô (kể cả khi không đưa vào core ở STILL_LOW): tốc độ GNSS rõ ràng → thôi coi là đứng yên. */
    private fun onRawFix(raw: RawFix) {
        val sp = raw.speed ?: return
        if (location.mode == LocationMode.STILL_LOW && sp >= runConfig.autoResumeSpeedMps && raw.accuracy <= MOVE_HINT_MAX_ACC_M) {
            ActivityTransitions.markMoving()
        }
    }

    /**
     * RunService gọi mỗi giây. session.tick (watchdog GPS, Mock GPS, bước mô phỏng khi mất GPS) chỉ cần khi:
     * Mock GPS, hoặc core chưa nhận mẫu hợp lệ trong khoảng giao bình thường của chế độ + biên. Khi mẫu GPS đều đặn thì
     * mỗi mẫu đã chạy một bước (LoopMode.EVENT), tick thêm chỉ làm bước dt nhỏ và (ở BATCHED) có thể chen giữa các mẫu
     * gom làm mất thời gian chơi. STILL_LOW: không có gì cần chạy (zombie đứng yên khi tạm dừng, mẫu bị giữ lại).
     */
    fun tickIfNeeded() {
        val v = _view.value ?: return
        if (enforceIdleLimits(v)) return
        if (!v.mock) {
            val m = location.mode
            if (m == LocationMode.STILL_LOW) return
            val since = SystemClock.elapsedRealtime() - lastGoodFixRealtime
            if (lastGoodFixRealtime > 0 && since < m.deliveryGapMs + TICK_GRACE_MS) return
        }
        session.tick(clock())
    }

    /**
     * Pin: phiên bị bỏ quên không giữ GPS mãi. ARMING không có mẫu GPS (trong nhà, quên trên bàn) quá profile.armingMaxMs →
     * huỷ chờ; tạm dừng quá lâu (profile.autoPauseMaxMs khi tự tạm dừng, profile.userPauseMaxMs khi tạm dừng tay; xem RuntimeProfile) → kết thúc
     * phiên (ABORTED, vẫn vào lịch sử). Tự tạm dừng mà không có Activity Recognition (hoặc trên đồng hồ) giữ GNSS ở
     * BATCHED, nên không có giới hạn này máy sẽ bật GNSS hàng giờ. true nếu đã xử lý (view đã đổi).
     */
    private fun enforceIdleLimits(v: SessionView): Boolean {
        if (phaseSinceRealtime == 0L) return false
        val since = SystemClock.elapsedRealtime() - phaseSinceRealtime
        when (v.phase) {
            SessionPhase.ARMING -> if (since >= profile.armingMaxMs && countdownJob?.isActive != true) {
                Log.i(TAG, "ARMING quá ${since / 1000} s không bắt đầu: huỷ")
                cancelArming()
                return true
            }
            SessionPhase.PAUSED -> {
                val max = if (v.pauseReason == PauseReason.AUTO) profile.autoPauseMaxMs else profile.userPauseMaxMs
                if (since >= max) {
                    Log.i(TAG, "Tạm dừng ${since / 1000} s (${v.pauseReason}): kết thúc phiên")
                    finish()
                    return true
                }
            }
            else -> Unit
        }
        return false
    }

    private const val TICK_GRACE_MS = 2_500L
    private const val MOVE_HINT_MAX_ACC_M = 25.0

    /** RunService: bật GPS (thật hoặc Mock) và vào ARMING theo thông số ván ở prefs. */
    fun startSession(mock: Boolean, mockStart: LatLng?) {
        parseRoadsOffMain()
        resetLocationPolicy()
        countdownJob?.cancel()
        _countdown.value = null
        autoCountdownTried = false
        // Bắt đầu ván mới = bỏ phiên dở dang cũ (nếu có), nhưng giữ nó trong lịch sử.
        archiveSaved(store.load_session())
        session.discard_saved()
        _saved.value = null
        _heartRate.value = null
        session.start_session(mock = mock, mockStart = mockStart, game = game_settings(_prefs.value))
        if (mock) session.mock_set_speed(_mockSpeed.value)
    }

    /** RunService: khôi phục phiên dở dang (vào PAUSED). false nếu không còn hợp lệ. */
    fun tryResume(): Boolean {
        parseRoadsOffMain()
        _saved.value = null
        resetLocationPolicy()
        val stored = store.load_session()
        val snap = session.try_resume()
        if (snap == null) {
            // Quá hạn / trạng thái engine hỏng: không khôi phục được, nhưng quãng đường đã chạy vẫn vào lịch sử.
            archiveSaved(stored)
            _notice.value = i18n.t(StrKey.resumeFailed)
            return false
        }
        if (snap.mock) session.mock_set_speed(_mockSpeed.value)
        return true
    }

    /**
     * JSON Overpass của một ô (vài trăm KB - vài MB) parse + dựng đồ thị trên Dispatchers.Default thay vì main thread
     * (chặn khung hình bản đồ và mẫu GPS hàng trăm ms khi vào ô mới); gộp vào đồ thị chung vẫn trên main.
     */
    private fun parseRoadsOffMain() {
        roadNetwork.parseContext = Dispatchers.Default
    }

    fun discardSaved() {
        archiveSaved(store.load_session())
        session.discard_saved()
        _saved.value = null
    }

    /** Màn hình chuẩn bị, tải dữ liệu đường lỗi: người dùng bấm "Thử lại". */
    fun retryRoads() = session.retry_roads()

    /** Đếm ngược RunConfig.countdownS giây (bíp + rung mỗi giây) rồi begin_run(). */
    fun startCountdown() {
        if (session.get_phase() != SessionPhase.ARMING || countdownJob?.isActive == true) return
        // Chưa có dữ liệu đường (đang tải / tải lỗi): không vào ván, màn hình chuẩn bị báo trạng thái + nút thử lại.
        if (!session.roads_ready()) return
        countdownJob = appScope.launch {
            try {
                for (n in runConfig.countdownS downTo 1) {
                    if (session.get_phase() != SessionPhase.ARMING) return@launch
                    _countdown.value = n
                    feedback.countdownBeep(go = false)
                    feedback.vibrate("warning")
                    delay(1000)
                }
                if (session.get_phase() != SessionPhase.ARMING) return@launch
                _countdown.value = 0
                feedback.countdownBeep(go = true)
                session.begin_run()
                delay(700)
            } finally {
                _countdown.value = null
            }
        }
    }

    fun cancelArming() {
        countdownJob?.cancel()
        session.cancel_arming()
    }

    fun pause() = session.pause_session()

    fun resume() = session.resume_running()

    /** Người dùng kết thúc (nút Kết thúc / thông báo). Khi đang ARMING thì chỉ huỷ. */
    fun finish() {
        countdownJob?.cancel()
        session.end_session(RunResult.ABORTED)
    }

    /** Về màn hình chính sau khi xem kết quả. */
    fun resetToIdle() = session.reset_to_idle()

    /** Lưu ngay phiên đang chạy/tạm dừng (dịch vụ sắp bị dừng). */
    /** Đọc lại lịch sử từ kho (vd. sau khi WearRunImportService nhập một phiên từ đồng hồ). Gọi trên main thread. */
    fun reloadRuns() {
        if (!initialized) return
        _runs.value = store.list_runs()
        onLocalDataChanged?.invoke()
    }

    fun persistNow() {
        if (initialized) session.persist_now()
    }

    fun mockMoveTo(p: LatLng) {
        if (session.is_mock()) session.mock_move_to(p)
    }

    fun setMockSpeed(mps: Double) {
        _mockSpeed.value = mps
        session.mock_set_speed(mps)
    }

    fun clearHistory() {
        store.clear_runs()
        _runs.value = emptyList()
        onHistoryCleared?.invoke()
    }

    /** Xoá một lần chạy khỏi lịch sử (và khỏi tài khoản cloud ở lần đồng bộ tới, nếu đã đăng nhập). */
    fun deleteRun(id: String) {
        if (!initialized || !store.delete_run(id)) return
        _runs.value = store.list_runs()
        onRunDeleted?.invoke(id)
    }

    // ------------------------------------------------------------------ đồng bộ cloud (SyncManager gắn các móc này)

    /** Có lần chạy mới trên máy (kết thúc phiên, nhập từ đồng hồ). */
    var onLocalDataChanged: (() -> Unit)? = null
    var onPrefsChanged: ((old: Prefs, new: Prefs) -> Unit)? = null
    var onHistoryCleared: (() -> Unit)? = null
    var onRunDeleted: ((String) -> Unit)? = null

    /** Không có phiên nào đang chờ GPS / chạy / tạm dừng: lúc an toàn để đồng bộ ghi lịch sử, cài đặt và ví EXP. */
    fun idleForSync(): Boolean = initialized && phase().let { it == SessionPhase.IDLE || it == SessionPhase.ENDED }

    /** Ghi kết quả đồng bộ đã gộp (tham số null = không đổi). Gọi trên main thread khi [idleForSync]. */
    fun applySynced(runs: List<kotlinx.serialization.json.JsonElement>?, prefs: Prefs?, wallet: Int?) {
        if (runs != null && store.replace_runs(runs)) _runs.value = store.list_runs()
        if (prefs != null) {
            // Không qua onPrefsChanged: thay đổi này đến từ server, không cần đẩy ngược lên.
            val hook = onPrefsChanged
            onPrefsChanged = null
            try {
                updatePrefs { prefs }
            } finally {
                onPrefsChanged = hook
            }
        }
        if (wallet != null && wallet != session.get_wallet()) {
            session.set_wallet(wallet)
            persistWallet()
            publishView()
        }
    }

    /** RunService bị huỷ giữa phiên: chốt phiên (dữ liệu resume đã được lưu mỗi 5 s cho trường hợp tiến trình chết). */
    fun onServiceDestroyed() {
        countdownJob?.cancel()
        when (session.get_phase()) {
            SessionPhase.ARMING -> session.cancel_arming()
            SessionPhase.RUNNING, SessionPhase.PAUSED -> session.end_session(RunResult.ABORTED)
            else -> Unit
        }
    }
}
