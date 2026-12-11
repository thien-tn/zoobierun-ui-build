package com.thientn.zombierun.shared

import com.thientn.zombierun.core.MemoryKV
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionEnd
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.WatchCommand
import com.thientn.zombierun.core.WatchEvent
import com.thientn.zombierun.core.WatchState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun ws(ph: String, dist: Int = 0, th: String = "none") = WatchState(ph = ph, el = dist / 3, rem = 300, dist = dist, th = th)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PhoneLinkLogicTest {
    private fun ctx(j: String?) = LinkCodec.decode(j!!) as LinkMsg.Context
    private fun st(j: String?) = LinkCodec.decode(j!!) as LinkMsg.State

    @Test
    fun noSessionNoMessages() {
        val p = PhoneLinkLogic()
        val out = p.onState(null, 1_000, 0)
        assertNull(out.st)
        assertNull(out.ctx)
        assertNull(p.sid)
        assertNull(p.eventMessage(WatchEvent("warning")))
    }

    @Test
    fun seqOrderingAndThrottle() {
        val p = PhoneLinkLogic()
        val a = p.onState(ws("arming"), 1_000, 0)
        val c1 = ctx(a.ctx)
        val s1 = st(a.st)
        assertEquals("arming", c1.phase)
        assertTrue(s1.seq > c1.seq, "st sau ctx cùng lần: seq lớn hơn")
        assertEquals(c1.sid, s1.sid)
        val sid = p.sid!!
        // Trạng thái y hệt ngay sau đó: không gửi gì.
        val b = p.onState(ws("arming"), 1_500, 500)
        assertNull(b.st)
        assertNull(b.ctx)
        // Đổi pha: ctx + st ngay.
        val r = p.onState(ws("running", 10), 2_000, 1_000)
        assertEquals("running", ctx(r.ctx).phase)
        val s2 = st(r.st)
        assertTrue(s2.seq > s1.seq)
        // Đổi quãng đường khi an toàn: điều tiết 3 s (should_send_watch_state).
        assertNull(p.onState(ws("running", 20), 3_000, 2_000).st)
        val s3 = st(p.onState(ws("running", 30), 4_000, 4_000).st)
        assertTrue(s3.seq > s2.seq)
        // Mức nguy hiểm đổi: gửi ngay.
        assertNotNull(p.onState(ws("running", 31, "approach"), 4_100, 4_100).st)
        // Kết thúc: ctx bền mang SessionEnd.
        val e = p.onState(ws("ended", 500), 9_000, 9_000)
        val ce = ctx(e.ctx)
        assertEquals("ended", ce.phase)
        val endE = assertNotNull(ce.end)
        assertEquals("ended", endE.s.ph)
        assertEquals(9_000L, endE.t)
        assertNotNull(e.st)
        assertEquals(e.ctx, p.currentContext())
        // Về IDLE: ctx idle giữ kết quả cuối, không có st.
        val i = p.onState(null, 10_000, 10_000)
        val ci = ctx(i.ctx)
        assertEquals("idle", ci.phase)
        assertEquals("ended", ci.end!!.s.ph)
        assertNull(i.st)
        assertEquals(sid, ci.sid)
        assertNull(p.eventMessage(WatchEvent("warning")))
        // Phiên mới: sid mới, seq tiếp tục tăng.
        val n = p.onState(ws("arming"), 20_000, 20_000)
        assertNotEquals(sid, p.sid)
        assertTrue(ctx(n.ctx).seq > ci.seq)
        assertNotNull(p.eventMessage(WatchEvent("warning")))
    }

    @Test
    fun cancelledArmingPublishesIdleEnd() {
        val p = PhoneLinkLogic()
        p.onState(ws("arming"), 1_000, 0)
        val c = ctx(p.onState(null, 2_000, 1_000).ctx)
        assertEquals("idle", c.phase)
        assertEquals("idle", c.end!!.s.ph)
    }

    @Test
    fun incomingCommandsHeartRateRunsAndStatus() = runTest {
        val h = Harness(this)
        val c = h.controller
        val p = PhoneLinkLogic()
        fun ack(j: String?) = LinkCodec.decode(j!!) as LinkMsg.CommandAck
        assertEquals("rejected", ack(p.handleIncoming(LinkCodec.encode(LinkMsg.Command("pause")), c)).result)
        assertEquals("unsupported", ack(p.handleIncoming(LinkCodec.encode(LinkMsg.Command("dance")), c)).result)
        val item = ack(p.handleIncoming(LinkCodec.encode(LinkMsg.Command(WatchCommand.USE_BOMB.id)), c))
        assertEquals("rejected", item.result)
        assertNotNull(item.msg)

        c.startSession(mock = true, mockStart = DemoScenarios.START)
        c.startCountdown()
        testScheduler.advanceTimeBy(4_000)
        testScheduler.runCurrent()
        assertEquals(SessionPhase.RUNNING, c.view!!.phase)
        assertEquals("ok", ack(p.handleIncoming(LinkCodec.encode(LinkMsg.Command("pause")), c)).result)
        assertEquals(SessionPhase.PAUSED, c.view!!.phase)
        assertEquals("ok", ack(p.handleIncoming(LinkCodec.encode(LinkMsg.Command("resume")), c)).result)
        assertEquals("ok", ack(p.handleIncoming(LinkCodec.encode(LinkMsg.Command("end")), c)).result)
        assertEquals(SessionPhase.ENDED, c.view!!.phase)

        assertNull(p.handleIncoming(LinkCodec.encode(LinkMsg.HeartRate(142)), c))
        assertEquals(142, c.heartRate)
        p.handleIncoming(LinkCodec.encode(LinkMsg.HeartRate(400)), c) // ngoài khoảng: bỏ
        assertEquals(142, c.heartRate)

        p.handleIncoming(LinkCodec.encode(LinkMsg.WatchContext(true, "w-9")), c)
        assertTrue(p.watchSolo)
        assertEquals("w-9", p.watchSoloSid)
        p.handleIncoming(LinkCodec.encode(LinkMsg.WatchContext(false, null)), c)
        assertFalse(p.watchSolo)

        val rec = RunRecord("run-w1", 1_000, 61_000, 200.0, 60.0, 3.3, RunResult.SURVIVED, false)
        val runMsg = LinkCodec.encode(LinkMsg.Run(runRecordToJson(rec)))
        val rack = LinkCodec.decode(p.handleIncoming(runMsg, c)!!) as LinkMsg.RunAck
        assertEquals(LinkMsg.RunAck("run-w1", "imported"), rack)
        assertEquals("duplicate", (LinkCodec.decode(p.handleIncoming(runMsg, c)!!) as LinkMsg.RunAck).status)
        // Gói run của phiên bản giao thức lạ / bản ghi hỏng: cách ly, không bao giờ bỏ.
        val weird = """{"k":"run","v":7,"rec":{"id":"run-new","shape":"v7"}}"""
        assertEquals(LinkMsg.RunAck("run-new", "quarantined"), LinkCodec.decode(p.handleIncoming(weird, c)!!))
        assertTrue(weird in c.quarantinedRuns())
        assertNull(p.handleIncoming("total garbage", c))
    }
}

class WatchLinkLogicTest {
    private fun stMsg(sid: String, seq: Long, s: WatchState) = LinkCodec.encode(LinkMsg.State(sid, seq, s))
    private fun ctxMsg(sid: String, seq: Long, ph: String, end: SessionEnd? = null) = LinkCodec.encode(LinkMsg.Context(sid, seq, ph, end))

    @Test
    fun seqOrderingAndSingleEnded() {
        val w = WatchLinkLogic(null)
        assertEquals(WatchLinkResult.STATE, w.onMessage(stMsg("a", 5, ws("running", 100)), 0))
        assertTrue(w.pairedActive)
        assertEquals(100, w.state!!.dist)
        // Gói cũ hơn: bỏ, trạng thái giữ nguyên.
        assertEquals(WatchLinkResult.IGNORED, w.onMessage(stMsg("a", 4, ws("running", 50)), 10))
        assertEquals(WatchLinkResult.IGNORED, w.onMessage(stMsg("a", 5, ws("running", 60)), 11))
        assertEquals(100, w.state!!.dist)
        val end = SessionEnd(99, ws("ended", 300))
        assertEquals(WatchLinkResult.ENDED, w.onMessage(ctxMsg("a", 6, "ended", end), 20))
        assertFalse(w.pairedActive)
        assertEquals(end, w.end)
        assertEquals(-1L, w.watchdogDeadlineMs)
        // ENDED trùng qua kênh realtime: không bật kết quả lần hai.
        assertEquals(WatchLinkResult.STATE, w.onMessage(stMsg("a", 7, ws("ended", 300)), 21))
        // st RUNNING tới muộn: bỏ.
        assertEquals(WatchLinkResult.IGNORED, w.onMessage(stMsg("a", 3, ws("running", 10)), 22))
        assertEquals(SessionPhase.ENDED.id, w.phase)
        // IDLE sau đó vẫn giữ kết quả ENDED.
        assertEquals(WatchLinkResult.STATE, w.onMessage(ctxMsg("a", 8, "idle", SessionEnd(1, ws("idle"))), 23))
        assertEquals("ended", w.end!!.s.ph)
    }

    @Test
    fun newSessionRetiresOldSid() {
        val w = WatchLinkLogic(null)
        w.onMessage(stMsg("a", 50, ws("running")), 0)
        assertEquals(WatchLinkResult.STATE, w.onMessage(stMsg("b", 1, ws("arming")), 1))
        assertEquals("b", w.sid)
        assertEquals(WatchLinkResult.IGNORED, w.onMessage(stMsg("a", 51, ws("running")), 2))
        assertEquals(WatchLinkResult.IGNORED, w.onMessage(ctxMsg("a", 52, "ended"), 3))
        assertEquals("b", w.sid)
        assertTrue(w.pairedActive)
    }

    @Test
    fun watchdogResetOnEveryMessage() {
        val w = WatchLinkLogic(null, 120_000)
        w.onMessage(stMsg("a", 1, ws("running")), 0)
        assertEquals(120_000L, w.watchdogDeadlineMs)
        // Gói trùng / cũ / không đọc được vẫn chứng tỏ điện thoại còn đó: đặt lại hạn chót.
        w.onMessage(stMsg("a", 1, ws("running")), 60_000)
        assertEquals(180_000L, w.watchdogDeadlineMs)
        w.onMessage("garbage", 100_000)
        assertEquals(220_000L, w.watchdogDeadlineMs)
        assertFalse(w.checkWatchdog(219_999))
        assertTrue(w.checkWatchdog(220_000))
        assertTrue(w.timedOut)
        assertFalse(w.pairedActive)
        assertFalse(w.checkWatchdog(300_000)) // chỉ một lần
    }

    @Test
    fun reconcileFromDurableContextAfterTimeout() {
        val w = WatchLinkLogic(null)
        w.onMessage(stMsg("a", 1, ws("running")), 0)
        assertTrue(w.checkWatchdog(130_000))
        // Mở lại app: applicationContext có ctx ENDED của phiên đó → hiện kết quả.
        val end = SessionEnd(5, ws("ended", 900))
        assertEquals(WatchLinkResult.ENDED, w.reconcile(ctxMsg("a", 9, "ended", end), 200_000))
        assertEquals(900, w.end!!.s.dist)
        assertEquals(WatchLinkResult.IGNORED, w.reconcile(null, 200_001))
        // Đồng hồ mới mở, ctx ENDED cũ của phiên chưa từng thấy: không bật UI.
        val fresh = WatchLinkLogic(null)
        assertEquals(WatchLinkResult.IGNORED, fresh.reconcile(ctxMsg("old", 3, "ended", end), 0))
        assertFalse(fresh.pairedActive)
        // Ctx đang chạy khi mở app: vào UI ghép ngay.
        assertEquals(WatchLinkResult.STATE, fresh.reconcile(ctxMsg("new", 1, "running"), 1))
        assertTrue(fresh.pairedActive)
        assertEquals("running", fresh.phase)
    }

    @Test
    fun eventsCommandsHeartRateAndDismiss() {
        val w = WatchLinkLogic(null)
        assertEquals(WatchLinkResult.IGNORED, w.onMessage(LinkCodec.encode(LinkMsg.Event("a", WatchEvent("danger"))), 0))
        w.onMessage(stMsg("a", 1, ws("running")), 0)
        assertEquals(WatchLinkResult.EVENT, w.onMessage(LinkCodec.encode(LinkMsg.Event("a", WatchEvent("danger", "!"))), 1))
        assertEquals("danger", w.lastEvent!!.t)
        assertEquals(WatchLinkResult.IGNORED, w.onMessage(LinkCodec.encode(LinkMsg.Event("zz", WatchEvent("danger"))), 2))
        assertEquals("""{"k":"cmd","v":1,"c":"use:freeze"}""", w.commandMessage(WatchCommand.USE_FREEZE))
        assertTrue(w.isAckOk("""{"k":"ack","v":1,"r":"ok"}"""))
        assertFalse(w.isAckOk("""{"k":"ack","v":1,"r":"rejected","msg":"x"}"""))
        assertEquals("x", w.ackMessage("""{"k":"ack","v":1,"r":"rejected","msg":"x"}"""))
        assertFalse(w.isAckOk(null))
        assertFalse(w.isAckOk("junk"))
        assertNotNull(w.heartRateMessage(120, 0))
        assertNull(w.heartRateMessage(121, 4_999))
        assertNotNull(w.heartRateMessage(122, 5_000))
        assertNull(w.heartRateMessage(0, 99_000))
        // Lệch < 2 bpm: chưa gửi (như Wear OS), nhưng sau 10 s vẫn gửi lại để điện thoại không ẩn nhịp tim.
        assertNull(w.heartRateMessage(123, 11_000))
        assertNotNull(w.heartRateMessage(123, 15_000))
        assertEquals(LinkMsg.WatchContext(true, "w"), LinkCodec.decode(w.soloContextMessage(true, "w")))
        w.dismiss()
        assertNull(w.sid)
        assertFalse(w.pairedActive)
        assertEquals(WatchLinkResult.IGNORED, w.onMessage(stMsg("a", 2, ws("running")), 3))
    }

    @Test
    fun runAckUpdatesOutbox() {
        val kv = MemoryKV()
        val box = RunOutbox(kv)
        box.addJson("r1", """{"id":"r1"}""", 1)
        val w = WatchLinkLogic(box)
        assertEquals(WatchLinkResult.RUN_ACK, w.onMessage(LinkCodec.encode(LinkMsg.RunAck("r1", "imported")), 0))
        assertEquals(0, box.size)
        assertEquals("r1", w.lastRunAck!!.id)
    }
}

class RunOutboxTest {
    private fun rec(id: String, start: Long) = RunRecord(id, start, start + 60_000, 250.0, 60.0, 4.1, RunResult.CAUGHT, false)

    @Test
    fun persistsAcrossRestartsUntilAck() {
        val kv = MemoryKV()
        val box = RunOutbox(kv)
        box.add(rec("r1", 1_000), 5)
        box.add(rec("r2", 2_000), 6)
        box.add(rec("r1", 1_000), 7) // trùng id: bỏ qua
        assertEquals(listOf("r1", "r2"), box.pendingIds())
        // "Khởi động lại": instance mới cùng KV.
        val again = RunOutbox(kv)
        assertEquals(2, again.size)
        val msgs = again.messages()
        assertEquals(2, msgs.size)
        val m0 = LinkCodec.decode(msgs[0]) as LinkMsg.Run
        assertEquals(rec("r1", 1_000), runRecordFromJson(m0.recordJson))
        assertNotNull(again.message("r2"))
        assertNull(again.message("nope"))
        assertTrue(again.ack("r1", "duplicate"))
        assertFalse(again.ack("r1", "imported"))
        assertEquals(listOf("r2"), RunOutbox(kv).pendingIds())
        assertTrue(again.kept().isEmpty())
    }

    @Test
    fun backfillAddsRecentRunsNotYetAcked() {
        val kv = MemoryKV()
        val box = RunOutbox(kv)
        box.add(rec("r3", 3_000), 1)
        assertTrue(box.ack("r3", "imported"))
        box.add(rec("r2", 2_000), 2) // đang chờ
        // Lịch sử mới nhất trước: r3 đã xác nhận, r2 đang chờ, r1 chưa từng xếp hàng.
        val history = listOf(rec("r3", 3_000), rec("r2", 2_000), rec("r1", 1_000))
        assertEquals(1, box.backfill(history, 9))
        assertEquals(listOf("r2", "r1"), box.pendingIds())
        assertEquals(0, RunOutbox(kv).backfill(history, 10), "lần sau không thêm gì")
    }

    @Test
    fun quarantinedAckKeepsCopyOnWatch() {
        val kv = MemoryKV()
        val box = RunOutbox(kv)
        box.add(rec("r9", 9_000), 1)
        assertTrue(box.ack("r9", ImportStatus.QUARANTINED.id))
        assertEquals(0, box.size)
        assertEquals(1, RunOutbox(kv).kept().size)
        assertEquals("r9", runRecordFromJson(RunOutbox(kv).kept()[0])!!.id)
    }

    @Test
    fun corruptStorageReadsAsEmpty() {
        val kv = MemoryKV()
        kv.setItem(RunOutbox.KEY, "{broken")
        val box = RunOutbox(kv)
        assertEquals(0, box.size)
        box.add(rec("r1", 1), 1)
        assertEquals(1, RunOutbox(kv).size)
    }
}
