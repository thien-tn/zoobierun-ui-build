package com.thientn.zombierun.shared

import com.thientn.zombierun.core.AudioCoach
import com.thientn.zombierun.core.Cancellable
import com.thientn.zombierun.core.EngineOverrides
import com.thientn.zombierun.core.GpsErrorCode
import com.thientn.zombierun.core.GpsMockConfig
import com.thientn.zombierun.core.I18n
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.ItemResult
import com.thientn.zombierun.core.KV
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.LoadOutcome
import com.thientn.zombierun.core.LocationSource
import com.thientn.zombierun.core.PauseReason
import com.thientn.zombierun.core.Prefs
import com.thientn.zombierun.core.RawFix
import com.thientn.zombierun.core.RoadGraph
import com.thientn.zombierun.core.RoadNetwork
import com.thientn.zombierun.core.RoadNetworkConfig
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
import com.thientn.zombierun.core.SpeechUtteranceLike
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.core.WatchState
import com.thientn.zombierun.core.ZombieEngine
import com.thientn.zombierun.core.ZombieKind
import com.thientn.zombierun.core.archive_snapshot
import com.thientn.zombierun.core.beep_interval_ms
import com.thientn.zombierun.core.game_settings
import com.thientn.zombierun.core.watch_state_from_view
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random

/**
 * Bộ điều phối app cho iPhone và Apple Watch (port của native/runtime RunRepository, bỏ phần Android): giữ core
 * SessionManager và các cộng tác viên (Store, RoadNetwork + OverpassCachedFetcher, ZombieEngine, AudioCoach + ClipSpeech,
 * I18n), chính sách GPS tiết kiệm pin (LocationPolicy theo RuntimeProfile) và nhịp tick 1 Hz.
 *
 * MỌI hàm gọi trên main thread (SessionManager không an toàn đa luồng). Swift: một instance cho cả app, view model đọc
 * các thuộc tính sau mỗi [AppListener.onStateChanged] (đã gộp).
 *
 * Luồng dữ liệu (LoopMode.EVENT):
 * - LocationEngine → [LocationSink.onFix] → session.tracker.feed_raw → mỗi mẫu hợp lệ chạy một bước mô phỏng.
 * - Tick 1 Hz (coroutine trên main, CHỈ chạy khi ARMING/RUNNING/PAUSED): giới hạn chờ (pin), watchdog GPS, bước Mock GPS,
 *   bước mô phỏng khi mất GPS; chọn LocationMode và gọi LocationEngine.applyMode chỉ khi chế độ đổi.
 * - session.onEvent → rung/bíp (FeedbackPort, theo prefs) + [AppListener.onEvent].
 */
class AppController internal constructor(
    private val platform: Platform,
    /** Dispatcher (+ Job cha nếu có) của scope controller. App: Dispatchers.Main; test: backgroundScope của runTest. */
    context: CoroutineContext,
    /** Nơi parse JSON Overpass + dựng đồ thị (Dispatchers.Default; test: EmptyCoroutineContext = luồng gọi). */
    private val roadParseContext: CoroutineContext,
) {
    /** Swift: `AppController(platform:)`. Scope chạy trên Dispatchers.Main (main queue của Darwin). */
    constructor(platform: Platform) : this(platform, Dispatchers.Main, Dispatchers.Default)

    private val clocks = platform.clocks
    private val profile = platform.profile
    internal val scope: CoroutineScope = CoroutineScope(context + SupervisorJob(context[Job]))

    // ------------------------------------------------------------------ đồng hồ
    private val sessionClock = SessionClock { clocks.wallMs() }

    /** >= 0: đang ở cảnh demo, đồng hồ của core đứng yên tại giá trị này (DemoScenarios tự tăng). */
    internal var demoNowMs: Long = -1L

    /** Đồng hồ của core (ms epoch, cùng gốc với RawFix.timestamp và Store). */
    internal fun clock(): Long = if (demoNowMs >= 0) demoNowMs else sessionClock.now()

    private fun mono(): Long = clocks.monotonicMs()

    // ------------------------------------------------------------------ cộng tác viên
    internal val store = Store(platform.kv) { clock() }

    /** KV mà [store] đang dùng (cảnh demo đổi sang KV tạm trong bộ nhớ). */
    internal var storeKv: KV = platform.kv

    private var _prefs: Prefs = store.read_saved_prefs(platform.navLanguage)
    private val i18n = I18n(_prefs.lang)

    /** setTimeout của core (AudioCoach): coroutine trên main. */
    private val scheduler = Scheduler { delayMs, action ->
        val job = scope.launch {
            delay(delayMs)
            action()
        }
        Cancellable { job.cancel() }
    }
    internal val coach = AudioCoach(scheduler)
    private val voicePacks = VoicePacks(platform.resources)
    private val clipSpeech = ClipSpeech(platform.clips, voicePacks)
    private val feedback = FeedbackPlanner(platform.feedback, profile) { _prefs }
    private val roadNetwork = RoadNetwork(
        fetcher = OverpassCachedFetcher(
            platform.files, platform.http, clocks, platform.logger, RoadNetworkConfig.overpass,
            OverpassCachedFetcher.CACHE_TTL_MS, OverpassCachedFetcher.MAX_BACKOFF_MS, OverpassCachedFetcher.STALE_MAX_MS,
            ioContext = roadParseContext, // đọc / ghi cache ngoài main (test: luồng gọi)
        ),
        onLog = { e -> if (platform.debug) log(e.toString()) },
        scope = scope,
    ).also { it.retryNow = { clocks.monotonicMs() } } // ô đường tải lỗi: chờ (backoff) rồi mới thử lại
    private val sessionConfig = SessionConfig() // loopMode = EVENT
    val runConfig: RunConfig get() = sessionConfig.run

    /** Đồ thị đường cố định của cảnh demo (không gọi Overpass); null = mạng lưới thật. */
    internal var demoGraph: RoadGraph? = null

    /** Nguồn số ngẫu nhiên của zombie (demo đặt seed cố định). */
    internal var rng: () -> Double = Random(clocks.wallMs()).let { r -> { r.nextDouble() } }

    private val engine = ZombieEngine(graphProvider = { demoGraph ?: roadNetwork.get_graph() })

    // ------------------------------------------------------------------ vị trí (LocationEngine)
    private var appliedMode = LocationMode.REALTIME
    private val locationPolicy = LocationPolicy(profile.autoPauseProbeAfterMs)
    private var locationActive = false
    private var rawFixCb: ((RawFix) -> Unit)? = null
    private var rawErrCb: ((GpsErrorCode) -> Unit)? = null

    /** Clocks.monotonicMs() lúc core nhận mẫu GPS hợp lệ gần nhất (0 = chưa có). */
    private var lastGoodFixMono = 0L

    /** timestamp của mẫu GPS gần nhất LocationEngine đã giao (lọc mẫu trùng / lùi giờ); đặt lại mỗi lần bật định vị. */
    private var lastFixTimestampMs = Long.MIN_VALUE
    private var screenOn = true
    private var deviceStill = false

    private val sink = object : LocationSink {
        override fun onFix(lat: Double, lng: Double, accuracy: Double, timestampMs: Long, headingDeg: Double, speedMps: Double) {
            if (!locationActive || !lat.isFinite() || !lng.isFinite() || !(accuracy >= 0.0)) return
            val raw = RawFix(
                lat = lat,
                lng = lng,
                accuracy = accuracy,
                timestamp = timestampMs,
                heading = headingDeg.takeIf { it.isFinite() && it >= 0.0 },
                speed = speedMps.takeIf { it.isFinite() && it >= 0.0 },
            )
            hintMoving(raw)
            if (!appliedMode.forwardFixes) return
            // Như Android FusedLocationSource.deliver: mẫu trùng / cũ hơn mẫu đã đưa bị bỏ (smooth_position cần
            // timestamp tăng dần, nếu không GpsTracker có thể báo WEAK oan).
            if (timestampMs <= lastFixTimestampMs) return
            lastFixTimestampMs = timestampMs
            val cb = rawFixCb ?: return
            val before = session.tracker.last()
            sessionClock.at(timestampMs) { cb(raw) }
            if (session.tracker.last() !== before) lastGoodFixMono = mono()
        }

        override fun onError(code: Int) {
            if (!locationActive) return
            val err = GpsErrorCode.entries.firstOrNull { it.code == code } ?: GpsErrorCode.POSITION_UNAVAILABLE
            rawErrCb?.invoke(err)
        }
    }

    /** Nguồn vị trí của core: bật/tắt LocationEngine theo GpsTracker.start_real / stop. */
    private val locationSource = LocationSource { onFix, onError, _ ->
        rawFixCb = onFix
        rawErrCb = onError
        locationActive = true
        lastFixTimestampMs = Long.MIN_VALUE
        platform.location.start(sink)
        platform.location.applyMode(appliedMode)
        Cancellable {
            if (rawFixCb === onFix) {
                rawFixCb = null
                rawErrCb = null
                locationActive = false
                platform.location.stop()
            }
        }
    }

    internal val session: SessionManager = SessionManager(
        engine = engine,
        audio = coach,
        store = store,
        i18n = i18n,
        now = { clock() },
        loadArea = ::loadArea,
        scope = scope,
        locationSource = locationSource,
        cfg = sessionConfig,
        engineOpts = EngineOverrides(rng = { rng() }),
        onUpdate = { publishView() },
        onLog = { e -> if (platform.debug) log(e.toString()) },
        onEvent = { e -> onSessionEvent(e) },
    )

    private suspend fun loadArea(p: LatLng): LoadOutcome =
        if (demoGraph != null) LoadOutcome(ok = true, offline = false) else roadNetwork.load_area(p)

    // ------------------------------------------------------------------ trạng thái cho UI
    private val listeners = ArrayList<AppListener>()
    private var notifyPending = false

    /** Đang dựng cảnh demo: không rung/bíp, không phát sự kiện cho UI. */
    internal var demoBuilding = false

    /** Tên cảnh demo đang hiện (null = không demo). Swift đọc để mở đúng màn hình (history, end_confirm, HUD...). */
    var demoName: String? = null
        internal set

    private var _view: SessionView? = null
    private var _countdown: Int? = null
    private var _runs: List<RunRecord> = emptyList()
    private var _saved: SessionSnapshot? = null
    private var _notice: String? = null
    private var _heartRate: Int? = null
    private var heartRateAtMono = 0L
    private var heartRateJob: Job? = null
    private var _wallet = 0
    private var _palette: ThemePalette = ThemePalettes.of(readKv(THEME_KEY))
    private var _mockSpeed = GpsMockConfig.speedMps

    val prefs: Prefs get() = _prefs

    /** Ảnh chụp session.get_view() (IDLE khi không có phiên). */
    val view: SessionView? get() = _view

    /** Đếm ngược trước begin_run(): 3, 2, 1, rồi 0 = "Chạy!"; null = không đếm. */
    val countdown: Int? get() = _countdown

    /** Lịch sử chạy, mới nhất trước. */
    val runs: List<RunRecord> get() = _runs

    /** Phiên dở dang có thể khôi phục (hỏi khi mở app). */
    val saved: SessionSnapshot? get() = _saved

    /** Thông báo ngắn một lần; UI gọi [clearNotice] sau khi hiện. */
    val notice: String? get() = _notice

    /** Nhịp tim (bpm) mới nhất; null nếu không có hoặc quá [HEART_RATE_TTL_MS] không cập nhật. */
    val heartRate: Int?
        get() {
            val hr = _heartRate ?: return null
            return if (mono() - heartRateAtMono > HEART_RATE_TTL_MS) null else hr
        }

    /** Ví EXP bền (gồm EXP thật kiếm trong phiên đang chạy). */
    val wallet: Int get() = _wallet

    /** Bảng màu đang chọn (lưu riêng từng thiết bị, khoá KV "zr.theme"). */
    val palette: ThemePalette get() = _palette

    /** Chế độ GPS đang áp dụng cho LocationEngine. */
    val locationMode: LocationMode get() = appliedMode

    /** Tốc độ Mock GPS đang chọn (m/s). */
    val mockSpeed: Double get() = _mockSpeed

    /** Thông số thiết bị (PHONE / WATCH). */
    val runtimeProfile: RuntimeProfile get() = profile

    /** Bản debug (Platform.debug). */
    val isDebug: Boolean get() = platform.debug

    /** Đăng ký lắng nghe; gọi cancel() trên kết quả để huỷ. */
    fun addListener(l: AppListener): Cancellable {
        listeners.add(l)
        return Cancellable { listeners.remove(l) }
    }

    /** Clocks.monotonicMs() của lần báo onStateChanged gần nhất (cho nhịp giữ kết nối đồng hồ trong [tickIfNeeded]). */
    private var lastNotifyMono = 0L

    private fun notifyChanged() {
        if (notifyPending) return
        notifyPending = true
        scope.launch {
            notifyPending = false
            lastNotifyMono = mono()
            for (l in listeners.toList()) l.onStateChanged()
        }
    }

    private fun log(msg: String) {
        platform.logger.log(TAG, msg)
    }

    private fun readKv(k: String): String? = try {
        platform.kv.getItem(k)
    } catch (e: Exception) {
        null
    }

    private fun writeKv(k: String, v: String): Boolean = try {
        platform.kv.setItem(k, v)
        true
    } catch (e: Exception) {
        false
    }

    // ------------------------------------------------------------------ vòng đời phiên
    private var countdownJob: Job? = null
    private var autoCountdownTried = false
    private var tickJob: Job? = null
    private var radarJob: Job? = null

    /** Pha / lý do tạm dừng của view gần nhất và lúc (monotonic) chúng bắt đầu: cho giới hạn chờ. */
    private var lastPhase: SessionPhase? = null
    private var lastPauseReason: PauseReason? = null
    private var phaseSinceMono = 0L

    init {
        i18n.set_lang(_prefs.lang)
        clipSpeech.setVoice(_prefs.lang, _prefs.voicePacks[_prefs.lang])
        coach.init_audio(clipSpeech, { clock() }, { e -> if (platform.debug) log(e.toString()) })
        coach.set_muted(!_prefs.voice)
        val storedExp = store.read_exp_wallet()
        session.set_wallet(storedExp)
        _wallet = storedExp
        // Phiên dở dang quá hạn khôi phục: đưa vào lịch sử (ABORTED) thay vì bỏ mất.
        val stored = store.load_session()
        _saved = store.resume_snapshot(stored)
        if (stored != null && _saved == null) archive_snapshot(store, stored)
        _runs = store.list_runs()
        publishView()
    }

    private fun publishView() {
        val v = session.get_view()
        _view = v
        if (v.phase != lastPhase || v.pauseReason != lastPauseReason) {
            lastPhase = v.phase
            lastPauseReason = v.pauseReason
            phaseSinceMono = mono()
        }
        if (v.phase == SessionPhase.ARMING) {
            // Mock GPS không cần chờ tín hiệu: tự đếm ngược khi đã có mẫu (như map_ui.ts). Cảnh demo: giữ nguyên.
            if (v.mock && session.gps_ready() && !autoCountdownTried && demoNowMs < 0) {
                autoCountdownTried = true
                startCountdown()
            }
        } else {
            autoCountdownTried = false
        }
        updateTickLoop(v.phase)
        applyLocationPolicy()
        scheduleRadar(v)
        notifyChanged()
    }

    private fun onSessionEvent(e: SessionEvent) {
        if (!demoBuilding) feedback.onEvent(e)
        when (e) {
            is SessionEvent.ExpGained, is SessionEvent.ItemUsed -> persistWallet()
            is SessionEvent.RunEnd -> {
                persistWallet()
                _runs = store.list_runs()
                _saved = null
                clearHeartRate()
            }
            // Mất quyền vị trí: core đã tự tạm dừng; báo người dùng.
            is SessionEvent.LocationLost -> _notice = i18n.app(AppStr.LOCATION_LOST)
            else -> Unit
        }
        if (demoBuilding) return
        for (l in listeners.toList()) l.onEvent(e)
    }

    /** Lưu ví EXP của core vào Store (chỉ khi đổi). Cảnh demo: Store đang trỏ KV tạm nên không ảnh hưởng ví thật. */
    private fun persistWallet() {
        val w = session.get_wallet()
        if (w == _wallet) return
        _wallet = w
        store.write_exp_wallet(w)
    }

    /** Bật GPS (thật hoặc Mock) và vào ARMING theo thông số ván ở prefs. mockStart null = vị trí mặc định của core. */
    fun startSession(mock: Boolean, mockStart: LatLng?) {
        roadNetwork.parseContext = roadParseContext
        resetLocationPolicy()
        countdownJob?.cancel()
        _countdown = null
        autoCountdownTried = false
        // Bắt đầu ván mới = bỏ phiên dở dang cũ (nếu có), nhưng giữ nó trong lịch sử.
        archiveSaved(store.load_session())
        session.discard_saved()
        _saved = null
        clearHeartRate()
        session.start_session(mock = mock, mockStart = mockStart, game = game_settings(_prefs))
        if (mock) session.mock_set_speed(_mockSpeed)
        notifyChanged()
    }

    /** Khôi phục phiên dở dang (vào PAUSED). false nếu không còn hợp lệ (đã đưa vào lịch sử, [notice] báo lỗi). */
    fun tryResume(): Boolean {
        roadNetwork.parseContext = roadParseContext
        _saved = null
        resetLocationPolicy()
        val stored = store.load_session()
        val snap = session.try_resume()
        if (snap == null) {
            archiveSaved(stored)
            _notice = i18n.t(StrKey.resumeFailed)
            notifyChanged()
            return false
        }
        if (snap.mock) session.mock_set_speed(_mockSpeed)
        notifyChanged()
        return true
    }

    /** Không tiếp tục phiên dở dang: đưa vào lịch sử (ABORTED) rồi xoá. */
    fun discardSaved() {
        archiveSaved(store.load_session())
        session.discard_saved()
        _saved = null
        notifyChanged()
    }

    private fun archiveSaved(snap: SessionSnapshot?) {
        if (snap != null && archive_snapshot(store, snap)) _runs = store.list_runs()
    }

    /** Đếm ngược RunConfig.countdownS giây (bíp + rung mỗi giây) rồi begin_run(). */
    fun startCountdown() {
        if (session.get_phase() != SessionPhase.ARMING || countdownJob?.isActive == true) return
        countdownJob = scope.launch {
            try {
                for (n in runConfig.countdownS downTo 1) {
                    if (session.get_phase() != SessionPhase.ARMING) return@launch
                    _countdown = n
                    notifyChanged()
                    feedback.countdownBeep(go = false)
                    feedback.vibrate("warning")
                    delay(1000)
                }
                if (session.get_phase() != SessionPhase.ARMING) return@launch
                _countdown = 0
                notifyChanged()
                feedback.countdownBeep(go = true)
                session.begin_run()
                delay(700)
            } finally {
                _countdown = null
                notifyChanged()
            }
        }
    }

    /** Huỷ chờ GPS / đếm ngược (về IDLE). */
    fun cancelArming() {
        countdownJob?.cancel()
        session.cancel_arming()
    }

    fun pause() {
        session.pause_session(PauseReason.USER)
    }

    fun resume() {
        session.resume_running()
    }

    /** Người dùng kết thúc (ABORTED, vào lịch sử). Khi đang ARMING thì chỉ huỷ. */
    fun finish() {
        countdownJob?.cancel()
        session.end_session(RunResult.ABORTED)
    }

    /** Về màn hình chính sau khi xem kết quả. */
    fun resetToIdle() {
        session.reset_to_idle()
    }

    /**
     * Dùng vật phẩm. Core kiểm tra pha / EXP / hồi chiêu / mục tiêu; OK thì core phát SessionEvent.ItemUsed (rung + lưu
     * ví). View được phát lại ngay để nút đổi trạng thái tức thì.
     */
    fun useItem(kind: ItemKind): ItemResult {
        val r = session.use_item(kind)
        if (r == ItemResult.OK) persistWallet()
        publishView()
        return r
    }

    // ------------------------------------------------------------------ prefs / ngôn ngữ / giao diện
    fun updatePrefs(p: Prefs) {
        val old = _prefs
        if (p == old) return
        _prefs = p
        store.save_prefs(p)
        if (p.lang != old.lang) {
            i18n.set_lang(p.lang)
            coach.flush_alerts()
        }
        if (p.lang != old.lang || p.voicePacks != old.voicePacks) clipSpeech.setVoice(p.lang, p.voicePacks[p.lang])
        if (p.voice != old.voice) coach.set_muted(!p.voice)
        notifyChanged()
    }

    fun setLanguage(lang: Lang) {
        updatePrefs(_prefs.copy(lang = lang))
    }

    /** Đổi bảng màu (id lạ → neon) và lưu vào KV. */
    fun setTheme(id: String) {
        val p = ThemePalettes.of(id)
        if (p == _palette) return
        _palette = p
        writeKv(THEME_KEY, p.id)
        notifyChanged()
    }

    fun clearHistory() {
        store.clear_runs()
        _runs = emptyList()
        notifyChanged()
    }

    fun clearNotice() {
        if (_notice == null) return
        _notice = null
        notifyChanged()
    }

    /** Nhịp tim từ HealthKit (đồng hồ) hoặc gửi từ đồng hồ (điện thoại). <= 0 xoá. Tự hết hạn sau 15 s. */
    fun setHeartRate(bpm: Int) {
        if (bpm <= 0) {
            clearHeartRate()
            notifyChanged()
            return
        }
        _heartRate = bpm
        heartRateAtMono = mono()
        heartRateJob?.cancel()
        heartRateJob = scope.launch {
            delay(HEART_RATE_TTL_MS + 100)
            notifyChanged() // getter trả null khi quá hạn
        }
        notifyChanged()
    }

    private fun clearHeartRate() {
        _heartRate = null
        heartRateJob?.cancel()
        heartRateJob = null
    }

    // ------------------------------------------------------------------ pin: chế độ GPS + nhịp tick

    /** UIApplication active / đồng hồ đang giơ tay (isLuminanceReduced == false). */
    fun setScreenOn(on: Boolean) {
        if (screenOn == on) return
        screenOn = on
        applyLocationPolicy()
    }

    /** CMMotionActivity: stationary (true) / walking-running (false). */
    fun setDeviceStill(still: Boolean) {
        if (deviceStill == still) return
        deviceStill = still
        applyLocationPolicy()
    }

    /** Mẫu thô (kể cả khi không đưa vào core ở STILL_LOW): tốc độ GNSS rõ ràng → thôi coi là đứng yên. */
    private fun hintMoving(raw: RawFix) {
        val sp = raw.speed ?: return
        if (appliedMode == LocationMode.STILL_LOW && sp >= runConfig.autoResumeSpeedMps && raw.accuracy <= MOVE_HINT_MAX_ACC_M) {
            deviceStill = false
            applyLocationPolicy()
        }
    }

    private fun applyLocationPolicy() {
        val v = _view ?: return
        if (v.mock || !locationActive) return
        setMode(locationPolicy.evaluate(v, screenOn, deviceStill, mono()))
    }

    private fun setMode(m: LocationMode) {
        if (m == appliedMode) return
        appliedMode = m
        if (locationActive) platform.location.applyMode(m)
    }

    private fun resetLocationPolicy() {
        locationPolicy.reset()
        setMode(LocationMode.REALTIME)
        lastGoodFixMono = 0L
    }

    private fun updateTickLoop(phase: SessionPhase) {
        val active = phase == SessionPhase.ARMING || phase == SessionPhase.RUNNING || phase == SessionPhase.PAUSED
        if (active) {
            if (tickJob?.isActive == true) return
            tickJob = scope.launch {
                while (isActive) {
                    delay(TICK_MS)
                    tickIfNeeded()
                }
            }
        } else {
            tickJob?.cancel()
            tickJob = null
        }
    }

    /**
     * Nhịp 1 Hz. session.tick (watchdog GPS, Mock GPS, bước mô phỏng khi mất GPS) chỉ cần khi: Mock GPS, hoặc core chưa
     * nhận mẫu hợp lệ trong khoảng giao bình thường của chế độ + biên. STILL_LOW: không có gì cần chạy.
     */
    internal fun tickIfNeeded() {
        val v = _view ?: return
        if (demoNowMs >= 0) return // cảnh demo: đứng yên cho ảnh chụp
        if (enforceIdleLimits(v)) return
        // Giữ kết nối đồng hồ (Apple Watch tự kết thúc sau 120 s không nghe thấy điện thoại): khi không có gì đổi (tự tạm
        // dừng ở STILL_LOW, không mẫu GPS, không bước mô phỏng) vẫn báo onStateChanged mỗi LINK_KEEPALIVE_MS để
        // PhoneLinkLogic.onState được hỏi và gửi lại trạng thái (should_send_watch_state: không đổi thì gửi sau 10 s).
        if (mono() - lastNotifyMono >= LINK_KEEPALIVE_MS) notifyChanged()
        applyLocationPolicy()
        if (!v.mock) {
            val m = appliedMode
            if (m == LocationMode.STILL_LOW) return
            val since = mono() - lastGoodFixMono
            if (lastGoodFixMono > 0 && since < m.deliveryGapMs + TICK_GRACE_MS) return
        }
        session.tick(clock())
    }

    /**
     * Pin: phiên bị bỏ quên không giữ GPS mãi. ARMING quá profile.armingMaxMs (không đang đếm ngược) → huỷ chờ; tạm dừng
     * quá lâu (autoPauseMaxMs khi tự tạm dừng, userPauseMaxMs khi tạm dừng tay) → kết thúc phiên (ABORTED, vẫn vào lịch
     * sử). true nếu đã xử lý (view đã đổi).
     */
    private fun enforceIdleLimits(v: SessionView): Boolean {
        if (phaseSinceMono == 0L) return false
        val since = mono() - phaseSinceMono
        when (v.phase) {
            SessionPhase.ARMING -> if (since >= profile.armingMaxMs && countdownJob?.isActive != true) {
                log("ARMING quá ${since / 1000} s không bắt đầu: huỷ")
                cancelArming()
                return true
            }
            SessionPhase.PAUSED -> {
                val max = if (v.pauseReason == PauseReason.AUTO) profile.autoPauseMaxMs else profile.userPauseMaxMs
                if (since >= max) {
                    log("Tạm dừng ${since / 1000} s (${v.pauseReason}): kết thúc phiên")
                    finish()
                    return true
                }
            }
            else -> Unit
        }
        return false
    }

    /** Radar Geiger: chỉ khi RUNNING và có zombie trong tầm approachM; hẹn lại theo mỗi view mới. */
    private fun scheduleRadar(v: SessionView) {
        radarJob?.cancel()
        radarJob = null
        val d = v.nearest?.distanceM
        if (v.phase != SessionPhase.RUNNING || beep_interval_ms(d) == null || demoNowMs >= 0) return
        // Không có đầu ra (tắt bíp trên điện thoại / tắt rung trên đồng hồ): không chạy vòng lặp (như Android radarWanted).
        if (!feedback.radarWanted()) return
        radarJob = scope.launch {
            while (isActive) {
                val now = mono()
                val busy = voiceBusy()
                feedback.radarTick(now, d, busy)
                delay(feedback.nextRadarDelayMs(now, d, busy))
            }
        }
    }

    /** Lưu ngay phiên đang chạy/tạm dừng (scenePhase background / willTerminate). */
    fun persistNow() {
        session.persist_now()
    }

    /**
     * App sắp bị tắt (willTerminate / đồng hồ kết thúc app): đang chờ GPS thì huỷ; đang chạy / tạm dừng thì LƯU snapshot
     * (không kết thúc) để lần mở sau hỏi tiếp tục (quá 60 phút thì tự vào lịch sử ABORTED). Dừng GPS và mọi hẹn giờ.
     */
    fun onTerminate() {
        countdownJob?.cancel()
        when (session.get_phase()) {
            SessionPhase.ARMING -> session.cancel_arming()
            SessionPhase.RUNNING, SessionPhase.PAUSED -> {
                session.persist_now()
                session.shutdown()
            }
            else -> Unit
        }
        tickJob?.cancel()
        radarJob?.cancel()
        heartRateJob?.cancel()
    }

    fun mockMoveTo(p: LatLng) {
        if (session.is_mock()) session.mock_move_to(p)
    }

    fun setMockSpeed(mps: Double) {
        _mockSpeed = mps
        session.mock_set_speed(mps)
        notifyChanged()
    }

    // ------------------------------------------------------------------ giọng nói / chuỗi

    /** Còn câu đang đọc / đang chờ? (để chờ đọc xong câu kết thúc rồi mới dừng audio session). */
    fun voiceBusy(): Boolean {
        val s = coach.get_audio_state()
        return s.speaking != null || s.queue.isNotEmpty()
    }

    /**
     * Nghe thử câu mẫu (vTest) bằng gói giọng [packId] của ngôn ngữ hiện tại (null = gói đang chọn), như
     * rememberVoiceTester của Android (onboarding bước "thử âm thanh", nút ▶ ở Cài đặt). Không chen vào phiên đang chạy.
     */
    fun testVoice(packId: String?) {
        val ph = _view?.phase
        if (ph == SessionPhase.ARMING || ph == SessionPhase.RUNNING || ph == SessionPhase.PAUSED) return
        val tester = ClipSpeech(platform.clips, voicePacks)
        tester.setVoice(_prefs.lang, packId ?: _prefs.voicePacks[_prefs.lang])
        tester.speak(SpeechUtteranceLike(i18n.t(StrKey.vTest)))
    }

    /** Gói giọng [id] có trong bundle không (Cài đặt: đánh dấu "sắp có"). */
    fun voicePackBundled(lang: Lang, id: String): Boolean = voicePacks.isBundled(lang, id)

    /** Chuỗi riêng của app (AppText) theo ngôn ngữ hiện tại. */
    fun text(key: AppStr): String = i18n.app(key)

    /** Như [text], thay {khoá} bằng giá trị trong [args]. */
    fun textWith(key: AppStr, args: Map<String, String>): String = i18n.app(key, args)

    /** Chuỗi core I18n theo ngôn ngữ hiện tại. */
    fun t(key: StrKey): String = i18n.t(key)

    /** Chuỗi core I18n có tham số ({n}, {m}...). */
    fun tWith(key: StrKey, params: Map<String, String>): String = i18n.t(key, params)

    /** Câu báo khi use_item bị từ chối; null với OK. */
    fun itemError(r: ItemResult, k: ItemKind): String? {
        val rw = _view?.rewards
        return i18n.itemError(r, k, rw?.wallet ?: _wallet, rw?.cooldownLeftS ?: 0.0)
    }

    /** Câu báo khi dùng vật phẩm thành công ([affected] = ItemUsed.affected.size). */
    fun itemDone(k: ItemKind, affected: Int): String = i18n.itemDone(k, affected)

    fun itemName(k: ItemKind): String = i18n.itemName(k)

    fun kindName(k: ZombieKind): String = i18n.kindName(k)

    /** Thông báo trạng thái GPS cho màn hình chạy; null khi không cần (IDLE / ENDED / Mock GPS / GPS tốt). */
    fun gpsMessage(): String? {
        val v = _view ?: return null
        if (v.mock || v.phase == SessionPhase.IDLE || v.phase == SessionPhase.ENDED) return null
        return i18n.gpsMessage(v.gps)
    }

    /** Trạng thái gửi đồng hồ (core watch_state_from_view); null khi IDLE. */
    fun watchState(): WatchState? {
        val v = _view ?: return null
        if (v.phase == SessionPhase.IDLE) return null
        return watch_state_from_view(v, _prefs.lang)
    }

    /** WatchEvent cho một sự kiện phiên (gửi đồng hồ), câu ngắn theo ngôn ngữ hiện tại; null = không cần gửi. */
    fun watchEvent(e: SessionEvent): com.thientn.zombierun.core.WatchEvent? = watchEventFor(e, i18n)

    // ------------------------------------------------------------------ nhập phiên từ đồng hồ
    private val importer = WatchRunImporter(store, { storeKv }, platform.kv) { log(it) }

    /**
     * Nhập một phiên solo từ đồng hồ. [json] = envelope "run" của LinkCodec, hoặc RunRecord JSON trơn.
     * KHÔNG BAO GIỜ bỏ dữ liệu: không giải mã được (đồng hồ bản mới hơn đổi định dạng, JSON hỏng) hoặc ghi lỗi → lưu
     * nguyên văn vào danh sách cách ly trong KV ([quarantinedRuns], tối đa [QUARANTINE_MAX], chỉ bỏ bản cũ nhất khi
     * vượt trần) và trả QUARANTINED (iPhone ack "quarantined", đồng hồ giữ một bản). Đã có (cùng id) → DUPLICATE.
     * Phiên cũ hơn phiên mới nhất được chèn đúng chỗ theo startedAt.
     */
    fun importWatchRun(json: String): ImportStatus {
        val st = importer.import(json)
        if (st == ImportStatus.IMPORTED) reloadRuns()
        return st
    }

    /** Các bản ghi đồng hồ đang bị cách ly (nguyên văn, cũ nhất trước). */
    fun quarantinedRuns(): List<String> = importer.quarantined()

    /** Thử nhập lại các bản ghi cách ly (sau khi cập nhật app). Trả số bản đã nhập / đã có; bản vẫn hỏng giữ nguyên. */
    fun retryQuarantined(): Int {
        val n = importer.retry()
        if (n > 0) reloadRuns()
        return n
    }

    private fun reloadRuns() {
        _runs = store.list_runs()
        notifyChanged()
    }

    // ------------------------------------------------------------------ debug

    /** CHỈ bản debug: cộng [n] EXP vào ví. Bản phát hành: không làm gì. */
    fun debugGrantExp(n: Int) {
        if (!platform.debug || n <= 0) return
        session.set_wallet(session.get_wallet() + n)
        persistWallet()
        publishView()
    }

    /** CHỈ bản debug: dựng cảnh demo tất định cho ảnh chụp / UI test (xem DemoScenarios.NAMES). false nếu tên lạ. */
    fun loadDemo(name: String): Boolean {
        if (!platform.debug) return false
        return DemoScenarios.load(this, name)
    }

    /** Cho DemoScenarios: phát lại view + báo UI. */
    internal fun demoPublish() {
        publishView()
    }

    /** Cho DemoScenarios: đặt trạng thái hiển thị không có API core tương ứng. */
    internal fun demoSet(countdown: Int?, runs: List<RunRecord>?, wallet: Int?) {
        _countdown = countdown
        if (runs != null) _runs = runs
        if (wallet != null) {
            session.set_wallet(wallet)
            _wallet = wallet
        }
    }

    internal fun demoPrefs(p: Prefs) {
        _prefs = p
        i18n.set_lang(p.lang)
    }

    internal fun demoMuteFeedback(muted: Boolean) {
        feedback.enabled = !muted
    }

    companion object {
        private const val TAG = "AppController"
        const val TICK_MS = 1_000L

        /** Im lặng tối đa giữa hai lần onStateChanged khi đang có phiên (xem tickIfNeeded). */
        const val LINK_KEEPALIVE_MS = 30_000L
        const val HEART_RATE_TTL_MS = 15_000L
        private const val TICK_GRACE_MS = 2_500L
        private const val MOVE_HINT_MAX_ACC_M = 25.0

        /** Khoá KV: bảng màu đang chọn. */
        const val THEME_KEY = "zr.theme"

        /** Khoá KV: danh sách bản ghi đồng hồ không giải mã được (JSON mảng chuỗi nguyên văn). */
        const val QUARANTINE_KEY = "zr.watch.quarantine.v1"
        const val QUARANTINE_MAX = 20
    }
}
