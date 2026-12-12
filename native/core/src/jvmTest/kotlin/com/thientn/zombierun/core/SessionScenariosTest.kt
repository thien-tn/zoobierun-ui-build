package com.thientn.zombierun.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Kịch bản người dùng của SessionManager chưa có ở SessionManagerTest / RewardsTest: vòng đời sai pha, huỷ / bỏ ván,
 * trạng thái GPS (chờ, yếu, mất, bị từ chối quyền, không hỗ trợ), tải bản đồ lỗi / ngoại tuyến, khôi phục sau khi
 * app bị giết (snapshot hỏng / động cơ hỏng / quá hạn), mốc nửa chặng / còn 1 phút, lưu thất bại, đổi ngôn ngữ.
 */
class SessionScenariosTest {
    private val grid = ZombieFixtures.grid()
    private val center = ZombieFixtures.center()
    private val dt = ZombieEngineConfig.sim.tickMs / 1000.0

    /** Bộ nói giả: ghi câu đã đọc; finish() = câu hiện tại đọc xong. */
    private class Speech : SpeechBackend {
        val spoken = ArrayList<String>()
        var active: SpeechUtteranceLike? = null
        override fun speak(u: SpeechUtteranceLike) {
            active = u
            spoken.add(u.text)
        }
        override fun cancel() {
            active = null
        }
        override fun makeUtterance(text: String) = SpeechUtteranceLike(text, lang = "vi-VN", rate = 1.0)
        fun finish() {
            val u = active
            active = null
            u?.onend?.invoke()
        }
    }

    /** Nguồn GPS giả: test tự đưa mẫu / lỗi; ghi nhận khi bị huỷ (clearWatch). */
    private class FakeSource : LocationSource {
        var onFix: ((RawFix) -> Unit)? = null
        var onError: ((GpsErrorCode) -> Unit)? = null
        var watches = 0
        var cancels = 0
        var spec: LocationRequestSpec? = null
        override fun watch(onFix: (RawFix) -> Unit, onError: (GpsErrorCode) -> Unit, spec: LocationRequestSpec): Cancellable {
            watches++
            this.onFix = onFix
            this.onError = onError
            this.spec = spec
            return Cancellable { cancels++ }
        }
    }

    /** KV có thể giả lỗi ghi (đầy bộ nhớ / SharedPreferences hỏng). */
    private class FlakyKV : KV {
        val inner = MemoryKV()
        var failWrites = false
        override fun getItem(k: String): String? = inner.getItem(k)
        override fun setItem(k: String, v: String) {
            if (failWrites) throw IllegalStateException("quota")
            inner.setItem(k, v)
        }
        override fun removeItem(k: String) = inner.removeItem(k)
    }

    private inner class H(
        val kv: KV = MemoryKV(),
        val source: LocationSource? = FakeSource(),
        hordeSize: Int? = 0,
        seed: Int = 7,
        mode: LoopMode = LoopMode.MANUAL,
        loadArea: (suspend (LatLng) -> LoadOutcome)? = { LoadOutcome(ok = true, offline = false) },
        val i18n: I18n = I18n(),
        reportedSpeed: Boolean = true,
        engine: ZombieEngine = ZombieEngine(),
        graph: RoadGraph? = grid,
    ) {
        var clock = 1_796_713_200_000L
        val sp = Speech()
        val events = ArrayList<SessionEvent>()
        val logs = ArrayList<Map<String, Any?>>()
        val store = Store(kv) { clock }
        val audio = AudioCoach(ManualScheduler()).also { it.init_audio(sp, { clock }) }
        val sm = SessionManager(
            engine = engine,
            audio = audio,
            store = store,
            i18n = i18n,
            now = { clock },
            loadArea = loadArea,
            scope = CoroutineScope(Dispatchers.Unconfined),
            locationSource = source,
            cfg = SessionConfig(loopMode = mode, useReportedSpeed = reportedSpeed),
            engineOpts = EngineOverrides(rng = ZombieMulberry32(seed), graph = graph, hordeSize = hordeSize),
            onLog = { logs.add(it) },
            onEvent = { events.add(it) },
        )
        var pos = center

        val fake get() = source as FakeSource

        fun game(durationMin: Int = 30, autoPause: Boolean = false, horde: Int = 0) =
            GameSettings(PresetId.CUSTOM, Difficulty.NORMAL, horde, 4.5, durationMin, autoPause)

        fun raw(acc: Double = 5.0, speed: Double? = null) = RawFix(pos.lat, pos.lng, acc, clock, null, speed)

        /** Ván GPS thật: start → một mẫu → begin_run. */
        fun startReal(game: GameSettings = game()) {
            sm.start_session(mock = false, game = game)
            fake.onFix!!(raw())
            sm.begin_run()
        }

        /** durS giây; mỗi giây một mẫu GPS (qua nguồn giả), đi speed m/s hướng Bắc. */
        fun drive(durS: Double, speed: Double = 0.0) {
            var t = 0.0
            while (t < durS - 1e-9) {
                t += dt
                clock += 500
                if (t == floor(t)) {
                    if (speed > 0) pos = destination_point(pos, 0.0, speed)
                    fake.onFix?.invoke(raw(speed = speed))
                }
                sm.sim_tick(dt)
                sp.finish()
                val ph = sm.get_phase()
                if (ph != SessionPhase.RUNNING && ph != SessionPhase.PAUSED) break
            }
        }

        fun view() = sm.get_view()
        fun logged(ev: String) = logs.any { it["ev"] == ev }
    }

    // ------------------------------------------------------------ vòng đời / sai pha
    @Test
    fun accessors_reflect_phase_and_mode() {
        val h = H()
        assertEquals(SessionPhase.IDLE, h.sm.get_phase())
        assertFalse(h.sm.gps_ready())
        h.sm.start_session(mock = true, mockStart = center, game = h.game())
        assertEquals(SessionPhase.ARMING, h.sm.get_phase())
        assertTrue(h.sm.is_mock())
        assertTrue(h.sm.gps_ready()) // Mock GPS có mẫu ngay
        assertEquals(GpsStatus.MOCK, h.view().gps)
    }

    @Test
    fun end_session_while_arming_cancels_without_record() {
        val h = H()
        h.sm.start_session(mock = false, game = h.game())
        assertEquals(GpsStatus.WAITING, h.view().gps)
        assertFalse(h.sm.gps_ready())
        assertNull(h.sm.end_session(RunResult.ABORTED))
        assertEquals(SessionPhase.IDLE, h.sm.get_phase())
        assertEquals(GpsStatus.IDLE, h.view().gps)
        assertEquals(1, h.fake.cancels, "GPS phải được tắt khi huỷ lúc chờ GPS")
        assertTrue(h.store.list_runs().isEmpty())
        assertNull(h.store.load_session())
    }

    @Test
    fun calls_in_wrong_phase_are_noops() {
        val h = H()
        // IDLE
        assertNull(h.sm.end_session(RunResult.SURVIVED))
        h.sm.begin_run()
        h.sm.pause_session()
        h.sm.resume_running()
        h.sm.cancel_arming()
        assertFalse(h.sm.persist_now())
        assertEquals(ItemResult.NOT_RUNNING, h.sm.use_item(ItemKind.FREEZE))
        assertEquals(SessionPhase.IDLE, h.sm.get_phase())
        assertTrue(h.sp.spoken.isEmpty())
        // ARMING: chưa lưu, chưa đếm giờ
        h.sm.start_session(mock = true, mockStart = center, game = h.game())
        h.sm.pause_session()
        h.sm.resume_running()
        assertFalse(h.sm.persist_now())
        assertEquals(SessionPhase.ARMING, h.sm.get_phase())
        // RUNNING: begin_run lần hai / cancel_arming / reset_to_idle không có tác dụng
        h.sm.begin_run()
        val startedSpeech = h.sp.spoken.size
        h.sm.begin_run()
        h.sm.cancel_arming()
        h.sm.reset_to_idle()
        h.sm.resume_running()
        assertEquals(SessionPhase.RUNNING, h.sm.get_phase())
        assertEquals(startedSpeech, h.sp.spoken.size)
        // PAUSED: reset_to_idle không bỏ ván đang dở
        h.sm.pause_session()
        h.sm.reset_to_idle()
        assertEquals(SessionPhase.PAUSED, h.sm.get_phase())
        assertEquals(ItemResult.NOT_RUNNING, h.sm.use_item(ItemKind.FREEZE))
    }

    @Test
    fun user_abort_from_pause_saves_record_and_clears_snapshot() {
        val h = H()
        h.startReal()
        h.drive(20.0, speed = 3.0)
        h.sm.pause_session()
        assertNotNull(h.store.load_session())
        val rec = h.sm.end_session(RunResult.ABORTED)!!
        assertEquals(RunResult.ABORTED, rec.result)
        assertFalse(rec.mock)
        assertEquals(js_round(h.view().distanceM), rec.distanceM)
        assertEquals(SessionPhase.ENDED, h.sm.get_phase())
        assertNull(h.view().pauseReason)
        assertEquals(ThreatLevel.NONE, h.view().threat)
        assertEquals(GpsStatus.IDLE, h.view().gps)
        assertNull(h.store.load_session(), "ván đã kết thúc thì không còn thẻ Tiếp tục")
        assertEquals(listOf(rec.id), h.store.list_runs().map { it.id })
        assertEquals(SessionEvent.RunEnd(RunResult.ABORTED), h.events.last())
        h.sp.finish()
        assertTrue(h.sp.spoken.contains(h.i18n.t(StrKey.vEnded)))
        // ENDED: các lệnh khác không làm gì, end_session lần hai không ghi thêm
        assertNull(h.sm.end_session(RunResult.SURVIVED))
        assertEquals(1, h.store.list_runs().size)
        h.sm.reset_to_idle()
        assertEquals(SessionPhase.IDLE, h.sm.get_phase())
        assertNull(h.view().result)
        assertEquals(0.0, h.view().distanceM)
    }

    @Test
    fun starting_new_session_mid_run_aborts_the_old_one() {
        val h = H()
        h.startReal()
        h.drive(5.0)
        val oldId = h.view().result?.id
        assertNull(oldId)
        h.clock += 60_000 // id mới khác id cũ
        h.sm.start_session(mock = true, mockStart = center, game = h.game())
        assertEquals(SessionPhase.ARMING, h.sm.get_phase())
        val runs = h.store.list_runs()
        assertEquals(1, runs.size)
        assertEquals(RunResult.ABORTED, runs[0].result)
        assertNull(h.view().result, "ván mới bắt đầu sạch")
        assertEquals(0.0, h.view().elapsedS)
    }

    @Test
    fun survive_full_duration_announces_and_records() {
        val h = H()
        h.startReal(h.game(durationMin = 1))
        h.drive(70.0, speed = 2.0)
        val v = h.view()
        assertEquals(SessionPhase.ENDED, v.phase)
        assertEquals(RunResult.SURVIVED, v.result!!.result)
        assertEquals(60.0, v.result!!.durationS)
        assertEquals(0.0, v.remainingS)
        assertTrue(h.sp.spoken.contains(h.i18n.t(StrKey.vSurvived)))
        assertTrue(h.events.contains(SessionEvent.RunEnd(RunResult.SURVIVED)))
        assertTrue(v.result!!.exp != null && v.result!!.itemsUsed == 0 && v.result!!.defeated == 0)
    }

    @Test
    fun milestones_halfway_and_one_minute_once_only_for_long_runs() {
        val h = H()
        h.startReal(h.game(durationMin = 4))
        h.drive(4 * 60.0 - 1, speed = 2.0)
        val half = h.sp.spoken.filter { it == h.i18n.t(StrKey.vHalfway, mapOf("min" to h.i18n.spoken_min(2.0))) }
        assertEquals(1, half.size, h.sp.spoken.toString())
        assertEquals(1, h.sp.spoken.count { it == h.i18n.t(StrKey.vOneMinute) })

        // 2 phút: không đọc nửa chặng (< 4 phút) cũng không đọc "còn 1 phút" (< 3 phút)
        val s = H()
        s.startReal(s.game(durationMin = 2))
        s.drive(2 * 60.0 + 1, speed = 2.0)
        assertEquals(RunResult.SURVIVED, s.view().result!!.result)
        assertFalse(s.sp.spoken.contains(s.i18n.t(StrKey.vOneMinute)))
        assertFalse(s.sp.spoken.contains(s.i18n.t(StrKey.vHalfway, mapOf("min" to s.i18n.spoken_min(1.0)))))
    }

    @Test
    fun sim_tick_clamps_dt() {
        val h = H()
        h.startReal()
        h.sm.sim_tick(-5.0)
        assertEquals(0.0, h.view().elapsedS)
        h.sm.sim_tick(3600.0) // máy ngủ lâu: chỉ tiến tối đa maxDtS
        assertEquals(ZombieEngineConfig.sim.maxDtS, h.view().elapsedS)
    }

    // ------------------------------------------------------------ tự tạm dừng
    @Test
    fun auto_pause_off_never_pauses_when_still() {
        val h = H()
        h.startReal(h.game(autoPause = false))
        h.drive(60.0)
        assertEquals(SessionPhase.RUNNING, h.sm.get_phase())
        assertFalse(h.events.contains(SessionEvent.AutoPause))
    }

    @Test
    fun manual_pause_is_not_auto_resumed_by_moving() {
        val h = H()
        h.startReal(h.game(autoPause = true))
        h.drive(3.0, speed = 3.0)
        h.sm.pause_session()
        assertEquals(PauseReason.USER, h.view().pauseReason)
        h.drive(30.0, speed = 3.0)
        assertEquals(SessionPhase.PAUSED, h.sm.get_phase())
        assertFalse(h.events.contains(SessionEvent.AutoResume))
        h.sm.resume_running()
        assertEquals(SessionPhase.RUNNING, h.sm.get_phase())
        assertFalse(h.events.contains(SessionEvent.AutoResume), "tiếp tục tay không phát AutoResume")
    }

    @Test
    fun auto_pause_resume_cycle_and_brief_movement_does_not_resume() {
        val h = H()
        h.startReal(h.game(autoPause = true))
        h.drive(12.0) // đứng yên > autoPauseAfterS
        assertEquals(PauseReason.AUTO, h.view().pauseReason)
        assertTrue(h.sp.spoken.contains(h.i18n.t(StrKey.vAutoPause)))
        val pausedAt = h.view().elapsedS
        // nhích 1 giây rồi dừng: chưa đủ autoResumeAfterS
        h.drive(1.0, speed = 3.0)
        h.drive(5.0)
        assertEquals(SessionPhase.PAUSED, h.sm.get_phase())
        assertEquals(pausedAt, h.view().elapsedS, "tạm dừng thì không đếm giờ")
        h.drive(10.0, speed = 3.0)
        assertEquals(SessionPhase.RUNNING, h.sm.get_phase())
        assertEquals(listOf(SessionEvent.AutoPause, SessionEvent.AutoResume), h.events.filter { it is SessionEvent.AutoPause || it is SessionEvent.AutoResume })
    }

    // ------------------------------------------------------------ GPS
    @Test
    fun gps_status_transitions_waiting_ok_weak_timeout_unavailable() {
        val h = H(mode = LoopMode.EVENT)
        h.sm.start_session(mock = false, game = h.game())
        assertEquals(1, h.fake.watches)
        assertTrue(h.fake.spec!!.highAccuracy)
        assertEquals(GpsStatus.WAITING, h.view().gps)
        // mẫu kém lúc chờ: báo WEAK ngay, chưa sẵn sàng
        h.fake.onFix!!(h.raw(acc = 500.0))
        assertEquals(GpsStatus.WEAK, h.view().gps)
        assertEquals(500.0, h.view().rawAccuracy)
        assertFalse(h.sm.gps_ready())
        h.fake.onFix!!(h.raw())
        assertEquals(GpsStatus.OK, h.view().gps)
        assertTrue(h.sm.gps_ready())
        h.sm.begin_run()
        // im lặng quá noFixWarnS → watchdog báo yếu (tick ~1 Hz)
        repeat((Config.gps.noFixWarnS + 2).toInt()) {
            h.clock += 1000
            h.sm.tick()
        }
        assertEquals(GpsStatus.WEAK, h.view().gps)
        assertTrue(h.view().elapsedS > 0, "mất GPS: zombie vẫn đuổi (tick vẫn bước mô phỏng)")
        h.fake.onError!!(GpsErrorCode.TIMEOUT)
        assertEquals(GpsStatus.TIMEOUT, h.view().gps)
        h.fake.onError!!(GpsErrorCode.POSITION_UNAVAILABLE)
        assertEquals(GpsStatus.UNAVAILABLE, h.view().gps)
        assertEquals(0, h.fake.cancels, "lỗi tạm thời không tắt GPS")
        h.fake.onFix!!(h.raw())
        assertEquals(GpsStatus.OK, h.view().gps)
        assertTrue(h.logs.any { it["ev"] == "gps_error" && it["code"] == 3 })
    }

    @Test
    fun permission_revoked_mid_run_stops_watch_and_ignores_late_fixes() {
        val h = H()
        h.startReal()
        h.drive(5.0, speed = 2.0)
        h.fake.onError!!(GpsErrorCode.PERMISSION_DENIED)
        assertEquals(GpsStatus.DENIED, h.view().gps)
        assertEquals(1, h.fake.cancels)
        val d = h.view().distanceM
        h.pos = destination_point(h.pos, 0.0, 200.0)
        // mẫu muộn từ watch cũ bị bỏ qua
        h.fake.onFix!!(h.raw())
        assertEquals(d, h.view().distanceM)
        assertEquals(SessionPhase.PAUSED, h.sm.get_phase(), "mất quyền: tự tạm dừng, không kết thúc ván")
        assertEquals(PauseReason.PERMISSION, h.view().pauseReason)
        assertEquals(listOf<SessionEvent>(SessionEvent.LocationLost(GpsStatus.DENIED)), h.events.filterIsInstance<SessionEvent.LocationLost>())
        assertTrue(h.sp.spoken.contains(h.i18n.t(StrKey.vPause)))
        val t = h.view().elapsedS
        h.drive(10.0)
        assertEquals(t, h.view().elapsedS, "tạm dừng: không đếm giờ, zombie không đuổi")
    }

    @Test
    fun permission_regranted_then_user_resumes_restarts_gps() {
        val h = H()
        h.startReal()
        h.drive(3.0, speed = 2.0)
        h.fake.onError!!(GpsErrorCode.PERMISSION_DENIED)
        assertEquals(PauseReason.PERMISSION, h.view().pauseReason)
        // vẫn bị từ chối: bấm tiếp tục thì xin lại, bị từ chối → tạm dừng lại và báo lần nữa
        val denyingWatch = h.fake.watches
        h.sm.resume_running()
        assertEquals(denyingWatch + 1, h.fake.watches, "tiếp tục thì xin lại vị trí")
        h.fake.onError!!(GpsErrorCode.PERMISSION_DENIED)
        assertEquals(SessionPhase.PAUSED, h.sm.get_phase())
        assertEquals(2, h.events.count { it is SessionEvent.LocationLost })
        // cấp lại quyền
        h.sm.resume_running()
        assertEquals(SessionPhase.RUNNING, h.sm.get_phase())
        assertEquals(GpsStatus.WAITING, h.view().gps)
        h.drive(5.0, speed = 2.0)
        assertEquals(GpsStatus.OK, h.view().gps)
        assertEquals(SessionPhase.RUNNING, h.sm.get_phase())
        assertTrue(h.view().distanceM > 0)
    }

    @Test
    fun permission_revoked_while_auto_paused_switches_reason() {
        val h = H()
        h.startReal(h.game(autoPause = true))
        h.drive(12.0)
        assertEquals(PauseReason.AUTO, h.view().pauseReason)
        h.fake.onError!!(GpsErrorCode.PERMISSION_DENIED)
        assertEquals(PauseReason.PERMISSION, h.view().pauseReason)
        assertEquals(1, h.events.count { it is SessionEvent.LocationLost })
        h.drive(10.0, speed = 3.0) // mẫu muộn: không tự tiếp tục
        assertEquals(SessionPhase.PAUSED, h.sm.get_phase())
    }

    @Test
    fun permission_denied_while_arming_does_not_pause_or_emit() {
        val h = H()
        h.sm.start_session(mock = false, game = h.game())
        h.fake.onError!!(GpsErrorCode.PERMISSION_DENIED)
        assertEquals(SessionPhase.ARMING, h.sm.get_phase())
        assertTrue(h.events.none { it is SessionEvent.LocationLost })
    }

    // ------------------------------------------------------------ tốc độ Doppler (RawFix.speed)
    /** Đứng yên tới khi tự tạm dừng, rồi chạy 3 m/s: số giây tới khi tự tiếp tục. */
    private fun secondsToAutoResume(h: H, reportSpeed: Boolean): Double {
        h.startReal(h.game(autoPause = true))
        h.drive(12.0)
        assertEquals(PauseReason.AUTO, h.view().pauseReason)
        var t = 0.0
        while (h.sm.get_phase() == SessionPhase.PAUSED && t < 30.0) {
            t += dt
            h.clock += 500
            if (t == floor(t)) {
                h.pos = destination_point(h.pos, 0.0, 3.0)
                h.fake.onFix!!(h.raw(speed = if (reportSpeed) 3.0 else null))
            }
            h.sm.sim_tick(dt)
            h.sp.finish()
        }
        assertEquals(SessionPhase.RUNNING, h.sm.get_phase())
        return t
    }

    @Test
    fun reported_speed_auto_resumes_about_2s_after_running_starts() {
        val t = secondsToAutoResume(H(), reportSpeed = true)
        assertTrue(t <= RunConfig().autoResumeAfterS + 1.0, "Doppler: tự tiếp tục sau ~2 s, được $t s")
    }

    @Test
    fun without_reported_speed_uses_smoothed_speed_as_before() {
        val withDoppler = secondsToAutoResume(H(), reportSpeed = true)
        val noSpeed = secondsToAutoResume(H(), reportSpeed = false) // thiết bị không báo tốc độ
        val flagOff = secondsToAutoResume(H(reportedSpeed = false), reportSpeed = true) // cờ tắt: bỏ qua Doppler
        assertEquals(noSpeed, flagOff, "cờ tắt = hành vi cũ")
        assertTrue(noSpeed > withDoppler, "tốc độ làm mượt trễ hơn ($noSpeed s so với $withDoppler s)")
    }

    @Test
    fun reported_speed_shown_in_view_and_falls_back_when_stale_or_inaccurate() {
        val h = H()
        h.startReal()
        h.clock += 1000
        h.fake.onFix!!(h.raw(speed = 2.5))
        assertEquals(2.5, h.view().speedMps)
        // mẫu kém chính xác: bỏ qua Doppler, dùng tốc độ làm mượt
        h.clock += 1000
        h.fake.onFix!!(h.raw(acc = 80.0, speed = 6.0))
        assertEquals(h.view().fix!!.speedMps, h.view().speedMps)
        // Doppler quá cũ
        h.clock += 1000
        h.fake.onFix!!(h.raw(speed = 2.0))
        h.clock += SessionConfig().reportedSpeedMaxAgeMs + 1
        assertEquals(h.view().fix!!.speedMps, h.view().speedMps)
        // cờ tắt: luôn tốc độ làm mượt
        val off = H(reportedSpeed = false)
        off.startReal()
        off.clock += 1000
        off.fake.onFix!!(off.raw(speed = 2.5))
        assertEquals(off.view().fix!!.speedMps, off.view().speedMps)
    }

    @Test
    fun no_location_source_reports_unsupported() {
        val h = H(source = null)
        h.sm.start_session(mock = false, game = h.game())
        assertEquals(GpsStatus.UNSUPPORTED, h.view().gps)
        assertFalse(h.sm.gps_ready())
        h.sm.begin_run()
        h.sm.sim_tick(1.0)
        assertEquals(0.0, h.view().elapsedS, "không có vị trí thì không mô phỏng")
    }

    @Test
    fun shutdown_stops_gps_and_flushes_voice() {
        val h = H()
        h.startReal()
        h.sm.shutdown()
        assertEquals(GpsStatus.IDLE, h.view().gps)
        assertEquals(1, h.fake.cancels)
        assertEquals(0, h.audio.get_audio_state().queue.size)
        assertNull(h.audio.get_audio_state().speaking)
    }

    // ------------------------------------------------------------ bản đồ đường
    @Test
    fun arming_reports_road_state_and_retry_reloads_at_once() {
        var outcome = LoadOutcome(ok = false, offline = true)
        var calls = 0
        val h = H(loadArea = {
            calls++
            outcome
        })
        h.sm.start_session(mock = false)
        assertTrue(h.view().roadReady.not())
        assertFalse(h.view().roadOffline, "chưa có mẫu GPS: chưa tải, chưa lỗi")
        h.fake.onFix!!(h.raw())
        assertEquals(SessionPhase.ARMING, h.view().phase)
        assertEquals(1, calls)
        assertFalse(h.sm.roads_ready())
        assertFalse(h.view().roadReady)
        assertTrue(h.view().roadOffline, "tải lỗi: màn hình chuẩn bị báo lỗi + nút thử lại")
        // Mẫu GPS tiếp theo đến ngay: chưa tự thử lại (chờ roadRetryMs), không dội máy chủ.
        h.clock += 1000
        h.fake.onFix!!(h.raw())
        assertEquals(1, calls)
        // Người dùng bấm Thử lại: tải ngay; vẫn lỗi thì vẫn báo lỗi.
        h.sm.retry_roads()
        assertEquals(2, calls)
        assertTrue(h.view().roadOffline)
        // Hết khoảng chờ: mẫu GPS kế tiếp tự thử lại; lần này được.
        outcome = LoadOutcome(ok = true, offline = false)
        h.clock += SessionConfig().roadRetryMs + 1
        h.fake.onFix!!(h.raw())
        assertEquals(3, calls)
        assertTrue(h.sm.roads_ready())
        assertTrue(h.view().roadReady)
        assertFalse(h.view().roadOffline)
        h.sm.retry_roads() // đã có dữ liệu: không tải lại
        assertEquals(3, calls)
    }

    @Test
    fun sessions_without_a_road_loader_are_always_road_ready() {
        val h = H(loadArea = null)
        h.sm.start_session(mock = false)
        assertTrue(h.view().roadReady)
        assertTrue(h.sm.roads_ready())
    }

    @Test
    fun road_loader_failure_and_exception_mark_offline_then_recover() {
        var outcome = LoadOutcome(ok = false, offline = true)
        var throwIt = false
        var calls = 0
        val h = H(loadArea = {
            calls++
            if (throwIt) throw IllegalStateException("boom")
            outcome
        })
        h.startReal()
        assertTrue(h.view().roadOffline)
        assertTrue(h.logs.any { it["ev"] == "road_network" && it["ok"] == false })
        outcome = LoadOutcome(ok = true, offline = false)
        h.clock += 1000
        h.fake.onFix!!(h.raw())
        assertFalse(h.view().roadOffline)
        throwIt = true
        h.clock += 1000
        h.fake.onFix!!(h.raw())
        assertTrue(h.view().roadOffline, "loader ném lỗi = ngoại tuyến, không làm sập phiên")
        assertEquals(SessionPhase.RUNNING, h.sm.get_phase())
        assertTrue(calls >= 3)
    }

    private fun off_road_m(p: LatLng) = nearest_edge_point(grid, p)?.distM ?: Double.MAX_VALUE

    @Test
    fun slow_road_data_delays_zombies_instead_of_spawning_off_road() {
        // Overpass chậm: đồ thị rỗng trong 12 s đầu ván rồi mới có.
        var live = RoadGraph()
        val gate = CompletableDeferred<LoadOutcome>()
        val h = H(hordeSize = 3, loadArea = { gate.await() }, engine = ZombieEngine(graphProvider = { live }), graph = null)
        h.startReal(h.game(horde = 3))
        h.drive(12.0)
        assertTrue(h.view().zombies.isEmpty() && h.view().pending.isEmpty(), "chưa có dữ liệu đường: chưa thả zombie")
        live = grid
        gate.complete(LoadOutcome(ok = true, offline = false))
        var t = 0.0
        var seen = false
        while (t < 60 && h.sm.get_phase() == SessionPhase.RUNNING) {
            h.drive(0.5)
            t += 0.5
            for (p in h.view().pending) assertTrue(off_road_m(p.pos) < 1.0, "điểm báo trước nằm trên đường")
            for (z in h.view().zombies) {
                seen = true
                assertTrue(off_road_m(z.pos) < 1.0 || haversine_distance(z.pos, h.pos) <= RoadNetworkConfig.road.finalHopMaxM + 0.5, "zombie ${z.id} rời đường")
            }
        }
        assertTrue(seen, "có dữ liệu đường thì zombie xuất hiện")
    }

    @Test
    fun no_road_data_zombies_follow_the_runners_own_trail() {
        val engine = ZombieEngine(graphProvider = { RoadGraph() })
        val h = H(hordeSize = 2, loadArea = { LoadOutcome(ok = false, offline = true) }, engine = engine, graph = null)
        h.startReal(h.game(horde = 2))
        h.drive(SessionConfig().roadWaitS + 20)
        assertTrue(h.view().zombies.isEmpty() && h.view().pending.isEmpty(), "đứng yên, không có đường và chưa có vệt chạy: không sinh zombie ngoài đường")
        var t = 0.0
        var seen = false
        while (t < 240 && h.sm.get_phase() == SessionPhase.RUNNING) {
            h.drive(1.0, speed = 3.0)
            t += 1.0
            val trail = engine.trail_points() + h.pos
            for (z in h.view().zombies) {
                seen = true
                val d = (1 until trail.size).minOf { i -> haversine_distance(z.pos, move_toward(trail[i - 1], trail[i], minOf(haversine_distance(trail[i - 1], trail[i]), haversine_distance(trail[i - 1], z.pos)))) }
                assertTrue(d <= 1.0, "t=$t zombie ${z.id} cách vệt chạy $d m")
            }
        }
        assertTrue(seen, "chạy đủ xa thì zombie xuất hiện phía sau, trên vệt đã chạy")
    }

    @Test
    fun resume_before_road_data_keeps_zombies_on_their_roads() {
        val kv = MemoryKV()
        val a = H(kv = kv, hordeSize = 6, seed = 3)
        a.startReal(a.game(horde = 6))
        a.drive(120.0, speed = 3.0)
        assertTrue(a.view().zombies.isNotEmpty(), "tiền đề: đã có zombie")
        assertEquals(SessionPhase.RUNNING, a.sm.get_phase())
        // Mở lại app: đồ thị đường chưa tải lại trong 8 s đầu.
        var live = RoadGraph()
        val gate = CompletableDeferred<LoadOutcome>()
        val b = H(kv = kv, hordeSize = 6, loadArea = { gate.await() }, engine = ZombieEngine(graphProvider = { live }), graph = null)
        b.clock = a.clock
        b.pos = a.pos
        assertNotNull(b.sm.try_resume())
        b.fake.onFix?.invoke(b.raw())
        b.sm.resume_running()
        assertEquals(SessionPhase.RUNNING, b.sm.get_phase())
        var t = 0.0
        while (t < 40 && b.sm.get_phase() == SessionPhase.RUNNING) {
            if (t >= 8.0 && live.nodes.isEmpty()) {
                live = grid
                gate.complete(LoadOutcome(ok = true, offline = false))
            }
            b.drive(0.5, speed = 3.0)
            t += 0.5
            for (z in b.view().zombies) {
                assertTrue(off_road_m(z.pos) < 1.0 || haversine_distance(z.pos, b.pos) <= RoadNetworkConfig.road.finalHopMaxM + 0.5, "t=$t zombie ${z.id} rời đường")
            }
        }
    }

    @Test
    fun road_loader_runs_one_at_a_time() {
        val gate = CompletableDeferred<LoadOutcome>()
        var calls = 0
        val h = H(loadArea = {
            calls++
            gate.await()
        })
        h.startReal()
        h.drive(5.0)
        assertEquals(1, calls, "đang tải thì mẫu GPS mới không mở thêm lượt tải")
        gate.complete(LoadOutcome(ok = true, offline = false))
        h.drive(1.0)
        assertEquals(2, calls)
    }

    @Test
    fun secondary_constructor_loads_through_road_network() {
        var clock = 1_796_713_200_000L
        val net = RoadNetwork() // không có fetcher: mọi ô báo no_fetch → ngoại tuyến
        val sm = SessionManager(
            engine = ZombieEngine(),
            audio = AudioCoach(ManualScheduler()).also { it.init_audio(null, { clock }) },
            store = Store(MemoryKV()) { clock },
            i18n = I18n(),
            now = { clock },
            roadNetwork = net,
            scope = CoroutineScope(Dispatchers.Unconfined),
            cfg = SessionConfig(loopMode = LoopMode.MANUAL),
            engineOpts = EngineOverrides(rng = ZombieMulberry32(1), graph = grid, hordeSize = 0),
        )
        sm.start_session(mock = true, mockStart = center, game = default_game())
        clock += 1000
        sm.tick()
        assertTrue(sm.get_view().roadOffline)
    }

    // ------------------------------------------------------------ lưu / khôi phục
    @Test
    fun persist_failure_is_reported_and_run_continues() {
        val kv = FlakyKV()
        val h = H(kv = kv)
        h.startReal()
        kv.failWrites = true
        assertFalse(h.sm.persist_now())
        assertTrue(h.logged("persist_failed"))
        h.drive(10.0)
        assertEquals(SessionPhase.RUNNING, h.sm.get_phase())
        kv.failWrites = false
        assertTrue(h.sm.persist_now())
    }

    @Test
    fun resume_with_nothing_saved_or_corrupt_snapshot_returns_null() {
        val kv = MemoryKV()
        val h = H(kv = kv)
        assertNull(h.sm.try_resume())
        kv.setItem(StoreConfig.sessionKey, "{not json")
        assertNull(h.sm.try_resume())
        kv.setItem(StoreConfig.sessionKey, "null")
        assertNull(h.sm.try_resume())
        assertEquals(SessionPhase.IDLE, h.sm.get_phase())
    }

    @Test
    fun resume_with_invalid_engine_state_is_rejected_and_cleared() {
        val kv = MemoryKV()
        val a = H(kv = kv)
        a.startReal()
        a.drive(5.0)
        a.sm.persist_now()
        // hỏng phần động cơ (ví dụ phiên bản cũ / ghi dở)
        val raw = kv.getItem(StoreConfig.sessionKey)!!
        val bad = kotlinx.serialization.json.Json.parseToJsonElement(raw).let { e ->
            kotlinx.serialization.json.JsonObject(
                (e as kotlinx.serialization.json.JsonObject) + ("engine" to kotlinx.serialization.json.JsonPrimitive("garbage")),
            )
        }
        kv.setItem(StoreConfig.sessionKey, bad.toString())
        val b = H(kv = kv)
        assertNull(b.sm.try_resume())
        assertTrue(b.logs.any { it["ev"] == "resume_rejected" && it["reason"] == "engine_state_invalid" })
        assertNull(kv.getItem(StoreConfig.sessionKey))
        assertEquals(SessionPhase.IDLE, b.sm.get_phase())
    }

    @Test
    fun resume_real_gps_run_restarts_gps_paused_and_keeps_milestone_flags() {
        val kv = MemoryKV()
        val a = H(kv = kv)
        a.startReal(a.game(durationMin = 4))
        a.drive(150.0, speed = 2.0) // qua nửa chặng (120 s)
        val spokenHalf = a.sp.spoken.count { it.contains(a.i18n.spoken_min(2.0)) }
        assertEquals(1, spokenHalf)
        a.sm.persist_now()
        val before = a.view()

        val b = H(kv = kv)
        b.clock = a.clock + 5 * 60_000
        val snap = b.sm.try_resume()!!
        assertEquals(SessionStatus.PAUSED, snap.status)
        assertEquals(SessionPhase.PAUSED, b.sm.get_phase())
        assertEquals(PauseReason.USER, b.view().pauseReason)
        assertFalse(b.sm.is_mock())
        assertEquals(1, b.fake.watches, "GPS thật được bật lại")
        assertEquals(GpsStatus.WAITING, b.view().gps)
        assertEquals(before.distanceM, b.view().distanceM, 1e-9)
        assertEquals(before.track.size, b.view().track.size)
        assertEquals(before.game, b.view().game)
        // tiếp tục ở chỗ khác (đã đi bộ lúc app chết): đoạn nhảy không được cộng
        b.pos = destination_point(a.pos, 90.0, 500.0)
        b.sm.resume_running()
        b.drive(2.0)
        assertTrue(b.view().distanceM - before.distanceM < 5, "nhảy 500 m sau khôi phục không được tính")
        b.drive(60.0, speed = 2.0)
        assertTrue(b.sp.spoken.none { it.contains(b.i18n.spoken_min(2.0)) && it != b.i18n.t(StrKey.vOneMinute) }, "không đọc lại nửa chặng")
        assertEquals(1, b.sp.spoken.count { it == b.i18n.t(StrKey.vOneMinute) })
    }

    @Test
    fun resume_snapshot_without_game_uses_defaults() {
        val kv = MemoryKV()
        val a = H(kv = kv)
        a.sm.start_session(mock = true, mockStart = center, game = a.game())
        a.sm.begin_run()
        a.drive(3.0)
        a.sm.persist_now()
        val e = kotlinx.serialization.json.Json.parseToJsonElement(kv.getItem(StoreConfig.sessionKey)!!) as kotlinx.serialization.json.JsonObject
        kv.setItem(StoreConfig.sessionKey, kotlinx.serialization.json.JsonObject(e - "game" - "stats" - "rewards").toString())
        val b = H(kv = kv)
        b.clock = a.clock
        assertNotNull(b.sm.try_resume())
        assertEquals(default_game(), b.view().game)
        assertTrue(b.sm.is_mock())
        assertEquals(GpsStatus.MOCK, b.view().gps)
        b.sm.discard_saved()
        assertNull(kv.getItem(StoreConfig.sessionKey))
    }

    // ------------------------------------------------------------ giao diện / ngôn ngữ
    @Test
    fun threat_levels_and_nearest_follow_horde() {
        val h = H(hordeSize = 3, seed = 3)
        h.startReal(h.game(horde = 3))
        assertEquals(ThreatLevel.NONE, h.view().threat)
        assertNull(h.view().nearest)
        val seen = LinkedHashSet<ThreatLevel>()
        var t = 0
        while (h.sm.get_phase() == SessionPhase.RUNNING && t < 600) {
            h.drive(1.0)
            seen.add(h.view().threat)
            val n = h.view().nearest
            if (n != null) {
                val min = h.view().zombies.minOf { haversine_distance(h.view().fix!!.pos(), it.pos) }
                assertEquals(min, n.distanceM, 1e-6)
                assertTrue(n.compass in 0..7 && n.relDeg >= -180 && n.relDeg <= 180)
            }
            t++
        }
        assertEquals(SessionPhase.ENDED, h.sm.get_phase())
        assertEquals(ThreatLevel.CAUGHT, h.view().threat)
        assertTrue(seen.containsAll(listOf(ThreatLevel.WARNING, ThreatLevel.APPROACH, ThreatLevel.DANGER)), seen.toString())
        assertTrue(h.view().result!!.stats!!.zombiesSeen >= 1)
    }

    @Test
    fun voice_follows_language_switch_mid_run() {
        val i18n = I18n(Lang.VI)
        val h = H(i18n = i18n)
        h.startReal()
        assertEquals(I18n(Lang.VI).t(StrKey.vStart), h.sp.spoken.first())
        i18n.set_lang(Lang.JA)
        h.sp.finish()
        h.sm.pause_session()
        h.sp.finish()
        assertEquals(I18n(Lang.JA).t(StrKey.vPause), h.sp.spoken.last())
        assertEquals(I18n(Lang.JA).t(StrKey.vPause), h.view().lastMessage)
        i18n.set_lang(Lang.EN)
        h.sm.resume_running()
        assertEquals(I18n(Lang.EN).t(StrKey.vResume), h.sp.spoken.last())
    }

    @Test
    fun mock_session_start_message_and_event_mode_mock_step() {
        val h = H(source = null, mode = LoopMode.EVENT)
        h.sm.start_session(mock = true, mockStart = center, game = h.game())
        h.sm.begin_run()
        assertEquals(h.i18n.t(StrKey.vStartMock), h.sp.spoken.first())
        h.sm.mock_set_speed(4.0)
        h.sm.mock_move_to(destination_point(center, 90.0, 100.0))
        repeat(10) {
            h.clock += 1000
            h.sm.tick()
        }
        assertTrue(h.view().distanceM in 30.0..45.0, "${h.view().distanceM}")
        assertTrue(h.view().elapsedS in 9.0..10.5)
    }
}
