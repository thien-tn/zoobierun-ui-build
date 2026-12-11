package com.thientn.zombierun.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Đầu vào Overpass gọn cho test: node(id, lat, lon, tags), way(id, refs, tags). */
private class Osm {
    private val els = mutableListOf<JsonElement>()
    fun node(id: Any, lat: Double, lon: Double, tags: Map<String, String>? = null) = apply {
        els.add(buildJsonObject {
            put("type", "node")
            if (id is Number) put("id", id) else put("id", id.toString())
            put("lat", lat); put("lon", lon)
            if (tags != null) put("tags", buildJsonObject { tags.forEach { (k, v) -> put(k, v) } })
        })
    }
    fun way(id: Any, refs: List<Any>, tags: Map<String, String>? = null) = apply {
        els.add(buildJsonObject {
            put("type", "way")
            put("id", id.toString())
            put("nodes", buildJsonArray { refs.forEach { add(if (it is Number) JsonPrimitive(it) else JsonPrimitive(it.toString())) } })
            if (tags != null) put("tags", buildJsonObject { tags.forEach { (k, v) -> put(k, v) } })
        })
    }
    fun json(): JsonElement = buildJsonObject { put("elements", JsonArray(els)) }
    fun graph() = build_graph(json())
}

private fun pathLen(p: List<LatLng>) = (1 until p.size).sumOf { haversine_distance(p[it - 1], p[it]) }

/** Port các assertion chính của tests/road_network.test.ts. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class RoadNetworkTest {
    private val fixture: JsonElement = (Golden.load("road_network") as JsonElement)["graphs"].jsonArray.first { it["name"].toString() == "\"osm_grid_small\"" }["input"]
    private val n = 12
    private fun gid(r: Int, c: Int) = (1000 + r * n + c).toString()
    private val g = build_graph(fixture)

    @Test
    fun build_graph_nodes_edges_degrees() {
        assertEquals(144 + 11 + 2, g.nodes.size)
        assertEquals(4, g.nodes[gid(5, 5)]!!.neighbors.size)
        assertEquals(3, g.nodes[gid(5, 0)]!!.neighbors.size)
        assertEquals(2, g.nodes[gid(11, 11)]!!.neighbors.size)
        assertEquals(4, g.nodes[gid(3, 11)]!!.neighbors.size)
        assertEquals(listOf(gid(3, 11)), g.nodes["6003"]!!.neighbors)
        assertEquals(2, g.nodes["5000"]!!.neighbors.size)
        for (x in g.nodes.values) for (nb in x.neighbors) assertTrue(g.nodes[nb]!!.neighbors.contains(x.id))
    }

    @Test
    fun build_graph_tolerates_malformed() {
        assertFalse(g.nodes.containsKey("9999"))
        assertFalse(g.nodes.containsKey("424242"))
        assertEquals(0, build_graph(null).nodes.size)
        assertEquals(0, build_graph(parse_overpass_json("""{"elements":"x"}""")).nodes.size)
        assertEquals(0, build_graph(parse_overpass_json("""{"elements":[{"type":"way","id":1,"nodes":[1,2]}]}""")).nodes.size)
    }

    @Test
    fun merge_graph_unions_neighbours() {
        val a = Osm().node(1, 0.0, 0.0).node(2, 0.0, 0.001).way(1, listOf(1, 2)).graph()
        val b = Osm().node(1, 0.0, 0.0).node(3, 0.001, 0.0).way(2, listOf(1, 3)).graph()
        merge_graph(a, b)
        assertEquals(3, a.nodes.size)
        assertEquals(listOf("2", "3"), a.nodes["1"]!!.neighbors.sorted())
    }

    @Test
    fun query_intersections_radius_degree_sort() {
        val center = g.nodes[gid(5, 5)]!!.pos
        val res = query_intersections(g, center, null, 170.0)
        assertTrue(res.isNotEmpty())
        for (i in res) {
            assertTrue(i.distanceM <= 170)
            assertTrue(i.degree >= RoadNetworkConfig.road.intersectionMinDegree)
        }
        for (k in 1 until res.size) assertTrue(res[k].distanceM >= res[k - 1].distanceM)
        val all = query_intersections(g, center, null, 5000.0)
        assertNull(all.find { it.id == "5000" })
        assertNull(all.find { it.id == gid(11, 11) })
        assertNull(all.find { it.id == "6003" })
    }

    @Test
    fun query_intersections_ahead_first() {
        val center = g.nodes[gid(5, 5)]!!.pos
        val res = query_intersections(g, center, 0.0, 250.0)
        assertEquals(gid(6, 5), res.first { it.distanceM > 1 }.id)
        val firstBehind = res.indexOfFirst { it.pos.lat < center.lat - 1e-6 && abs(it.pos.lng - center.lng) < 1e-6 }
        val lastAhead = res.indexOfLast { it.pos.lat > center.lat + 1e-6 && abs(it.pos.lng - center.lng) < 1e-6 }
        assertTrue(lastAhead < firstBehind)
    }

    @Test
    fun shortest_path_manhattan_on_grid() {
        val a = g.nodes[gid(2, 2)]!!.pos
        val b = g.nodes[gid(8, 9)]!!.pos
        val p = shortest_path(g, a, b)!!
        assertEquals(a, p.first())
        assertEquals(b, p.last())
        val manhattan = 6 * 80 + 7 * 80.0
        assertTrue(abs(pathLen(p) - manhattan) < manhattan * 0.02)
    }

    @Test
    fun shortest_path_null_on_disconnected_or_empty() {
        val iso = Osm().node(1, 22.0, 106.0).node(2, 22.001, 106.0).way(1, listOf(1, 2)).graph()
        val g2 = RoadGraph(LinkedHashMap(g.nodes))
        merge_graph(g2, iso)
        assertNull(shortest_path(g2, g.nodes[gid(0, 0)]!!.pos, LatLng(22.0, 106.0)))
        assertNull(shortest_path(RoadGraph(), LatLng(0.0, 0.0), LatLng(1.0, 1.0)))
    }

    @Test
    fun nearest_node_honours_max() {
        val p = g.nodes[gid(4, 4)]!!.pos
        assertEquals(gid(4, 4), nearest_node(g, destination_point(p, 45.0, 10.0))!!.id)
        assertNull(nearest_node(g, LatLng(0.0, 0.0), 1000.0))
    }

    @Test
    fun shortest_path_big_grid() {
        val m = 60
        val osm = Osm()
        for (r in 0 until m) for (c in 0 until m) osm.node(r * m + c, 21 + r * 0.0007, 105 + c * 0.0007)
        for (r in 0 until m) osm.way("r$r", List(m) { c -> r * m + c })
        for (c in 0 until m) osm.way("c$c", List(m) { r -> r * m + c })
        val big = osm.graph()
        val p = shortest_path(big, LatLng(21.0, 105.0), LatLng(21 + 59 * 0.0007, 105 + 59 * 0.0007))
        assertEquals(119, p!!.size)
    }

    // ------------------------------------------------------------ load_area
    private val center = LatLng(21.035, 105.855)
    private val okResp = OverpassResponse(true, 200) { fixture.toString() }

    @Test
    fun load_area_success_caches_and_uses_configured_url() = runTest {
        val calls = mutableListOf<OverpassRequest>()
        val net = RoadNetwork(scope = backgroundScope)
        net.init_road_network({ req -> calls.add(req); okResp })
        assertEquals(LoadOutcome(ok = true, offline = false), net.load_area(center))
        assertEquals(157, net.get_graph().nodes.size)
        assertTrue(calls.all { it.url == RoadNetworkConfig.overpass.url && it.method == "POST" })
        assertTrue(calls.all { java.net.URLDecoder.decode(it.body, Charsets.UTF_8).contains("out body") })
        val k = calls.size
        net.load_area(center)
        assertEquals(k, calls.size) // cached
    }

    /** parseContext = Dispatchers.Default (app): parse + dựng đồ thị ngoài luồng gọi, kết quả giống hệt trên luồng gọi. */
    @Test
    fun load_area_parse_off_caller_thread_same_graph() {
        val ref = runBlocking {
            val net = RoadNetwork(scope = CoroutineScope(SupervisorJob()))
            net.init_road_network({ okResp })
            net.load_area(center)
            net.get_graph()
        }
        val caller = Thread.currentThread()
        var parsedOn: Thread? = null
        val off = runBlocking {
            val net = RoadNetwork(scope = CoroutineScope(SupervisorJob()))
            net.parseContext = Dispatchers.Default
            net.init_road_network({ OverpassResponse(true, 200) { parsedOn = Thread.currentThread(); fixture.toString() } })
            assertEquals(LoadOutcome(ok = true, offline = false), net.load_area(center))
            net.get_graph()
        }
        assertTrue(parsedOn != null && parsedOn !== caller)
        assertEquals(ref.nodes.keys.toList(), off.nodes.keys.toList())
        assertEquals(ref.nodes.values.map { it.neighbors }, off.nodes.values.map { it.neighbors })
    }

    @Test
    fun load_area_timeout_aborts() = runTest {
        var aborted = false
        val net = RoadNetwork(scope = backgroundScope)
        net.init_road_network({ _ ->
            try {
                awaitCancellation()
            } finally {
                aborted = true
            }
        })
        val p = async { net.load_area(center) }
        advanceTimeBy(RoadNetworkConfig.overpass.timeoutMs + 1)
        runCurrent()
        assertEquals(LoadOutcome(ok = false, offline = true), p.await())
        assertTrue(aborted)
    }

    @Test
    fun load_area_http_error_and_network_error() = runTest {
        val logs = mutableListOf<RoadLog>()
        val net = RoadNetwork(scope = backgroundScope)
        net.init_road_network({ OverpassResponse(false, 429) { "{}" } }) { logs.add(it) }
        assertEquals(LoadOutcome(ok = false, offline = false), net.load_area(center))
        assertTrue(logs.any { it is RoadLog.OverpassError && it.status == 429 })
        net.init_road_network({ throw RuntimeException("Failed to fetch") })
        assertEquals(LoadOutcome(ok = false, offline = true), net.load_area(center))
        assertEquals(0, net.get_graph().nodes.size)
        net.init_road_network(null) { logs.add(it) }
        assertEquals(LoadOutcome(ok = false, offline = true), net.load_area(center))
        assertTrue(logs.any { it is RoadLog.OverpassError && it.reason == "no_fetch" })
    }

    @Test
    fun load_area_dedupes_inflight() = runTest {
        var n = 0
        val gate = CompletableDeferred<Unit>()
        val net = RoadNetwork(scope = backgroundScope)
        net.init_road_network({ n++; gate.await(); okResp })
        val a = async { net.load_area(center) }
        val b = async { net.load_area(center) }
        runCurrent()
        val perCall = n
        gate.complete(Unit)
        assertEquals(LoadOutcome(ok = true, offline = false), a.await())
        assertEquals(LoadOutcome(ok = true, offline = false), b.await())
        assertEquals(perCall, n)
        assertTrue(perCall > 0)
    }

    @Test
    fun load_area_evicts_beyond_max_cells() = runTest {
        val bodies = mutableListOf<String>()
        val net = RoadNetwork(scope = backgroundScope)
        net.init_road_network({ req -> bodies.add(req.body); okResp })
        val step = RoadNetworkConfig.road.cellSizeDeg * 3
        for (k in 0 until RoadNetworkConfig.road.maxCachedCells + 2) net.load_area(LatLng(10.005 + k * step, 100.005))
        val before = bodies.size
        net.load_area(LatLng(10.005, 100.005)) // ô đầu đã bị đẩy ra → tải lại
        assertEquals(before + 1, bodies.size)
    }

    @Test
    fun find_upcoming_intersections_tolerates_failure_and_uses_set_graph() = runTest {
        val net = RoadNetwork(scope = backgroundScope)
        net.init_road_network({ throw RuntimeException("offline") })
        net.set_graph(build_graph(fixture))
        assertTrue(net.find_upcoming_intersections(center, null, RoadNetworkConfig.road.intersectionRadiusM).isNotEmpty())
    }
}

/** Port tests/road_crossing.test.ts (phần road_network; phần engine thuộc zombie_engine). */
class RoadCrossingTest {
    private val d = 0.0009 // ≈100 m vĩ độ
    private val o = LatLng(35.0, 139.0)
    private fun p(x: Double, y: Double) = LatLng(o.lat + y * d, o.lng + (x * d) / cos((o.lat * PI) / 180))

    private fun city(xTags: Map<String, String>? = null, withCrosswalk: Boolean = true, nearTag: Boolean = false): RoadGraph {
        val osm = Osm()
        fun node(id: Int, x: Double, y: Double, tags: Map<String, String>? = null) = p(x, y).let { osm.node(id, it.lat, it.lng, tags) }
        node(1, -3.0, 0.0)
        node(2, 0.0, 0.0, xTags)
        node(3, 3.0, 0.0)
        node(10, 0.0, 2.0)
        node(11, 0.0, -2.0)
        node(20, 1.5, 0.0, if (withCrosswalk) mapOf("highway" to "crossing", "crossing" to "zebra") else null)
        node(21, 1.5, 2.0)
        node(22, 1.5, -2.0)
        if (nearTag) node(30, 0.1, 0.0, mapOf("highway" to "traffic_signals"))
        osm.way(100, if (nearTag) listOf(1, 2, 30, 20, 3) else listOf(1, 2, 20, 3), mapOf("highway" to "primary"))
        osm.way(101, listOf(10, 2, 11), mapOf("highway" to "residential"))
        if (withCrosswalk) {
            osm.way(102, listOf(21, 20, 22), mapOf("highway" to "footway", "footway" to "crossing"))
            osm.way(103, listOf(10, 21), mapOf("highway" to "residential"))
            osm.way(104, listOf(11, 22), mapOf("highway" to "residential"))
        }
        return osm.graph()
    }

    private fun passes(path: List<LatLng>, q: LatLng) = path.any { haversine_distance(it, q) < 1 }

    @Test
    fun no_crossing_no_path() {
        assertNull(shortest_path(city(withCrosswalk = false), p(0.0, 2.0), p(0.0, -2.0)))
    }

    @Test
    fun signals_at_junction_cross_straight() {
        val path = shortest_path(city(xTags = mapOf("highway" to "traffic_signals"), withCrosswalk = false), p(0.0, 2.0), p(0.0, -2.0))
        assertNotNull(path)
        assertEquals(400.0, pathLen(path), 5.0)
    }

    @Test
    fun detour_via_crosswalk() {
        val path = shortest_path(city(), p(0.0, 2.0), p(0.0, -2.0))!!
        assertTrue(passes(path, p(1.5, 0.0)))
        assertTrue(pathLen(path) > 690)
    }

    @Test
    fun signal_near_junction_counts() {
        assertTrue(haversine_distance(p(0.0, 0.0), p(0.1, 0.0)) < RoadNetworkConfig.road.crossingNearM)
        val path = shortest_path(city(withCrosswalk = false, nearTag = true), p(0.0, 2.0), p(0.0, -2.0))
        assertNotNull(path)
        assertTrue(passes(path, p(0.0, 0.0)))
    }

    @Test
    fun no_u_turn_loophole() {
        val osm = Osm()
        listOf(1 to p(-2.0, 0.0), 2 to p(0.0, 0.0), 3 to p(2.0, 0.0), 4 to p(0.0, 1.0), 5 to p(2.0, -1.0), 6 to p(3.0, 0.0))
            .forEach { (id, q) -> osm.node(id, q.lat, q.lng) }
        osm.way(10, listOf(1, 2, 3, 6), mapOf("highway" to "secondary"))
        osm.way(11, listOf(4, 2), mapOf("highway" to "residential"))
        osm.way(12, listOf(3, 5), mapOf("highway" to "residential"))
        val g = osm.graph()
        assertNull(shortest_path(g, p(0.0, 1.0), p(2.0, -1.0)))
        assertNotNull(shortest_path(g, p(0.0, 1.0), p(3.0, 0.0)))
        // can_pass: từ phố Bắc (4) qua nút 2 sang đường lớn thì được; nút 3: từ đường lớn xuống ngõ Nam (5) cũng được
        val x = g.nodes["2"]!!
        assertTrue(can_pass(g, "4", x, "3"))
        assertTrue(can_pass(g, null, x, "1"))
    }

    @Test
    fun turning_onto_or_along_major_needs_no_crossing() {
        val g = city(withCrosswalk = false)
        assertNotNull(shortest_path(g, p(0.0, 2.0), p(3.0, 0.0)))
        assertEquals(600.0, pathLen(shortest_path(g, p(-3.0, 0.0), p(3.0, 0.0))!!), 5.0)
        // can_pass: đi thẳng từ Bắc (10) xuống Nam (11) qua nút 2 không có vạch → không được
        assertFalse(can_pass(g, "10", g.nodes["2"]!!, "11"))
        assertTrue(can_pass(g, "10", g.nodes["2"]!!, "1"))
    }

    @Test
    fun goal_mid_edge_stops_at_projection() {
        val g = city()
        val user = destination_point(p(0.0, 1.0), 90.0, 15.0)
        val path = shortest_path(g, p(0.0, 2.0), user)!!
        assertTrue(haversine_distance(path.last(), p(0.0, 1.0)) < 1)
    }
}
