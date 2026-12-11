package com.thientn.zombierun.wear

import android.content.Context
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.decode_run_record
import com.thientn.zombierun.core.encode_run_record
import com.thientn.zombierun.core.run_id_from_path
import com.thientn.zombierun.core.run_record_path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Đồng bộ lịch sử solo: phiên nào được gửi, id đã gửi lưu bền, gửi bù ≤ 20 phiên, giữ cờ mock. */
@RunWith(RobolectricTestRunner::class)
class RunSyncTest {
    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("zr.wear.sync", Context.MODE_PRIVATE).edit().clear().commit()
    }

    /** id "run-<base36 ms>" như SessionManager. */
    private fun rec(t: Long, mock: Boolean = false) = RunRecord(
        id = "run-" + t.toString(36),
        startedAt = t,
        endedAt = t + 600_000,
        distanceM = 1500.0,
        durationS = 600.0,
        avgSpeedMps = 2.5,
        result = RunResult.SURVIVED,
        mock = mock,
    )

    /** Lịch sử mới nhất trước, [n] phiên. */
    private fun history(n: Int) = (0 until n).map { rec(1_800_000_000_000L - it * 3_600_000L) }

    @Test
    fun latestFirstThenUnsentHistoryWithoutDuplicates() {
        val h = history(5)
        val latest = h[0]
        val sent = setOf(h[2].id)
        val out = RunSync.pendingRuns(latest, h, sent).map { it.id }
        assertEquals(listOf(h[0].id, h[1].id, h[3].id, h[4].id), out)
    }

    @Test
    fun nothingPendingWhenAllSent() {
        val h = history(3)
        assertTrue(RunSync.pendingRuns(h[0], h, h.map { it.id }.toSet()).isEmpty())
        assertTrue(RunSync.pendingRuns(null, emptyList(), emptySet()).isEmpty())
    }

    @Test
    fun backfillLimitedToTwentyMostRecent() {
        val h = history(30)
        val out = RunSync.pendingRuns(null, h, emptySet())
        assertEquals(RunSync.BACKFILL_MAX, out.size)
        assertEquals(h.take(20).map { it.id }, out.map { it.id })
        // Phiên đã gửi trong 20 phiên đầu không nhường chỗ cho phiên cũ hơn.
        val out2 = RunSync.pendingRuns(null, h, h.take(10).map { it.id }.toSet())
        assertEquals(h.subList(10, 20).map { it.id }, out2.map { it.id })
    }

    @Test
    fun latestOutsideHistoryWindowStillSent() {
        val h = history(25)
        val latest = rec(1_900_000_000_000L)
        val out = RunSync.pendingRuns(latest, h, h.map { it.id }.toSet())
        assertEquals(listOf(latest.id), out.map { it.id })
    }

    @Test
    fun mockRunsAreSentWithMockFlag() {
        val m = rec(1_800_000_000_000L, mock = true)
        val out = RunSync.pendingRuns(m, listOf(m), emptySet())
        assertEquals(listOf(m), out)
        val back = decode_run_record(encode_run_record(out[0]))!!
        assertTrue(back.mock)
        assertEquals(m, back)
        assertEquals(m.id, run_id_from_path(run_record_path(m.id)))
    }

    @Test
    fun sentIdsPersistAndAreIdempotent() {
        assertTrue(RunSync.sentIds(ctx).isEmpty())
        RunSync.markSent(ctx, "run-a")
        RunSync.markSent(ctx, "run-b")
        RunSync.markSent(ctx, "run-a")
        assertEquals(setOf("run-a", "run-b"), RunSync.sentIds(ctx))
        // Lần mở app sau: phiên đã gửi không gửi lại.
        val h = listOf(rec(3), rec(2), rec(1))
        RunSync.markSent(ctx, h[1].id)
        assertEquals(listOf(h[0].id, h[2].id), RunSync.pendingRuns(null, h, RunSync.sentIds(ctx)).map { it.id })
    }

    @Test
    fun sentIdsTrimmedToNewest() {
        val ids = (0 until RunSync.SENT_KEEP).map { "run-" + (1_700_000_000_000L + it * 1000L).toString(36) }
        var cur: Set<String> = emptySet()
        for (id in ids) cur = RunSync.withSentId(cur, id)
        assertEquals(RunSync.SENT_KEEP, cur.size)
        val newest = "run-" + 1_800_000_000_000L.toString(36)
        val next = RunSync.withSentId(cur, newest)
        assertEquals(RunSync.SENT_KEEP, next.size)
        assertTrue(newest in next)
        assertTrue(ids.first() !in next) // cũ nhất bị bỏ
        assertTrue(ids.drop(1).all { it in next })
        // Không sửa Set gốc (SharedPreferences cấm sửa Set do getStringSet trả về).
        assertEquals(RunSync.SENT_KEEP, cur.size)
        assertTrue(newest !in cur)
    }
}
