package com.thientn.zombierun.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** TrackLog: ảnh chụp O(1) không bao giờ đổi khi lộ trình tiếp tục thêm cuối / bỏ đầu (kể cả khi cấp bộ đệm mới). */
class TrackLogTest {
    private fun p(i: Int) = TrackPoint(35.0 + i * 1e-5, 139.0, i.toLong())

    @Test
    fun snapshots_are_immutable_and_shared() {
        val log = TrackLog()
        assertNull(log.last())
        assertEquals(emptyList(), log.snapshot())
        val ref = ArrayList<TrackPoint>()
        val snaps = ArrayList<Pair<List<TrackPoint>, List<TrackPoint>>>()
        for (i in 0 until 3000) {
            log.add(p(i))
            ref.add(p(i))
            if (log.size > 1000) {
                log.removeFirst()
                ref.removeAt(0)
            }
            if (i % 97 == 0) snaps.add(log.snapshot() to ref.toList())
            assertEquals(ref.last(), log.last())
        }
        for ((s, r) in snaps) {
            assertEquals(r, s)
            assertEquals(r.hashCode(), s.hashCode())
            if (r.size >= 5) assertEquals(r.subList(1, 5), s.subList(1, 5))
        }
        val s1 = log.snapshot()
        assertSame(s1, log.snapshot()) // không đổi → cùng ảnh chụp
        assertEquals(ref, s1)
        assertEquals(TrackLog(ref).snapshot(), s1)
    }
}
