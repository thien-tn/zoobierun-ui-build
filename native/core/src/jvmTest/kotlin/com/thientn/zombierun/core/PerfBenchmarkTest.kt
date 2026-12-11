package com.thientn.zombierun.core

import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Benchmark (in ra, không assert thời gian): step_simulation với bầy 40 zombie và các truy vấn mạng lưới đường.
 * Kết quả nằm ở build/test-results/jvmTest/TEST-com.thientn.zombierun.core.PerfBenchmarkTest.xml (system-out).
 */
class PerfBenchmarkTest {
    private val DT = ZombieEngineConfig.sim.tickMs / 1000.0

    private fun us(pos: LatLng, t: Double, speed: Double, heading: Double?) =
        UserState(SmoothedFix(pos.lat, pos.lng, 5.0, (t * 1000).toLong(), speed, heading), false, t)

    private val graphs: List<Pair<String, RoadGraph>> by lazy {
        listOf(
            "osm_grid_small" to ZombieFixtures.grid(),
            "city_a" to ZombieFixtures.city_a(),
            "grid40x40" to PerfFixtures.grid(40),
            "city3x2cells" to PerfFixtures.city().first,
            "city4x4cells" to PerfFixtures.city(seed = 8, cellsX = 4, cellsY = 4).first,
        )
    }

    private fun horde(name: String, g: RoadGraph, steps: Int): String {
        val center = PerfFixtures.center(g)
        val rnd = ZombieMulberry32(1)
        val far = g.nodes.values.filter { haversine_distance(center, it.pos) in 250.0..600.0 }
        val kinds = ZombieKind.entries
        val zs = (1..40).map { i -> Zombie("z$i", kinds[i % 3], far[(rnd() * far.size).toInt()].pos, emptyList(), true, 0.0) }
        val e = ZombieEngine()
        e.init_engine(rng = rnd, graph = g, hordeSize = 40)
        assertTrue(
            e.restore_engine_state(
                e.get_engine_state().copy(
                    zombies = zs, spawnedCount = 40, idCounter = 40,
                    levels = zs.associate { it.id to AlertLevel.NONE },
                    repathAtS = zs.withIndex().associate { (i, z) -> z.id to i * 0.125 }, // lập đường rải đều trong 5 s
                ),
            ),
        )
        val pos = { t: Double -> destination_point(center, if ((t / 40).toInt() % 2 == 0) 0.0 else 180.0, 3 * (t % 40)) }
        var maxNs = 0L
        var t = 0.0
        val t0 = System.nanoTime()
        repeat(steps) {
            t += DT
            val a = System.nanoTime()
            e.step_simulation(DT, us(pos(t), t, 3.0, 0.0))
            maxNs = max(maxNs, System.nanoTime() - a)
        }
        val total = System.nanoTime() - t0
        val st = e.get_engine_state()
        return "horde40 %-15s %5d nút: TB %8.1f µs/bước, max %8.1f µs (%d zombie, caught=%s)".format(
            name, g.nodes.size, total / 1000.0 / steps, maxNs / 1000.0, st.zombies.size, st.caught,
        )
    }

    private inline fun micro(label: String, name: String, n: Int, crossinline f: (Int) -> Any?): String {
        repeat(n) { f(it) } // khởi động JIT (và chỉ mục)
        val t0 = System.nanoTime()
        var sink = 0
        repeat(n) { if (f(it) != null) sink++ }
        val dt = System.nanoTime() - t0
        return "%-22s %-15s %8.2f µs/lần (%d/%d có kết quả)".format(label, name, dt / 1000.0 / n, sink, n)
    }

    @Test
    fun benchmark() {
        val out = mutableListOf<String>()
        for ((name, g) in graphs) {
            // khởi động JIT
            horde(name, g, 40)
            out.add(horde(name, g, 400))
        }
        for ((name, g) in graphs) {
            val c = PerfFixtures.center(g)
            val rnd = ZombieMulberry32(9)
            val pts = (0 until 512).map { destination_point(c, rnd() * 360, rnd() * 700) }
            out.add(micro("nearest_node", name, 4000) { nearest_node(g, pts[it % pts.size], 150.0) })
            out.add(micro("nearest_edge_point", name, 4000) { nearest_edge_point(g, pts[it % pts.size], 150.0) })
            out.add(micro("query_intersections", name, 2000) { query_intersections(g, pts[it % pts.size], 0.0, 400.0) })
            out.add(micro("shortest_path", name, 400) { shortest_path(g, pts[it % pts.size], pts[(it * 7 + 3) % pts.size]) })
        }
        println("==== PERF ====\n" + out.joinToString("\n"))
    }
}
