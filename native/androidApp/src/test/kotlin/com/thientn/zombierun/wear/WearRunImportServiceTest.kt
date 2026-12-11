package com.thientn.zombierun.wear

import android.app.Application
import android.content.Context
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.Store
import com.thientn.zombierun.core.StoreConfig
import com.thientn.zombierun.platform.SharedPrefsKV
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Nhập phiên chạy solo của đồng hồ vào lịch sử điện thoại: bỏ trùng, giữ thứ tự theo giờ bắt đầu, giới hạn 50. */
@RunWith(RobolectricTestRunner::class)
class WearRunImportServiceTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val t0 = 1_750_000_000_000L

    private fun rec(id: String, startedAt: Long, result: RunResult = RunResult.SURVIVED) = RunRecord(
        id = id,
        startedAt = startedAt,
        endedAt = startedAt + 600_000,
        distanceM = 1_200.0,
        durationS = 600.0,
        avgSpeedMps = 2.0,
        result = result,
        mock = false,
    )

    /** Lịch sử như RunRepository đọc (Store trên SharedPrefsKV, cùng file "zr.store"). */
    private fun history(): List<RunRecord> = Store(SharedPrefsKV(app)) { t0 }.list_runs()

    private fun ids() = history().map { it.id }

    private fun importFromWatch(r: RunRecord) = WearRunImportService.importRun(app, r)

    @Test
    fun importsIntoEmptyHistory() {
        assertTrue(importFromWatch(rec("w1", t0)))
        assertEquals(listOf("w1"), ids())
        assertEquals(1_200.0, history().single().distanceM, 0.0)
    }

    @Test
    fun duplicateIdIsSkippedButReportedDone() {
        assertTrue(importFromWatch(rec("w1", t0)))
        // Đồng hồ gửi lại (DataItem chưa xoá được): không nhân đôi, vẫn trả true để xoá DataItem.
        assertTrue(importFromWatch(rec("w1", t0, RunResult.CAUGHT)))
        assertEquals(listOf("w1"), ids())
        assertEquals(RunResult.SURVIVED, history().single().result)
    }

    @Test
    fun newerRunIsPrepended() {
        val store = Store(SharedPrefsKV(app)) { t0 }
        store.append_run(rec("p1", t0))
        assertTrue(importFromWatch(rec("w2", t0 + 60_000)))
        assertEquals(listOf("w2", "p1"), ids())
    }

    @Test
    fun lateSyncedOlderRunIsInsertedByStartTime() {
        val store = Store(SharedPrefsKV(app)) { t0 }
        store.append_run(rec("p1", t0))
        store.append_run(rec("p3", t0 + 3_000_000))
        assertTrue(importFromWatch(rec("w2", t0 + 1_000_000)))
        assertEquals(listOf("p3", "w2", "p1"), ids())
        assertTrue(importFromWatch(rec("w0", t0 - 1_000_000)))
        assertEquals(listOf("p3", "w2", "p1", "w0"), ids())
    }

    @Test
    fun historyIsCappedAtMaxRuns() {
        val store = Store(SharedPrefsKV(app)) { t0 }
        for (i in 0 until StoreConfig.maxRuns) store.append_run(rec("p$i", t0 + i * 1_000L))
        assertEquals(StoreConfig.maxRuns, history().size)
        // Mới nhất: vào đầu, bản cũ nhất bị bỏ.
        assertTrue(importFromWatch(rec("new", t0 + 10_000_000)))
        val after = ids()
        assertEquals(StoreConfig.maxRuns, after.size)
        assertEquals("new", after.first())
        assertFalse("p0" in after)
        // Cũ hơn mọi phiên khi đã đầy: bỏ qua có chủ ý (không chen vào, vẫn xoá DataItem).
        assertTrue(importFromWatch(rec("ancient", t0 - 10_000_000)))
        assertFalse("ancient" in ids())
        assertEquals(StoreConfig.maxRuns, history().size)
        // Ở giữa: chèn đúng chỗ, bỏ bản cũ nhất.
        assertTrue(importFromWatch(rec("mid", t0 + 25_500)))
        val mid = ids()
        assertEquals(StoreConfig.maxRuns, mid.size)
        assertTrue("mid" in mid)
        assertEquals(history().sortedByDescending { it.startedAt }.map { it.id }, mid)
        assertFalse("p1" in mid)
    }

    @Test
    fun importWritesSynchronouslyToMainFileOnly() {
        assertTrue(importFromWatch(rec("w1", t0)))
        val sp = app.getSharedPreferences(SharedPrefsKV.FILE, Context.MODE_PRIVATE)
        assertTrue(sp.getString(StoreConfig.runsKey, null)!!.contains("\"w1\""))
        assertFalse(app.getSharedPreferences("${SharedPrefsKV.FILE}.prefs", Context.MODE_PRIVATE).contains(StoreConfig.runsKey))
    }

    @Test
    fun corruptHistoryEntryIsDroppedOnRebuild() {
        val sp = app.getSharedPreferences(SharedPrefsKV.FILE, Context.MODE_PRIVATE)
        Store(SharedPrefsKV(app)) { t0 }.append_run(rec("p2", t0 + 2_000))
        val raw = sp.getString(StoreConfig.runsKey, null)!!
        sp.edit().putString(StoreConfig.runsKey, raw.dropLast(1) + ",{\"id\":\"broken\"}]").commit()
        assertTrue(importFromWatch(rec("w1", t0)))
        assertEquals(listOf("p2", "w1"), ids())
    }

    @Test
    fun undecodableItemIsKeptAndHistoryUntouched() {
        importFromWatch(rec("a", t0))
        val uri = android.net.Uri.parse("wear://node1/zr/run/future-format")
        // Định dạng lạ (đồng hồ bản mới hơn): không nhập, không xoá DataItem (không lấy DataClient), không crash.
        WearRunImportService.processItems(app, listOf(uri to "{\"v\":99,\"new\":true}".encodeToByteArray(), uri to null))
        assertEquals(listOf("a"), ids())
    }
}
