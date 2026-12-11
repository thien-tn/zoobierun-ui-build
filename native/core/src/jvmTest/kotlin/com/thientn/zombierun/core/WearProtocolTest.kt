package com.thientn.zombierun.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WearProtocolTest {
    private val me = LatLng(21.0285, 105.8542)

    private fun view(
        heading: Double?,
        zombies: List<Zombie>,
        threat: ThreatLevel = ThreatLevel.NONE,
        rewards: RewardsView = RewardsView.EMPTY,
    ) = SessionView(
        phase = SessionPhase.RUNNING, pauseReason = null, mock = false, game = default_game(), gps = GpsStatus.OK,
        rawAccuracy = 5.0, elapsedS = 61.4, remainingS = 238.6, durationS = 300.0, distanceM = 250.2,
        speedMps = 3.0, avgSpeedMps = 2.5,
        fix = SmoothedFix(me.lat, me.lng, 5.0, 0L, 3.0, heading),
        track = emptyList(), zombies = zombies, pending = emptyList(), nearest = null, threat = threat,
        lastMessage = null, result = null, roadOffline = false, rewards = rewards,
    )

    private fun z(id: String, bearingDeg: Double, distM: Double) =
        Zombie(id, ZombieKind.WALKER, destination_point(me, bearingDeg, distM), emptyList(), true, 0.0)

    @Test
    fun blipsAreRelativeToHeadingSortedAndRangeLimited() {
        val s = watch_state_from_view(view(90.0, listOf(z("a", 180.0, 120.0), z("b", 90.0, 30.0), z("c", 0.0, 900.0))), Lang.VI)
        assertEquals(2, s.zs.size)
        assertEquals(30, s.zs[0].d)
        assertEquals(0, s.zs[0].b) // ngay phía trước
        assertEquals(90, s.zs[1].b) // phía nam khi đang chạy hướng đông = bên phải
        assertTrue(s.hd)
        assertEquals(400, s.pace)
        assertEquals(61, s.el)
    }

    @Test
    fun withoutHeadingBlipsUseNorth() {
        val s = watch_state_from_view(view(null, listOf(z("a", 270.0, 50.0))), Lang.EN)
        assertFalse(s.hd)
        assertEquals(270, s.zs.single().b)
    }

    @Test
    fun roundTripAndCompact() {
        val s = watch_state_from_view(view(10.0, List(8) { z("z$it", it * 40.0, 20.0 + it * 25) }), Lang.JA)
        val bytes = encode_watch_state(s)
        assertTrue(bytes.size < 400, "size ${bytes.size}")
        assertEquals(s, decode_watch_state(bytes))
        assertNull(decode_watch_state("nope".encodeToByteArray()))
        val e = WatchEvent("danger", "Zombie 40 m phía sau")
        assertEquals(e, decode_watch_event(encode_watch_event(e)))
        assertNotNull(WatchCommand.from_id("pause"))
    }

    @Test
    fun throttle() {
        val a = watch_state_from_view(view(0.0, emptyList()), Lang.VI)
        assertTrue(should_send_watch_state(null, a, 0, 0))
        val b = a.copy(el = a.el + 1)
        assertFalse(should_send_watch_state(a, b, 0, 2_000))
        assertTrue(should_send_watch_state(a, b, 0, 3_000))
        assertTrue(should_send_watch_state(a, b.copy(th = "danger"), 0, 100))
        val c = b.copy(th = "approach")
        assertTrue(should_send_watch_state(c, c.copy(nd = 50), 0, 1_000))
        assertFalse(should_send_watch_state(a, a, 0, 9_000))
    }

    private fun rec(id: String, startedAt: Long) = RunRecord(
        id = id, startedAt = startedAt, endedAt = startedAt + 300_000, distanceM = 812.0, durationS = 300.0,
        avgSpeedMps = 2.7, result = RunResult.SURVIVED, mock = false, game = default_game(),
        stats = RunStats(closeCalls = 2, zombiesSeen = 5, maxSpeedMps = 4.1),
        route = listOf(listOf(21.0, 105.8), listOf(21.001, 105.801)),
    )

    @Test
    fun runRecordPathAndRoundTrip() {
        val r = rec("run-mabc12", 1_700_000_000_000)
        assertEquals("/zr/run/run-mabc12", run_record_path(r.id))
        assertEquals(r.id, run_id_from_path(run_record_path(r.id)))
        assertNull(run_id_from_path("/zr/run/"))
        assertNull(run_id_from_path("/zr/state"))
        assertNull(run_id_from_path("/zr/run/a/b"))
        val bytes = encode_run_record(r)
        assertEquals(r, decode_run_record(bytes))
        // Cùng định dạng với Store (append_run + list_runs đọc lại được).
        val store = Store(MemoryKV()) { 0L }
        store.append_run(decode_run_record(bytes)!!)
        assertEquals(listOf(r), store.list_runs())
        assertNull(decode_run_record("{}".encodeToByteArray()))
        assertNull(decode_run_record("nope".encodeToByteArray()))
        // Bản ghi tối thiểu (không game/stats/route) vẫn nhận.
        val bare = r.copy(game = null, stats = null, route = null)
        assertEquals(bare, decode_run_record(encode_run_record(bare)))
    }

    @Test
    fun runImportPlan() {
        val a = rec("a", 3_000)
        val b = rec("b", 2_000)
        val existing = listOf(a, b)
        assertEquals(RunImport.SKIP, plan_run_import(existing, a.copy(distanceM = 1.0)).action)
        val newest = rec("n", 4_000)
        assertEquals(RunImportPlan(RunImport.PREPEND, listOf(newest, a, b)), plan_run_import(existing, newest))
        assertEquals(RunImport.PREPEND, plan_run_import(emptyList(), newest).action)
        val mid = rec("m", 2_500)
        assertEquals(RunImportPlan(RunImport.REBUILD, listOf(a, mid, b)), plan_run_import(existing, mid))
        // Lịch sử đầy: phiên cũ hơn mọi phiên bị bỏ qua; phiên ở giữa đẩy phiên cũ nhất ra.
        assertEquals(RunImport.SKIP, plan_run_import(existing, rec("old", 1_000), max = 2).action)
        assertEquals(listOf(a, mid), plan_run_import(existing, mid, max = 2).merged)
    }

    @Test
    fun watchStartPlanFollowsModeAndPhoneReach() {
        assertEquals(WatchStartPlan.PAIRED, plan_watch_start(WatchRunMode.AUTO, PhoneReach.NEARBY))
        assertEquals(WatchStartPlan.SOLO, plan_watch_start(WatchRunMode.AUTO, PhoneReach.REMOTE))
        assertEquals(WatchStartPlan.SOLO, plan_watch_start(WatchRunMode.AUTO, PhoneReach.UNKNOWN))
        assertEquals(WatchStartPlan.SOLO, plan_watch_start(WatchRunMode.AUTO, PhoneReach.NONE))
        for (r in PhoneReach.entries) assertEquals(WatchStartPlan.SOLO, plan_watch_start(WatchRunMode.SOLO, r))
        assertEquals(WatchStartPlan.PAIRED, plan_watch_start(WatchRunMode.PAIRED, PhoneReach.NEARBY))
        assertEquals(WatchStartPlan.PAIRED, plan_watch_start(WatchRunMode.PAIRED, PhoneReach.REMOTE))
        assertEquals(WatchStartPlan.PAIRED, plan_watch_start(WatchRunMode.PAIRED, PhoneReach.UNKNOWN))
        assertEquals(WatchStartPlan.ASK_SOLO, plan_watch_start(WatchRunMode.PAIRED, PhoneReach.NONE))
    }

    @Test
    fun suggestPairedOnlyInSoloModeWithNearbyPhone() {
        assertTrue(should_suggest_paired(WatchRunMode.SOLO, PhoneReach.NEARBY, dismissed = false))
        assertFalse(should_suggest_paired(WatchRunMode.SOLO, PhoneReach.NEARBY, dismissed = true))
        assertFalse(should_suggest_paired(WatchRunMode.SOLO, PhoneReach.REMOTE, dismissed = false))
        assertFalse(should_suggest_paired(WatchRunMode.AUTO, PhoneReach.NEARBY, dismissed = false))
        assertFalse(should_suggest_paired(WatchRunMode.PAIRED, PhoneReach.NEARBY, dismissed = false))
    }

    @Test
    fun watchRunModeIdsAndCycle() {
        assertEquals(WatchRunMode.AUTO, WatchRunMode.from_id(null))
        assertEquals(WatchRunMode.AUTO, WatchRunMode.from_id("bogus"))
        for (m in WatchRunMode.entries) assertEquals(m, WatchRunMode.from_id(m.id))
        assertEquals(WatchRunMode.SOLO, WatchRunMode.AUTO.next())
        assertEquals(WatchRunMode.PAIRED, WatchRunMode.SOLO.next())
        assertEquals(WatchRunMode.AUTO, WatchRunMode.PAIRED.next())
    }

    @Test
    fun rewardsFieldsFromView() {
        val plain = watch_state_from_view(view(0.0, emptyList()), Lang.VI)
        assertNull(plain.exp)
        assertNull(plain.rx)
        assertTrue(plain.us.isEmpty())
        assertNull(plain.fz)
        assertNull(plain.cd)
        // Không có rewards: gói tin như cũ (không có khoá mới).
        val json = encode_watch_state(plain).decodeToString()
        for (k in listOf("\"exp\"", "\"rx\"", "\"us\"", "\"fz\"", "\"cd\"")) assertFalse(k in json, json)

        val r = RewardsView(
            wallet = 17, runExp = 4, mockExp = false, toNextExpM = 40.0, freezeLeftS = 41.2, decoyIds = emptySet(),
            cooldownLeftS = 0.4, bombUsed = false, usable = setOf(ItemKind.SMITE, ItemKind.FREEZE, ItemKind.DECOY),
        )
        val s = watch_state_from_view(view(0.0, emptyList(), rewards = r), Lang.VI)
        assertEquals(17, s.exp)
        assertEquals(4, s.rx)
        assertEquals(listOf("freeze", "decoy", "smite"), s.us)
        assertEquals(42, s.fz)
        assertEquals(1, s.cd)
        assertEquals(s, decode_watch_state(encode_watch_state(s)))
        // Gói tin cũ (không có trường mới) vẫn giải mã.
        val old = decode_watch_state("""{"ph":"running","el":1,"rem":2,"dist":3,"th":"none"}""".encodeToByteArray())
        assertNotNull(old)
        assertNull(old.exp)
        assertTrue(old.us.isEmpty())
    }

    @Test
    fun sendsImmediatelyWhenUsableOrExpChanges() {
        val a = watch_state_from_view(view(0.0, emptyList()), Lang.VI).copy(exp = 4, rx = 4)
        assertFalse(should_send_watch_state(a, a.copy(el = a.el + 1), 0, 500))
        assertTrue(should_send_watch_state(a, a.copy(us = listOf("freeze")), 0, 500))
        assertTrue(should_send_watch_state(a, a.copy(rx = 5, exp = 5), 0, 500))
        // Hồi chiêu / đóng băng đếm ngược: theo nhịp thường.
        assertFalse(should_send_watch_state(a, a.copy(cd = 12), 0, 500))
        assertTrue(should_send_watch_state(a, a.copy(cd = 12), 0, 3_000))
    }

    @Test
    fun itemCommands() {
        for (k in ItemKind.entries) {
            val c = WatchCommand.use(k)
            assertEquals(k, c.item)
            assertEquals("use:" + k.id, c.id)
            assertEquals(c, WatchCommand.from_id(c.id))
        }
        assertEquals(WatchCommand.USE_FREEZE, WatchCommand.from_id("use:freeze"))
        assertEquals(WatchCommand.USE_BOMB, WatchCommand.from_id("use:bomb"))
        assertNull(WatchCommand.from_id("use:nuke"))
        assertNull(WatchCommand.PAUSE.item)
        assertEquals(WatchCommand.END, WatchCommand.from_id("end"))
    }

    @Test
    fun itemResultText() {
        for (l in Lang.entries) {
            assertNull(item_result_text(ItemResult.OK, l))
            for (r in ItemResult.entries.filter { it != ItemResult.OK }) assertFalse(item_result_text(r, l).isNullOrBlank())
        }
        assertEquals("Chưa đủ EXP", item_result_text(ItemResult.NOT_ENOUGH_EXP, Lang.VI))
    }

    // --- Kết thúc phiên bền (DataItem /zr/session) ---

    private fun ws(ph: SessionPhase, el: Int) = WatchState(ph = ph.id, el = el, rem = 600 - el, dist = el * 3, th = ThreatLevel.NONE.id)

    @Test
    fun sessionEndRoundTripAndRejectsNonEnded() {
        val e = SessionEnd(1_000L, ws(SessionPhase.ENDED, 300))
        assertEquals(e, decode_session_end(encode_session_end(e)))
        assertNull(decode_session_end(encode_session_end(SessionEnd(1L, ws(SessionPhase.RUNNING, 3)))))
        // Phiên bị huỷ lúc chờ GPS: IDLE cũng là kết thúc.
        val idle = SessionEnd(2L, ws(SessionPhase.IDLE, 0))
        assertEquals(idle, decode_session_end(encode_session_end(idle)))
        assertTrue(should_apply_session_end(ws(SessionPhase.ARMING, 0), 1L, null, idle))
        assertNull(decode_session_end("rác".encodeToByteArray()))
    }

    @Test
    fun sessionEndAppliedWhenEndedMessageWasLost() {
        val end = SessionEnd(10_000_000L, ws(SessionPhase.ENDED, 300))
        // Đồng hồ còn giữ RUNNING cũ (tin ENDED bị mất) → áp dụng.
        assertTrue(should_apply_session_end(ws(SessionPhase.RUNNING, 290), 9_700_000L, null, end))
        // Tiến trình đồng hồ đã chết (không có trạng thái) nhưng thông báo có thể còn treo → áp dụng.
        assertTrue(should_apply_session_end(null, 0L, null, end))
        // Lệch giờ nhỏ giữa hai máy vẫn áp dụng.
        assertTrue(should_apply_session_end(ws(SessionPhase.RUNNING, 290), end.t + 20_000L, null, end))
    }

    @Test
    fun sessionEndSkippedWhenAlreadyAppliedOrStale() {
        val end = SessionEnd(10_000_000L, ws(SessionPhase.ENDED, 300))
        // Tin STATE ENDED đã tới (hoặc DataItem giao lại).
        assertFalse(should_apply_session_end(end.s, 0L, end.s, end))
        assertFalse(should_apply_session_end(null, 0L, end.s, end))
        // DataItem cũ tới muộn khi đồng hồ đã thấy phiên mới bắt đầu sau đó.
        assertFalse(should_apply_session_end(ws(SessionPhase.RUNNING, 5), end.t + 5 * 60_000L, null, end))
    }
}
