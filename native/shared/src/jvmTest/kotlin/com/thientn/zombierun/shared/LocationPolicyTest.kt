package com.thientn.zombierun.shared

import com.thientn.zombierun.core.PauseReason
import com.thientn.zombierun.core.SessionPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Kế hoạch pin GPS: mọi chuyển chế độ của LocationPolicy (port từ native/runtime LocationPolicyTest). */
class LocationPolicyTest {
    private val p = LocationPolicy()
    private val dwell = LocationPolicy.BATCH_ENTER_DWELL_MS

    private fun run(nearestM: Double? = null, pending: Boolean = false) = testView(SessionPhase.RUNNING, nearestM = nearestM, pending = pending)

    /** Đưa policy vào BATCHED: màn hình tắt, mọi zombie xa, đủ thời gian chờ. */
    private fun enterBatched(t0: Long = 0L): Long {
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 1_000.0), screenOn = false, deviceStill = false, nowMs = t0))
        assertEquals(LocationMode.BATCHED, p.evaluate(run(nearestM = 1_000.0), screenOn = false, deviceStill = false, nowMs = t0 + dwell))
        return t0 + dwell
    }

    @Test
    fun modeConstants() {
        assertTrue(LocationMode.REALTIME.highAccuracy && LocationMode.REALTIME.forwardFixes)
        assertEquals(0L, LocationMode.REALTIME.maxDelayMs)
        assertEquals(BATCH_DELAY_MS, LocationMode.BATCHED.maxDelayMs)
        assertEquals(BATCH_DELAY_MS, LocationMode.BATCHED.deliveryGapMs)
        assertFalse(LocationMode.PAUSED_LOW.highAccuracy)
        assertTrue(LocationMode.PAUSED_LOW.forwardFixes)
        assertFalse(LocationMode.STILL_LOW.highAccuracy)
        assertFalse(LocationMode.STILL_LOW.forwardFixes)
        assertEquals(5_000L, LocationMode.STILL_LOW.deliveryGapMs)
    }

    @Test
    fun startsRealtimeAndResetRestoresRealtime() {
        assertEquals(LocationMode.REALTIME, p.mode)
        enterBatched()
        assertEquals(LocationMode.BATCHED, p.mode)
        p.reset()
        assertEquals(LocationMode.REALTIME, p.mode)
        // reset cũng xoá đồng hồ chờ: phải chờ đủ lại từ đầu.
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 1_000.0), false, false, 100_000))
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 1_000.0), false, false, 100_000 + dwell - 1))
        assertEquals(LocationMode.BATCHED, p.evaluate(run(nearestM = 1_000.0), false, false, 100_000 + dwell))
    }

    @Test
    fun nonRunningPhasesAreRealtime() {
        for (ph in listOf(SessionPhase.IDLE, SessionPhase.ARMING, SessionPhase.ENDED)) {
            p.reset()
            enterBatched()
            assertEquals(LocationMode.REALTIME, p.evaluate(testView(ph), screenOn = false, deviceStill = true, nowMs = 50_000), ph.name)
        }
    }

    @Test
    fun screenOnForcesRealtime() {
        val t = enterBatched()
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 5_000.0), screenOn = true, deviceStill = false, nowMs = t + 1))
    }

    @Test
    fun noZombieAtAllCountsAsFar() {
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = null), false, false, 0))
        assertEquals(LocationMode.BATCHED, p.evaluate(run(nearestM = null), false, false, dwell))
    }

    @Test
    fun batchedNeedsContinuousDwell() {
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 400.0), false, false, 0))
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 400.0), false, false, dwell - 1))
        // Zombie vào dải trễ (200 m): đồng hồ chờ bị xoá.
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 200.0), false, false, dwell))
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 400.0), false, false, dwell + 1))
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 400.0), false, false, 2 * dwell))
        assertEquals(LocationMode.BATCHED, p.evaluate(run(nearestM = 400.0), false, false, 2 * dwell + 1))
    }

    @Test
    fun screenOnResetsDwell() {
        p.evaluate(run(nearestM = 400.0), false, false, 0)
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 400.0), true, false, 5_000))
        // Đồng hồ chờ bắt đầu lại từ lần tắt màn hình kế tiếp (6 s), không tính từ 0.
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 400.0), false, false, 6_000))
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 400.0), false, false, dwell))
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 400.0), false, false, 6_000 + dwell - 1))
        assertEquals(LocationMode.BATCHED, p.evaluate(run(nearestM = 400.0), false, false, 6_000 + dwell))
    }

    @Test
    fun pendingSpawnForcesRealtime() {
        val t = enterBatched()
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 5_000.0, pending = true), false, false, t + 1))
        // Hết PendingSpawn: phải chờ đủ lại.
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 5_000.0), false, false, t + 2))
        assertEquals(LocationMode.BATCHED, p.evaluate(run(nearestM = 5_000.0), false, false, t + 2 + dwell))
    }

    @Test
    fun nearZombieThresholdIsInclusive() {
        val t = enterBatched()
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = LocationPolicy.NEAR_M), false, false, t + 1))
    }

    @Test
    fun hysteresisBandKeepsCurrentMode() {
        // Từ BATCHED: 150 < d ≤ 300 giữ BATCHED.
        var t = enterBatched()
        assertEquals(LocationMode.BATCHED, p.evaluate(run(nearestM = 151.0), false, false, t + 1))
        assertEquals(LocationMode.BATCHED, p.evaluate(run(nearestM = LocationPolicy.FAR_M), false, false, t + 2))
        // Từ REALTIME: giữ REALTIME dù lâu.
        p.reset()
        t = 0
        for (i in 0..5) assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 250.0), false, false, t + i * dwell))
        // Ngay trên FAR_M là "xa".
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = LocationPolicy.FAR_M + 0.1), false, false, 100 * dwell))
        assertEquals(LocationMode.BATCHED, p.evaluate(run(nearestM = LocationPolicy.FAR_M + 0.1), false, false, 101 * dwell))
    }

    @Test
    fun userPauseIsPausedLowRegardlessOfScreenOrThreat() {
        val v = testView(SessionPhase.PAUSED, PauseReason.USER, nearestM = 20.0, pending = true)
        assertEquals(LocationMode.PAUSED_LOW, p.evaluate(v, screenOn = true, deviceStill = false, nowMs = 0))
        assertEquals(LocationMode.PAUSED_LOW, p.evaluate(v, screenOn = false, deviceStill = true, nowMs = 1))
    }

    @Test
    fun autoPauseStillAndScreenOffIsStillLow() {
        val v = testView(SessionPhase.PAUSED, PauseReason.AUTO, nearestM = 20.0)
        assertEquals(LocationMode.STILL_LOW, p.evaluate(v, screenOn = false, deviceStill = true, nowMs = 0))
    }

    @Test
    fun autoPauseNotConfirmedStillKeepsGnss() {
        // AR chưa xác nhận đứng yên: theo mối đe doạ (zombie gần → REALTIME).
        assertEquals(LocationMode.REALTIME, p.evaluate(testView(SessionPhase.PAUSED, PauseReason.AUTO, nearestM = 50.0), false, false, 0))
        // Màn hình bật dù đứng yên: REALTIME.
        assertEquals(LocationMode.REALTIME, p.evaluate(testView(SessionPhase.PAUSED, PauseReason.AUTO, nearestM = 5_000.0), true, true, 1))
        // Xa + màn hình tắt + chưa chắc đứng yên: chờ rồi BATCHED.
        p.reset()
        val far = testView(SessionPhase.PAUSED, PauseReason.AUTO, nearestM = 5_000.0)
        assertEquals(LocationMode.REALTIME, p.evaluate(far, false, false, 0))
        assertEquals(LocationMode.BATCHED, p.evaluate(far, false, false, dwell))
    }

    @Test
    fun fromLowModesBackToRunning() {
        // PAUSED_LOW → RUNNING, không có gì gần, màn hình tắt: thẳng BATCHED (không cần chờ).
        p.evaluate(testView(SessionPhase.PAUSED, PauseReason.USER), false, false, 0)
        assertEquals(LocationMode.BATCHED, p.evaluate(run(nearestM = 1_000.0), false, false, 1))
        // STILL_LOW → RUNNING, zombie trong dải trễ: lên REALTIME cho chắc.
        p.reset()
        p.evaluate(testView(SessionPhase.PAUSED, PauseReason.AUTO), false, true, 0)
        assertEquals(LocationMode.STILL_LOW, p.mode)
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 200.0), false, false, 1))
        // STILL_LOW → RUNNING, zombie gần: REALTIME.
        p.reset()
        p.evaluate(testView(SessionPhase.PAUSED, PauseReason.AUTO), false, true, 0)
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 100.0), false, false, 1))
    }

    @Test
    fun lowModeClearsDwellTimer() {
        p.evaluate(run(nearestM = 1_000.0), false, false, 0)
        p.evaluate(testView(SessionPhase.PAUSED, PauseReason.USER), false, false, 5_000)
        // Về RUNNING từ PAUSED_LOW: BATCHED ngay; rồi screen on → REALTIME, tắt lại → chờ từ đầu.
        assertEquals(LocationMode.BATCHED, p.evaluate(run(nearestM = 1_000.0), false, false, 6_000))
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 1_000.0), true, false, 7_000))
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 1_000.0), false, false, 8_000))
        assertEquals(LocationMode.REALTIME, p.evaluate(run(nearestM = 1_000.0), false, false, 8_000 + dwell - 1))
        assertEquals(LocationMode.BATCHED, p.evaluate(run(nearestM = 1_000.0), false, false, 8_000 + dwell))
    }

    @Test
    fun modePropertyTracksLastEvaluation() {
        p.evaluate(testView(SessionPhase.PAUSED, PauseReason.USER), false, false, 0)
        assertEquals(LocationMode.PAUSED_LOW, p.mode)
        p.evaluate(testView(SessionPhase.ARMING), false, false, 1)
        assertEquals(LocationMode.REALTIME, p.mode)
    }

    // --- Hồ sơ đồng hồ: PROBE khi tự tạm dừng lâu (không có Activity Recognition) ---

    private fun autoPaused(nearestM: Double? = 5_000.0, pending: Boolean = false) =
        testView(SessionPhase.PAUSED, PauseReason.AUTO, nearestM = nearestM, pending = pending)

    @Test
    fun watchProbeAfterLongAutoPauseWithScreenOff() {
        val w = LocationPolicy(probeAfterMs = 60_000)
        assertEquals(LocationMode.REALTIME, w.evaluate(autoPaused(), screenOn = false, deviceStill = false, nowMs = 0))
        assertEquals(LocationMode.BATCHED, w.evaluate(autoPaused(), false, false, 30_000))
        assertEquals(LocationMode.PROBE, w.evaluate(autoPaused(), false, false, 60_000))
        assertTrue(LocationMode.PROBE.highAccuracy && LocationMode.PROBE.forwardFixes)
        assertEquals(15_000L, LocationMode.PROBE.deliveryGapMs)
    }

    @Test
    fun watchProbeLeavesOnScreenOnResumeOrNearZombie() {
        val w = LocationPolicy(probeAfterMs = 60_000)
        w.evaluate(autoPaused(), false, false, 0)
        assertEquals(LocationMode.PROBE, w.evaluate(autoPaused(), false, false, 70_000))
        // Nhìn đồng hồ: GNSS thời gian thực.
        assertEquals(LocationMode.REALTIME, w.evaluate(autoPaused(), true, false, 71_000))
        assertEquals(LocationMode.PROBE, w.evaluate(autoPaused(), false, false, 72_000))
        // Zombie lại gần / sắp xuất hiện: rời PROBE.
        assertEquals(LocationMode.REALTIME, w.evaluate(autoPaused(nearestM = 100.0), false, false, 73_000))
        assertEquals(LocationMode.PROBE, w.evaluate(autoPaused(), false, false, 74_000))
        assertEquals(LocationMode.REALTIME, w.evaluate(autoPaused(pending = true), false, false, 75_000))
        // Core tự tiếp tục (mẫu PROBE cho thấy đang chạy): về chế độ chạy, bộ đếm tạm dừng đặt lại.
        assertTrue(w.evaluate(testView(SessionPhase.RUNNING, nearestM = 5_000.0), false, false, 76_000) != LocationMode.PROBE)
        assertTrue(w.evaluate(autoPaused(), false, false, 77_000) != LocationMode.PROBE)
        assertEquals(LocationMode.PROBE, w.evaluate(autoPaused(), false, false, 137_000))
    }

    @Test
    fun phoneNeverProbes() {
        val ph = LocationPolicy()
        ph.evaluate(autoPaused(), false, false, 0)
        assertTrue(ph.evaluate(autoPaused(), false, false, 3_600_000) != LocationMode.PROBE)
        // Tạm dừng tay trên đồng hồ vẫn là PAUSED_LOW (không bật GNSS).
        val w = LocationPolicy(probeAfterMs = 60_000)
        assertEquals(LocationMode.PAUSED_LOW, w.evaluate(testView(SessionPhase.PAUSED, PauseReason.USER), false, false, 0))
    }

    @Test
    fun watchProfileIsStricterThanPhone() {
        val ph = RuntimeProfile.PHONE
        val w = RuntimeProfile.WATCH
        assertTrue(w.armingMaxMs < ph.armingMaxMs)
        assertTrue(w.autoPauseMaxMs < ph.autoPauseMaxMs)
        assertTrue(w.userPauseMaxMs <= ph.userPauseMaxMs)
        assertTrue(w.autoPauseProbeAfterMs > 0 && ph.autoPauseProbeAfterMs < 0)
    }
}
