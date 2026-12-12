package com.thientn.zombierun.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Các sửa lỗi sau đợt rà soát mã: backoff tải ô đường, lưu phiên an toàn, try_resume, EXP + snapshot. */
class AuditFixesTest {
    private val center = ZombieFixtures.center()
    private val grid = ZombieFixtures.grid()
    private val dt = ZombieEngineConfig.sim.tickMs / 1000.0

    // ------------------------------------------------------------ 1. backoff tải ô đường
    @Test
    fun failed_cell_waits_for_backoff_then_retries_and_resets_on_success() = runTest {
        var now = 1_000L
        var calls = 0
        var body: String? = null // null = lỗi mạng
        val net = RoadNetwork(scope = backgroundScope)
        net.init_road_network({
            calls++
            val b = body ?: throw RuntimeException("down")
            OverpassResponse(true, 200) { b }
        })
        net.retryNow = { now }
        val c = LatLng(21.035, 105.855)
        assertEquals(LoadOutcome(ok = false, offline = true), net.load_area(c))
        val perRound = calls
        assertTrue(perRound >= 1)
        // Trong 5 s đầu: không gọi lại, vẫn báo lỗi như ô tải hỏng (ok = false, offline giữ nguyên).
        now += 4_999
        assertEquals(LoadOutcome(ok = false, offline = true), net.load_area(c))
        assertEquals(perRound, calls)
        now += 1
        assertEquals(LoadOutcome(ok = false, offline = true), net.load_area(c))
        assertEquals(2 * perRound, calls)
        // Lần lỗi thứ hai: chờ 10 s.
        now += 9_999
        net.load_area(c)
        assertEquals(2 * perRound, calls)
        now += 1
        net.load_area(c)
        assertEquals(3 * perRound, calls)
        // Nhiều lần lỗi liên tiếp: chờ tối đa retryMaxMs.
        repeat(6) {
            now += RoadNetworkConfig.road.retryMaxMs
            net.load_area(c)
        }
        assertEquals(9 * perRound, calls)
        now += RoadNetworkConfig.road.retryMaxMs - 1
        net.load_area(c)
        assertEquals(9 * perRound, calls)
        // Mạng có lại: hết hạn chờ thì tải được, bản ghi lỗi bị xoá.
        body = "{\"elements\":[]}"
        now += 1
        assertEquals(LoadOutcome(ok = true, offline = false), net.load_area(c))
        assertEquals(10 * perRound, calls)
        net.load_area(c)
        assertEquals(10 * perRound, calls) // đã có trong cache
    }

    @Test
    fun remark_cell_in_backoff_reports_not_ok_but_not_offline_and_no_clock_means_no_backoff() = runTest {
        var now = 0L
        var calls = 0
        val remark = "{\"elements\":[],\"remark\":\"runtime error: Query timed out\"}"
        val net = RoadNetwork(scope = backgroundScope)
        net.init_road_network({ calls++; OverpassResponse(true, 200) { remark } })
        val c = LatLng(21.035, 105.855)
        // Không đặt retryNow: như cũ, mỗi lần load_area đều thử lại.
        net.load_area(c)
        val perRound = calls
        net.load_area(c)
        assertEquals(2 * perRound, calls)
        net.retryNow = { now }
        net.load_area(c) // ghi nhận lỗi
        assertEquals(3 * perRound, calls)
        now += 1_000
        assertEquals(LoadOutcome(ok = false, offline = false), net.load_area(c))
        assertEquals(3 * perRound, calls)
        // init lại (phiên tải mới): quên các lần lỗi.
        net.init_road_network({ calls++; OverpassResponse(true, 200) { "{\"elements\":[]}" } })
        assertEquals(LoadOutcome(ok = true, offline = false), net.load_area(c))
    }

    // ------------------------------------------------------------ 2. lưu phiên an toàn
    private class FlakyKV(var failGet: Boolean = false, var failSet: Boolean = false) : KV {
        val m = MemoryKV()
        override fun getItem(k: String): String? = if (failGet) throw IllegalStateException("io") else m.getItem(k)
        override fun setItem(k: String, v: String) = if (failSet) throw IllegalStateException("quota") else m.setItem(k, v)
        override fun removeItem(k: String) = m.removeItem(k)
    }

    private fun run(id: String) = RunRecord(id, 0, 1, 1.0, 1.0, 1.0, RunResult.SURVIVED, false)

    @Test
    fun append_run_does_not_overwrite_history_when_read_fails() {
        val kv = FlakyKV()
        val store = Store(kv) { 0L }
        assertTrue(store.append_run(run("a")))
        assertTrue(store.append_run(run("b")))
        kv.failGet = true
        assertFalse(store.append_run(run("c")))
        kv.failGet = false
        assertEquals(listOf("b", "a"), store.list_runs().map { it.id })
        kv.failSet = true
        assertFalse(store.append_run(run("d")))
        kv.failSet = false
        assertEquals(listOf("b", "a"), store.list_runs().map { it.id })
    }

    @Test
    fun wallet_is_not_overwritten_when_unreadable() {
        val kv = FlakyKV()
        val store = Store(kv) { 0L }
        store.write_exp_wallet(40)
        kv.failGet = true
        assertEquals(0, store.read_exp_wallet())
        kv.failGet = false
        store.write_exp_wallet(1) // 0 (đọc lỗi) + 1: không được ghi đè 40
        assertEquals("40", kv.m.getItem(RewardsConfig.walletKey))
        assertEquals(40, store.read_exp_wallet())
        store.write_exp_wallet(41) // đọc được lại: ghi bình thường
        assertEquals(41, store.read_exp_wallet())
        // Giá trị rác: giữ bản gốc dưới khoá sao lưu rồi mới ghi.
        kv.m.setItem(RewardsConfig.walletKey, "rác")
        assertEquals(0, store.read_exp_wallet())
        store.write_exp_wallet(2)
        assertEquals("rác", kv.m.getItem(RewardsConfig.walletKey + Store.CORRUPT_SUFFIX))
        assertEquals(2, store.read_exp_wallet())
    }

    // ------------------------------------------------------------ SessionManager
    private inner class H(val kv: KV = MemoryKV(), rewards: Boolean = true) {
        var clock = 1_796_713_200_000L
        val logs = ArrayList<Map<String, Any?>>()
        val store = Store(kv) { clock }
        val sm = SessionManager(
            engine = ZombieEngine(),
            audio = AudioCoach(ManualScheduler()).also { a -> a.init_audio(null, { clock }) },
            store = store,
            i18n = I18n(),
            now = { clock },
            loadArea = null,
            scope = CoroutineScope(Dispatchers.Unconfined),
            cfg = SessionConfig(loopMode = LoopMode.MANUAL, rewards = rewards),
            engineOpts = EngineOverrides(rng = ZombieMulberry32(7), graph = grid, hordeSize = 0),
            onLog = { logs.add(it) },
        )
        var pos = center

        fun start() {
            sm.start_session(mock = false, game = GameSettings(PresetId.CUSTOM, Difficulty.NORMAL, 0, 4.5, 30, false))
            feed()
            sm.begin_run()
        }

        fun feed() {
            sm.ingest_raw(RawFix(pos.lat, pos.lng, 5.0, clock, null, null))
        }

        fun drive(durS: Double, speed: Double = 0.0) {
            var t = 0.0
            while (t < durS - 1e-9) {
                t += dt
                clock += 500
                if (t == floor(t)) {
                    if (speed > 0) pos = destination_point(pos, 0.0, speed)
                    feed()
                }
                sm.sim_tick(dt)
            }
        }
    }

    @Test
    fun end_session_keeps_snapshot_when_history_write_fails_and_archive_does_not_duplicate() {
        val kv = FlakyKV()
        val h = H(kv)
        h.start()
        h.drive(20.0, speed = 3.0)
        assertNotNull(h.store.load_session())
        kv.failSet = true
        val rec = h.sm.end_session(RunResult.ABORTED)!!
        kv.failSet = false
        assertTrue(h.store.list_runs().isEmpty())
        val kept = h.store.load_session()
        assertNotNull(kept, "ghi lịch sử lỗi: snapshot phải còn để lưu lại sau")
        assertTrue(h.logs.any { it["ev"] == "run_save_failed" })
        // Lần mở app sau: đưa snapshot vào lịch sử đúng một lần.
        assertTrue(archive_snapshot(h.store, kept))
        assertFalse(archive_snapshot(h.store, kept))
        assertEquals(listOf(rec.id), h.store.list_runs().map { it.id })
        // Ghi được: snapshot bị xoá như trước.
        val h2 = H()
        h2.start()
        h2.drive(5.0)
        h2.sm.end_session(RunResult.ABORTED)
        assertNull(h2.store.load_session())
        assertEquals(1, h2.store.list_runs().size)
    }

    // ------------------------------------------------------------ 3. try_resume
    @Test
    fun try_resume_is_noop_while_a_session_is_active() {
        val h = H()
        h.start()
        h.drive(10.0, speed = 3.0)
        val before = h.sm.get_view()
        assertNull(h.sm.try_resume())
        assertEquals(SessionPhase.RUNNING, h.sm.get_phase())
        assertEquals(before.elapsedS, h.sm.get_view().elapsedS)
        assertNotNull(h.store.load_session(), "snapshot của phiên đang chạy không bị đụng tới")
        h.sm.pause_session()
        assertNull(h.sm.try_resume())
        assertEquals(SessionPhase.PAUSED, h.sm.get_phase())
        // Sau khi kết thúc (ENDED) / về IDLE: không còn snapshot → null.
        h.sm.end_session(RunResult.ABORTED)
        assertNull(h.sm.try_resume())
        // ARMING cũng không khôi phục.
        val a = H()
        a.start()
        a.drive(5.0)
        val b = H(a.kv)
        b.sm.start_session(mock = false)
        assertNull(b.sm.try_resume())
        assertEquals(SessionPhase.ARMING, b.sm.get_phase())
    }

    @Test
    fun try_resume_clamps_corrupt_close_calls() {
        for (bad in listOf(-5, Int.MAX_VALUE)) {
            val a = H()
            a.start()
            a.drive(10.0, speed = 3.0)
            val snap = a.store.load_session()!!
            a.store.save_session(snap.copy(stats = RunStats(bad, 1, 2.0)))
            val b = H(a.kv)
            assertNotNull(b.sm.try_resume(), "closeCalls=$bad")
            assertEquals(SessionPhase.PAUSED, b.sm.get_phase())
            val rec = b.sm.end_session(RunResult.ABORTED)!!
            assertEquals(if (bad < 0) 0 else 10_000, rec.stats!!.closeCalls)
        }
    }

    // ------------------------------------------------------------ 4. EXP + snapshot
    @Test
    fun exp_gain_persists_snapshot_together_with_wallet() {
        val h = H()
        h.start()
        var exp = 0
        // Đi tới khi vừa được EXP, giữa hai lần lưu định kỳ.
        while (exp == 0) {
            h.drive(1.0, speed = 3.0)
            exp = h.sm.get_view().rewards.runExp
        }
        assertEquals(exp, h.store.read_exp_wallet())
        val snap = h.store.load_session()!!
        assertEquals(exp, snap.rewards!!.runExp, "snapshot phải có EXP vừa ghi vào ví")
        // App chết ngay lúc này rồi khôi phục: đi tiếp không được cộng lại EXP cũ.
        val b = H(h.kv)
        assertNotNull(b.sm.try_resume())
        assertEquals(exp, b.sm.get_view().rewards.runExp)
        assertEquals(exp, b.sm.get_wallet())
    }
}
