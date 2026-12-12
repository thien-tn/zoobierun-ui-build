// Điều phối một phiên chạy: nguồn vị trí → mô phỏng zombie → cảnh báo giọng nói → lưu trữ. Port từ src/session_manager.ts.
// Bản TS là singleton cấp module; ở đây là một instance SessionManager, mọi cộng tác viên được tiêm vào.
// Khác TS (kế hoạch pin): không có setInterval 500 ms. App gọi on_fix(raw) cho mỗi mẫu GPS và tick(nowMs) khoảng 1 Hz;
// xem LoopMode. LoopMode.INTERVAL tái tạo đúng nhịp 500 ms của bản TS (dùng cho đáp án vàng).
// Luồng: KHÔNG an toàn đa luồng; gọi mọi hàm từ cùng một luồng (ví dụ Main), scope tải bản đồ cũng dùng luồng đó.
@file:Suppress("FunctionName", "FunctionNaming")

package com.thientn.zombierun.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * @param loadArea tải mạng lưới đường quanh một điểm (thường là `roadNetwork::load_area`); null = không tải.
 * @param scope nơi chạy loadArea (bản TS: Promise). Nên là dispatcher đơn luồng, cùng luồng gọi SessionManager.
 * @param locationSource GPS của nền tảng; null = thiết bị không có GPS (start_real báo UNSUPPORTED).
 * @param engineOpts ghi đè thông số zombie_engine (rng/đồ thị cố định cho test), như SessionDeps.engineOpts.
 * @param onLog sự kiện chẩn đoán dạng map, khoá đầu tiên là "ts" (như bản TS).
 */
class SessionManager(
    private val engine: ZombieEngine,
    private val audio: AudioCoach,
    private val store: Store,
    private val i18n: I18n,
    private val now: () -> Long,
    private val loadArea: (suspend (LatLng) -> LoadOutcome)?,
    private val scope: CoroutineScope,
    locationSource: LocationSource? = null,
    private val cfg: SessionConfig = SessionConfig(),
    private val engineOpts: EngineOverrides? = null,
    private val onUpdate: () -> Unit = {},
    private val onLog: (Map<String, Any?>) -> Unit = {},
    private val onEvent: ((SessionEvent) -> Unit)? = null,
) {
    /** Tiện ích: tải đường qua [roadNetwork]. */
    constructor(
        engine: ZombieEngine,
        audio: AudioCoach,
        store: Store,
        i18n: I18n,
        now: () -> Long,
        roadNetwork: RoadNetwork,
        scope: CoroutineScope,
        locationSource: LocationSource? = null,
        cfg: SessionConfig = SessionConfig(),
        engineOpts: EngineOverrides? = null,
        onUpdate: () -> Unit = {},
        onLog: (Map<String, Any?>) -> Unit = {},
        onEvent: ((SessionEvent) -> Unit)? = null,
    ) : this(engine, audio, store, i18n, now, roadNetwork::load_area, scope, locationSource, cfg, engineOpts, onUpdate, onLog, onEvent) {
        // Ô đường tải lỗi chờ (backoff) theo đồng hồ của phiên thay vì bị gọi lại mỗi mẫu GPS.
        if (roadNetwork.retryNow == null) roadNetwork.retryNow = now
    }

    private class Stats(var closeCalls: Int = 0, var zombiesSeen: Int = 0, var maxSpeedMps: Double = 0.0) {
        fun freeze() = RunStats(closeCalls, zombiesSeen, maxSpeedMps)
    }

    // ---------------------------------------------------------------- trạng thái
    private var phase = SessionPhase.IDLE
    private var pauseReason: PauseReason? = null
    private var id = ""
    private var mock = false
    private var game: GameSettings = default_game()
    private var startedAt = 0L
    private var elapsedS = 0.0
    private var distanceM = 0.0
    private var fix: SmoothedFix? = null
    /** Lộ trình: chỉ thêm cuối / bỏ đầu, ảnh chụp dùng chung bộ đệm (O(1) mỗi mẫu thay vì sao chép cả tuyến). */
    private var track = TrackLog()
    private var zombies: List<Zombie> = emptyList()
    private var pending: List<PendingSpawn> = emptyList()
    private var lastMessage: String? = null
    private var result: RunRecord? = null
    private var lastPersistAtS = 0.0
    private var skipNextDistance = false
    private var distAnchor: LatLng? = null
    private var lastTickAt = 0L
    private var areaLoading = false
    private var roadOffline = false

    /** Đã có một lượt load_area trọn vẹn trong phiên này (kể từ lúc bắt đầu / khôi phục). */
    private var roadLoaded = false

    /** elapsedS mà sau đó không chờ dữ liệu đường nữa (SessionConfig.roadWaitS). */
    private var roadWaitUntilS = 0.0
    private var stats = Stats()
    private var dangerBy = ArrayList<String>() // id zombie mỗi lần vào vùng nguy hiểm
    private var stillForS = 0.0
    private var movingForS = 0.0
    private var saidHalfway = false
    private var saidOneMinute = false

    // Phần thưởng (cfg.rewards). Ví bền đọc lười từ store (-1 = chưa đọc), app có thể đặt bằng set_wallet.
    private var walletV = -1
    private var runExp = 0
    private var expBaseM = 0.0
    private var mockBalance = 0
    private var cooldownUntilS = 0.0
    private var bombsUsed = 0
    private var itemsUsed = 0
    private var defeated = 0
    /** Bước mô phỏng trước còn đóng băng? (để đọc "hết đóng băng" đúng một lần khi hết hạn). */
    private var wasFrozen = false

    // Thay cho setInterval: vòng mô phỏng và hẹn giờ 1 s của gps_tracker (thứ tự đăng ký như id hẹn giờ của JS)
    private var loopActive = false
    private var loopDue: Long? = null
    private var loopSeq = 0L
    private var trackerDue: Long? = null
    private var trackerSeq = 0L
    private var timerSeq = 0L

    /** Nguồn vị trí (GPS thật hoặc Mock GPS); mẫu hợp lệ đi vào ingest_fix. */
    val tracker: GpsTracker = GpsTracker(
        onFix = { f -> on_smoothed_fix(f) },
        now = now,
        locationSource = locationSource,
        onStatus = { st ->
            on_gps_status(st)
            onUpdate()
        },
        onLog = { e -> log(e) },
    )

    private fun log(e: Map<String, Any?>) {
        val m = LinkedHashMap<String, Any?>()
        m["ts"] = now()
        m.putAll(e)
        onLog(m)
    }

    private fun log(vararg e: Pair<String, Any?>) = log(linkedMapOf(*e))

    private fun emit(e: SessionEvent) {
        try {
            onEvent?.invoke(e)
        } catch (_: Throwable) {
            // lỗi ở lớp phản hồi không được làm hỏng phiên
        }
    }

    private fun reset_state() {
        phase = SessionPhase.IDLE
        pauseReason = null
        id = ""
        mock = false
        game = default_game()
        startedAt = 0
        elapsedS = 0.0
        distanceM = 0.0
        fix = null
        track = TrackLog()
        zombies = emptyList()
        pending = emptyList()
        lastMessage = null
        result = null
        lastPersistAtS = 0.0
        skipNextDistance = false
        distAnchor = null
        roadOffline = false
        roadLoaded = false
        roadWaitUntilS = cfg.roadWaitS
        stats = Stats()
        dangerBy = ArrayList()
        stillForS = 0.0
        movingForS = 0.0
        saidHalfway = false
        saidOneMinute = false
        runExp = 0
        expBaseM = 0.0
        mockBalance = 0
        cooldownUntilS = 0.0
        bombsUsed = 0
        itemsUsed = 0
        defeated = 0
        wasFrozen = false
    }

    private fun init_engine(g: GameSettings) {
        val o = engineOpts
        engine.init_engine(
            rng = o?.rng,
            graph = o?.graph,
            hordeSize = o?.hordeSize ?: g.hordeSize,
            baseSpeedKmh = o?.baseSpeedKmh ?: g.zombieSpeedKmh,
            difficulty = o?.difficulty ?: g.difficulty ?: Difficulty.HARD,
            onLog = o?.onLog,
        )
    }

    private fun durationS(): Double = game.durationMin * 60.0

    // ---------------------------------------------------------------- nguồn vị trí + hẹn giờ của nó
    private fun tracker_start_mock(p: LatLng) {
        tracker.start_mock(p)
        trackerDue = now() + cfg.trackerIntervalMs
        trackerSeq = ++timerSeq
    }

    private fun tracker_start_real() {
        tracker.start_real()
        trackerDue = now() + cfg.trackerIntervalMs
        trackerSeq = ++timerSeq
    }

    private fun tracker_stop() {
        tracker.stop()
        trackerDue = null
    }

    // ---------------------------------------------------------------- vòng đời phiên
    /**
     * Bước 1: bật nguồn vị trí và chờ GPS ổn định (phase ARMING).
     * UI hiển thị độ chính xác + đếm ngược (RunConfig.countdownS) rồi gọi begin_run().
     */
    fun start_session(mock: Boolean, mockStart: LatLng? = null, game: GameSettings? = null) {
        if (phase == SessionPhase.RUNNING || phase == SessionPhase.PAUSED) end_session(RunResult.ABORTED)
        reset_state()
        id = "run-" + now().toString(36)
        this.mock = mock
        this.game = game ?: default_game()
        phase = SessionPhase.ARMING
        init_engine(this.game)
        if (mock) tracker_start_mock(mockStart ?: cfg.defaultCenter) else tracker_start_real()
        log("ev" to "session_arming", "id" to id, "mock" to mock, "preset" to this.game.preset.id)
        onUpdate()
    }

    /** Pha hiện tại, không dựng cả SessionView (get_view tính zombie gần nhất...). */
    fun get_phase(): SessionPhase = phase

    /** Phiên dùng Mock GPS? (như get_view().mock, không dựng view). */
    fun is_mock(): Boolean = mock

    /** GPS đã sẵn sàng để bắt đầu (có ít nhất một mẫu hợp lệ). */
    fun gps_ready(): Boolean = fix != null

    /** Bước 2: bắt đầu tính giờ và thả zombie. */
    fun begin_run() {
        if (phase != SessionPhase.ARMING) return
        phase = SessionPhase.RUNNING
        startedAt = now()
        lastTickAt = now()
        val f = fix
        distAnchor = f?.pos()
        if (f != null) track.add(TrackPoint(f.lat, f.lng, f.timestamp))
        log("ev" to "session_start", "id" to id, "mock" to mock)
        say(Alert.INFO, i18n.t(if (mock) StrKey.vStartMock else StrKey.vStart), "start")
        start_loop()
        persist_now()
        onUpdate()
    }

    fun cancel_arming() {
        if (phase != SessionPhase.ARMING) return
        tracker_stop()
        reset_state()
        onUpdate()
    }

    fun pause_session(reason: PauseReason = PauseReason.USER) {
        if (phase != SessionPhase.RUNNING) return
        phase = SessionPhase.PAUSED
        pauseReason = reason
        movingForS = 0.0
        log("ev" to "session_pause", "id" to id, "elapsedS" to elapsedS, "reason" to reason.id)
        if (reason == PauseReason.AUTO) {
            say(Alert.INFO, i18n.t(StrKey.vAutoPause), "pause")
            emit(SessionEvent.AutoPause)
        } else {
            say(Alert.INFO, i18n.t(StrKey.vPause), "pause")
        }
        if (reason == PauseReason.PERMISSION) emit(SessionEvent.LocationLost(tracker.status()))
        persist_now()
        onUpdate()
    }

    fun resume_running() {
        if (phase != SessionPhase.PAUSED) return
        val wasAuto = pauseReason == PauseReason.AUTO
        phase = SessionPhase.RUNNING
        pauseReason = null
        stillForS = 0.0
        lastTickAt = now()
        skipNextDistance = !wasAuto // dừng tay có thể đã di chuyển (ví dụ đi bộ qua đường)
        log("ev" to "session_resume", "id" to id, "elapsedS" to elapsedS, "auto" to wasAuto)
        if (wasAuto) emit(SessionEvent.AutoResume)
        say(Alert.INFO, i18n.t(StrKey.vResume), "resume")
        persist_now()
        onUpdate()
        // Quyền vị trí bị thu hồi thì GpsTracker đã huỷ watch: xin lại. Vẫn bị từ chối → on_gps_status tạm dừng lại.
        if (!mock && tracker.status() == GpsStatus.DENIED && phase == SessionPhase.RUNNING) tracker_start_real()
    }

    /**
     * Mất quyền vị trí giữa ván (GpsStatus.DENIED): tự tạm dừng (PauseReason.PERMISSION) để zombie không đuổi theo vị trí
     * cũ và thời gian không chạy, phát SessionEvent.LocationLost cho app báo người dùng. Đang tự tạm dừng thì chỉ đổi lý
     * do (không tự tiếp tục được nữa vì không có mẫu GPS). Tiếp tục: người dùng cấp lại quyền rồi gọi resume_running.
     */
    private fun on_gps_status(st: GpsStatus) {
        if (st != GpsStatus.DENIED || mock) return
        when {
            phase == SessionPhase.RUNNING -> pause_session(PauseReason.PERMISSION)
            phase == SessionPhase.PAUSED && pauseReason == PauseReason.AUTO -> {
                pauseReason = PauseReason.PERMISSION
                movingForS = 0.0
                log("ev" to "session_pause", "id" to id, "elapsedS" to elapsedS, "reason" to PauseReason.PERMISSION.id)
                emit(SessionEvent.LocationLost(st))
            }
        }
    }

    /**
     * Tốc độ cho tự tạm dừng / tự tiếp tục / hiển thị: Doppler của hệ điều hành nếu bật cfg.useReportedSpeed và còn mới,
     * không thì tốc độ làm mượt từ vị trí (như bản web).
     */
    private fun motion_speed(): Double {
        if (cfg.useReportedSpeed) tracker.reported_speed(cfg.reportedSpeedMaxAgeMs)?.let { return it }
        return fix?.speedMps ?: 0.0
    }

    fun end_session(res: RunResult, caughtBy: String? = null): RunRecord? {
        if (phase == SessionPhase.ARMING) {
            cancel_arming()
            return null
        }
        if (phase != SessionPhase.RUNNING && phase != SessionPhase.PAUSED) return null
        phase = SessionPhase.ENDED
        pauseReason = null
        stop_loop()
        tracker_stop()
        stats.closeCalls = dangerBy.count { it != caughtBy }
        val rec = RunRecord(
            id = id,
            startedAt = startedAt,
            endedAt = now(),
            distanceM = js_round(distanceM),
            durationS = js_round(elapsedS),
            avgSpeedMps = if (elapsedS > 0) distanceM / elapsedS else 0.0,
            result = res,
            mock = mock,
            game = game,
            stats = stats.freeze(),
            route = downsample(track.snapshot(), StoreConfig.routeMaxPoints),
            exp = if (cfg.rewards) runExp else null,
            itemsUsed = if (cfg.rewards) itemsUsed else null,
            defeated = if (cfg.rewards) defeated else null,
        )
        result = rec
        // Chỉ xoá snapshot khi bản ghi đã vào lịch sử; ghi lỗi thì giữ snapshot để lần mở app sau còn khôi phục / lưu
        // lại được (archive_snapshot bỏ qua nếu lịch sử đã có id này nên không tạo bản ghi trùng).
        if (store.append_run(rec)) store.clear_session() else log("ev" to "run_save_failed", "id" to id)
        log("ev" to "session_end", "id" to id, "result" to res.name.lowercase(), "distanceM" to rec.distanceM, "durationS" to rec.durationS)
        // Bỏ mọi câu báo còn chờ / đang đọc dở ("zombie xuất hiện bên phải...") trước câu kết thúc: phiên đã hết, không
        // để câu báo zombie phát sau khi đã sang màn Kết quả.
        audio.flush_alerts()
        when (res) {
            RunResult.CAUGHT -> say(Alert.CAUGHT, i18n.t(StrKey.vCaught), "end")
            RunResult.SURVIVED -> say(Alert.CAUGHT, i18n.t(StrKey.vSurvived), "end")
            RunResult.ABORTED -> say(Alert.INFO, i18n.t(StrKey.vEnded), "end")
        }
        emit(SessionEvent.RunEnd(res))
        onUpdate()
        return rec
    }

    /** Về màn hình chính sau khi xem kết quả. */
    fun reset_to_idle() {
        if (phase == SessionPhase.RUNNING || phase == SessionPhase.PAUSED) return
        tracker_stop()
        reset_state()
        onUpdate()
    }

    /** Khi mở lại app: có phiên dở dang hợp lệ thì khôi phục ở trạng thái tạm dừng (W2). */
    fun try_resume(): SessionSnapshot? {
        // Đang có phiên (chờ GPS / chạy / tạm dừng) thì không khôi phục đè lên.
        if (phase != SessionPhase.IDLE && phase != SessionPhase.ENDED) return null
        val snap = store.resume_session() ?: return null
        if (!engine.restore_engine_state(snap.engine)) {
            log("ev" to "resume_rejected", "reason" to "engine_state_invalid")
            store.clear_session()
            return null
        }
        try {
            restore_from(snap)
        } catch (e: Exception) {
            // Snapshot hỏng theo cách valid_snapshot không bắt được: bỏ nó, về trạng thái sạch thay vì văng app mỗi lần mở.
            log("ev" to "resume_rejected", "reason" to "restore_failed")
            store.clear_session()
            stop_loop()
            tracker_stop()
            reset_state()
            return null
        }
        log("ev" to "session_restored", "id" to id, "elapsedS" to elapsedS)
        onUpdate()
        return snap
    }

    private fun restore_from(snap: SessionSnapshot) {
        reset_state()
        id = snap.id
        mock = snap.mock
        game = snap.game ?: default_game()
        startedAt = snap.startedAt
        elapsedS = snap.elapsedS
        roadWaitUntilS = elapsedS + cfg.roadWaitS // đồ thị đường phải tải lại sau khi mở lại app
        distanceM = snap.distanceM
        fix = snap.lastFix
        track = TrackLog(snap.track)
        val s = snap.stats
        if (s != null) {
            val closeCalls = s.closeCalls.coerceIn(0, 10_000) // snapshot hỏng: số âm / khổng lồ làm List(n) ném hoặc hết bộ nhớ
            stats = Stats(closeCalls, s.zombiesSeen, s.maxSpeedMps)
            dangerBy = ArrayList(List(closeCalls) { "" }) // id không cần cho thống kê
        }
        val r = snap.rewards
        if (r != null) {
            runExp = r.runExp
            expBaseM = r.expBaseM
            mockBalance = r.mockBalance
            cooldownUntilS = r.cooldownUntilS
            bombsUsed = r.bombsUsed
            itemsUsed = r.itemsUsed
            defeated = r.defeated
        } else {
            expBaseM = distanceM // snapshot cũ: không tính EXP cho quãng đường đã chạy trước đó
        }
        val eng = engine.get_engine_state()
        zombies = eng.zombies
        pending = eng.pending
        phase = SessionPhase.PAUSED
        pauseReason = PauseReason.USER
        lastPersistAtS = elapsedS
        skipNextDistance = true
        saidHalfway = elapsedS >= durationS() / 2
        saidOneMinute = durationS() - elapsedS <= 60
        wasFrozen = cfg.rewards && engine.freeze_left_s(elapsedS) > 0
        if (mock) tracker_start_mock(fix?.pos() ?: cfg.defaultCenter) else tracker_start_real()
        start_loop()
    }

    fun discard_saved() {
        store.clear_session()
    }

    // ---------------------------------------------------------------- vị trí
    /** Mẫu GPS thô từ nền tảng (hoặc test): lọc qua gps_tracker; mẫu hợp lệ cập nhật phiên (và chạy một bước ở LoopMode.EVENT). */
    fun on_fix(raw: RawFix): SmoothedFix? = tracker.feed_raw(raw)

    /** Tên của bản TS. */
    fun ingest_raw(raw: RawFix): SmoothedFix? = on_fix(raw)

    private fun on_smoothed_fix(f: SmoothedFix) {
        ingest_fix(f)
        if (cfg.loopMode == LoopMode.EVENT && loopActive) step(now())
    }

    private fun ingest_fix(f: SmoothedFix) {
        fix = f
        if (phase == SessionPhase.RUNNING) {
            // Cộng quãng đường theo điểm neo: rung GPS nhỏ quanh một chỗ không được tính (W1)
            val anchor = distAnchor
            if (anchor == null || skipNextDistance) {
                distAnchor = f.pos()
            } else {
                val step = haversine_distance(anchor, f.pos())
                if (step >= cfg.gps.distanceStepM) {
                    distanceM += step
                    distAnchor = f.pos()
                    if (cfg.rewards) accrue_exp()
                }
            }
            skipNextDistance = false
            stats.maxSpeedMps = max(stats.maxSpeedMps, min(f.speedMps, cfg.gps.maxSpeedMps))
            val lastT = track.last()
            if (lastT == null || haversine_distance(LatLng(lastT.lat, lastT.lng), f.pos()) >= StoreConfig.trackMinStepM) {
                track.add(TrackPoint(f.lat, f.lng, f.timestamp))
                if (track.size > StoreConfig.maxTrackPoints) track.removeFirst()
            }
        }
        ensure_area(f.pos())
        if (phase == SessionPhase.ARMING || phase == SessionPhase.PAUSED) onUpdate()
    }

    private fun ensure_area(p: LatLng) {
        val loader = loadArea ?: return
        if (areaLoading) return
        areaLoading = true
        scope.launch {
            try {
                val r = loader(p)
                if (r.ok == roadOffline) log("ev" to "road_network", "ok" to r.ok, "offline" to r.offline)
                roadOffline = !r.ok
                if (r.ok) roadLoaded = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                roadOffline = true
            } finally {
                areaLoading = false
            }
        }
    }

    fun mock_move_to(p: LatLng) {
        tracker.mock_move_to(p)
    }

    fun mock_set_speed(mps: Double) {
        tracker.mock_set_speed(mps)
    }

    // ---------------------------------------------------------------- mô phỏng
    /** Một bước mô phỏng dtS giây (bản TS: sim_tick, do setInterval gọi). Test có thể gọi trực tiếp (LoopMode.MANUAL). */
    fun sim_tick(dtS: Double) {
        val dt = max(0.0, min(dtS, cfg.sim.maxDtS))
        if (phase == SessionPhase.PAUSED && pauseReason == PauseReason.AUTO) {
            check_auto_resume(dt)
            return
        }
        val f = fix
        if (phase != SessionPhase.RUNNING || f == null) return
        elapsedS += dt
        engine.set_roads_pending(loadArea != null && !roadLoaded && elapsedS < roadWaitUntilS)
        val res = engine.step_simulation(dt, UserState(f, paused = false, elapsedS = elapsedS))
        zombies = res.zombies
        pending = res.pending
        if (cfg.rewards) reward_ticks()
        for (ev in res.events) handle_event(ev)
        if (phase != SessionPhase.RUNNING) return // bị bắt trong tick này
        if (elapsedS >= durationS()) {
            end_session(RunResult.SURVIVED)
            return
        }
        milestones()
        if (game.autoPause) check_auto_pause(dt)
        if (phase == SessionPhase.RUNNING && elapsedS - lastPersistAtS >= StoreConfig.persistIntervalS) persist_now()
        onUpdate()
    }

    /** Sự kiện phần thưởng theo thời gian: zombie hết bị dụ, hết đóng băng (đọc nhẹ, dưới mức cảnh báo nguy hiểm). */
    private fun reward_ticks() {
        val ended = engine.take_decoy_ended()
        for (id in ended) emit(SessionEvent.DecoyEnded(id))
        if (ended.isNotEmpty()) say(Alert.INFO, i18n.t(StrKey.vDecoyEnd), "decoy_end")
        val frozen = engine.freeze_left_s(elapsedS) > 0
        if (wasFrozen && !frozen) {
            emit(SessionEvent.FreezeEnded)
            say(Alert.APPROACH, i18n.t(StrKey.vFreezeEnd), "freeze_end")
        }
        wasFrozen = frozen
    }

    private fun milestones() {
        val left = durationS() - elapsedS
        if (!saidHalfway && game.durationMin >= 4 && elapsedS >= durationS() / 2) {
            saidHalfway = true
            say(Alert.INFO, i18n.t(StrKey.vHalfway, mapOf("min" to i18n.spoken_min(left / 60))), "halfway")
        }
        if (!saidOneMinute && game.durationMin >= 3 && left <= 60) {
            saidOneMinute = true
            say(Alert.APPROACH, i18n.t(StrKey.vOneMinute), "one_minute")
        }
    }

    private fun check_auto_pause(dt: Double) {
        if (motion_speed() < cfg.run.autoPauseSpeedMps) stillForS += dt else stillForS = 0.0
        if (stillForS >= cfg.run.autoPauseAfterS) pause_session(PauseReason.AUTO)
    }

    private fun check_auto_resume(dt: Double) {
        if (motion_speed() >= cfg.run.autoResumeSpeedMps) movingForS += dt else movingForS = 0.0
        if (movingForS >= cfg.run.autoResumeAfterS) resume_running()
    }

    private fun handle_event(ev: SimEvent) {
        log("ev" to "sim_${ev.type}")
        emit(SessionEvent.Sim(ev))
        when (ev) {
            is SimEvent.IntersectionWarning -> {
                val p = linkedMapOf<String, Any>("where" to i18n.spoken_where(ev.dir, ev.distanceM), "s" to i18n.spoken_s(ev.etaS))
                val key = if (ev.spawn.intersectionId != null) StrKey.vWarnIntersection else StrKey.vWarnFallback
                say(Alert.INTERSECTION, i18n.t(key, p), "warn:${ev.spawn.id}")
            }
            is SimEvent.ZombieSpawned -> {
                stats.zombiesSeen++
                say(Alert.APPROACH, i18n.t(StrKey.vSpawned, mapOf("where" to i18n.spoken_where(ev.dir, ev.distanceM))), "spawn:${ev.zombie.id}")
            }
            is SimEvent.ZombieNear -> {
                val where = mapOf("where" to i18n.spoken_where(ev.dir, ev.distanceM))
                if (ev.level == AlertLevel.DANGER) {
                    dangerBy.add(ev.zombieId)
                    say(Alert.DANGER, i18n.t(StrKey.vDanger, where), "danger:${ev.zombieId}")
                } else {
                    say(Alert.APPROACH, i18n.t(StrKey.vApproach, where), "near:${ev.zombieId}")
                }
            }
            is SimEvent.SpeedUp -> say(Alert.DANGER, i18n.t(StrKey.vSpeedUp), "speed_up")
            is SimEvent.Caught -> end_session(RunResult.CAUGHT, ev.zombieId)
        }
    }

    private fun say(priority: Int, message: String, key: String) {
        val ok = audio.enqueue_alert(priority, message, key)
        if (ok || priority >= Alert.DANGER || lastMessage == null) lastMessage = message
        log("ev" to "alert", "priority" to priority, "key" to key, "accepted" to ok)
    }

    // ---------------------------------------------------------------- lưu trữ & vòng lặp
    private fun track_snapshot(): List<TrackPoint> = track.snapshot()

    fun persist_now(): Boolean {
        val status = when (phase) {
            SessionPhase.RUNNING -> SessionStatus.RUNNING
            SessionPhase.PAUSED -> SessionStatus.PAUSED
            else -> return false
        }
        lastPersistAtS = elapsedS
        val snap = SessionSnapshot(
            schemaVersion = StoreConfig.schemaVersion,
            id = id,
            status = status,
            startedAt = startedAt,
            savedAt = now(),
            elapsedS = elapsedS,
            distanceM = distanceM,
            lastFix = fix,
            track = track_snapshot(),
            engine = ENGINE_JSON.encodeToJsonElement(EngineState.serializer(), engine.get_engine_state()),
            mock = mock,
            game = game,
            stats = RunStats(dangerBy.size, stats.zombiesSeen, stats.maxSpeedMps),
            rewards = if (cfg.rewards) rewards_state() else null,
        )
        val ok = store.save_session(snap)
        if (!ok) log("ev" to "persist_failed", "id" to id)
        return ok
    }

    private fun start_loop() {
        stop_loop()
        if (cfg.loopMode == LoopMode.MANUAL) return
        lastTickAt = now()
        loopActive = true
        if (cfg.loopMode == LoopMode.INTERVAL) {
            loopDue = now() + cfg.sim.tickMs
            loopSeq = ++timerSeq
        }
    }

    private fun stop_loop() {
        loopActive = false
        loopDue = null
    }

    private fun step(at: Long) {
        val dt = (at - lastTickAt) / 1000.0
        lastTickAt = at
        sim_tick(dt)
    }

    /**
     * Nhịp đồng hồ. LoopMode.EVENT (app, ~1 Hz): watchdog / Mock GPS của gps_tracker mỗi trackerIntervalMs, và một bước
     * mô phỏng nếu bước trước đã cách ≥ minStepMs. LoopMode.INTERVAL: chạy mọi hẹn giờ đến hạn tới nowMs như setInterval
     * của bản TS (bước 500 ms, gps_tracker 1 s; cùng thời điểm thì cái đăng ký trước chạy trước). LoopMode.MANUAL: chỉ
     * gps_tracker như EVENT, không bước mô phỏng (test gọi sim_tick).
     */
    fun tick(nowMs: Long = now()) {
        if (cfg.loopMode == LoopMode.INTERVAL) {
            while (true) {
                val l = loopDue?.takeIf { it <= nowMs }
                val tr = trackerDue?.takeIf { it <= nowMs }
                if (l == null && tr == null) break
                val fireLoop = tr == null || (l != null && (l < tr || (l == tr && loopSeq < trackerSeq)))
                if (fireLoop) {
                    loopDue = l!! + cfg.sim.tickMs
                    step(l)
                } else {
                    trackerDue = tr!! + cfg.trackerIntervalMs
                    tracker.tick(tr)
                }
            }
            return
        }
        val tr = trackerDue
        if (tr != null && tr <= nowMs) {
            var d = tr
            while (d <= nowMs) d += cfg.trackerIntervalMs
            trackerDue = d
            tracker.tick(nowMs)
        }
        if (cfg.loopMode == LoopMode.EVENT && loopActive && nowMs - lastTickAt >= cfg.minStepMs) step(nowMs)
    }

    /** Gọi khi tắt hẳn app / dịch vụ. */
    fun shutdown() {
        stop_loop()
        tracker_stop()
        audio.flush_alerts()
    }

    // ---------------------------------------------------------------- dữ liệu cho UI
    fun get_view(): SessionView {
        var nearest: NearestZombie? = null
        val f = fix
        if (f != null) {
            val heading = f.headingDeg ?: 0.0
            val user = f.pos()
            for (z in zombies) {
                val d = haversine_distance(user, z.pos)
                if (nearest == null || d < nearest.distanceM) {
                    val b = bearing(user, z.pos)
                    val rel = ((b - heading + 540) % 360) - 180
                    nearest = NearestZombie(z.id, z.kind, d, bearing_to_direction(heading, b), rel, compass_index(b))
                }
            }
        }
        val threat = when {
            result?.result == RunResult.CAUGHT -> ThreatLevel.CAUGHT
            phase == SessionPhase.ENDED || phase == SessionPhase.IDLE -> ThreatLevel.NONE
            nearest != null && nearest.distanceM <= cfg.zombie.dangerM -> ThreatLevel.DANGER
            nearest != null && nearest.distanceM <= cfg.zombie.approachM -> ThreatLevel.APPROACH
            pending.isNotEmpty() -> ThreatLevel.WARNING
            else -> ThreatLevel.NONE
        }
        return SessionView(
            phase = phase,
            pauseReason = pauseReason,
            mock = mock,
            game = game,
            gps = tracker.status(),
            rawAccuracy = tracker.raw_accuracy(),
            elapsedS = elapsedS,
            remainingS = max(0.0, durationS() - elapsedS),
            durationS = durationS(),
            distanceM = distanceM,
            speedMps = if (f == null) 0.0 else motion_speed(),
            avgSpeedMps = if (elapsedS > 0) distanceM / elapsedS else 0.0,
            fix = f,
            track = track_snapshot(),
            zombies = zombies,
            pending = pending,
            nearest = nearest,
            threat = threat,
            lastMessage = lastMessage,
            result = result,
            roadOffline = roadOffline,
            rewards = if (cfg.rewards) rewards_view() else RewardsView.EMPTY,
        )
    }

    // ---------------------------------------------------------------- phần thưởng: EXP + vật phẩm
    /** Ví EXP bền (gồm EXP thật vừa kiếm trong ván). */
    fun get_wallet(): Int = wallet()

    /** App gọi sau khi khởi tạo với ví đã lưu (Store.read_exp_wallet()). Không ghi lại store. */
    fun set_wallet(exp: Int) {
        walletV = max(0, exp)
        onUpdate()
    }

    private fun wallet(): Int {
        if (walletV < 0) walletV = store.read_exp_wallet()
        return walletV
    }

    private fun accrue_exp() {
        val e = floor((distanceM - expBaseM) / RewardsConfig.expStepM).toInt()
        if (e <= runExp) return
        val before = spendable()
        val gained = e - runExp
        runExp = e
        if (mock) {
            mockBalance += gained // quỹ giả lập: không vào ví bền
        } else {
            walletV = wallet() + gained
            store.write_exp_wallet(walletV)
            // Ví ghi ngay còn snapshot (runExp / quãng đường) cũ tới persistIntervalS: app chết giữa chừng rồi khôi phục
            // sẽ cộng lại EXP này. Lưu snapshot luôn (1 lần / 100 m) để hai bên khớp nhau.
            persist_now()
        }
        emit(SessionEvent.ExpGained(runExp, wallet()))
        if (exp_ready_crossed(before, spendable())) say(Alert.INFO, i18n.t(StrKey.vExpReady), "exp_ready")
    }

    /**
     * EXP tiêu được vừa vượt giá vật phẩm nào đó (5/10/15/20; bom đã dùng hết thì bỏ). Chỉ nhắc khi vượt ngưỡng, nên
     * ví đã ≥ 20 thì không nhắc nữa (không làm phiền mỗi 100 m).
     */
    private fun exp_ready_crossed(before: Int, after: Int): Boolean = ItemKind.entries.any {
        before < it.cost && after >= it.cost && (it != ItemKind.BOMB || bombsUsed < RewardsConfig.bombsPerRun)
    }

    /** EXP tiêu được: ví bền, cộng quỹ giả lập ở ván Mock GPS. */
    private fun spendable(): Int = wallet() + (if (mock) mockBalance else 0)

    private fun spend(cost: Int) {
        var left = cost
        if (mock) {
            val m = min(mockBalance, left)
            mockBalance -= m
            left -= m
        }
        if (left > 0) {
            walletV = wallet() - left
            store.write_exp_wallet(walletV)
        }
    }

    private fun rewards_state() = RewardsState(runExp, expBaseM, mockBalance, cooldownUntilS, bombsUsed, itemsUsed, defeated)

    private fun rewards_view() = RewardsView(
        wallet = wallet(),
        runExp = runExp,
        mockExp = mock,
        toNextExpM = max(0.0, expBaseM + (runExp + 1) * RewardsConfig.expStepM - distanceM),
        freezeLeftS = if (phase == SessionPhase.IDLE) 0.0 else engine.freeze_left_s(elapsedS),
        decoyIds = if (phase == SessionPhase.IDLE) emptySet() else engine.decoy_ids(),
        cooldownLeftS = max(0.0, cooldownUntilS - elapsedS),
        bombUsed = bombsUsed >= RewardsConfig.bombsPerRun,
        usable = if (phase == SessionPhase.RUNNING) ItemKind.entries.filterTo(LinkedHashSet()) { item_check(it) == ItemResult.OK } else emptySet(),
    )

    private fun within(user: LatLng, radiusM: Double): List<String> =
        zombies.filter { haversine_distance(user, it.pos) <= radiusM }.map { it.id }

    private fun nearest_id(user: LatLng): String? {
        var best: String? = null
        var bestD = 0.0
        for (z in zombies) {
            val d = haversine_distance(user, z.pos)
            if (best == null || d < bestD) {
                best = z.id
                bestD = d
            }
        }
        return best
    }

    private fun has_target(kind: ItemKind): Boolean {
        if (kind == ItemKind.FREEZE) return zombies.isNotEmpty() || pending.isNotEmpty()
        val user = fix?.pos() ?: return false
        return when (kind) {
            ItemKind.DECOY -> {
                val lured = engine.decoy_ids()
                zombies.any { it.id !in lured && haversine_distance(user, it.pos) <= RewardsConfig.decoyRadiusM }
            }
            ItemKind.SMITE -> zombies.isNotEmpty()
            ItemKind.BOMB -> zombies.any { haversine_distance(user, it.pos) <= RewardsConfig.bombRadiusM }
            ItemKind.FREEZE -> true
        }
    }

    private fun item_check(kind: ItemKind): ItemResult = when {
        !cfg.rewards || phase != SessionPhase.RUNNING -> ItemResult.NOT_RUNNING
        kind == ItemKind.BOMB && bombsUsed >= RewardsConfig.bombsPerRun -> ItemResult.LIMIT
        elapsedS < cooldownUntilS -> ItemResult.COOLDOWN
        spendable() < kind.cost -> ItemResult.NOT_ENOUGH_EXP
        !has_target(kind) -> ItemResult.NO_TARGET
        else -> ItemResult.OK
    }

    /**
     * Dùng vật phẩm (chỉ khi RUNNING). Thứ tự kiểm tra: NOT_RUNNING, LIMIT (bom), COOLDOWN, NOT_ENOUGH_EXP, NO_TARGET.
     * OK: trừ EXP (ván mock: quỹ giả lập trước, rồi ví), bắt đầu thời gian hồi chung, phát ItemUsed, lưu snapshot.
     */
    fun use_item(kind: ItemKind): ItemResult {
        val r = item_check(kind)
        if (r != ItemResult.OK) return r
        val user = fix?.pos()
        val affected: List<String> = when (kind) {
            ItemKind.FREEZE -> {
                engine.freeze_all(elapsedS + RewardsConfig.freezeS)
                zombies.map { it.id }
            }
            ItemKind.DECOY -> engine.lure_zombies(user!!, RewardsConfig.decoyRadiusM, RewardsConfig.decoyDistM, elapsedS + RewardsConfig.decoyMaxS)
            ItemKind.SMITE -> engine.remove_zombies(listOfNotNull(nearest_id(user!!)))
            ItemKind.BOMB -> engine.remove_zombies(within(user!!, RewardsConfig.bombRadiusM))
        }
        if (affected.isEmpty() && kind != ItemKind.FREEZE) return ItemResult.NO_TARGET
        spend(kind.cost)
        cooldownUntilS = elapsedS + RewardsConfig.cooldownS
        itemsUsed++
        if (kind == ItemKind.BOMB) bombsUsed++
        if (kind == ItemKind.SMITE || kind == ItemKind.BOMB) {
            defeated += affected.size
            zombies = engine.current_zombies()
        } else if (kind == ItemKind.DECOY) {
            zombies = engine.current_zombies() // đường đi mới tới điểm dụ
        }
        log("ev" to "item_used", "id" to id, "item" to kind.id, "affected" to affected.size, "elapsedS" to elapsedS)
        emit(SessionEvent.ItemUsed(kind, affected, user))
        // Xác nhận bằng giọng: dưới DANGER nên không cắt ngang cảnh báo nguy hiểm (PREEMPT_MIN_PRIORITY = DANGER).
        val line = when (kind) {
            ItemKind.FREEZE -> StrKey.vItemFreeze
            ItemKind.DECOY -> StrKey.vItemDecoy
            ItemKind.SMITE -> StrKey.vItemSmite
            ItemKind.BOMB -> StrKey.vItemBomb
        }
        say(Alert.APPROACH, i18n.t(line), "item")
        persist_now()
        onUpdate()
        return ItemResult.OK
    }
}

/**
 * Lộ trình chỉ thêm cuối / bỏ đầu, với ảnh chụp bất biến dùng chung bộ đệm (structural sharing): [snapshot] là O(1)
 * và không sao chép. Bất biến: một ô của bộ đệm đã ghi thì không bao giờ bị ghi lại (thêm cuối chỉ ghi ô mới ≥ end, bỏ
 * đầu chỉ dời start, đầy thì cấp bộ đệm mới), nên ảnh chụp cũ [from, to) không bao giờ đổi. Không an toàn đa luồng
 * (như SessionManager); ảnh chụp thì đọc được từ luồng khác.
 */
internal class TrackLog(initial: List<TrackPoint> = emptyList()) {
    private var buf: Array<TrackPoint?> = arrayOfNulls(max(INITIAL_CAPACITY, initial.size * 2))
    private var start = 0
    private var end = 0
    private var snap: Snapshot? = null

    init {
        for (p in initial) buf[end++] = p
    }

    val size: Int get() = end - start

    fun last(): TrackPoint? = if (end > start) buf[end - 1] else null

    fun add(p: TrackPoint) {
        if (end == buf.size) {
            // Bộ đệm mới gấp đôi phần còn sống (khấu hao O(1)); ảnh chụp cũ giữ bộ đệm cũ.
            val n = size
            val next = arrayOfNulls<TrackPoint>(max(INITIAL_CAPACITY, n * 2))
            buf.copyInto(next, 0, start, end)
            buf = next
            start = 0
            end = n
        }
        buf[end++] = p
        snap = null
    }

    /** Bỏ điểm cũ nhất (giới hạn StoreConfig.maxTrackPoints). Không xoá ô: ảnh chụp cũ còn đọc nó. */
    fun removeFirst() {
        if (end > start) {
            start++
            snap = null
        }
    }

    fun snapshot(): List<TrackPoint> = snap ?: Snapshot(buf, start, end).also { snap = it }

    private class Snapshot(private val a: Array<TrackPoint?>, private val from: Int, private val to: Int) : AbstractList<TrackPoint>(), RandomAccess {
        override val size: Int get() = to - from

        override fun get(index: Int): TrackPoint {
            if (index < 0 || index >= size) throw IndexOutOfBoundsException("index $index, size $size")
            return a[from + index]!!
        }

        override fun equals(other: Any?): Boolean {
            if (other === this) return true
            if (other is Snapshot && other.a === a && other.from == from && other.to == to) return true
            return super.equals(other)
        }

        override fun hashCode(): Int = super.hashCode()
    }

    private companion object {
        const val INITIAL_CAPACITY = 256
    }
}

/** Rút gọn lộ trình còn tối đa max điểm [lat, lng] (đều theo chỉ số, như bản TS). */
fun downsample(points: List<TrackPoint>, max: Int): List<List<Double>> {
    if (points.size <= max) return points.map { listOf(it.lat, it.lng) }
    val out = ArrayList<List<Double>>(max)
    val step = (points.size - 1).toDouble() / (max - 1)
    for (i in 0 until max) {
        val p = points[js_round(i * step).toInt()]
        out.add(listOf(p.lat, p.lng))
    }
    return out
}
