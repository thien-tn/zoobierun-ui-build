package com.thientn.zombierun.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Port của tests/integration.mock_gps.test.ts (gps_tracker → session_manager → zombie_engine → audio_coach → store), cộng test LoopMode.EVENT. */
class SessionManagerTest {
    private val grid = ZombieFixtures.grid()
    private val center = ZombieFixtures.center()
    private val dt = ZombieEngineConfig.sim.tickMs / 1000.0
    private val t0 = 1_796_713_200_000L // Date.UTC(2026, 11, 8, 7, 0, 0)
    private var clock = t0
    private val now = { clock }
    private val engine = ZombieEngine()
    private val audio = AudioCoach(ManualScheduler())
    private val fiveMin = 5 * 60.0

    /** Bộ nói giả: ghi lại câu đã đọc, phát hiện chồng tiếng (speak khi câu trước chưa xong và không cancel). */
    private class FakeSpeech : SpeechBackend {
        val spoken = ArrayList<String>()
        var active: SpeechUtteranceLike? = null
        var overlaps = 0
        override fun speak(u: SpeechUtteranceLike) {
            if (active != null) overlaps++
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

    private lateinit var sm: SessionManager
    private lateinit var store: Store

    @BeforeTest
    fun setup() {
        clock = t0
    }

    private fun boot(
        kv: KV,
        sp: FakeSpeech,
        seed: Int,
        hordeSize: Int? = null,
        mode: LoopMode = LoopMode.MANUAL,
        events: MutableList<SessionEvent>? = null,
    ) {
        store = Store(kv, now)
        audio.init_audio(sp, now)
        sm = SessionManager(
            engine = engine,
            audio = audio,
            store = store,
            i18n = I18n(),
            now = now,
            loadArea = { LoadOutcome(ok = true, offline = false) },
            scope = CoroutineScope(Dispatchers.Unconfined),
            cfg = SessionConfig(loopMode = mode),
            engineOpts = EngineOverrides(rng = ZombieMulberry32(seed), graph = grid, hordeSize = hordeSize),
            onEvent = events?.let { l -> { e: SessionEvent -> l.add(e) } },
        )
    }

    private fun jog(autoPause: Boolean = false) = GameSettings(PresetId.JOG, Difficulty.NORMAL, 15, 4.5, 5, autoPause)

    private class Noise(val dLat: Double = 0.0, val acc: Double = 5.0)

    /** Chạy mô phỏng durS giây; mỗi giây đưa 1 mẫu GPS từ posFn; mỗi tick cho bộ nói đọc xong câu hiện tại. */
    private fun drive(durS: Double, sp: FakeSpeech, noise: ((Double) -> Noise)? = null, posFn: (Double, LatLng) -> LatLng) {
        var cur = sm.get_view().fix?.pos() ?: center
        var lastFeed = -1.0
        var t = dt
        while (t <= durS + 1e-9) {
            clock += (dt * 1000).toLong()
            if (floor(t) != lastFeed) {
                lastFeed = floor(t)
                cur = posFn(t, cur)
                val n = noise?.invoke(t) ?: Noise()
                sm.ingest_raw(RawFix(cur.lat + n.dLat, cur.lng, n.acc, clock, null, null))
            }
            sm.sim_tick(dt)
            sp.finish()
            val ph = sm.get_view().phase
            if (ph != SessionPhase.RUNNING && ph != SessionPhase.PAUSED) break
            t += dt
        }
    }

    @Test
    fun arming_nothing_runs_until_begin_run() {
        val sp = FakeSpeech()
        boot(MemoryKV(), sp, 7)
        sm.start_session(mock = true, mockStart = center, game = GameSettings(PresetId.CUSTOM, null, 5, 4.5, 10, false))
        assertEquals(SessionPhase.ARMING, sm.get_view().phase)
        assertTrue(sm.gps_ready())
        repeat(60) { sm.sim_tick(dt) }
        assertEquals(0.0, sm.get_view().elapsedS)
        assertEquals(0, sm.get_view().pending.size + sm.get_view().zombies.size)
        sm.begin_run()
        assertEquals(SessionPhase.RUNNING, sm.get_view().phase)
        assertEquals(600.0, sm.get_view().durationS)
        drive(30.0, sp) { _, c -> c }
        assertTrue(sm.get_view().elapsedS > 29)
        assertTrue(sm.get_view().pending.size + sm.get_view().zombies.size > 0)
    }

    @Test
    fun auto_pause_when_still_then_resumes_when_moving() {
        val sp = FakeSpeech()
        val events = ArrayList<SessionEvent>()
        boot(MemoryKV(), sp, 7, events = events)
        sm.start_session(mock = true, mockStart = center, game = jog(autoPause = true))
        sm.begin_run()
        drive(RunConfig().autoPauseAfterS + 3, sp) { _, c -> c }
        assertEquals(SessionPhase.PAUSED, sm.get_view().phase)
        assertEquals(PauseReason.AUTO, sm.get_view().pauseReason)
        val frozen = sm.get_view().elapsedS
        drive(120.0, sp) { _, c -> c } // đứng yên lâu: vẫn tạm dừng, không bị bắt
        assertEquals(SessionPhase.PAUSED, sm.get_view().phase)
        assertEquals(frozen, sm.get_view().elapsedS)
        drive(8.0, sp) { _, c -> destination_point(c, 0.0, 3.0) }
        assertEquals(SessionPhase.RUNNING, sm.get_view().phase)
        assertTrue(sp.spoken.any { it.contains("Tự tạm dừng") })
        assertTrue(events.contains(SessionEvent.AutoPause))
        assertTrue(events.contains(SessionEvent.AutoResume))
    }

    @Test
    fun stationary_runner_warned_spawned_caught_run_saved_no_overlap() {
        val sp = FakeSpeech()
        val kv = MemoryKV()
        boot(kv, sp, 7)
        sm.start_session(mock = true, mockStart = center)
        sm.begin_run()
        drive(fiveMin, sp) { _, c -> c }

        val v = sm.get_view()
        assertEquals(SessionPhase.ENDED, v.phase)
        assertEquals(RunResult.CAUGHT, v.result?.result)
        assertEquals(ThreatLevel.CAUGHT, v.threat)
        assertTrue(v.result!!.durationS < fiveMin)

        val iWarn = sp.spoken.indexOfFirst { it.startsWith("Chú ý! Có ngã đường") }
        val iSpawn = sp.spoken.indexOfFirst { it.startsWith("Zombie xuất hiện") }
        assertTrue(iWarn >= 0)
        assertTrue(iSpawn > iWarn)
        assertTrue(sp.spoken.any { it.startsWith("Nguy hiểm!") || it.startsWith("Tăng tốc") })
        assertTrue(sp.spoken.last().contains("bị zombie bắt"))
        assertEquals(0, sp.overlaps)

        val runs = store.list_runs()
        assertEquals(1, runs.size)
        assertEquals(RunResult.CAUGHT, runs[0].result)
        assertTrue(runs[0].stats!!.zombiesSeen > 0)
        assertEquals(PresetId.JOG, runs[0].game!!.preset)
        assertNull(store.load_session()) // phiên đã đóng thì không còn snapshot
    }

    @Test
    fun runner_fleeing_at_4_mps_survives() {
        val sp = FakeSpeech()
        boot(MemoryKV(), sp, 11, hordeSize = 3)
        sm.start_session(mock = true, mockStart = center)
        sm.begin_run()
        var truePath = 0.0
        var heading = 0.0
        drive(fiveMin + 1, sp) { _, cur ->
            val v = sm.get_view()
            val threats = v.zombies.map { it.pos } + v.pending.map { it.pos }
            if (threats.isNotEmpty()) {
                var nearest = threats[0]
                for (p in threats) if (haversine_distance(cur, p) < haversine_distance(cur, nearest)) nearest = p
                val want = bearing(nearest, cur)
                val diff = ((want - heading + 540) % 360) - 180
                heading = (heading + max(-30.0, min(30.0, diff)) + 360) % 360
            }
            val next = destination_point(cur, heading, 4.0)
            truePath += haversine_distance(cur, next)
            next
        }
        val v = sm.get_view()
        assertEquals(RunResult.SURVIVED, v.result?.result)
        assertTrue(v.result!!.durationS >= fiveMin)
        // quãng đường đo được bám quãng đường thật của tuyến giả lập (làm mượt cắt góc khi đổi hướng)
        assertTrue(v.result!!.distanceM > truePath * 0.75)
        assertTrue(v.result!!.distanceM <= truePath * 1.02)
        assertTrue(sp.spoken.last().contains("sống sót"))
        assertTrue(sp.spoken.any { it.startsWith("Còn một phút") })
        val rec = v.result!!
        assertTrue(rec.route!!.size > 10)
        assertTrue(rec.route!!.size <= StoreConfig.routeMaxPoints)
        assertTrue(rec.stats!!.maxSpeedMps > 3)
        assertEquals(0, sp.overlaps)
    }

    @Test
    fun crash_mid_run_restores_paused_then_continues() {
        val sp = FakeSpeech()
        val kv = MemoryKV()
        boot(kv, sp, 3)
        sm.start_session(mock = true, mockStart = center)
        sm.begin_run()
        drive(40.0, sp) { _, c -> destination_point(c, 0.0, 2.0) }
        sm.persist_now()
        val before = sm.get_view()
        assertEquals(SessionPhase.RUNNING, before.phase)
        assertTrue(before.zombies.size + before.pending.size > 0)

        // "crash": khởi động lại toàn bộ với cùng bộ nhớ
        val sp2 = FakeSpeech()
        clock += 30_000
        boot(kv, sp2, 99)
        assertNotNull(sm.try_resume())
        val after = sm.get_view()
        assertEquals(SessionPhase.PAUSED, after.phase)
        assertClose(before.elapsedS, after.elapsedS, "elapsedS")
        assertClose(before.distanceM, after.distanceM, "distanceM")
        assertEquals(before.zombies.map { it.id }, after.zombies.map { it.id })
        assertEquals(before.pending.map { it.id }, after.pending.map { it.id })

        sm.resume_running()
        drive(10.0, sp2) { _, c -> destination_point(c, 0.0, 2.0) }
        assertTrue(sm.get_view().elapsedS > before.elapsedS + 9)
    }

    @Test
    fun expired_snapshot_is_not_resumed() {
        val sp = FakeSpeech()
        val kv = MemoryKV()
        boot(kv, sp, 5)
        sm.start_session(mock = true, mockStart = center)
        sm.begin_run()
        drive(10.0, sp) { _, c -> c }
        sm.persist_now()
        clock += ((StoreConfig.resumeMaxAgeMin + 1) * 60_000).toLong()
        boot(kv, FakeSpeech(), 5)
        assertNull(sm.try_resume())
        assertNull(store.load_session())
    }

    @Test
    fun gps_jitter_and_bad_samples_do_not_inflate_distance() {
        val sp = FakeSpeech()
        boot(MemoryKV(), sp, 21, hordeSize = 1)
        sm.start_session(mock = true, mockStart = center)
        sm.begin_run()
        val rnd = ZombieMulberry32(42)
        val m2d = 1 / 111_320.0
        drive(60.0, sp, noise = { t ->
            when {
                floor(t).toInt() % 17 == 0 -> Noise(dLat = 300 * m2d, acc = 10.0) // nhảy 300 m
                floor(t).toInt() % 11 == 0 -> Noise(acc = 80.0) // accuracy kém
                else -> Noise(dLat = (rnd() - 0.5) * 6 * m2d, acc = 6.0) // rung ±3 m
            }
        }) { _, c -> c }
        val v = sm.get_view()
        assertEquals(SessionPhase.RUNNING, v.phase)
        // raw jitter cộng dồn sẽ > 100 m; sau lọc phải nhỏ
        assertTrue(v.distanceM < 40)
    }

    // ---------------------------------------------------------------- LoopMode.EVENT (kế hoạch pin)

    @Test
    fun event_mode_steps_on_each_fix_and_on_tick_when_gps_is_silent() {
        val sp = FakeSpeech()
        boot(MemoryKV(), sp, 7, mode = LoopMode.EVENT)
        sm.start_session(mock = false, game = jog())
        // Chưa có nguồn vị trí: UNSUPPORTED, nhưng mẫu đưa tay vẫn qua bộ lọc
        assertEquals(GpsStatus.UNSUPPORTED, sm.get_view().gps)
        sm.on_fix(RawFix(center.lat, center.lng, 5.0, clock))
        assertEquals(SessionPhase.ARMING, sm.get_view().phase)
        sm.begin_run()
        for (i in 1..20) {
            clock += 1000
            sm.on_fix(RawFix(center.lat, center.lng, 5.0, clock))
            sm.tick(clock) // cùng thời điểm với mẫu: không chạy thêm bước 0 s
            sp.finish()
        }
        assertClose(20.0, sm.get_view().elapsedS, "elapsedS sau 20 mẫu 1 Hz")
        // Mất GPS: tick ~1 Hz vẫn chạy mô phỏng
        for (i in 1..10) {
            clock += 1000
            sm.tick(clock)
            sp.finish()
        }
        assertClose(30.0, sm.get_view().elapsedS, "elapsedS khi chỉ có tick")
        // Khoảng trống dài bị chặn ở maxDtS như bản TS
        clock += 10_000
        sm.tick(clock)
        assertClose(32.0, sm.get_view().elapsedS, "dt bị chặn")
        assertTrue(sm.get_view().pending.size + sm.get_view().zombies.size > 0)
    }

    @Test
    fun event_mode_mock_gps_moves_once_per_second() {
        val sp = FakeSpeech()
        boot(MemoryKV(), sp, 7, mode = LoopMode.EVENT)
        sm.start_session(mock = true, mockStart = center, game = jog())
        sm.mock_set_speed(4.0)
        sm.mock_move_to(destination_point(center, 90.0, 500.0))
        sm.begin_run()
        for (i in 1..60) {
            clock += 500 // tick 2 Hz: Mock GPS vẫn chỉ bước mỗi 1 s
            sm.tick(clock)
            sp.finish()
        }
        val v = sm.get_view()
        assertClose(30.0, v.elapsedS, "elapsedS")
        assertTrue(v.distanceM in 100.0..125.0, "quãng đường ${v.distanceM}")
        assertEquals(GpsStatus.MOCK, v.gps)
        val rec = sm.end_session(RunResult.ABORTED)!!
        assertEquals(RunResult.ABORTED, rec.result)
        assertEquals(js_round(v.distanceM), rec.distanceM)
        assertEquals(GpsStatus.IDLE, sm.get_view().gps)
        // Đã kết thúc: tick không làm gì
        clock += 5000
        sm.tick(clock)
        assertClose(30.0, sm.get_view().elapsedS, "elapsedS sau khi kết thúc")
    }

    @Test
    fun manual_pause_skips_distance_moved_while_paused() {
        val sp = FakeSpeech()
        boot(MemoryKV(), sp, 7, hordeSize = 1)
        sm.start_session(mock = true, mockStart = center, game = jog())
        sm.begin_run()
        drive(10.0, sp) { _, c -> destination_point(c, 0.0, 2.5) }
        val d0 = sm.get_view().distanceM
        sm.pause_session()
        assertEquals(PauseReason.USER, sm.get_view().pauseReason)
        drive(10.0, sp) { _, c -> destination_point(c, 0.0, 2.5) } // đi bộ qua đường lúc tạm dừng
        assertEquals(d0, sm.get_view().distanceM)
        sm.resume_running()
        drive(1.0, sp) { _, c -> c }
        assertEquals(d0, sm.get_view().distanceM) // mẫu đầu sau khi chạy lại chỉ đặt điểm neo
        assertTrue(sp.spoken.any { it == I18n().t(StrKey.vPause) })
    }

    @Test
    fun downsample_keeps_ends_and_cap() {
        val pts = (0 until 1000).map { TrackPoint(it.toDouble(), 0.0, it.toLong()) }
        val r = downsample(pts, 300)
        assertEquals(300, r.size)
        assertEquals(listOf(0.0, 0.0), r.first())
        assertEquals(listOf(999.0, 0.0), r.last())
        assertEquals(5, downsample(pts.take(5), 300).size)
    }
}
