package com.thientn.zombierun.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionClockTest {
    @Test
    fun pinnedTimeIsUsedInsideAtAndRestoredAfter() {
        val c = SessionClock()
        val seen = c.at(1_000L) { c.now() }
        assertEquals(1_000L, seen)
        val after = c.now()
        assertTrue("không ghim thì là giờ thật", after >= System.currentTimeMillis() - 5_000)
    }

    @Test
    fun neverGoesBackwardsForSmallJumps() {
        val c = SessionClock()
        val real = c.now()
        // Mẫu cũ hơn bước gần nhất 30 s: dt = 0 (giữ giá trị trước).
        assertEquals(real, c.at(real - 30_000) { c.now() })
        assertTrue(c.now() >= real)
    }

    @Test
    fun acceptsLargeBackwardJumpWhenUserChangesClock() {
        val c = SessionClock()
        val real = c.now()
        val back = real - 2 * 60_000
        assertEquals(back, c.at(back) { c.now() })
    }

    @Test
    fun pinnedTimeNeverExceedsWallClock() {
        val c = SessionClock()
        val future = System.currentTimeMillis() + 3_600_000
        val seen = c.at(future) { c.now() }
        assertTrue(seen <= System.currentTimeMillis())
    }

    @Test
    fun nestedPinsRestoreOuterPin() {
        val c = SessionClock()
        val out = c.at(10_000L) {
            val inner = c.at(20_000L) { c.now() }
            Pair(inner, c.now())
        }
        assertEquals(20_000L, out.first)
        // Đơn điệu: sau khi đã trả 20 000 thì ghim ngoài 10 000 không làm lùi.
        assertEquals(20_000L, out.second)
    }
}
