package com.thientn.zombierun.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** mulberry32 giống scripts/golden/_util.ts và tests/zombie_engine.test.ts (phép tính uint32 y hệt). Sao chép được trạng thái. */
class ZombieMulberry32(seed: Int) : () -> Double {
    var state: Int = seed

    override fun invoke(): Double {
        state += 0x6d2b79f5
        var t = state
        t = (t xor (t ushr 15)) * (t or 1)
        t = t xor (t + (t xor (t ushr 7)) * (t or 61))
        return ((t xor (t ushr 14)).toLong() and 0xffffffffL).toDouble() / 4294967296.0
    }
}

/** Đồ thị dùng chung cho test zombie: lấy đầu vào Overpass từ golden/road_network.json. */
object ZombieFixtures {
    private val rn: JsonElement = Golden.load("road_network")
    fun input(name: String): JsonElement = rn["graphs"].jsonArray.first { it["name"].jsonPrimitive.content == name }["input"]
    fun grid(): RoadGraph = build_graph(input("osm_grid_small"))
    fun city_a(): RoadGraph = build_graph(input("city_a"))
    /** Tâm lưới fixture: nút 1000 + 5*12 + 5 (như tests/zombie_engine.test.ts). */
    fun center(): LatLng = grid().nodes["1065"]!!.pos
}

/** Phát lại các ván có seed do scripts/golden/zombie_engine.ts ghi từ src/zombie_engine.ts. */
class ZombieEngineGoldenTest {
    private val g: JsonElement = Golden.load("zombie_engine")
    private val dt = g["dt"].num()

    private fun JsonElement.str(): String? = if (this is JsonNull) null else jsonPrimitive.content
    private fun JsonElement.bool() = jsonPrimitive.boolean

    private fun graph_for(name: String): RoadGraph = when (name) {
        "grid" -> ZombieFixtures.grid()
        "city_a" -> ZombieFixtures.city_a()
        "none" -> RoadGraph()
        "island" -> {
            val fx = ZombieFixtures.input("osm_grid_small").jsonObject
            build_graph(JsonObject(mapOf("elements" to JsonArray(fx["elements"]!!.jsonArray + g["extraElements"].jsonArray))))
        }
        else -> fail("đồ thị lạ $name")
    }

    private fun assertZombie(e: JsonElement, z: Zombie, w: String) {
        assertEquals(e["id"].str(), z.id, "$w.id")
        assertEquals(e["kind"].str(), z.kind.id, "$w.kind")
        assertClose(e["pos"].latLng(), z.pos, "$w.pos")
        val p = e["path"].jsonArray
        assertEquals(p.size, z.path.size, "$w.path.size")
        p.forEachIndexed { i, q -> assertClose(q.latLng(), z.path[i], "$w.path[$i]") }
        assertEquals(e["snapped"].bool(), z.snapped, "$w.snapped")
        assertClose(e["spawnedAt"].num(), z.spawnedAt, "$w.spawnedAt")
    }

    private fun assertPending(e: JsonElement, p: PendingSpawn, w: String) {
        assertEquals(e["id"].str(), p.id, "$w.id")
        assertEquals(e["kind"].str(), p.kind.id, "$w.kind")
        assertClose(e["pos"].latLng(), p.pos, "$w.pos")
        assertEquals(e["intersectionId"].str(), p.intersectionId, "$w.intersectionId")
        assertClose(e["spawnAtS"].num(), p.spawnAtS, "$w.spawnAtS")
    }

    private fun assertEvent(e: JsonElement, a: SimEvent, w: String) {
        assertEquals(e["type"].str(), a.type, "$w.type")
        when (a) {
            is SimEvent.IntersectionWarning -> {
                assertPending(e["spawn"], a.spawn, "$w.spawn")
                assertClose(e["etaS"].num(), a.etaS, "$w.etaS")
                assertClose(e["distanceM"].num(), a.distanceM, "$w.distanceM")
                assertEquals(e["dir"].str(), a.dir.id, "$w.dir")
            }
            is SimEvent.ZombieSpawned -> {
                assertZombie(e["zombie"], a.zombie, "$w.zombie")
                assertClose(e["distanceM"].num(), a.distanceM, "$w.distanceM")
                assertEquals(e["dir"].str(), a.dir.id, "$w.dir")
            }
            is SimEvent.ZombieNear -> {
                assertEquals(e["zombieId"].str(), a.zombieId, "$w.zombieId")
                assertClose(e["distanceM"].num(), a.distanceM, "$w.distanceM")
                assertEquals(e["dir"].str(), a.dir.id, "$w.dir")
                assertEquals(e["level"].str(), a.level.id, "$w.level")
            }
            is SimEvent.SpeedUp -> {
                assertClose(e["nearestM"].num(), a.nearestM, "$w.nearestM")
                assertClose(e["requiredMps"].num(), a.requiredMps, "$w.requiredMps")
            }
            is SimEvent.Caught -> assertEquals(e["zombieId"].str(), a.zombieId, "$w.zombieId")
        }
    }

    private fun Double?.orNull(e: JsonElement, w: String) {
        if (e is JsonNull) assertEquals(null, this, w) else assertClose(e.num(), this ?: fail("$w: Kotlin null"), w)
    }

    /** So trạng thái đầy đủ (TS get_engine_state() dạng JSON) với Kotlin. */
    private fun assertState(e: JsonElement, s: EngineState, w: String) {
        assertEquals(e["version"].jsonPrimitive.int, s.version, "$w.version")
        assertEquals(e["difficulty"].str(), s.difficulty?.id, "$w.difficulty")
        assertEquals(e["hordeSize"].jsonPrimitive.int, s.hordeSize, "$w.hordeSize")
        assertClose(e["baseSpeedKmh"].num(), s.baseSpeedKmh, "$w.baseSpeedKmh")
        assertClose(e["clockS"].num(), s.clockS, "$w.clockS")
        assertClose(e["nextSpawnAtS"].num(), s.nextSpawnAtS, "$w.nextSpawnAtS")
        assertEquals(e["spawnedCount"].jsonPrimitive.int, s.spawnedCount, "$w.spawnedCount")
        assertEquals(e["idCounter"].jsonPrimitive.int, s.idCounter, "$w.idCounter")
        assertEquals(e["zombies"].jsonArray.size, s.zombies.size, "$w.zombies.size")
        e["zombies"].jsonArray.forEachIndexed { i, z -> assertZombie(z, s.zombies[i], "$w.zombies[$i]") }
        assertEquals(e["pending"].jsonArray.size, s.pending.size, "$w.pending.size")
        e["pending"].jsonArray.forEachIndexed { i, p -> assertPending(p, s.pending[i], "$w.pending[$i]") }
        assertEquals(e["levels"].jsonObject.mapValues { it.value.str() }, s.levels.mapValues { it.value.id }, "$w.levels")
        assertEquals(e["repathAtS"].jsonObject.keys.toList(), s.repathAtS.keys.toList(), "$w.repathAtS.keys")
        e["repathAtS"].jsonObject.forEach { (k, v) -> assertClose(v.num(), s.repathAtS[k]!!, "$w.repathAtS.$k") }
        s.lastSpeedUpAtS.orNull(e["lastSpeedUpAtS"], "$w.lastSpeedUpAtS")
        s.lastHeading.orNull(e["lastHeading"], "$w.lastHeading")
        assertEquals(e["caught"].bool(), s.caught, "$w.caught")
        assertEquals(e["caughtBy"].str(), s.caughtBy, "$w.caughtBy")
    }

    /** Dạng rút gọn ghi mỗi FULL_EVERY bước / khi có sự kiện. */
    private fun assertCompact(f: JsonElement, s: EngineState, w: String) {
        val zs = f["z"].jsonArray
        assertEquals(zs.map { it.jsonArray[0].str() }, s.zombies.map { it.id }, "$w.z.ids")
        zs.forEachIndexed { i, r ->
            val a = r.jsonArray
            val z = s.zombies[i]
            assertEquals(a[1].str(), z.kind.id, "$w.z[$i].kind")
            assertClose(LatLng(a[2].num(), a[3].num()), z.pos, "$w.z[$i].pos")
            assertEquals(a[4].jsonPrimitive.int, z.path.size, "$w.z[$i].pathLen")
            assertEquals(a[5].bool(), z.snapped, "$w.z[$i].snapped")
            assertClose(a[6].num(), z.spawnedAt, "$w.z[$i].spawnedAt")
        }
        val ps = f["p"].jsonArray
        assertEquals(ps.map { it.jsonArray[0].str() }, s.pending.map { it.id }, "$w.p.ids")
        ps.forEachIndexed { i, r ->
            val a = r.jsonArray
            val p = s.pending[i]
            assertEquals(a[1].str(), p.kind.id, "$w.p[$i].kind")
            assertClose(LatLng(a[2].num(), a[3].num()), p.pos, "$w.p[$i].pos")
            assertEquals(a[4].str(), p.intersectionId, "$w.p[$i].intersectionId")
            assertClose(a[5].num(), p.spawnAtS, "$w.p[$i].spawnAtS")
        }
        assertEquals(f["lv"].jsonObject.mapValues { it.value.str() }, s.levels.mapValues { it.value.id }, "$w.levels")
        assertEquals(f["rp"].jsonObject.keys.toList(), s.repathAtS.keys.toList(), "$w.repathAtS.keys")
        f["rp"].jsonObject.forEach { (k, v) -> assertClose(v.num(), s.repathAtS[k]!!, "$w.repathAtS.$k") }
        val n = f["n"].jsonArray
        assertClose(n[0].num(), s.nextSpawnAtS, "$w.nextSpawnAtS")
        assertEquals(n[1].jsonPrimitive.int, s.spawnedCount, "$w.spawnedCount")
        assertEquals(n[2].jsonPrimitive.int, s.idCounter, "$w.idCounter")
        s.lastSpeedUpAtS.orNull(n[3], "$w.lastSpeedUpAtS")
        s.lastHeading.orNull(n[4], "$w.lastHeading")
        assertEquals(n[5].bool(), s.caught, "$w.caught")
        assertEquals(n[6].str(), s.caughtBy, "$w.caughtBy")
    }

    @Test
    fun seeded_runs_match_ts() {
        var nSteps = 0
        var nEvents = 0
        var nTrips = 0
        val runs = g["runs"].jsonArray
        for (run in runs) {
            val name = run["name"].str()!!
            val graph = graph_for(run["graph"].str()!!)
            val rng = ZombieMulberry32(run["seed"].jsonPrimitive.int)
            val logs = mutableListOf<String>()
            val onLog: (EngineLog) -> Unit = { e ->
                logs.add(
                    when (e) {
                        is EngineLog.ZombieUnsnapped -> "${e.type}:${e.id}"
                        is EngineLog.Caught -> "${e.type}:${e.id}"
                        is EngineLog.SpawnRepicked -> "${e.type}:${e.id}"
                        EngineLog.SpawnDeferred -> e.type
                    },
                )
            }
            var engine = LegacyZombieEngine()
            engine.init_engine(
                rng = rng,
                graph = graph,
                hordeSize = run["hordeSize"].jsonPrimitive.int,
                baseSpeedKmh = run["baseSpeedKmh"].num(),
                difficulty = Difficulty.from_id(run["difficulty"].str()),
                onLog = onLog,
            )
            val steps = run["steps"].jsonArray
            val roundTripAt = run["roundTripAt"].let { if (it is JsonNull) -1 else it.jsonPrimitive.int }
            var elapsed = 0.0
            var k = 0
            outer@ for (seg in run["segs"].jsonArray) {
                val n = seg["n"].jsonPrimitive.int
                val sdt = seg["dt"].num()
                val from = seg["from"].latLng()
                val to = seg["to"].latLng()
                val paused = seg["paused"].bool()
                for (i in 1..n) {
                    if (k >= steps.size) break@outer
                    val w = "$name#$k"
                    if (k == roundTripAt) {
                        // Trạng thái TS (JSON) phải khớp trạng thái Kotlin; ván tiếp tục trên một engine mới khôi phục
                        // từ chính chuỗi JSON của TS (định dạng tương thích chéo), còn JSON của Kotlin phải đọc lại y hệt.
                        val tsJson = run["tsState"].str()!!
                        assertState(Json.parseToJsonElement(tsJson), engine.get_engine_state(), "$w.tsState")
                        val mine = engine.get_engine_state()
                        val probe = LegacyZombieEngine()
                        assertTrue(probe.restore_engine_state(engine.get_engine_state_json()), "$w: restore JSON Kotlin")
                        assertEquals(mine, probe.get_engine_state(), "$w: round-trip JSON Kotlin")
                        val e2 = LegacyZombieEngine()
                        e2.init_engine(rng = rng, graph = graph, onLog = onLog)
                        assertTrue(e2.restore_engine_state(tsJson), "$w: restore JSON TS")
                        engine = e2
                        nTrips++
                    }
                    val f = i.toDouble() / n
                    val pos = LatLng(from.lat + (to.lat - from.lat) * f, from.lng + (to.lng - from.lng) * f)
                    if (!paused) elapsed += max0(sdt)
                    val us = UserState(
                        fix = SmoothedFix(pos.lat, pos.lng, 5.0, js_round(elapsed * 1000).toLong(), seg["speed"].num(), seg["heading"].numOrNull()),
                        paused = paused,
                        elapsedS = if (seg["nanElapsed"].bool()) Double.NaN else elapsed,
                    )
                    logs.clear()
                    val r = engine.step_simulation(sdt, us)
                    val s = engine.get_engine_state()
                    val exp = steps[k]
                    // tóm tắt mỗi bước
                    val d = exp["d"].jsonArray
                    assertEquals(d[0].jsonPrimitive.int, r.zombies.size, "$w: số zombie")
                    assertEquals(d[1].jsonPrimitive.int, r.pending.size, "$w: số pending")
                    assertClose(d[2].num(), r.zombies.sumOf { it.pos.lat }, "$w: Σlat")
                    assertClose(d[3].num(), r.zombies.sumOf { it.pos.lng }, "$w: Σlng")
                    assertEquals(d[4].jsonPrimitive.int, r.zombies.sumOf { it.path.size }, "$w: Σpath")
                    assertClose(d[5].num(), s.clockS, "$w: clockS")
                    assertEquals(r.zombies, s.zombies, "$w: SimResult.zombies = state")
                    assertEquals(r.pending, s.pending, "$w: SimResult.pending = state")
                    // sự kiện
                    val evs = (exp.jsonObject["e"] as? JsonArray) ?: JsonArray(emptyList())
                    assertEquals(evs.map { it["type"].str() }, r.events.map { it.type }, "$w: loại sự kiện")
                    evs.forEachIndexed { j, e -> assertEvent(e, r.events[j], "$w.e[$j]") }
                    nEvents += evs.size
                    val expLogs = (exp.jsonObject["l"] as? JsonArray)?.map { it.str() } ?: emptyList()
                    assertEquals(expLogs, logs, "$w: log")
                    exp.jsonObject["f"]?.let { assertCompact(it, s, w) }
                    k++
                    nSteps++
                }
            }
            assertEquals(steps.size, k, "$name: số bước")
            assertState(run["final"], engine.get_engine_state(), "$name.final")
        }
        assertTrue(runs.size >= 30 && nSteps > 9000 && nEvents > 500 && nTrips >= 10, "runs=${runs.size} steps=$nSteps events=$nEvents trips=$nTrips")
        println("zombie_engine golden: ${runs.size} runs, $nSteps steps, $nEvents events, $nTrips round-trips")
    }

    private fun max0(x: Double) = if (x > 0) x else 0.0
}
