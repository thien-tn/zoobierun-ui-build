package com.thientn.zombierun.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Bản tối ưu (lưới không gian, A* số nguyên) phải cho kết quả GIỐNG HỆT bản quét toàn bộ gốc (RefRoad): cùng nút,
 * cùng cạnh, cùng toạ độ (so sánh ==, không sai số), cùng thứ tự — kể cả khi bằng nhau.
 */
class GraphIndexEquivalenceTest {
    private fun graphs(): List<Pair<String, RoadGraph>> {
        val fx = ZombieFixtures.input("osm_grid_small").jsonObject
        val zg = Golden.load("zombie_engine")
        val island = build_graph(JsonObject(mapOf("elements" to JsonArray(fx["elements"]!!.jsonArray + zg["extraElements"]!!.jsonArray))))
        return listOf(
            "osm_grid_small" to ZombieFixtures.grid(),
            "city_a" to ZombieFixtures.city_a(),
            "island" to island,
            "grid12" to PerfFixtures.grid(12),
            "grid40" to PerfFixtures.grid(40),
            "city" to PerfFixtures.city(seed = 3).first,
            "empty" to RoadGraph(),
        )
    }

    /** Điểm thử: ngẫu nhiên quanh tâm (cả xa ngoài đồ thị), đúng tại nút, trung điểm cạnh (nhiều ca bằng nhau). */
    private fun points(g: RoadGraph, seed: Int, n: Int): List<LatLng> {
        if (g.nodes.isEmpty()) return listOf(LatLng(35.0, 139.0), LatLng(0.0, 0.0))
        val rnd = ZombieMulberry32(seed)
        val c = PerfFixtures.center(g)
        val nodes = g.nodes.values.toList()
        val out = ArrayList<LatLng>()
        repeat(n) { out.add(destination_point(c, rnd() * 360, rnd() * 1500)) }
        repeat(n / 4) { out.add(destination_point(c, rnd() * 360, 2000 + rnd() * 20_000)) }
        repeat(n / 4) { out.add(nodes[(rnd() * nodes.size).toInt()].pos) }
        repeat(n / 4) {
            val a = nodes[(rnd() * nodes.size).toInt()]
            val b = g.nodes[a.neighbors[(rnd() * a.neighbors.size).toInt()]]!!
            out.add(LatLng((a.pos.lat + b.pos.lat) / 2, (a.pos.lng + b.pos.lng) / 2))
            out.add(LatLng(a.pos.lat, (a.pos.lng + b.pos.lng) / 2)) // thẳng hàng với nút → bằng nhau nhiều cạnh
        }
        out.add(LatLng(c.lat + 0.2, c.lng)) // xa hẳn về phía Bắc
        out.add(LatLng(-c.lat, c.lng + 179.0)) // gần nửa vòng Trái Đất: quét toàn bộ
        out.add(LatLng(Double.NaN, c.lng))
        return out
    }

    private fun check(name: String, g: RoadGraph, seed: Int) {
        val pts = points(g, seed, 300)
        val rnd = ZombieMulberry32(seed + 100)
        for ((k, p) in pts.withIndex()) {
            for (maxD in doubleArrayOf(Double.POSITIVE_INFINITY, 150.0, 20.0, 0.0)) {
                assertSame(RefRoad.nearest_node(g, p, maxD), nearest_node(g, p, maxD), "$name nearest_node #$k $p max=$maxD")
                assertEquals(RefRoad.nearest_edge_point(g, p, maxD), nearest_edge_point(g, p, maxD), "$name nearest_edge_point #$k $p max=$maxD")
            }
            for (radius in doubleArrayOf(400.0, 150.0, 1e9)) {
                val h = if (k % 3 == 0) null else rnd() * 360
                assertEquals(RefRoad.query_intersections(g, p, h, radius), query_intersections(g, p, h, radius), "$name query_intersections #$k r=$radius")
            }
        }
        // A*: nhiều cặp điểm, kể cả trùng nút / cùng cạnh
        for (k in 0 until 250) {
            val a = pts[(rnd() * pts.size).toInt()]
            val b = if (k % 10 == 0) a else pts[(rnd() * pts.size).toInt()]
            assertEquals(RefRoad.shortest_path(g, a, b), shortest_path(g, a, b), "$name shortest_path #$k $a → $b")
        }
    }

    @Test
    fun identical_to_full_scan() {
        for ((i, x) in graphs().withIndex()) check(x.first, x.second, 11 + i)
    }

    @Test
    fun index_follows_merges() {
        // Gộp từng ô vào đồ thị đang được truy vấn (như RoadNetwork.fetch_cell): chỉ mục phải dựng lại sau mỗi lần gộp.
        val (_, cells) = PerfFixtures.city(seed = 5, cellsX = 3, cellsY = 2)
        val merged = empty_graph()
        for ((i, c) in cells.withIndex()) {
            merge_graph(merged, c)
            check("merge$i", merged, 40 + i)
        }
        assertTrue(merged.nodes.size > 500)
    }

    @Test
    fun manual_mutation_with_invalidate() {
        val g = PerfFixtures.grid(6)
        val p = g.nodes.values.first().pos
        nearest_edge_point(g, p) // dựng chỉ mục
        val a = g.nodes.values.first()
        val far = g.nodes.values.last()
        a.neighbors.add(far.id)
        far.neighbors.add(a.id)
        g.invalidate_index()
        check("mutated", g, 77)
    }
}
