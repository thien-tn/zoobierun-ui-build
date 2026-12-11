package com.thientn.zombierun.wear

import com.thientn.zombierun.core.FEEDBACK_CONFIG
import com.thientn.zombierun.core.vibration_pattern
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mẫu rung theo sự kiện (Haptics) và quy tắc gửi nhịp tim 5 s / 2 bpm (WatchRunService). */
class HapticsAndHeartRateTest {

    @Test
    fun everyWatchEventKindHasWaveformStartingWithZero() {
        // Các kind điện thoại gửi qua /zr/event (vibrationKind của RunFeedback) + "warning" của vật phẩm thất bại.
        for (kind in listOf("warning", "approach", "danger", "caught", "survived")) {
            val t = waveformTimings(kind)
            assertNotNull(kind, t)
            val pattern = vibration_pattern(kind)!!
            assertEquals(kind, pattern.size + 1, t!!.size)
            assertEquals(kind, 0L, t[0])
            assertArrayEquals(kind, pattern.map { it.coerceAtLeast(0L) }.toLongArray(), t.copyOfRange(1, t.size))
            assertTrue(kind, t.drop(1).any { it > 0 })
        }
    }

    @Test
    fun allConfiguredPatternsConvert() {
        for (kind in FEEDBACK_CONFIG.vibrate.keys) assertNotNull(kind, waveformTimings(kind))
    }

    @Test
    fun unknownKindDoesNotVibrate() {
        assertNull(waveformTimings("bogus"))
        assertNull(waveformTimings(""))
    }

    @Test
    fun strongerEventsVibrateLonger() {
        fun total(k: String) = waveformTimings(k)!!.sum()
        assertTrue(total("danger") >= total("warning"))
        assertTrue(total("caught") >= total("approach"))
    }

    @Test
    fun heartRateFirstSampleAlwaysSent() {
        val th = HeartRateThrottle()
        assertTrue(th.shouldSend(120, nowMs = 0L)) // kể cả ngay sau khi máy khởi động (elapsedRealtime nhỏ)
    }

    @Test
    fun heartRateThrottledByIntervalAndDelta() {
        val th = HeartRateThrottle(minIntervalMs = 5_000L, minDeltaBpm = 2, keepAliveMs = 10_000L)
        assertTrue(th.shouldSend(120, 10_000L))
        assertFalse(th.shouldSend(140, 14_999L)) // < 5 s
        assertFalse(th.shouldSend(121, 15_000L)) // lệch 1 bpm
        assertTrue(th.shouldSend(122, 15_000L)) // ≥ 5 s và lệch 2 bpm
        assertFalse(th.shouldSend(150, 16_000L))
        assertTrue(th.shouldSend(118, 20_000L)) // giảm cũng tính
        assertFalse(th.shouldSend(118, 29_999L)) // không đổi, chưa tới hạn giữ nhịp: không gửi lại
        assertTrue(th.shouldSend(118, 30_000L)) // không đổi nhưng đã 10 s: gửi giữ nhịp để điện thoại không xoá số
        assertFalse(th.shouldSend(119, 35_000L)) // lệch 1 bpm, mới 5 s
        assertTrue(th.shouldSend(116, 35_001L))
    }
}
