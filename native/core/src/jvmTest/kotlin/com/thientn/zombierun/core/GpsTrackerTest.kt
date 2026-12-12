package com.thientn.zombierun.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Port tests/gps_relax.test.ts + vài trường hợp watchdog / không có GPS. */
class GpsTrackerTest {
    @Test
    fun reports_raw_accuracy_and_accepts_poor_fixes_after_relaxAfterS() {
        var t = 0L
        var fixes = 0
        val src = FakeLocationSource()
        val tr = GpsTracker(onFix = { fixes++ }, now = { t }, locationSource = src, firstFixAccuracyM = 0.0)
        tr.start_real()
        val send = { acc: Double -> src.send(RawFix(35.68, 139.76, acc, t)) }
        t = 1000
        send(65.0)
        assertEquals(0, fixes)
        assertEquals(65.0, tr.raw_accuracy())
        assertEquals(GpsStatus.WEAK, tr.status())
        t = ((Config.gps.relaxAfterS + 1) * 1000).toLong()
        send(65.0)
        assertEquals(1, fixes)
        assertEquals(GpsStatus.OK, tr.status())
        assertEquals(LocationRequestSpec(true, Config.gps.timeoutMs, Config.gps.maximumAgeMs), src.lastSpec)
    }

    @Test
    fun first_fix_is_accepted_at_once_even_when_somewhat_weak() {
        var t = 0L
        val fixes = mutableListOf<SmoothedFix>()
        val src = FakeLocationSource()
        val tr = GpsTracker(onFix = { fixes.add(it) }, now = { t }, locationSource = src)
        tr.start_real()
        t = 500
        src.send(RawFix(35.68, 139.76, 900.0, t)) // quá yếu: chưa biết người chơi ở đâu
        assertEquals(0, fixes.size)
        assertEquals(GpsStatus.WEAK, tr.status())
        t = 1000
        src.send(RawFix(35.68, 139.76, 150.0, t)) // hơi yếu: vào ván được ngay, không chờ relaxAfterS
        assertEquals(1, fixes.size)
        assertEquals(GpsStatus.OK, tr.status())
        t = 2000
        src.send(RawFix(35.68003, 139.76, 140.0, t)) // vẫn yếu: vị trí tiếp tục được cập nhật
        assertEquals(2, fixes.size)
    }

    @Test
    fun good_fix_after_a_weak_one_replaces_the_position_and_reports_a_reseed() {
        var t = 0L
        val fixes = mutableListOf<SmoothedFix>()
        var reseeds = 0
        val src = FakeLocationSource()
        val tr = GpsTracker(onFix = { fixes.add(it) }, now = { t }, locationSource = src, onReseed = { reseeds++ })
        tr.start_real()
        val weak = LatLng(35.68, 139.76)
        val truth = destination_point(weak, 90.0, 120.0) // vị trí thật cách mẫu yếu 120 m
        t = 1000
        src.send(RawFix(weak.lat, weak.lng, 150.0, t))
        t = 2000
        src.send(RawFix(truth.lat, truth.lng, 8.0, t)) // 120 m trong 1 s: cổng tốc độ cũ sẽ loại
        assertEquals(2, fixes.size)
        assertEquals(1, reseeds)
        assertEquals(true, haversine_distance(truth, fixes.last().pos()) < 0.5)
        assertEquals(8.0, fixes.last().accuracy)
        // Đã có vị trí tốt: mẫu yếu sau đó bị loại như trước, không đặt lại nữa.
        t = 3000
        src.send(RawFix(weak.lat, weak.lng, 150.0, t))
        assertEquals(2, fixes.size)
        assertEquals(1, reseeds)
    }

    @Test
    fun watchdog_marks_weak_after_noFixWarnS() {
        var t = 0L
        val src = FakeLocationSource()
        val statuses = mutableListOf<GpsStatus>()
        val tr = GpsTracker(onFix = {}, now = { t }, locationSource = src, onStatus = { statuses.add(it) })
        tr.start_real()
        t = 1000
        src.send(RawFix(21.0, 105.0, 5.0, t))
        assertEquals(GpsStatus.OK, tr.status())
        t += (Config.gps.noFixWarnS * 1000).toLong()
        tr.tick()
        assertEquals(GpsStatus.OK, tr.status()) // đúng ngưỡng: chưa yếu
        t += 1
        tr.tick()
        assertEquals(GpsStatus.WEAK, tr.status())
        assertEquals(listOf(GpsStatus.WAITING, GpsStatus.OK, GpsStatus.WEAK), statuses)
    }

    @Test
    fun denied_stops_watch_and_unsupported_without_source() {
        val src = FakeLocationSource()
        val tr = GpsTracker(onFix = {}, now = { 0L }, locationSource = src)
        tr.start_real()
        src.fail(GpsErrorCode.PERMISSION_DENIED)
        assertEquals(GpsStatus.DENIED, tr.status())
        src.send(RawFix(21.0, 105.0, 5.0, 0))
        assertNull(tr.last())
        tr.locationSource = null
        tr.start_real()
        assertEquals(GpsStatus.UNSUPPORTED, tr.status())
    }

    @Test
    fun mock_runs_toward_target_each_tick() {
        var t = 0L
        val tr = GpsTracker(onFix = {}, now = { t }, locationSource = null)
        val start = LatLng(21.0285, 105.8542)
        tr.start_mock(start)
        assertEquals(GpsStatus.MOCK, tr.status())
        tr.mock_move_to(destination_point(start, 90.0, 100.0))
        repeat(5) {
            t += GpsMockConfig.fixIntervalMs
            tr.tick()
        }
        val d = haversine_distance(start, tr.last()!!.let { LatLng(it.lat, it.lng) })
        assertEquals(true, d > 5 && d < 15.01, "d=$d")
    }
}
