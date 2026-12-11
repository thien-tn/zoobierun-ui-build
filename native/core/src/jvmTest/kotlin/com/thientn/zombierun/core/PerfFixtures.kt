package com.thientn.zombierun.core

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.add
import kotlin.math.abs
import kotlin.math.floor

/** Đồ thị tổng hợp cho benchmark / test tương đương (không có trong golden). */
object PerfFixtures {
    /** Lưới vuông n×n (~110 m), hàng giữa là đường lớn có vạch qua đường mỗi 4 cột. Như big_grid ở ZombieEngineTest. */
    fun grid(n: Int): RoadGraph = build_graph(buildJsonObject {
        put("elements", buildJsonArray {
            fun id(r: Int, c: Int) = 100_000 + r * n + c
            for (r in 0 until n) for (c in 0 until n) add(buildJsonObject {
                put("type", "node"); put("id", id(r, c)); put("lat", 35.0 + r * 0.001); put("lon", 139.0 + c * 0.0012)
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

    private class N(val id: Long, val lat: Double, val lon: Double, val tags: Map<String, String>?)
    private class W(val id: Long, val refs: List<Long>, val highway: String, val extra: Map<String, String> = emptyMap())

    /**
     * "Thành phố" tổng hợp phủ cellsX×cellsY ô Overpass (RoadConfig.cellSizeDeg), lưới lệch ngẫu nhiên ~70 m,
     * đường lớn mỗi 6 hàng/cột (đèn/vạch thưa), ngõ cụt, đường chéo. Mỗi ô dựng bằng build_graph từ các way chạm ô
     * (như Overpass trả về: way kèm mọi nút của nó → nút trùng giữa các ô), rồi gộp bằng merge_graph như rebuild_merged.
     * Trả cả danh sách đồ thị từng ô (để test gộp / dựng lại chỉ mục).
     */
    fun city(seed: Int = 7, cellsX: Int = 3, cellsY: Int = 2): Pair<RoadGraph, List<RoadGraph>> {
        val cfg = RoadNetworkConfig.road
        val rnd = ZombieMulberry32(seed)
        val lat0 = 35.68
        val lon0 = 139.76
        val spacingLat = 0.00063 // ~70 m
        val spacingLon = 0.00077
        val rows = (cfg.cellSizeDeg * cellsY / spacingLat).toInt()
        val cols = (cfg.cellSizeDeg * cellsX / spacingLon).toInt()
        val nodes = LinkedHashMap<Long, N>()
        fun nid(r: Int, c: Int) = 2_000_000_000L + r * 10_000L + c
        for (r in 0 until rows) for (c in 0 until cols) {
            val majorR = r % 6 == 3
            val majorC = c % 6 == 3
            val tags = when {
                majorR && majorC && rnd() < 0.5 -> mapOf("highway" to "traffic_signals")
                (majorR || majorC) && rnd() < 0.15 -> mapOf("highway" to "crossing", "crossing" to "zebra")
                else -> null
            }
            nodes[nid(r, c)] = N(
                nid(r, c),
                lat0 + r * spacingLat + (rnd() - 0.5) * spacingLat * 0.4,
                lon0 + c * spacingLon + (rnd() - 0.5) * spacingLon * 0.4,
                tags,
            )
        }
        val ways = mutableListOf<W>()
        var wid = 1L
        // hàng: mỗi way dài tối đa 8 đoạn; bỏ ngẫu nhiên vài đoạn ở đường nhỏ (ngõ cụt)
        for (r in 0 until rows) {
            val major = r % 6 == 3
            var seg = mutableListOf<Long>()
            for (c in 0 until cols) {
                if (!major && seg.isNotEmpty() && rnd() < 0.08) {
                    if (seg.size > 1) ways.add(W(wid++, seg, "residential"))
                    seg = mutableListOf()
                }
                seg.add(nid(r, c))
                if (seg.size == 9) {
                    ways.add(W(wid++, seg, if (major) "primary" else "residential"))
                    seg = mutableListOf(nid(r, c))
                }
            }
            if (seg.size > 1) ways.add(W(wid++, seg, if (major) "primary" else "residential"))
        }
        for (c in 0 until cols) {
            val major = c % 6 == 3
            var seg = mutableListOf<Long>()
            for (r in 0 until rows) {
                if (!major && seg.isNotEmpty() && rnd() < 0.1) {
                    if (seg.size > 1) ways.add(W(wid++, seg, "service"))
                    seg = mutableListOf()
                }
                seg.add(nid(r, c))
                if (seg.size == 9) {
                    ways.add(W(wid++, seg, if (major) "secondary" else "service"))
                    seg = mutableListOf(nid(r, c))
                }
            }
            if (seg.size > 1) ways.add(W(wid++, seg, if (major) "secondary" else "service"))
        }
        // đường chéo ngắn và vạch qua đường dạng footway=crossing
        for (k in 0 until rows * cols / 40) {
            val r = (rnd() * (rows - 3)).toInt()
            val c = (rnd() * (cols - 3)).toInt()
            ways.add(W(wid++, listOf(nid(r, c), nid(r + 1, c + 1), nid(r + 2, c + 2)), "footway"))
        }
        for (k in 0 until rows * cols / 200) {
            val r = 3 + 6 * (rnd() * (rows / 6 - 1)).toInt()
            val c = (rnd() * (cols - 1)).toInt()
            ways.add(W(wid++, listOf(nid(r - 1, c), nid(r, c), nid(r + 1, c)), "footway", mapOf("footway" to "crossing")))
        }
        // chia ô như Overpass: way có nút nằm trong bbox ô → kèm mọi nút của way
        fun cell(lat: Double, lon: Double) = floor(lat / cfg.cellSizeDeg).toInt() to floor(lon / cfg.cellSizeDeg).toInt()
        val byCell = LinkedHashMap<Pair<Int, Int>, MutableList<W>>()
        for (w in ways) {
            val cs = w.refs.map { nodes.getValue(it).let { n -> cell(n.lat, n.lon) } }.toSet()
            for (cc in cs) byCell.getOrPut(cc) { mutableListOf() }.add(w)
        }
        val cellGraphs = byCell.values.map { ws ->
            val used = LinkedHashSet<Long>()
            ws.forEach { used.addAll(it.refs) }
            build_graph(buildJsonObject {
                put("elements", buildJsonArray {
                    for (id in used) {
                        val n = nodes.getValue(id)
                        add(buildJsonObject {
                            put("type", "node"); put("id", n.id); put("lat", n.lat); put("lon", n.lon)
                            n.tags?.let { t -> put("tags", buildJsonObject { t.forEach { (k, v) -> put(k, v) } }) }
                        })
                    }
                    for (w in ws) add(buildJsonObject {
                        put("type", "way"); put("id", w.id)
                        put("nodes", buildJsonArray { w.refs.forEach { add(it) } })
                        put("tags", buildJsonObject { put("highway", w.highway); w.extra.forEach { (k, v) -> put(k, v) } })
                    })
                })
            })
        }
        val merged = empty_graph()
        for (g in cellGraphs) merge_graph(merged, g)
        return merged to cellGraphs
    }

    /** Nút gần tâm hình học của đồ thị. */
    fun center(g: RoadGraph): LatLng {
        val lat0 = g.nodes.values.map { it.pos.lat }.average()
        val lng0 = g.nodes.values.map { it.pos.lng }.average()
        return g.nodes.values.minBy { abs(it.pos.lat - lat0) + abs(it.pos.lng - lng0) }.pos
    }
}
