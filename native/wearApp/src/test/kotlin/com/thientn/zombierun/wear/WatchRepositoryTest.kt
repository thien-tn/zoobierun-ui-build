package com.thientn.zombierun.wear

import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionEnd
import com.thientn.zombierun.core.WatchEvent
import com.thientn.zombierun.core.WatchState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** WatchRepository: trạng thái điện thoại / solo, ưu tiên solo, bỏ trạng thái cũ, đóng kết quả, nhịp tim, sự kiện. */
class WatchRepositoryTest {
    private fun st(ph: String, th: String = "none", rem: Int = 300) =
        WatchState(ph = ph, el = 60, rem = rem, dist = 200, th = th)

    private fun reset() {
        WatchRepository.clearPhoneState()
        WatchRepository.setSolo(null)
        WatchRepository.setPrompt(null)
        WatchRepository.setServiceRunning(false)
        WatchRepository.setSoloServiceRunning(false)
        WatchRepository.setHeartRate(null)
        WatchRepository.phoneNodeId = null
        WatchRepository.resetSessionEndForTest()
    }

    @Before
    fun setUp() = reset()

    @After
    fun tearDown() = reset()

    @Test
    fun phoneStateStoredWithSenderNode() {
        val s = st("running")
        WatchRepository.onState(s, "node-1")
        assertSame(s, WatchRepository.state.value)
        assertEquals("node-1", WatchRepository.phoneNodeId)
        // Bản debug (không có node) giữ node cũ.
        WatchRepository.onState(st("paused"), null)
        assertEquals("node-1", WatchRepository.phoneNodeId)
        assertEquals("paused", WatchRepository.state.value?.ph)
    }

    @Test
    fun firstActivePhoneStateClearsWaitPrompt() {
        for (p in listOf(StartPrompt.WAIT_PHONE_OPENING, StartPrompt.WAIT_PHONE_OPENED, StartPrompt.WAIT_PHONE_MANUAL)) {
            WatchRepository.setPrompt(p)
            WatchRepository.onState(st("idle"), "n")
            assertEquals(p, WatchRepository.prompt.value) // IDLE chưa phải phiên
            WatchRepository.onState(st("arming"), "n")
            assertNull(WatchRepository.prompt.value)
        }
    }

    @Test
    fun soloHasPriorityOverPhoneState() {
        val solo = st("running")
        WatchRepository.setSolo(solo)
        assertTrue(WatchRepository.soloLive())
        val phone = st("running", th = "danger")
        WatchRepository.onState(phone, "n") // lưu lại nhưng không hiện
        assertSame(phone, WatchRepository.state.value)
        assertSame(solo, shownState(WatchRepository.state.value, WatchRepository.solo.value))
        WatchRepository.setSolo(null)
        assertSame(phone, shownState(WatchRepository.state.value, WatchRepository.solo.value))
        assertNull(shownState(null, null))
    }

    @Test
    fun soloLiveOnlyForActivePhases() {
        for ((ph, live) in listOf("arming" to true, "running" to true, "paused" to true, "ended" to false, "idle" to false)) {
            WatchRepository.setSolo(st(ph))
            assertEquals(ph, live, WatchRepository.soloLive())
            assertEquals(ph, live, isActivePhase(ph))
        }
        WatchRepository.setSolo(null)
        assertFalse(WatchRepository.soloLive())
        assertFalse(isActivePhase(null))
    }

    @Test
    fun stalePhoneStateDroppedOnlyWhenActiveAndOld() {
        WatchRepository.onState(st("running"), "n")
        WatchRepository.dropStalePhoneState() // vừa nhận: còn mới (< 2 phút)
        assertEquals("running", WatchRepository.state.value?.ph)
        WatchRepository.dropStalePhoneState(maxAgeMs = 0) // quá hạn
        assertNull(WatchRepository.state.value)

        WatchRepository.onState(st("ended", rem = 0), "n")
        WatchRepository.dropStalePhoneState(maxAgeMs = 0) // kết quả giữ tới khi người dùng đóng
        assertEquals("ended", WatchRepository.state.value?.ph)

        WatchRepository.clearPhoneState()
        WatchRepository.dropStalePhoneState(maxAgeMs = 0) // không có gì: không lỗi
        assertNull(WatchRepository.state.value)
        assertEquals(120_000L, PHONE_STATE_STALE_MS)
    }

    @Test
    fun clearFinishedOnlyClearsEndedOrIdle() {
        WatchRepository.onState(st("running"), "n")
        WatchRepository.setSolo(st("paused"))
        WatchRepository.clearFinished()
        assertEquals("running", WatchRepository.state.value?.ph)
        assertEquals("paused", WatchRepository.solo.value?.ph)

        WatchRepository.onState(st("ended", th = "caught"), "n")
        WatchRepository.setSolo(st("ended"), RunResult.SURVIVED)
        assertEquals(RunResult.SURVIVED, WatchRepository.soloResult)
        WatchRepository.clearFinished()
        assertNull(WatchRepository.state.value)
        assertNull(WatchRepository.solo.value)
        assertNull(WatchRepository.soloResult)

        WatchRepository.onState(st("idle"), "n")
        WatchRepository.clearFinished()
        assertNull(WatchRepository.state.value)
    }

    @Test
    fun heartRateClearedOnlyWhenBothServicesStopped() {
        WatchRepository.setServiceRunning(true)
        WatchRepository.setSoloServiceRunning(true)
        WatchRepository.setHeartRate(140)
        WatchRepository.setServiceRunning(false)
        assertEquals(140, WatchRepository.heartRate.value)
        WatchRepository.setSoloServiceRunning(false)
        assertNull(WatchRepository.heartRate.value)

        WatchRepository.setSoloServiceRunning(true)
        WatchRepository.setHeartRate(120)
        WatchRepository.setSoloServiceRunning(false)
        assertNull(WatchRepository.heartRate.value)
    }

    @Test
    fun identicalEventsGetDistinctSequenceNumbers() {
        WatchRepository.onEvent(WatchEvent("danger"))
        val a = WatchRepository.lastEvent.value!!
        WatchRepository.onEvent(WatchEvent("danger"))
        val b = WatchRepository.lastEvent.value!!
        assertEquals(a.event, b.event)
        assertEquals(a.seq + 1, b.seq)
        assertNotEquals(a, b)
    }

    @Test
    fun uiVisibleMirrorsFlow() {
        WatchRepository.uiVisible = true
        assertTrue(WatchRepository.uiVisibleFlow.value)
        WatchRepository.uiVisible = false
        assertFalse(WatchRepository.uiVisibleFlow.value)
    }

    // --- DataItem kết thúc phiên (/zr/session) ---

    @Test
    fun sessionEndDataItemEndsStuckRunWhenEndedMessageWasLost() {
        WatchRepository.onState(st("running"), "node-1")
        val ended = st("ended", rem = 0)
        assertTrue(WatchRepository.applySessionEnd(SessionEnd(System.currentTimeMillis(), ended)))
        assertEquals(ended, WatchRepository.state.value)
        // Giao lại cùng DataItem: không áp dụng lần nữa.
        assertFalse(WatchRepository.applySessionEnd(SessionEnd(System.currentTimeMillis(), ended)))
    }

    @Test
    fun sessionEndIgnoredWhenEndedMessageAlreadyArrivedAndDismissed() {
        WatchRepository.onState(st("running"), "node-1")
        val ended = st("ended", rem = 0)
        WatchRepository.onState(ended, "node-1")
        WatchRepository.clearFinished()
        assertNull(WatchRepository.state.value)
        assertFalse(WatchRepository.applySessionEnd(SessionEnd(System.currentTimeMillis(), ended)))
        assertNull(WatchRepository.state.value)
    }

    @Test
    fun lateSessionEndOfOldRunDoesNotEndNewRun() {
        val oldEndAt = System.currentTimeMillis() - 10 * 60_000L
        WatchRepository.onState(st("running"), "node-1") // phiên mới bắt đầu bây giờ
        assertFalse(WatchRepository.applySessionEnd(SessionEnd(oldEndAt, st("ended", rem = 0).copy(el = 999))))
        assertEquals("running", WatchRepository.state.value?.ph)
    }
}
