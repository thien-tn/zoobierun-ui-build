package com.thientn.zombierun.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.add
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.measureTime

/** Port các ca chính của tests/zombie_engine.test.ts và phần động cơ của tests/integration.mock_gps.test.ts. */
class ZombieEngineTest {
    private val Z = ZombieEngineConfig.zombie
    private val DT = ZombieEngineConfig.sim.tickMs / 1000.0
    private val grid = ZombieFixtures.grid()
    private val C = ZombieFixtures.center()
    private var e = LegacyZombieEngine()

    private fun us(pos: LatLng, t: Double, speed: Double = 0.0, heading: Double? = 0.0, paused: Boolean = false) =
        UserState(SmoothedFix(pos.lat, pos.lng, 5.0, (t * 1000).toLong(), speed, heading), paused, t)

    private class Rec(val t: Double, val r: SimResult)

    private fun run(t0: Double, durS: Double, speed: Double = 0.0, heading: Double? = 0.0, posAt: (Double) -> LatLng): List<Rec> {
        val out = mutableListOf<Rec>()
        var t = t0 + DT
        while (t <= t0 + durS + 1e-9) {
            val r = e.step_simulation(DT, us(posAt(t), t, speed, heading))
            out.add(Rec(t, r))
            if (r.events.any { it is SimEvent.Caught }) break
            t += DT
        }
        return out
    }

    private inline fun <reified T : SimEvent> evs(recs: List<Rec>): List<Pair<Double, T>> =
        recs.flatMap { x -> x.r.events.filterIsInstance<T>().map { x.t to it } }

    private fun close(a: Double, b: Double, eps: Double = 1e-5) = assertTrue(abs(a - b) < eps, "$a ≉ $b")

    // ------------------------------------------------------------ spawning
    @Test
    fun warning_precedes_spawn_at_intersection_within_range() {
        e.init_engine(rng = ZombieMulberry32(1), graph = grid, hordeSize = 2)
        val recs = run(0.0, Z.firstSpawnDelayS + Z.spawnIntervalS + Z.warnLeadS + 1) { C }
        val warns = evs<SimEvent.IntersectionWarning>(recs)
        val spawns = evs<SimEvent.ZombieSpawned>(recs)
        assertEquals(2, warns.size)
        assertEquals(2, spawns.size)
        close(Z.firstSpawnDelayS, warns[0].first)
        close(Z.spawnIntervalS, warns[1].first - warns[0].first)
        for (k in 0..1) {
            val w = warns[k].second
            val s = spawns[k].second
            assertEquals(Z.warnLeadS, w.etaS)
            close(Z.warnLeadS, spawns[k].first - warns[k].first)
            assertEquals(w.spawn.id, s.zombie.id)
            assertTrue(w.distanceM >= Z.spawnMinM && w.distanceM <= Z.spawnMaxM)
            assertTrue(s.zombie.snapped)
            val node = grid.nodes[w.spawn.intersectionId]!!
            assertTrue(node.neighbors.size >= RoadNetworkConfig.road.intersectionMinDegree)
            assertEquals(node.pos, s.zombie.pos)
        }
    }

    @Test
    fun prefers_intersections_ahead_of_heading() {
        for (heading in listOf(0.0, 90.0, 180.0, 270.0)) {
            e.init_engine(rng = ZombieMulberry32(heading.toInt() + 7), graph = ZombieFixtures.grid(), hordeSize = 1)
            val recs = run(0.0, Z.firstSpawnDelayS + DT, heading = heading) { C }
            assertEquals(RelDir.FRONT, evs<SimEvent.IntersectionWarning>(recs)[0].second.dir)
        }
    }

    @Test
    fun fallback_on_empty_graph() {
        e.init_engine(rng = ZombieMulberry32(3), graph = RoadGraph(), hordeSize = 1)
        val recs = run(0.0, Z.firstSpawnDelayS + Z.warnLeadS + 1) { C }
        val w = evs<SimEvent.IntersectionWarning>(recs)[0]
        val s = evs<SimEvent.ZombieSpawned>(recs)[0]
        assertTrue(w.first < s.first)
        assertNull(w.second.spawn.intersectionId)
        assertFalse(s.second.zombie.snapped)
        assertTrue(s.second.distanceM >= Z.spawnMinM - 1e-6 && s.second.distanceM <= Z.spawnMaxM + 1e-6)
    }

    @Test
    fun never_spawns_on_top_of_user() {
        val logs = mutableListOf<EngineLog>()
        e.init_engine(rng = ZombieMulberry32(5), graph = grid, hordeSize = 1, onLog = { logs.add(it) })
        val recs = run(0.0, Z.firstSpawnDelayS + DT) { C }
        val target = evs<SimEvent.IntersectionWarning>(recs)[0].second.spawn.pos
        val recs2 = run(recs.last().t, Z.warnLeadS + 1) { target }
        val s = evs<SimEvent.ZombieSpawned>(recs2)[0].second
        assertTrue(s.distanceM >= Z.catchRadiusM * 4)
        assertEquals(0, evs<SimEvent.Caught>(recs2).size)
        assertTrue(logs.any { it is EngineLog.SpawnRepicked })
    }

    @Test
    fun horde_cap() {
        e.init_engine(rng = ZombieMulberry32(9), graph = grid, hordeSize = 3, baseSpeedKmh = 0.0)
        val recs = run(0.0, 400.0) { C }
        for (x in recs) assertTrue(x.r.zombies.size + x.r.pending.size <= 3)
        assertEquals(3, evs<SimEvent.IntersectionWarning>(recs).size)
        assertEquals(3, evs<SimEvent.ZombieSpawned>(recs).size)
    }

    // ------------------------------------------------------------ pause / caught / escape
    @Test
    fun paused_freezes_everything() {
        e.init_engine(rng = ZombieMulberry32(11), graph = grid, hordeSize = 2)
        val recs = run(0.0, Z.firstSpawnDelayS + Z.warnLeadS + 3) { C }
        val before = e.get_engine_state()
        assertTrue(before.zombies.size + before.pending.size > 0)
        val t = recs.last().t
        for (k in 1..200) {
            val r = e.step_simulation(DT, us(destination_point(C, 0.0, k.toDouble()), t + k, paused = true))
            assertEquals(emptyList(), r.events)
        }
        assertEquals(before, e.get_engine_state())
    }

    @Test
    fun stationary_user_is_caught_within_bounded_time() {
        val minSpeed = (Z.baseSpeedKmh / 3.6) * Z.kinds.values.minOf { it.multiplier }
        val bound = Z.firstSpawnDelayS + Z.warnLeadS + (Z.spawnMaxM * sqrt(2.0) + 2 * 80) / minSpeed
        for (seed in 1..5) {
            e.init_engine(rng = ZombieMulberry32(seed), graph = ZombieFixtures.grid())
            val recs = run(0.0, bound) { C }
            assertEquals(1, evs<SimEvent.Caught>(recs).size, "seed $seed")
            assertTrue(e.get_engine_state().caught)
            assertEquals(emptyList(), e.step_simulation(DT, us(C, bound + 10)).events)
        }
    }

    @Test
    fun stationary_user_on_empty_graph_is_caught() {
        e.init_engine(rng = ZombieMulberry32(2), graph = RoadGraph(), hordeSize = 1)
        assertEquals(1, evs<SimEvent.Caught>(run(0.0, 1200.0) { C }).size)
    }

    @Test
    fun runner_escapes_walker() {
        var tested = 0
        var seed = 1
        while (seed <= 30 && tested < 3) {
            e.init_engine(rng = ZombieMulberry32(seed), graph = ZombieFixtures.grid(), hordeSize = 1)
            val pre = run(0.0, Z.firstSpawnDelayS + Z.warnLeadS) { C }
            val sp = evs<SimEvent.ZombieSpawned>(pre).firstOrNull()?.second
            if (sp == null || sp.zombie.kind != ZombieKind.WALKER) {
                seed++
                continue
            }
            tested++
            val away = bearing(sp.zombie.pos, C)
            val t0 = pre.last().t
            val v = 3.0
            val recs = run(t0, 5 * 60.0, v, away) { t -> destination_point(C, away, v * (t - t0)) }
            assertEquals(0, evs<SimEvent.Caught>(recs).size, "seed $seed")
            val userEnd = destination_point(C, away, v * (recs.last().t - t0))
            assertTrue(haversine_distance(recs.last().r.zombies[0].pos, userEnd) > sp.distanceM)
            seed++
        }
        assertEquals(3, tested)
    }

    // ------------------------------------------------------------ alerts
    private fun one_zombie_state(pos: LatLng): EngineState {
        e.init_engine(rng = ZombieMulberry32(1), graph = RoadGraph(), hordeSize = 1, baseSpeedKmh = 0.0)
        return e.get_engine_state().copy(
            zombies = listOf(Zombie("z1", ZombieKind.WALKER, pos, emptyList(), false, 0.0)),
            spawnedCount = 1,
            levels = mapOf("z1" to AlertLevel.NONE),
        )
    }

    @Test
    fun hysteresis_no_spam_around_thresholds() {
        assertTrue(e.restore_engine_state(one_zombie_state(C)))
        val seq = listOf(120, 95, 105, 95, 105, 95, 115, 95, 35, 45, 35, 55, 35)
        val got = mutableListOf<String>()
        seq.forEachIndexed { k, d ->
            val r = e.step_simulation(DT, us(destination_point(C, 180.0, d.toDouble()), 100.0 + k, 5.0, 0.0))
            for (ev in r.events) if (ev is SimEvent.ZombieNear) got.add("$d:${ev.level.id}:${ev.dir.id}")
        }
        assertEquals(listOf("95:approach:front", "95:approach:front", "35:danger:front", "35:danger:front"), got)
    }

    @Test
    fun speed_up_when_slow_and_rate_limited() {
        e.restore_engine_state(one_zombie_state(destination_point(C, 90.0, Z.speedUpM - 10)))
        var n = 0
        var t = 0.0
        while (t < Z.repathIntervalS * 3) {
            for (ev in e.step_simulation(DT, us(C, 100 + t)).events) if (ev is SimEvent.SpeedUp) {
                n++
                assertTrue(ev.requiredMps >= Z.minUserSpeedMps)
            }
            t += DT
        }
        assertEquals(3, n)
        e.restore_engine_state(one_zombie_state(destination_point(C, 90.0, Z.speedUpM - 10)))
        assertFalse(e.step_simulation(DT, us(C, 100.0, Z.minUserSpeedMps + 1)).events.any { it is SimEvent.SpeedUp })
    }

    // ------------------------------------------------------------ state persistence
    @Test
    fun round_trip_continues_identically() {
        val path = { t: Double -> destination_point(destination_point(C, 0.0, 1.5 * t), 90.0, 50 * sin(t / 20)) }
        val rs = ZombieMulberry32(42)
        e.init_engine(rng = rs, graph = grid, hordeSize = 4)
        run(0.0, 40.0, 1.5) { path(it) }
        val snap = e.get_engine_state_json()
        val rsCopy = ZombieMulberry32(0).also { it.state = rs.state }
        val a = run(40.0, 120.0, 1.5) { path(it) }.map { it.r }

        e = LegacyZombieEngine()
        e.init_engine(rng = rsCopy, graph = grid, hordeSize = 4)
        assertTrue(e.restore_engine_state(snap))
        val b = run(40.0, 120.0, 1.5) { path(it) }.map { it.r }
        assertEquals(a, b)
        assertTrue(a.any { it.events.isNotEmpty() })
    }

    @Test
    fun invalid_restore_returns_false_and_keeps_state() {
        e.init_engine(rng = ZombieMulberry32(1), graph = grid)
        val good = e.get_engine_state()
        val gj = Json.parseToJsonElement(e.get_engine_state_json()).jsonObject
        fun with(k: String, v: kotlinx.serialization.json.JsonElement) = JsonObject(gj + (k to v))
        val bad = listOf(
            "null", "42", "{}", "[]", "not json",
            with("version", JsonPrimitive(99)).toString(),
            with("zombies", buildJsonArray {
                add(buildJsonObject {
                    put("id", "x"); put("kind", "dragon"); put("pos", buildJsonObject { put("lat", 0); put("lng", 0) })
                    put("path", buildJsonArray {}); put("snapped", true); put("spawnedAt", 0)
                })
            }).toString(),
            with("pending", buildJsonArray {
                add(buildJsonObject {
                    put("id", "p"); put("kind", "walker"); put("pos", buildJsonObject { put("lat", "a"); put("lng", 0) })
                    put("intersectionId", null as String?); put("spawnAtS", 1)
                })
            }).toString(),
            with("nextSpawnAtS", JsonPrimitive("NaN")).toString(),
            with("levels", buildJsonObject { put("z1", "panic") }).toString(),
            JsonObject(gj + ("hordeSize" to JsonPrimitive(0)) + ("spawnedCount" to JsonPrimitive(1))).toString(),
            with("difficulty", JsonPrimitive("nope")).toString(),
            with("caughtBy", JsonPrimitive(false)).toString(),
            JsonObject(gj - "lastHeading").toString(),
        )
        for (b in bad) assertFalse(e.restore_engine_state(b), b)
        assertEquals(good, e.get_engine_state())
    }

    @Test
    fun json_format_matches_ts_shape() {
        e.init_engine(rng = ZombieMulberry32(1), graph = grid, difficulty = Difficulty.EASY)
        val j = Json.parseToJsonElement(e.get_engine_state_json()).jsonObject
        assertEquals(JsonPrimitive(1), j["version"])
        assertEquals(JsonPrimitive("easy"), j["difficulty"])
        assertEquals(kotlinx.serialization.json.JsonNull, j["caughtBy"]) // null ghi rõ (bản TS bắt buộc)
        // snapshot cũ (thiếu difficulty) → 'hard' khi chạy, và không ghi difficulty ra lại
        val old = JsonObject(j - "difficulty").toString()
        assertTrue(e.restore_engine_state(old))
        assertNull(e.get_engine_state().difficulty)
        assertFalse(Json.parseToJsonElement(e.get_engine_state_json()).jsonObject.containsKey("difficulty"))
        // khoá lạ (ví dụ do phiên bản sau thêm) bị bỏ qua như JSON.parse ở bản TS
        assertTrue(e.restore_engine_state(JsonObject(j + ("extra" to JsonPrimitive(1))).toString()))
    }

    // ------------------------------------------------------------ difficulty
    private fun dirs_for(difficulty: Difficulty, graph: () -> RoadGraph): Set<RelDir> {
        val seen = LinkedHashSet<RelDir>()
        for (heading in listOf(0, 90, 180, 270)) for (seed in 1..6) {
            e.init_engine(rng = ZombieMulberry32(seed * 31 + heading), graph = graph(), hordeSize = 3, difficulty = difficulty)
            val recs = run(0.0, Z.firstSpawnDelayS + 2 * Z.spawnIntervalS + 1, heading = heading.toDouble()) { C }
            for ((_, w) in evs<SimEvent.IntersectionWarning>(recs)) seen.add(w.dir)
        }
        return seen
    }

    @Test
    fun difficulty_spawn_directions() {
        assertEquals(setOf(RelDir.BACK), dirs_for(Difficulty.EASY) { grid })
        val normal = dirs_for(Difficulty.NORMAL) { grid }
        assertFalse(RelDir.FRONT in normal)
        assertTrue(normal.isNotEmpty())
        assertTrue(RelDir.FRONT in dirs_for(Difficulty.HARD) { grid })
        // không có đường: cung dự phòng vẫn theo độ khó
        assertEquals(setOf(RelDir.BACK), dirs_for(Difficulty.EASY) { RoadGraph() })
        assertFalse(RelDir.FRONT in dirs_for(Difficulty.NORMAL) { RoadGraph() })
    }

    @Test
    fun difficulty_survives_restore() {
        e.init_engine(rng = ZombieMulberry32(1), graph = grid, difficulty = Difficulty.EASY)
        val snap = e.get_engine_state()
        assertEquals(Difficulty.EASY, snap.difficulty)
        assertTrue(e.restore_engine_state(snap))
        assertEquals(Difficulty.EASY, e.get_engine_state().difficulty)
    }

    // ------------------------------------------------------------ phần động cơ của integration.mock_gps.test.ts
    @Test
    fun integration_stationary_runner_warned_spawned_then_caught() {
        val game = GameSettings(PresetId.JOG, null, 15, 4.5, 5, false)
        e.init_engine(game, rng = ZombieMulberry32(7), graph = grid)
        val recs = run(0.0, 5 * 60.0) { C }
        val types = recs.flatMap { r -> r.r.events.map { it.type } }
        val iWarn = types.indexOf("intersection_warning")
        val iSpawn = types.indexOf("zombie_spawned")
        assertTrue(iWarn >= 0 && iSpawn > iWarn)
        assertTrue(recs.any { r -> r.r.events.any { (it is SimEvent.ZombieNear && it.level == AlertLevel.DANGER) || it is SimEvent.SpeedUp } })
        assertEquals("caught", types.last())
        assertTrue(recs.last().t < 5 * 60.0)
    }

    @Test
    fun integration_fleeing_runner_survives() {
        e.init_engine(rng = ZombieMulberry32(11), graph = grid, hordeSize = 3)
        var cur = C
        var heading = 0.0
        var lastFeed = -1
        var t = DT
        val dur = 5 * 60.0 + 1
        var caught = false
        while (t <= dur + 1e-9) {
            if (t.toInt() != lastFeed) {
                lastFeed = t.toInt()
                val st = e.get_engine_state()
                val threats = st.zombies.map { it.pos } + st.pending.map { it.pos }
                if (threats.isNotEmpty()) {
                    val nearest = threats.minBy { haversine_distance(cur, it) }
                    val want = bearing(nearest, cur)
                    val diff = ((want - heading + 540) % 360) - 180
                    heading = (heading + max(-30.0, min(30.0, diff)) + 360) % 360
                }
                cur = destination_point(cur, heading, 4.0)
            }
            val r = e.step_simulation(DT, us(cur, t, 4.0, heading))
            if (r.events.any { it is SimEvent.Caught }) caught = true
            t += DT
        }
        assertFalse(caught)
        assertTrue(e.get_engine_state().spawnedCount > 0)
    }

    @Test
    fun integration_crash_mid_run_restores_and_continues() {
        e.init_engine(rng = ZombieMulberry32(3), graph = grid)
        run(0.0, 40.0, 2.0) { t -> destination_point(C, 0.0, 2 * t) }
        val saved = e.get_engine_state_json()
        val before = e.get_engine_state()
        assertTrue(before.zombies.size + before.pending.size > 0)
        // "crash": engine mới, rng khác
        e = LegacyZombieEngine(graphProvider = { grid })
        e.init_engine(rng = ZombieMulberry32(99))
        assertTrue(e.restore_engine_state(saved))
        assertEquals(before, e.get_engine_state())
        assertEquals(before.zombies.map { it.id }, e.get_engine_state().zombies.map { it.id })
        run(40.0, 10.0, 2.0) { t -> destination_point(C, 0.0, 2 * t) }
        assertTrue(e.get_engine_state().clockS > before.clockS + 9)
    }

    @Test
    fun config_is_single_source() {
        assertEquals(Z.catchRadiusM, FEEDBACK_CONFIG.catchRadiusM)
        assertEquals(Z.approachM, FEEDBACK_CONFIG.approachM)
        assertEquals(Z.dangerM, FEEDBACK_CONFIG.dangerM)
        assertEquals(Z.spawnMaxM, RoadNetworkConfig.road.zombieSpawnMaxM)
    }

    // ------------------------------------------------------------ hiệu năng (in ra, không kiểm)
    /** Lưới đường vuông n×n bước ~80 m, hàng giữa là đường lớn, vài vạch qua đường. */
    private fun big_grid(n: Int): RoadGraph = build_graph(buildJsonObject {
        put("elements", buildJsonArray {
            val id = { r: Int, c: Int -> 1_000_000 + r * 1000 + c }
            for (r in 0 until n) for (c in 0 until n) add(buildJsonObject {
                put("type", "node"); put("id", id(r, c)); put("lat", 35.0 + r * 0.00072); put("lon", 139.0 + c * 0.00088)
                if (r == n / 2 && c % 4 == 0) put("tags", buildJsonObject { put("highway", "crossing") })
            })
            var w = 1
            for (r in 0 until n) add(buildJsonObject {
                put("type", "way"); put("id", w++); put("nodes", buildJsonArray { for (c in 0 until n) add(id(r, c)) })
                put("tags", buildJsonObject { put("highway", if (r == n / 2) "primary" else "residential") })
            })
            for (c in 0 until n) add(buildJsonObject {
                put("type", "way"); put("id", w++); put("nodes", buildJsonArray { for (r in 0 until n) add(id(r, c)) })
                put("tags", buildJsonObject { put("highway", "service") })
            })
        })
    })

    @Test
    fun perf_40_zombie_horde() {
        for ((name, g) in listOf("osm_grid_small" to grid, "city_a" to ZombieFixtures.city_a(), "grid40x40" to big_grid(40))) {
            val lat0 = g.nodes.values.map { it.pos.lat }.average()
            val lng0 = g.nodes.values.map { it.pos.lng }.average()
            val center = g.nodes.values.minBy { abs(it.pos.lat - lat0) + abs(it.pos.lng - lng0) }.pos
            // 40 zombie (đủ loại) đặt ở các nút cách người dùng >= 250 m, chưa có đường: lần lập đường đầu rơi vào tick đầu
            val rnd = ZombieMulberry32(1)
            val far = g.nodes.values.filter { haversine_distance(center, it.pos) >= 250 }
            val kinds = ZombieKind.entries
            val zs = (1..40).map { i ->
                Zombie("z$i", kinds[i % 3], far[(rnd() * far.size).toInt()].pos, emptyList(), true, 0.0)
            }
            e = LegacyZombieEngine()
            e.init_engine(rng = rnd, graph = g, hordeSize = 40)
            val s0 = e.get_engine_state()
            assertTrue(
                e.restore_engine_state(
                    s0.copy(
                        zombies = zs, spawnedCount = 40, idCounter = 40,
                        levels = zs.associate { it.id to AlertLevel.NONE },
                        repathAtS = zs.withIndex().associate { (i, z) -> z.id to i * 0.125 }, // lập đường rải đều trong 5 s
                    ),
                ),
            )
            // người dùng chạy thẳng 3 m/s theo hướng Bắc rồi quay lại (đi về)
            val pos = { t: Double -> destination_point(center, if ((t / 40).toInt() % 2 == 0) 0.0 else 180.0, 3 * (t % 40)) }
            val steps = 160
            var maxUs = 0L
            var t = 0.0
            val total = measureTime {
                repeat(steps) {
                    t += DT
                    val d = measureTime { e.step_simulation(DT, us(pos(t), t, 3.0, 0.0)) }
                    maxUs = max(maxUs, d.inWholeMicroseconds)
                }
            }
            val st = e.get_engine_state()
            println(
                "perf $name (${g.nodes.size} nút, ${st.zombies.size} zombie): ${"%.1f".format(total.inWholeMicroseconds.toDouble() / steps)} µs/bước TB, " +
                    "max $maxUs µs, caught=${st.caught}",
            )
        }
    }
}
