package com.thientn.zombierun.run

import com.thientn.zombierun.core.FEEDBACK_CONFIG
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.default_prefs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Nhịp hẹn radar của RunFeedback (không phát tiếng: beep = false, sounds = false). */
@RunWith(RobolectricTestRunner::class)
class RunFeedbackRadarTest {
    private var prefs = default_prefs(lang = Lang.VI).copy(beep = false, vibrate = false)
    private val fb = RunFeedback(RuntimeEnvironment.getApplication()) { prefs }.apply { sounds = false }
    private val far = FEEDBACK_CONFIG.beepFarMs.toLong()
    private val catchM = FEEDBACK_CONFIG.catchRadiusM

    @Test
    fun noZombieInRangeWaitsLongest() {
        assertEquals(far, fb.nextRadarDelayMs(10_000, null, suppressed = false))
        assertEquals(far, fb.nextRadarDelayMs(10_000, FEEDBACK_CONFIG.approachM + 1, suppressed = false))
        assertEquals(500L, fb.nextRadarDelayMs(10_000, null))
    }

    @Test
    fun speakingPollsEveryQuarterSecond() {
        assertEquals(250L, fb.nextRadarDelayMs(10_000, catchM, suppressed = true))
    }

    @Test
    fun waitsExactlyUntilNextGeigerBeep() {
        // Bíp lần đầu (lastBeepAt = 0 → tới hạn ngay), rồi chờ đúng beepNearMs ở bán kính bắt.
        fb.radarTick(100_000, catchM, suppress = false)
        assertEquals(FEEDBACK_CONFIG.beepNearMs.toLong(), fb.nextRadarDelayMs(100_000, catchM, suppressed = false))
        assertEquals(FEEDBACK_CONFIG.beepNearMs.toLong() - 100, fb.nextRadarDelayMs(100_100, catchM, suppressed = false))
        // Quá hạn: tối thiểu 20 ms (không bận rộn chờ).
        assertEquals(20L, fb.nextRadarDelayMs(200_000, catchM, suppressed = false))
        // Overload cũ (vòng của đồng hồ): kẹp 100..500 ms.
        assertEquals(100L, fb.nextRadarDelayMs(200_000, catchM))
        assertEquals(350L.coerceIn(100L, 500L), fb.nextRadarDelayMs(100_000, catchM))
    }

    @Test
    fun suppressedTickDoesNotBeepOrMoveSchedule() {
        fb.radarTick(50_000, catchM, suppress = true)
        // Chưa bíp lần nào (lastBeepAt = 0): đã quá hạn từ lâu.
        assertEquals(20L, fb.nextRadarDelayMs(50_000, catchM, suppressed = false))
    }

    @Test
    fun prefsOffAndReleaseAreSafe() {
        fb.vibrate("danger")
        fb.vibratePattern(longArrayOf(18))
        fb.vibratePattern(LongArray(0))
        fb.countdownBeep(go = true)
        fb.release()
        prefs = prefs.copy(vibrate = true)
        fb.vibrate("no-such-kind")
        fb.vibrate("caught")
        fb.vibratePattern(longArrayOf(60, 50, 320))
        fb.release()
    }
}
