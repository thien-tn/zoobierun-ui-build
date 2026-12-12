package com.thientn.zombierun.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Đối chiếu RoadNetwork.kt với đáp án vàng do scripts/golden/road_network.ts sinh từ src/road_network.ts. */
class RoadNetworkGoldenTest {
    private val g: JsonElement = Golden.load("road_network")

    private fun JsonElement.str(): String? = if (this is JsonNull) null else jsonPrimitive.content
    private fun JsonElement.strList(): List<String>? = if (this is JsonNull) null else jsonArray.map { it.jsonPrimitive.content }

    private fun assertGraph(exp: JsonElement, actual: RoadGraph, what: String) {
        val nodes = exp.jsonArray
        assertEquals(nodes.map { it["id"].str() }, actual.nodes.keys.toList(), "$what: id/thứ tự nút")
        nodes.forEach { e ->
            val id = e["id"].str()!!
            val n = actual.nodes[id]!!
            assertEquals(e["lat"].num(), n.pos.lat, "$what[$id].lat")
            assertEquals(e["lng"].num(), n.pos.lng, "$what[$id].lng")
            assertEquals(e["neighbors"].strList(), n.neighbors, "$what[$id].neighbors")
            assertEquals(e["major"].strList(), n.major, "$what[$id].major")
            assertEquals(e["cross"].jsonPrimitive.boolean, n.cross, "$what[$id].cross")
        }
    }

    private fun assertPath(exp: JsonElement, actual: List<LatLng>?, what: String) {
        if (exp is JsonNull) {
            assertNull(actual, "$what: TS không có đường")
            return
        }
        assertNotNull(actual, "$what: TS có đường nhưng Kotlin null")
        val pts = exp.jsonArray
        assertEquals(pts.size, actual.size, "$what.size")
        pts.forEachIndexed { i, p -> assertClose(p.latLng(), actual[i], "$what[$i]") }
    }

    @Test
    fun graphs_and_queries_match_ts() {
        var total = 0
        for (c in g["graphs"].jsonArray) {
            val name = c["name"].str()!!
            val graph = build_graph(c["input"])
            assertGraph(c["graph"], graph, name)

            c["nearestNode"].jsonArray.forEachIndexed { i, q ->
                val max = q["max"].numOrNull()
                val r = if (max == null) nearest_node(graph, q["p"].latLng()) else nearest_node(graph, q["p"].latLng(), max)
                assertEquals(q["id"].str(), r?.id, "$name.nearestNode[$i]")
                total++
            }
            c["nearestEdge"].jsonArray.forEachIndexed { i, q ->
                val max = q["max"].numOrNull()
                val r = if (max == null) nearest_edge_point(graph, q["p"].latLng()) else nearest_edge_point(graph, q["p"].latLng(), max)
                val e = q["out"]
                if (e is JsonNull) {
                    assertNull(r, "$name.nearestEdge[$i]")
                } else {
                    assertNotNull(r, "$name.nearestEdge[$i]")
                    assertEquals(e["a"].str(), r.a, "$name.nearestEdge[$i].a")
                    assertEquals(e["b"].str(), r.b, "$name.nearestEdge[$i].b")
                    assertClose(e["pos"].latLng(), r.pos, "$name.nearestEdge[$i].pos")
                    assertClose(e["distM"].num(), r.distM, "$name.nearestEdge[$i].distM")
                }
                total++
            }
            c["intersections"].jsonArray.forEachIndexed { i, q ->
                val r = query_intersections(graph, q["p"].latLng(), q["heading"].numOrNull(), q["radius"].num())
                val e = q["out"].jsonArray
                assertEquals(e.map { it["id"].str() }, r.map { it.id }, "$name.intersections[$i].ids")
                e.forEachIndexed { k, x ->
                    assertEquals(x["degree"].jsonPrimitive.int, r[k].degree, "$name.intersections[$i][$k].degree")
                    assertClose(x["pos"].latLng(), r[k].pos, "$name.intersections[$i][$k].pos")
                    assertClose(x["distanceM"].num(), r[k].distanceM, "$name.intersections[$i][$k].distanceM")
                    assertClose(x["bearingDeg"].num(), r[k].bearingDeg, "$name.intersections[$i][$k].bearingDeg")
                }
                total++
            }
            c["canPass"].jsonArray.forEachIndexed { i, q ->
                val x = graph.nodes[q["x"].str()!!]!!
                assertEquals(q["out"].jsonPrimitive.boolean, can_pass(graph, q["prev"].str(), x, q["next"].str()!!), "$name.canPass[$i]")
                total++
            }
            c["paths"].jsonArray.forEachIndexed { i, q ->
                assertPath(q["out"], shortest_path(graph, q["from"].latLng(), q["to"].latLng()), "$name.paths[$i]")
                total++
            }
        }
        kotlin.test.assertTrue(total > 2000, "quá ít case: $total")
    }

    @Test
    fun merge_graph_matches_ts() {
        val inputs = g["graphs"].jsonArray.associateBy { it["name"].str() }
        val m = build_graph(inputs["city_a"]!!["input"])
        merge_graph(m, build_graph(inputs["city_b"]!!["input"]))
        merge_graph(m, build_graph(inputs["osm_grid_small"]!!["input"]))
        assertGraph(g["merged"], m, "merged")
    }

    @Test
    fun odd_inputs_match_ts() {
        g["odd"].jsonArray.forEachIndexed { i, c -> assertGraph(c["graph"], build_graph(c["input"]), "odd[$i]") }
    }

    /** Giống cell_json trong scripts/golden/road_network.ts. */
    private fun cellJson(i: Int, j: Int): String = buildJsonObject {
        putJsonArray("elements") {
            fun nid(a: Int, b: Int) = "n${a}_$b"
            for (a in 0..2) for (c in 0..2) {
                val ii = i * 2 + a
                val jj = j * 2 + c
                addJsonObject { put("type", "node"); put("id", nid(ii, jj)); put("lat", ii * 0.005); put("lon", jj * 0.005) }
            }
            for (a in 0..2) {
                addJsonObject {
                    put("type", "way"); put("id", "r$a")
                    put("nodes", buildJsonArray { for (c in 0..2) add(JsonPrimitive(nid(i * 2 + a, j * 2 + c))) })
                    put("tags", buildJsonObject { put("highway", if (a == 1) "primary" else "residential") })
                }
                addJsonObject {
                    put("type", "way"); put("id", "c$a")
                    put("nodes", buildJsonArray { for (c in 0..2) add(JsonPrimitive(nid(i * 2 + c, j * 2 + a))) })
                    put("tags", buildJsonObject { put("highway", "residential") })
                }
            }
        }
    }.toString()

    private fun RoadLog.toTsJson(): String = when (this) {
        is RoadLog.OverpassLoaded -> """{"type":"overpass_loaded","cell":"$cell","nodes":$nodes}"""
        is RoadLog.OverpassError ->
            """{"type":"overpass_error","cell":"$cell","reason":"$reason"""" + (status?.let { ""","status":$it""" } ?: "") + "}"
    }

    @Test
    fun load_area_replay_matches_ts() = runTest {
        val bodies = mutableListOf<String>()
        val logs = mutableListOf<RoadLog>()
        val bboxRe = Regex("""]\(([^,]+),([^,]+),[^)]*\)""")
        val fetcher = OverpassFetcher { req ->
            assertEquals(RoadNetworkConfig.overpass.url, req.url)
            assertEquals("POST", req.method)
            val q = java.net.URLDecoder.decode(req.body.removePrefix("data="), Charsets.UTF_8)
            bodies.add(q)
            val m = bboxRe.find(q)!!
            val i = floor(m.groupValues[1].toDouble() / 0.01 + 0.5).toInt()
            val j = floor(m.groupValues[2].toDouble() / 0.01 + 0.5).toInt()
            when ((((i * 31 + j * 17) % 13) + 13) % 13) {
                0 -> OverpassResponse(false, 503) { "{}" }
                1 -> throw IllegalStateException("net")
                2 -> OverpassResponse(true, 200) { "null" }
                3 -> OverpassResponse(true, 200) { "{bad json" }
                else -> OverpassResponse(true, 200) { cellJson(i, j) }
            }
        }
        val net = RoadNetwork(scope = backgroundScope, overpass = OverpassConfig(mirrors = emptyList())) // bản TS chỉ có một máy chủ
        net.init_road_network(fetcher) { logs.add(it) }
        val steps = g["load"]["steps"].jsonArray
        steps.forEachIndexed { k, s ->
            bodies.clear()
            logs.clear()
            val out = net.load_area(s["center"].latLng())
            assertEquals(s["out"]["ok"].jsonPrimitive.boolean, out.ok, "load[$k].ok")
            assertEquals(s["out"]["offline"].jsonPrimitive.boolean, out.offline, "load[$k].offline")
            assertEquals(s["bodies"].strList(), bodies, "load[$k].bodies")
            assertEquals(s["logs"].strList(), logs.map { it.toTsJson() }.sorted(), "load[$k].logs")
            assertEquals(s["nodes"].jsonPrimitive.int, net.get_graph().nodes.size, "load[$k].nodes")
            assertEquals(s["edges"].jsonPrimitive.int, net.get_graph().nodes.values.sumOf { it.neighbors.size }, "load[$k].edges")
        }
        assertGraph(g["load"]["final"], net.get_graph(), "load.final")
    }

    @Test
    fun js_number_string_matches_js() {
        val cases = mapOf(
            0.0 to "0", -0.0 to "0", 1.0 to "1", -7.0 to "-7", 1.5 to "1.5", 1e21 to "1e+21", 1e20 to "100000000000000000000",
            0.000001 to "0.000001", 1e-7 to "1e-7", 1.25e-7 to "1.25e-7", 123456789012.0 to "123456789012",
            105.85000000000001 to "105.85000000000001", 0.1 + 0.2 to "0.30000000000000004", 1.5e300 to "1.5e+300",
            Double.NaN to "NaN", Double.NEGATIVE_INFINITY to "-Infinity",
        )
        for ((x, s) in cases) assertEquals(s, js_number_string(x), "js_number_string($x)")
        assertEquals("data%3D%5B%22a%20b%22%5D~*'()%C3%A1", encode_uri_component("data=[\"a b\"]~*'()á"))
    }
}
