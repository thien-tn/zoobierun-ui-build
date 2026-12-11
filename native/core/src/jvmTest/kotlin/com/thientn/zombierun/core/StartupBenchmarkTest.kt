package com.thientn.zombierun.core

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Benchmark (in ra, không assert thời gian) các bước đọc Store chạy trên main thread lúc mở app (RunRepository.init):
 * lịch sử đầy (StoreConfig.maxRuns bản ghi, mỗi bản ghi StoreConfig.routeMaxPoints điểm) và phiên dở dang lớn
 * (StoreConfig.maxTrackPoints điểm). "lần đầu" gồm cả nạp lớp/serializer (gần với khởi động nguội).
 */
class StartupBenchmarkTest {
    private val now = 1_750_000_000_000L

    private fun fullStore(): Store {
        val kv = MemoryKV()
        val writer = Store(kv) { now }
        val game = game_settings(default_prefs(Lang.VI))
        repeat(StoreConfig.maxRuns) { i ->
            writer.append_run(
                RunRecord(
                    id = "run$i", startedAt = now - 3_600_000L * (i + 1), endedAt = now - 3_600_000L * i,
                    distanceM = 5123.4 + i, durationS = 1800.5, avgSpeedMps = 2.84, result = RunResult.SURVIVED, mock = false,
                    game = game, stats = RunStats(3, 12, 4.1),
                    route = List(StoreConfig.routeMaxPoints) { k -> listOf(10.77 + k * 1e-5, 106.69 + k * 1.3e-5) },
                ),
            )
        }
        val track = List(StoreConfig.maxTrackPoints) { k -> TrackPoint(10.77 + k * 1e-5, 106.69 + k * 1.3e-5, now - 5_000_000 + k * 1000L) }
        writer.save_session(
            SessionSnapshot(
                schemaVersion = StoreConfig.schemaVersion, id = "s1", status = SessionStatus.RUNNING, startedAt = now - 5_000_000,
                savedAt = now, elapsedS = 5000.0, distanceM = 12000.0,
                lastFix = SmoothedFix(10.8, 106.7, 5.0, now, 2.9, 90.0), track = track,
                engine = buildJsonObject { put("x", JsonPrimitive(1)) }, mock = false, game = game, stats = RunStats(1, 2, 3.0),
            ),
        )
        return Store(kv) { now }
    }

    private inline fun time(label: String, n: Int, out: MutableList<String>, f: () -> Any?) {
        val a = System.nanoTime()
        f()
        val first = System.nanoTime() - a
        repeat(n) { f() }
        val t0 = System.nanoTime()
        repeat(n) { f() }
        val dt = System.nanoTime() - t0
        out.add("%-28s lần đầu %8.2f ms, ấm %8.3f ms/lần".format(label, first / 1e6, dt / 1e6 / n))
    }

    @Test
    fun benchmark() {
        val store = fullStore()
        assertEquals(StoreConfig.maxRuns, store.list_runs().size)
        assertNotNull(store.resume_session())
        val out = mutableListOf<String>()
        time("list_runs (50 x 300 điểm)", 30, out) { store.list_runs() }
        time("load_session (5000 điểm)", 30, out) { store.load_session() }
        time("resume_session", 30, out) { store.resume_session() }
        time("list_runs đường chậm", 30, out) { store.list_runs_raw().mapNotNull { if (it is kotlinx.serialization.json.JsonObject) STORE_JSON.decodeFromJsonElement(RunRecord.serializer(), it) else null } }
        time("read_saved_prefs", 200, out) { store.read_saved_prefs("vi-VN") }
        println("==== STARTUP ====\n" + out.joinToString("\n"))
    }
}
