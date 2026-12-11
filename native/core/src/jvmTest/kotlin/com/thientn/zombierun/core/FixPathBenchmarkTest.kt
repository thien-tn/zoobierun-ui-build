package com.thientn.zombierun.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.builtins.ListSerializer
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Benchmark (in ra, không assert thời gian) đường nóng mỗi mẫu GPS của app (LoopMode.EVENT):
 * on_fix (lọc + ingest + một bước mô phỏng) + get_view (SessionView cho StateFlow / UI), như RunRepository.publishView.
 * Ván 240 phút, mẫu 1 Hz, người chạy 3 m/s vòng quanh "thành phố" 4×4 ô, bầy 20 zombie chậm (không bắt được), nên lộ
 * trình lớn dần tới trần StoreConfig.maxTrackPoints. Kết quả: build/test-results/jvmTest/TEST-*FixPathBenchmarkTest.xml.
 */
class FixPathBenchmarkTest {
    private val t0 = 1_796_713_200_000L
    private var clock = t0

    private class Run(val sm: SessionManager, val path: (Int) -> LatLng)

    private fun boot(g: RoadGraph): Run {
        clock = t0
        val now = { clock }
        val store = Store(MemoryKV(), now)
        val audio = AudioCoach(ManualScheduler())
        audio.init_audio(null, now)
        val sm = SessionManager(
            engine = ZombieEngine(cfg = ZombieEngineConfig.zombie.copy(catchRadiusM = -1.0)), // không bao giờ bị bắt: đo đủ 90 phút
            audio = audio,
            store = store,
            i18n = I18n(),
            now = now,
            loadArea = null,
            scope = CoroutineScope(Dispatchers.Unconfined),
            cfg = SessionConfig(loopMode = LoopMode.EVENT),
            engineOpts = EngineOverrides(rng = ZombieMulberry32(3), graph = g, hordeSize = 20, baseSpeedKmh = 1.0),
        )
        val c = PerfFixtures.center(g)
        // Xoắn ốc 3 m/s, bán kính 300 m → ~840 m (không đi lại chỗ cũ, nên không đâm vào zombie đứng chờ).
        val path = { i: Int ->
            val rad = 300.0 + i * 0.1
            destination_point(c, (i * 3.0 / (2 * Math.PI * rad) * 360.0) % 360.0, rad)
        }
        sm.start_session(mock = false, game = GameSettings(PresetId.RUN, Difficulty.EASY, 20, 1.0, 240, autoPause = false))
        return Run(sm, path)
    }

    private fun fix(r: Run, i: Int) {
        val p = r.path(i)
        r.sm.on_fix(RawFix(p.lat, p.lng, 5.0, clock, heading = null, speed = 3.0))
    }

    private data class Res(val label: String, val fixes: Int, val avgUs: Double, val maxUs: Double, val lastWindowUs: Double, val track: Int)

    private fun run(g: RoadGraph, fixes: Int, withView: Boolean): Res {
        val r = boot(g)
        fix(r, 0)
        r.sm.begin_run()
        var total = 0L
        var maxNs = 0L
        var lastWindow = 0L
        val window = 300
        var sink = 0
        for (i in 1..fixes) {
            clock += 1000
            val a = System.nanoTime()
            fix(r, i)
            if (withView) sink += r.sm.get_view().track.size
            val d = System.nanoTime() - a
            total += d
            maxNs = max(maxNs, d)
            if (i > fixes - window) lastWindow += d
        }
        val v = r.sm.get_view()
        assertTrue(v.phase == SessionPhase.RUNNING, "phiên phải còn chạy (phase=${v.phase}, result=${v.result?.result})")
        return Res(if (withView) "on_fix+get_view" else "on_fix", fixes, total / 1000.0 / fixes, maxNs / 1000.0, lastWindow / 1000.0 / window, v.track.size + 0 * sink)
    }

    /** Chi phí riêng của get_view / persist_now khi lộ trình đã dài. */
    private fun tail(g: RoadGraph, fixes: Int): List<String> {
        val r = boot(g)
        fix(r, 0)
        r.sm.begin_run()
        for (i in 1..fixes) {
            clock += 1000
            fix(r, i)
        }
        val out = mutableListOf<String>()
        val n = 2000
        // get_view ngay sau một mẫu có điểm lộ trình mới (trường hợp xấu nhất, như app: mỗi mẫu một view).
        var ns = 0L
        var i = fixes
        repeat(n) {
            clock += 1000
            fix(r, ++i)
            val a = System.nanoTime()
            r.sm.get_view()
            ns += System.nanoTime() - a
        }
        out.add("get_view sau mẫu mới    track=%5d: %8.2f µs/lần".format(r.sm.get_view().track.size, ns / 1000.0 / n))
        // Bộ nhớ cấp phát của riêng get_view (tất định hơn thời gian): trước đây sao chép cả lộ trình mỗi điểm mới.
        val mx = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val tid = Thread.currentThread().id
        var bytes = 0L
        repeat(n) {
            clock += 1000
            fix(r, ++i)
            val b0 = mx.getThreadAllocatedBytes(tid)
            r.sm.get_view()
            bytes += mx.getThreadAllocatedBytes(tid) - b0
        }
        out.add("get_view cấp phát       track=%5d: %8d B/lần".format(r.sm.get_view().track.size, bytes / n))
        // So sánh SessionView liên tiếp (MutableStateFlow.value = v dùng equals).
        var prev = r.sm.get_view()
        ns = 0L
        var eq = 0
        repeat(n) {
            clock += 1000
            fix(r, ++i)
            val v = r.sm.get_view()
            val a = System.nanoTime()
            if (v == prev) eq++
            ns += System.nanoTime() - a
            prev = v
        }
        out.add("SessionView.equals      track=%5d: %8.2f µs/lần".format(prev.track.size, ns / 1000.0 / n))
        ns = 0L
        val m = 200
        repeat(m) {
            val a = System.nanoTime()
            r.sm.persist_now()
            ns += System.nanoTime() - a
        }
        out.add("persist_now (mỗi 5 s)   track=%5d: %8.2f µs/lần".format(prev.track.size, ns / 1000.0 / m))
        // Phần của riêng lộ trình trong persist_now (mã hoá JSON cả tuyến mỗi lần lưu).
        val trackSer = ListSerializer(TrackPoint.serializer())
        ns = 0L
        repeat(m) {
            val a = System.nanoTime()
            STORE_JSON.encodeToString(trackSer, prev.track)
            ns += System.nanoTime() - a
        }
        out.add("  trong đó JSON lộ trình track=%5d: %8.2f µs/lần".format(prev.track.size, ns / 1000.0 / m))
        // Dựng GeoJSON cả tuyến (RunScreen cũ: mỗi điểm mới) so với phần đuôi ≤ 256 điểm (RunScreen mới).
        fun geo(t: List<TrackPoint>, from: Int): Int {
            val sb = StringBuilder()
            for (k in from until t.size) sb.append('[').append(t[k].lng).append(',').append(t[k].lat).append(']').append(',')
            return sb.length
        }
        for ((label, from) in listOf("cả tuyến" to 0, "đuôi 256" to max(0, prev.track.size - 256))) {
            ns = 0L
            repeat(m) {
                val a = System.nanoTime()
                geo(prev.track, from)
                ns += System.nanoTime() - a
            }
            out.add("GeoJSON lộ trình %-9s track=%5d: %8.2f µs/lần".format(label, prev.track.size, ns / 1000.0 / m))
        }
        return out
    }

    @Test
    fun benchmark() {
        val g = PerfFixtures.city(seed = 8, cellsX = 4, cellsY = 4).first
        run(g, 600, withView = true) // khởi động JIT
        run(g, 600, withView = false)
        val out = mutableListOf<String>()
        for (fixes in listOf(1800, 5400)) {
            for (withView in listOf(false, true)) {
                val r = run(g, fixes, withView)
                out.add(
                    "%-16s %5d mẫu: TB %7.1f µs/mẫu, %d mẫu cuối TB %7.1f µs, max %8.1f µs (track=%d)".format(
                        r.label, r.fixes, r.avgUs, 300, r.lastWindowUs, r.maxUs, r.track,
                    ),
                )
            }
        }
        out.addAll(tail(g, 5400))
        println("==== FIX PATH ====\n" + out.joinToString("\n"))
    }
}
