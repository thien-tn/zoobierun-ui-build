package com.thientn.zombierun.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.zip.GZIPInputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Luật chặt trên dữ liệu OSM thật (resources/osm, tải bằng đúng câu truy vấn Overpass của app): ở MỌI tick, MỌI zombie
 * phải nằm trên một đoạn đường đi bộ được, hoặc trên vệt người chạy đã đi, hoặc trên đoạn nối ngắn (≤ trailJoinM) giữa
 * hai thứ đó. Không có ngoại lệ "đuổi thẳng", kể cả khi mất dữ liệu đường.
 */
class StrictRoadsRealOsmTest {
    private val dt = 0.5
    private val road = RoadNetworkConfig.road
    private val join = road.trailJoinM
    private val names = listOf("tokyo_shibuya", "tokyo_setagaya", "tokyo_riverside", "hanoi_hoankiem")

    private fun load(name: String): JsonElement {
        val s = javaClass.getResourceAsStream("/osm/$name.json.gz") ?: error("thiếu fixture $name")
        return parse_overpass_json(GZIPInputStream(s).bufferedReader(Charsets.UTF_8).use { it.readText() })
    }

    private val graphs: Map<String, RoadGraph> by lazy { names.associateWith { build_graph(load(it)) } }

    private fun us(p: LatLng, t: Double, h: Double?, speed: Double = 3.0) =
        UserState(SmoothedFix(p.lat, p.lng, 5.0, (t * 1000).toLong(), speed, h), false, t)

    private fun seg_dist(p: LatLng, a: LatLng, b: LatLng): Double {
        val kx = cos(p.lat * PI / 180)
        val ax = a.lng * kx
        val dx = b.lng * kx - ax
        val dy = b.lat - a.lat
        val len2 = dx * dx + dy * dy
        val t = if (len2 > 0) (((p.lng * kx - ax) * dx + (p.lat - a.lat) * dy) / len2).coerceIn(0.0, 1.0) else 0.0
        return haversine_distance(p, LatLng(a.lat + t * (b.lat - a.lat), a.lng + t * (b.lng - a.lng)))
    }

    private fun trail_dist(p: LatLng, trail: List<LatLng>, user: LatLng): Double {
        var best = haversine_distance(p, user)
        var prev: LatLng? = null
        for (q in trail + user) {
            best = minOf(best, if (prev == null) haversine_distance(p, q) else seg_dist(p, prev, q))
            prev = q
        }
        return best
    }

    /** Bất biến của luật chặt cho một ảnh chụp. [ref] = đồ thị đường đi bộ được (kể cả khi động cơ đang không có dữ liệu). */
    private fun check(ref: RoadGraph, e: ZombieEngine, r: SimResult, user: LatLng, prevPos: MutableMap<String, LatLng>, where: String) {
        val trail = e.trail_points()
        for (z in r.zombies) {
            val edge = nearest_edge_point(ref, z.pos, join + 5)?.distM ?: Double.MAX_VALUE
            val tr = trail_dist(z.pos, trail, user)
            assertTrue(
                edge <= 1.0 || tr <= 1.0 || (edge <= join + 1 && tr <= join + 1),
                "$where: ${z.id} cách đường ${edge.toInt()} m, cách vệt chạy ${tr.toInt()} m (snapped=${z.snapped})",
            )
            val before = prevPos[z.id]
            if (before != null) {
                val maxStep = (ZombieEngineConfig.zombie.baseSpeedKmh / 3.6) * 1.8 * dt + 0.01
                assertTrue(haversine_distance(before, z.pos) <= maxStep, "$where: ${z.id} nhảy ${haversine_distance(before, z.pos)} m trong một tick")
            }
            prevPos[z.id] = z.pos
        }
        for (p in r.pending) {
            val edge = nearest_edge_point(ref, p.pos, 1.0)
            assertTrue(edge != null || trail_dist(p.pos, trail, user) <= 1.0, "$where: điểm báo trước ${p.id} không nằm trên đường / vệt chạy")
        }
    }

    /** Người chạy đi ngẫu nhiên dọc các đoạn đường, thỉnh thoảng rời đường đi thẳng một đoạn rồi quay lại. */
    private inner class Runner(val g: RoadGraph, seed: Int, val wander: Boolean) {
        val rnd = ZombieMulberry32(seed)
        val home: LatLng = PerfFixtures.center(g)
        var target: RoadNode = g.nodes.values.filter { it.neighbors.size >= 3 }.minBy { haversine_distance(it.pos, home) }
        var prev: RoadNode? = null
        var pos = target.pos
        var heading = 0.0
        private var offLeft = 0.0
        private var offBack = false
        private var offFrom = pos
        private var offDir = 0.0

        fun step(dist: Double) {
            if (offLeft > 0 || offBack) {
                if (!offBack) {
                    pos = destination_point(pos, offDir, dist)
                    heading = offDir
                    offLeft -= dist
                    if (offLeft <= 0) offBack = true
                } else {
                    val d = haversine_distance(pos, offFrom)
                    heading = bearing(pos, offFrom)
                    if (d <= dist) { pos = offFrom; offBack = false } else pos = move_toward(pos, offFrom, dist)
                }
                return
            }
            var rem = dist
            while (rem > 0) {
                if (haversine_distance(pos, target.pos) < 0.01) {
                    if (wander && rnd() < 0.06) { // rời đường: đi thẳng 40–140 m theo hướng bất kỳ rồi quay lại
                        offFrom = pos
                        offDir = rnd() * 360
                        offLeft = 40 + rnd() * 100
                        return
                    }
                    val all = target.neighbors.mapNotNull { g.nodes[it] }
                    val opts = all.filter { it.id != prev?.id }.ifEmpty { all }
                    val pick = if (haversine_distance(target.pos, home) > 350) opts.minBy { haversine_distance(it.pos, home) } else opts[(rnd() * opts.size).toInt().coerceAtMost(opts.size - 1)]
                    prev = target
                    target = pick
                    heading = bearing(pos, target.pos)
                }
                val d = haversine_distance(pos, target.pos)
                if (d <= rem) { pos = target.pos; rem -= d } else { pos = move_toward(pos, target.pos, rem); rem = 0.0 }
            }
        }
    }

    private class Totals(var zombieTicks: Int = 0, var spawned: Int = 0, var caught: Int = 0)

    private fun simulate(name: String, seed: Int, durS: Double, wander: Boolean, graphAt: (Double) -> RoadGraph, tot: Totals) {
        val ref = graphs.getValue(name)
        var live = graphAt(0.0)
        val e = ZombieEngine(graphProvider = { live })
        e.init_engine(rng = ZombieMulberry32(seed), difficulty = Difficulty.HARD)
        val runner = Runner(ref, seed, wander)
        val prevPos = HashMap<String, LatLng>()
        var t = 0.0
        while (t < durS) {
            t += dt
            live = graphAt(t)
            runner.step(3.0 * dt)
            val r = e.step_simulation(dt, us(runner.pos, t, runner.heading))
            tot.spawned += r.events.count { it is SimEvent.ZombieSpawned }
            if (r.events.any { it is SimEvent.Caught }) { tot.caught++; break }
            val k = (t / dt).toInt()
            if (k % 240 == 100) e.lure_zombies(runner.pos, RewardsConfig.decoyRadiusM, RewardsConfig.decoyDistM, t + 40)
            if (k % 240 == 200) e.freeze_all(t + 8)
            if (k % 700 == 699) e.remove_zombies(r.zombies.filter { haversine_distance(it.pos, runner.pos) < 80 }.map { it.id }.also { ids -> ids.forEach(prevPos::remove) })
            tot.zombieTicks += r.zombies.size
            check(ref, e, r, runner.pos, prevPos, "$name seed=$seed t=$t")
        }
    }

    @Test
    fun fixtures_are_real_and_filtered() {
        for (n in names) {
            val raw = load(n)
            val g = graphs.getValue(n)
            val legacy = build_graph(raw, LEGACY_ROAD)
            assertTrue(g.nodes.size > 500, "$n: ${g.nodes.size} nút")
            assertTrue(g.nodes.size <= legacy.nodes.size)
        }
        // Ga Shibuya: lối trong nhà / ngầm / cấm đi bộ phải bị loại
        assertTrue(graphs.getValue("tokyo_shibuya").nodes.size < build_graph(load("tokyo_shibuya"), LEGACY_ROAD).nodes.size - 100)
    }

    @Test
    fun no_excluded_way_survives_in_the_graph() {
        for (n in names) {
            val raw = load(n).jsonObject["elements"]!!.jsonArray.map { it.jsonObject }
            val g = graphs.getValue(n)
            val keptRefs = HashSet<String>()
            for (w in raw.filter { it["type"]!!.jsonPrimitive.content == "way" && way_walkable(it["tags"] as? JsonObject) }) {
                w["nodes"]!!.jsonArray.forEach { keptRefs.add(it.jsonPrimitive.content) }
            }
            for (id in g.nodes.keys) assertTrue(id in keptRefs, "$n: nút $id chỉ thuộc way bị loại")
        }
    }

    @Test
    fun way_walkable_rules() {
        fun w(vararg kv: Pair<String, String>) = way_walkable(buildJsonObject { kv.forEach { (k, v) -> put(k, v) } })
        assertTrue(w("highway" to "residential"))
        assertTrue(w("highway" to "footway", "bridge" to "yes", "layer" to "1"))
        assertTrue(w("highway" to "footway", "tunnel" to "yes", "layer" to "-1")) // gầm chui ngắn
        assertTrue(w("highway" to "service", "tunnel" to "building_passage"))
        assertTrue(w("highway" to "service", "access" to "private", "foot" to "yes"))
        assertFalse(w("highway" to "service", "access" to "private"))
        assertFalse(w("highway" to "trunk", "foot" to "no"))
        assertFalse(w("highway" to "footway", "indoor" to "yes"))
        assertFalse(w("highway" to "steps", "conveying" to "yes"))
        assertFalse(w("highway" to "footway", "level" to "-2;0"))
        assertFalse(w("highway" to "footway", "tunnel" to "yes", "layer" to "-2"))
        assertFalse(w("highway" to "footway", "tunnel" to "yes", "level" to "1"))
    }

    @Test
    fun strict_invariant_on_real_cities_runner_on_roads() {
        val tot = Totals()
        for (n in names) for (seed in 1..3) simulate(n, seed, 900.0, wander = false, graphAt = { graphs.getValue(n) }, tot = tot)
        assertTrue(tot.spawned > 30 && tot.zombieTicks > 20_000, "mô phỏng phải thật sự có zombie: ${tot.spawned} / ${tot.zombieTicks}")
    }

    @Test
    fun strict_invariant_on_real_cities_runner_leaves_roads() {
        val tot = Totals()
        for (n in names) for (seed in 11..13) simulate(n, seed, 900.0, wander = true, graphAt = { graphs.getValue(n) }, tot = tot)
        assertTrue(tot.spawned > 30 && tot.zombieTicks > 20_000, "${tot.spawned} / ${tot.zombieTicks}")
    }

    @Test
    fun strict_invariant_without_any_road_data() {
        val empty = RoadGraph()
        val tot = Totals()
        for (n in names) simulate(n, 21, 900.0, wander = true, graphAt = { empty }, tot = tot)
        assertTrue(tot.spawned > 8, "mất dữ liệu đường vẫn có zombie (đuổi theo vệt chạy): ${tot.spawned}")
    }

    @Test
    fun strict_invariant_when_road_data_comes_and_goes() {
        val empty = RoadGraph()
        val tot = Totals()
        for (n in names) for (seed in 31..32) {
            // có dữ liệu muộn (sau 150 s), mất 120 s giữa chừng, rồi có lại
            simulate(n, seed, 900.0, wander = true, graphAt = { t -> if (t < 150 || (t in 400.0..520.0)) empty else graphs.getValue(n) }, tot = tot)
        }
        assertTrue(tot.spawned > 20, "${tot.spawned}")
    }

    /** Không bị "kẹt": người đứng yên (trên đường, hoặc cách đường 15 m sau khi đi bộ ra đó) vẫn bị bắt. */
    @Test
    fun stationary_runner_is_still_caught() {
        for (n in names) for (offRoad in listOf(false, true)) {
            val g = graphs.getValue(n)
            val e = ZombieEngine(graphProvider = { g })
            e.init_engine(rng = ZombieMulberry32(5), difficulty = Difficulty.HARD)
            val start = g.nodes.values.filter { it.neighbors.size >= 3 }.minBy { haversine_distance(it.pos, PerfFixtures.center(g)) }.pos
            var pos = start
            var t = 0.0
            var caught = false
            val prevPos = HashMap<String, LatLng>()
            while (t < 1500 && !caught) {
                t += dt
                if (offRoad && haversine_distance(pos, start) < 45) pos = destination_point(pos, 77.0, 1.5 * dt)
                val r = e.step_simulation(dt, us(pos, t, 77.0, speed = 0.0))
                caught = r.events.any { it is SimEvent.Caught }
                if (!caught) check(g, e, r, pos, prevPos, "$n đứng yên offRoad=$offRoad t=$t")
            }
            assertTrue(caught, "$n offRoad=$offRoad: người đứng yên phải bị bắt")
        }
    }

    /** Offline hoàn toàn: người chạy rồi dừng lại vẫn bị zombie theo vệt chạy bắt; đứng yên từ đầu thì không có zombie. */
    @Test
    fun offline_zombies_follow_the_trail_and_catch_a_runner_who_stops() {
        val e = ZombieEngine(graphProvider = { RoadGraph() })
        e.init_engine(rng = ZombieMulberry32(3))
        var pos = LatLng(35.0, 139.0)
        var t = 0.0
        while (t < 60) {
            t += dt
            val r = e.step_simulation(dt, us(pos, t, 0.0, speed = 0.0))
            assertTrue(r.zombies.isEmpty() && r.pending.isEmpty(), "chưa chạy thì không có vệt: không sinh zombie ngoài đường")
        }
        var caught = false
        val prevPos = HashMap<String, LatLng>()
        while (t < 1500 && !caught) {
            t += dt
            if (t < 300) pos = destination_point(pos, if (t < 180) 20.0 else 110.0, 3.0 * dt)
            val r = e.step_simulation(dt, us(pos, t, 20.0, speed = if (t < 300) 3.0 else 0.0))
            caught = r.events.any { it is SimEvent.Caught }
            if (!caught) {
                val trail = e.trail_points()
                for (z in r.zombies) assertTrue(trail_dist(z.pos, trail, pos) <= 1.0, "t=$t ${z.id} rời vệt chạy")
            }
        }
        assertTrue(caught)
        assertEquals(true, e.get_engine_state().caught)
    }
}
