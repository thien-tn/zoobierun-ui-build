package com.thientn.zombierun.core

import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Luật chặt không được làm mất zombie: có dữ liệu đường thì zombie PHẢI xuất hiện sớm dù người chạy đứng ở đâu (trong
 * nhà, sân, công viên cách đường hơn trailJoinM). Khi người chạy ở ngoài đường và chưa có vệt chạy nối với đường, zombie
 * đi đường tới điểm trên đường gần người chạy nhất rồi đứng chờ (không băng qua chỗ không phải đường); người chạy ra
 * tới đường thì bị đuổi và bắt như thường.
 */
class StrictRoadsSpawnTest {
    private val dt = 0.5
    private val join = RoadNetworkConfig.road.trailJoinM
    private val names = listOf("tokyo_shibuya", "tokyo_setagaya", "tokyo_riverside", "hanoi_hoankiem")
    private val graphs: Map<String, RoadGraph> by lazy {
        names.associateWith { n ->
            val s = javaClass.getResourceAsStream("/osm/$n.json.gz") ?: error("thiếu fixture $n")
            build_graph(parse_overpass_json(GZIPInputStream(s).bufferedReader(Charsets.UTF_8).use { it.readText() }))
        }
    }

    private fun us(p: LatLng, t: Double, speed: Double) = UserState(SmoothedFix(p.lat, p.lng, 5.0, (t * 1000).toLong(), speed, null), false, t)

    private fun engine(g: RoadGraph, seed: Int, d: Difficulty) = ZombieEngine(graphProvider = { g }).also { it.init_engine(rng = ZombieMulberry32(seed), difficulty = d) }

    @Test
    fun zombies_always_appear_for_a_runner_standing_anywhere() {
        var offRoad = 0
        for ((name, g) in graphs) {
            val c = PerfFixtures.center(g)
            val rnd = ZombieMulberry32(7)
            for (i in 0 until 40) {
                val p = destination_point(c, rnd() * 360, rnd() * 300)
                val dRoad = nearest_edge_point(g, p, 500.0)?.distM ?: error("$name: không có đường quanh điểm thử")
                val e = engine(g, i + 1, Difficulty.entries[i % Difficulty.entries.size])
                var t = 0.0
                var first = -1.0
                var caught = false
                var closest = Double.MAX_VALUE
                while (t < 300 && !caught) {
                    t += dt
                    val r = e.step_simulation(dt, us(p, t, 0.0))
                    if (first < 0 && (r.zombies.isNotEmpty() || r.pending.isNotEmpty())) first = t
                    caught = r.events.any { it is SimEvent.Caught }
                    for (z in r.zombies) {
                        closest = minOf(closest, haversine_distance(z.pos, p))
                        if (dRoad > join + 1) {
                            val edge = nearest_edge_point(g, z.pos, 5.0)?.distM ?: Double.MAX_VALUE
                            assertTrue(edge <= 1.0, "$name #$i: người chạy cách đường ${dRoad.toInt()} m, ${z.id} rời đường ${edge.toInt()} m")
                        }
                    }
                }
                assertTrue(first in 0.0..30.0, "$name #$i (cách đường ${dRoad.toInt()} m): không có zombie / cảnh báo trong 30 s đầu")
                if (dRoad > join + 1) {
                    offRoad++
                    assertTrue(!caught, "$name #$i: người chạy cách đường ${dRoad.toInt()} m mà vẫn bị bắt")
                    // Zombie tới rình ở mép đường gần người chạy (không đứng mãi ở chỗ sinh).
                    assertTrue(closest <= dRoad + 60, "$name #$i: zombie gần nhất còn cách ${closest.toInt()} m, đường gần nhất ${dRoad.toInt()} m")
                }
            }
        }
        assertTrue(offRoad >= 10, "bộ thử phải có đủ điểm ngoài đường: $offRoad")
    }

    @Test
    fun runner_who_starts_off_road_is_chased_again_once_they_reach_a_road() {
        var tried = 0
        for ((name, g) in graphs) {
            val c = PerfFixtures.center(g)
            val rnd = ZombieMulberry32(11)
            var done = 0
            var guard = 0
            while (done < 3 && guard++ < 400) {
                val start = destination_point(c, rnd() * 360, rnd() * 300)
                val near = nearest_edge_point(g, start, 500.0) ?: continue
                if (near.distM < join + 8) continue
                done++
                tried++
                val e = engine(g, done, Difficulty.HARD)
                var t = 0.0
                var pos = start
                var caught = false
                // 60 s đứng ngoài đường, rồi đi thẳng ra điểm trên đường gần nhất và đứng lại ở đó.
                while (t < 900 && !caught) {
                    t += dt
                    if (t > 60) pos = move_toward(pos, near.pos, 1.5 * dt)
                    val r = e.step_simulation(dt, us(pos, t, if (pos == near.pos) 0.0 else 1.5))
                    caught = r.events.any { it is SimEvent.Caught }
                }
                assertTrue(caught, "$name: người chạy bắt đầu cách đường ${near.distM.toInt()} m, ra tới đường rồi vẫn không bị bắt sau 900 s")
            }
            assertEquals(3, done, "$name: không tìm đủ điểm bắt đầu ngoài đường")
        }
        assertEquals(12, tried)
    }
}
