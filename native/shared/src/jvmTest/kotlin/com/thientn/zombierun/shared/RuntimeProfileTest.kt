package com.thientn.zombierun.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Hồ sơ đồng hồ riêng (bài học 3): giới hạn chờ ngắn hơn, PROBE, radar bằng rung. */
class RuntimeProfileTest {
    @Test
    fun watchLimitsAreTunedSeparately() {
        val w = RuntimeProfile.WATCH
        assertEquals(3 * 60_000L, w.armingMaxMs)
        assertEquals(10 * 60_000L, w.autoPauseMaxMs)
        assertEquals(30 * 60_000L, w.userPauseMaxMs)
        assertEquals(60_000L, w.autoPauseProbeAfterMs)
        assertTrue(w.radarHaptic)
        assertTrue(w.isWatch)
    }

    @Test
    fun phoneLimits() {
        val p = RuntimeProfile.PHONE
        assertEquals(10 * 60_000L, p.armingMaxMs)
        assertEquals(20 * 60_000L, p.autoPauseMaxMs)
        assertEquals(45 * 60_000L, p.userPauseMaxMs)
        assertTrue(p.autoPauseProbeAfterMs < 0)
        assertFalse(p.radarHaptic)
        assertFalse(p.isWatch)
    }

    @Test
    fun watchStillDetectionWinsOverProbe() {
        // CoreMotion có trên watchOS: đứng yên + màn hình tắt → STILL_LOW (không bật GNSS dò) kể cả trên đồng hồ.
        val pol = LocationPolicy(RuntimeProfile.WATCH.autoPauseProbeAfterMs)
        val v = testView(com.thientn.zombierun.core.SessionPhase.PAUSED, com.thientn.zombierun.core.PauseReason.AUTO, nearestM = 5_000.0)
        pol.evaluate(v, screenOn = false, deviceStill = false, nowMs = 0)
        assertEquals(LocationMode.PROBE, pol.evaluate(v, false, false, 61_000))
        assertEquals(LocationMode.STILL_LOW, pol.evaluate(v, false, true, 62_000))
    }

    @Test
    fun swiftHelpersExposeProfiles() {
        assertEquals(RuntimeProfile.PHONE, phoneProfile())
        assertEquals(RuntimeProfile.WATCH, watchProfile())
    }
}
