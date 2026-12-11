package com.thientn.zombierun.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NativeSupportTest {
    private fun snap(id: String = "run-a", elapsedS: Double = 600.0, distanceM: Double = 1500.4) = SessionSnapshot(
        schemaVersion = StoreConfig.schemaVersion, id = id, status = SessionStatus.PAUSED, startedAt = 1_000,
        savedAt = 700_000, elapsedS = elapsedS, distanceM = distanceM, lastFix = null,
        track = List(500) { TrackPoint(21.0 + it * 1e-5, 105.0, 1_000L + it) }, mock = false,
        stats = RunStats(2, 5, 3.1),
    )

    @Test
    fun snapshot_becomes_aborted_record() {
        val r = assertNotNull(snapshot_to_record(snap()))
        assertEquals("run-a", r.id)
        assertEquals(RunResult.ABORTED, r.result)
        assertEquals(1_000, r.startedAt)
        assertEquals(700_000, r.endedAt)
        assertEquals(1500.0, r.distanceM)
        assertEquals(600.0, r.durationS)
        assertEquals(1500.4 / 600.0, r.avgSpeedMps, 1e-9)
        assertEquals(RunStats(2, 5, 3.1), r.stats)
        assertEquals(StoreConfig.routeMaxPoints, r.route!!.size)
    }

    @Test
    fun empty_snapshot_is_not_recorded() {
        assertNull(snapshot_to_record(snap(elapsedS = 0.0)))
        assertNull(snapshot_to_record(snap(elapsedS = Double.NaN)))
    }

    @Test
    fun archive_appends_once() {
        val store = Store(MemoryKV()) { 1_000_000L }
        assertTrue(archive_snapshot(store, snap()))
        assertFalse(archive_snapshot(store, snap()))
        assertTrue(archive_snapshot(store, snap(id = "run-b")))
        assertEquals(listOf("run-b", "run-a"), store.list_runs().map { it.id })
        assertFalse(archive_snapshot(store, snap(id = "run-c", elapsedS = 0.0)))
    }

    @Test
    fun overpass_cacheable_bodies() {
        assertTrue(overpass_body_cacheable("""{"version":0.6,"elements":[{"type":"node","id":1}]}"""))
        assertTrue(overpass_body_cacheable(" {\"elements\" : []}\n"))
        // Lỗi runtime của Overpass: HTTP 200 nhưng có remark và dữ liệu thiếu
        assertFalse(overpass_body_cacheable("""{"elements":[],"remark":"runtime error: Query timed out in \"query\" at line 1"}"""))
        // Bị cắt cụt, HTML lỗi, rỗng
        assertFalse(overpass_body_cacheable("""{"elements":[{"type":"node","id":1"""))
        assertFalse(overpass_body_cacheable("<html><body>Too busy</body></html>"))
        assertFalse(overpass_body_cacheable(""))
        assertFalse(overpass_body_cacheable("""{"version":0.6}"""))
    }
}
