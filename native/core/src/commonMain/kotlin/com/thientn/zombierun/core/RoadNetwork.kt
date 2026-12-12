// Mạng lưới đường (OSM qua Overpass), port 1:1 từ src/road_network.ts: dựng đồ thị, tìm ngã đường, A*.
// Phần thuần hàm (build_graph, query_intersections, nearest_*, can_pass, shortest_path) là hàm top-level;
// phần có trạng thái (cache ô lưới, load_area) nằm trong class RoadNetwork (RoadNetworkState.kt).
// Giữ tên hàm snake_case như bản TS để dễ đối chiếu.
@file:Suppress("FunctionName", "FunctionNaming", "LocalVariableName")

package com.thientn.zombierun.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

// ---------------------------------------------------------------- JSON helpers (mô phỏng typeof của JS)

private val EMPTY_TAGS = JsonObject(emptyMap())

/** typeof x === 'object' && x !== null: ở JS mảng cũng là object (không có key chuỗi). */
private fun is_obj(x: JsonElement?): Boolean = x is JsonObject || x is JsonArray

/** Tags dạng object; mảng (vẫn là object ở JS) không có key nào nên coi như object rỗng. */
private fun as_tags(x: JsonElement?): JsonObject? = when (x) {
    is JsonObject -> x
    is JsonArray -> EMPTY_TAGS
    else -> null
}

private fun JsonElement?.prop(k: String): JsonElement? = (this as? JsonObject)?.get(k)

/** typeof x === 'number' → giá trị, ngược lại null. */
private fun js_number(x: JsonElement?): Double? =
    if (x is JsonPrimitive && x !is JsonNull && !x.isString) x.doubleOrNull else null

private fun js_string(x: JsonElement?): String? = if (x is JsonPrimitive && x.isString) x.content else null

/** String(x) cho x là number hoặc string; null nếu kiểu khác. */
private fun id_string(x: JsonElement?): String? = js_string(x) ?: js_number(x)?.let(::js_number_string)

/**
 * Number.prototype.toString() của JS (ECMAScript Number::toString, cơ số 10). Lấy các chữ số ngắn nhất từ
 * Double.toString (JDK 19+ cho chữ số ngắn nhất), rồi định dạng theo luật JS.
 */
internal fun js_number_string(x: Double): String {
    if (x.isNaN()) return "NaN"
    if (x == Double.POSITIVE_INFINITY) return "Infinity"
    if (x == Double.NEGATIVE_INFINITY) return "-Infinity"
    if (x == 0.0) return "0"
    val s = abs(x).toString()
    val eIdx = s.indexOf('E')
    val mant = if (eIdx >= 0) s.substring(0, eIdx) else s
    val exp = if (eIdx >= 0) s.substring(eIdx + 1).toInt() else 0
    val dot = mant.indexOf('.')
    val intPart = if (dot >= 0) mant.substring(0, dot) else mant
    val frac = if (dot >= 0) mant.substring(dot + 1) else ""
    var digits = intPart + frac
    var n = intPart.length + exp // giá trị = 0.digits × 10^n
    val lead = digits.indexOfFirst { it != '0' }
    digits = digits.substring(lead)
    n -= lead
    digits = digits.trimEnd('0')
    val k = digits.length
    val body = when {
        k <= n && n <= 21 -> digits + "0".repeat(n - k)
        0 < n && n <= 21 -> digits.substring(0, n) + "." + digits.substring(n)
        -6 < n && n <= 0 -> "0." + "0".repeat(-n) + digits
        else -> {
            val e = n - 1
            val es = if (e >= 0) "+$e" else "$e"
            if (k == 1) digits + "e" + es else digits[0] + "." + digits.substring(1) + "e" + es
        }
    }
    return if (x < 0) "-$body" else body
}

/** encodeURIComponent của JS (UTF-8, giữ A-Z a-z 0-9 - _ . ! ~ * ' ( )). */
internal fun encode_uri_component(s: String): String {
    val sb = StringBuilder()
    for (b in s.encodeToByteArray()) {
        val c = b.toInt() and 0xff
        val ch = c.toChar()
        if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch in "-_.!~*'()") {
            sb.append(ch)
        } else {
            sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
    }
    return sb.toString()
}

// ---------------------------------------------------------------- graph building

fun empty_graph(): RoadGraph = RoadGraph()

private fun add_edge(g: RoadGraph, a: String, b: String, major: Boolean) {
    val na = g.nodes[a]
    val nb = g.nodes[b]
    if (na == null || nb == null || a == b) return
    if (!na.neighbors.contains(b)) na.neighbors.add(b)
    if (!nb.neighbors.contains(a)) nb.neighbors.add(a)
    if (major) {
        val ma = na.major ?: mutableListOf<String>().also { na.major = it }
        val mb = nb.major ?: mutableListOf<String>().also { nb.major = it }
        if (!ma.contains(b)) ma.add(b)
        if (!mb.contains(a)) mb.add(a)
    }
}

private fun tag(t: JsonObject?, k: String): String? = js_string(t?.get(k))

private enum class CrossKind { SIGNALS, CROSSING }

/** Nút OSM là chỗ qua đường hợp lệ: vạch 横断歩道 (highway=crossing / crossing=*) hoặc đèn tín hiệu. */
private fun crossing_kind(t: JsonObject?): CrossKind? {
    if (t == null) return null
    val hw = tag(t, "highway")
    val cr = tag(t, "crossing")
    if (hw == "traffic_signals" || cr == "traffic_signals") return CrossKind.SIGNALS
    if (cr == "no") return null
    if (hw == "crossing" || cr != null) return CrossKind.CROSSING
    return null
}

private class Way(val refs: JsonArray, val tags: JsonObject?)

private val FOOT_ALLOWED = setOf("yes", "designated", "permissive")
private val NO_ENTRY = setOf("no", "private")

/** Số nhỏ nhất trong giá trị kiểu "-2", "1;2", "-4;-5", "0,1" (thẻ layer / level của OSM); null nếu không đọc được. */
private fun min_level(v: String?): Double? = v?.split(';', ',')?.mapNotNull { it.trim().toDoubleOrNull() }?.minOrNull()

/**
 * Way có đi bộ được và nhìn thấy trên bản đồ không. Bỏ: cấm vào / đường riêng (trừ khi cho phép đi bộ), cấm đi bộ,
 * lối trong nhà (ga, trung tâm thương mại: indoor, thang cuốn, tầng âm), hầm sâu / lối ngầm. Giữ: gầm chui ngắn
 * (tunnel ở layer -1 không có level), lối xuyên nhà (building_passage), cầu.
 */
internal fun way_walkable(t: JsonObject?): Boolean {
    if (t == null) return true
    val foot = tag(t, "foot")
    if (foot in NO_ENTRY) return false
    if (tag(t, "access") in NO_ENTRY && foot !in FOOT_ALLOWED) return false
    val indoor = tag(t, "indoor")
    if (indoor != null && indoor != "no") return false
    if (tag(t, "conveying").let { it != null && it != "no" }) return false
    if (tag(t, "location") == "underground") return false
    val level = min_level(tag(t, "level"))
    if (level != null && level < 0) return false
    val layer = min_level(tag(t, "layer"))
    if (layer != null && layer <= -2) return false
    val tunnel = tag(t, "tunnel")
    if (tunnel != null && tunnel != "no" && tunnel != "building_passage" && tag(t, "level") != null) return false
    return true
}

/** Parse chuỗi phản hồi Overpass. Ném SerializationException nếu không phải JSON. */
fun parse_overpass_json(text: String): JsonElement = Json.parseToJsonElement(text)

/** Overpass `out body` (nodes + ways) → đồ thị vô hướng. Phần tử hỏng bị bỏ qua. */
fun build_graph(overpassJson: JsonElement?, cfg: RoadConfig = RoadNetworkConfig.road): RoadGraph {
    val g = empty_graph()
    val elements = overpassJson.prop("elements")
    if (!is_obj(overpassJson) || elements !is JsonArray) return g
    val positions = LinkedHashMap<String, LatLng>()
    val nodeTags = LinkedHashMap<String, JsonObject>()
    val ways = mutableListOf<Way>()
    for (el in elements) {
        if (!is_obj(el)) continue
        val id = id_string(el.prop("id")) ?: continue
        val type = js_string(el.prop("type"))
        if (type == "node") {
            val lat = js_number(el.prop("lat")) ?: continue
            val lon = js_number(el.prop("lon")) ?: continue
            if (!lat.isFinite() || !lon.isFinite() || abs(lat) > 90 || abs(lon) > 180) continue
            positions[id] = LatLng(lat, lon)
            as_tags(el.prop("tags"))?.let { nodeTags[id] = it }
        } else if (type == "way") {
            val refs = el.prop("nodes")
            if (refs is JsonArray) ways.add(Way(refs, as_tags(el.prop("tags"))))
        }
    }
    val majorRe = Regex(cfg.majorRegex)
    val onCrossingWay = HashSet<String>()
    for (w in ways) {
        if (cfg.walkableFilter && !way_walkable(w.tags)) continue
        val major = majorRe.containsMatchIn(tag(w.tags, "highway") ?: "")
        val isCrossingWay = tag(w.tags, "footway") == "crossing" || tag(w.tags, "cycleway") == "crossing"
        var prev: String? = null
        for (r in w.refs) {
            val id = id_string(r)
            val pos = if (id != null) positions[id] else null
            if (id == null || pos == null) {
                prev = null // nút thiếu → cắt way tại đây, không nối qua khoảng trống
                continue
            }
            if (!g.nodes.containsKey(id)) g.nodes[id] = RoadNode(id, pos)
            if (isCrossingWay) onCrossingWay.add(id)
            if (prev != null) add_edge(g, prev, id, major)
            prev = id
        }
    }
    // Bỏ nút cô lập (way 1 nút / mọi láng giềng hỏng)
    val it = g.nodes.values.iterator()
    while (it.hasNext()) if (it.next().neighbors.isEmpty()) it.remove()
    // Chỗ qua đường: nút được gắn thẻ, và ngã đường nằm gần vạch/đèn trên đường lớn (crossingNearM).
    val anchors = mutableListOf<LatLng>()
    for (n in g.nodes.values) {
        val kind = crossing_kind(nodeTags[n.id])
            ?: if (onCrossingWay.contains(n.id) && !n.major.isNullOrEmpty()) CrossKind.CROSSING else null
        if (kind == null) continue
        n.cross = true
        if (kind == CrossKind.SIGNALS || (n.major?.size ?: 0) > 0) anchors.add(n.pos)
    }
    if (anchors.isNotEmpty()) {
        for (n in g.nodes.values) {
            if (n.cross || n.major.isNullOrEmpty()) continue
            if (anchors.any { a -> haversine_distance(a, n.pos) <= cfg.crossingNearM }) n.cross = true
        }
    }
    return g
}

/** Gộp `other` vào `into` (hợp láng giềng; nút mới được sao chép). */
fun merge_graph(into: RoadGraph, other: RoadGraph) {
    into.invalidate_index()
    for ((id, n) in other.nodes) {
        val ex = into.nodes[id]
        if (ex == null) {
            into.nodes[id] = RoadNode(id, n.pos, n.neighbors.toMutableList(), n.major?.toMutableList(), n.cross)
        } else {
            for (nb in n.neighbors) if (!ex.neighbors.contains(nb)) ex.neighbors.add(nb)
            val om = n.major
            if (om != null) {
                val em = ex.major ?: mutableListOf<String>().also { ex.major = it }
                for (nb in om) if (!em.contains(nb)) em.add(nb)
            }
            if (n.cross) ex.cross = true
        }
    }
    into.invalidate_index()
}

// ---------------------------------------------------------------- loading helpers (thuần hàm)

internal data class Cell(val key: String, val i: Int, val j: Int)

private fun cell_index(v: Double, cfg: RoadConfig): Int = kotlin.math.floor(v / cfg.cellSizeDeg).toInt()

/** Các ô lưới phủ max(intersectionRadiusM, zombie.spawnMaxM) quanh center (audit #6). */
internal fun cells_for(center: LatLng, cfg: RoadConfig): List<Cell> {
    val r = max(cfg.intersectionRadiusM, cfg.zombieSpawnMaxM)
    val n = destination_point(center, 0.0, r)
    val s = destination_point(center, 180.0, r)
    val e = destination_point(center, 90.0, r)
    val w = destination_point(center, 270.0, r)
    val out = mutableListOf<Cell>()
    for (i in cell_index(s.lat, cfg)..cell_index(n.lat, cfg)) {
        for (j in cell_index(w.lng, cfg)..cell_index(e.lng, cfg)) out.add(Cell("$i:$j", i, j))
    }
    return out
}

/** Câu truy vấn Overpass QL cho ô (i, j). */
internal fun build_query(i: Int, j: Int, cfg: RoadConfig, ov: OverpassConfig): String {
    val c = cfg.cellSizeDeg
    fun f(x: Double) = js_number_string(x)
    val bbox = "${f(i * c)},${f(j * c)},${f((i + 1) * c)},${f((j + 1) * c)}" // s,w,n,e
    val tSec = kotlin.math.ceil(ov.timeoutMs / 1000.0).toLong()
    return "[out:json][timeout:$tSec];(way[\"highway\"~\"${ov.highwayRegex}\"]($bbox););(._;>;);out body;"
}

// ---------------------------------------------------------------- queries

private fun dir_rank(d: RelDir): Int = when (d) {
    RelDir.FRONT -> 0
    RelDir.LEFT, RelDir.RIGHT -> 1
    RelDir.BACK -> 2
}

/** So sánh chuỗi kiểu JS (a < b ? -1 : a > b ? 1 : 0): theo đơn vị UTF-16, giống String.compareTo. */
private fun js_cmp(a: String, b: String): Int = a.compareTo(b).let { if (it < 0) -1 else if (it > 0) 1 else 0 }

/** Phần `x || ...` của comparator JS: 0 và NaN đều "falsy". */
internal fun js_truthy_sign(d: Double): Int = if (d > 0) 1 else if (d < 0) -1 else 0

/**
 * Nút có bậc >= intersectionMinDegree trong bán kính. Có heading: sắp theo nhóm hướng
 * (front < left/right < back, nhóm theo bearing_to_direction) rồi khoảng cách; không: theo khoảng cách,
 * cuối cùng theo id (so sánh chuỗi).
 */
fun query_intersections(
    graph: RoadGraph,
    pos: LatLng,
    heading: Double?,
    radius: Double,
    cfg: RoadConfig = RoadNetworkConfig.road,
): List<Intersection> {
    class Ranked(val x: Intersection, val rank: Int)
    val out = mutableListOf<Ranked>()
    fun add(n: RoadNode, d: Double) {
        val b = bearing(pos, n.pos)
        val rank = if (heading == null) 0 else dir_rank(bearing_to_direction(heading, b))
        out.add(Ranked(Intersection(n.id, n.pos, n.neighbors.size, d, b), rank))
    }
    val ix = graph.road_index()
    if (ix.accepts(pos)) {
        // Lưới không gian: cùng tập ứng viên, cùng thứ tự chèn như vòng lặp dưới
        ix.intersections_in(pos, radius, cfg.intersectionMinDegree, ::add)
    } else {
        for (n in graph.nodes.values) {
            if (n.neighbors.size < cfg.intersectionMinDegree) continue
            val d = haversine_distance(pos, n.pos)
            if (d > radius) continue
            add(n, d)
        }
    }
    return out.sortedWith { a, b ->
        val r = a.rank - b.rank
        if (r != 0) return@sortedWith r
        val d = js_truthy_sign(a.x.distanceM - b.x.distanceM)
        if (d != 0) d else js_cmp(a.x.id, b.x.id)
    }.map { it.x }
}

/** Nút gần pos nhất (ưu tiên nút gặp trước khi bằng nhau); null nếu xa hơn maxDistM hoặc đồ thị rỗng. */
fun nearest_node(graph: RoadGraph, pos: LatLng, maxDistM: Double = Double.POSITIVE_INFINITY): RoadNode? {
    val ix = graph.road_index()
    if (ix.accepts(pos)) return ix.nearest_node(pos, maxDistM)
    var best: RoadNode? = null
    var bestD = Double.POSITIVE_INFINITY
    for (n in graph.nodes.values) {
        val d = haversine_distance(pos, n.pos)
        if (d < bestD) {
            bestD = d
            best = n
        }
    }
    return if (best != null && bestD <= maxDistM) best else null
}

// ---------------------------------------------------------------- road-constrained routing

/** Điểm gần nhất trên một cạnh của mạng lưới (chiếu vuông góc, hệ tọa độ phẳng cục bộ). */
fun nearest_edge_point(graph: RoadGraph, p: LatLng, maxDistM: Double = Double.POSITIVE_INFINITY): EdgePoint? {
    val ix = graph.road_index()
    if (ix.accepts(p)) return ix.nearest_edge_point(p, maxDistM)
    val kx = cos((p.lat * PI) / 180)
    var best: EdgePoint? = null
    for (n in graph.nodes.values) {
        for (nbId in n.neighbors) {
            if (nbId < n.id) continue // mỗi cạnh một lần
            val m = graph.nodes[nbId] ?: continue
            val ax = n.pos.lng * kx
            val ay = n.pos.lat
            val dx = m.pos.lng * kx - ax
            val dy = m.pos.lat - ay
            val len2 = dx * dx + dy * dy
            var t = if (len2 > 0) ((p.lng * kx - ax) * dx + (p.lat - ay) * dy) / len2 else 0.0
            t = js_max(0.0, js_min(1.0, t))
            val q = LatLng(n.pos.lat + t * (m.pos.lat - n.pos.lat), n.pos.lng + t * (m.pos.lng - n.pos.lng))
            val d = haversine_distance(p, q)
            if (best == null || d < best.distM) best = EdgePoint(n.id, m.id, q, d)
        }
    }
    return if (best != null && best.distM <= maxDistM) best else null
}

// Math.max/min của JS: NaN lan truyền (kotlin.math.max/min cũng vậy với Double).
private fun js_max(a: Double, b: Double) = max(a, b)
private fun js_min(a: Double, b: Double) = min(a, b)

internal const val SAME_POINT_M = 1.0

/** Mọi đoạn đường cách p không quá maxDistM (mỗi đoạn một điểm chiếu). */
internal fun edge_points_within(graph: RoadGraph, p: LatLng, maxDistM: Double): List<EdgePoint> =
    graph.road_index().edge_points_within(p, maxDistM)

/** Nhãn thành phần liên thông chứa nút (hai nút cùng nhãn = có đường nối, chưa xét luật qua đường lớn). */
internal fun component_of(graph: RoadGraph, nodeId: String): Int = graph.road_index().component_of(nodeId)

/** A* giữa hai điểm đã biết nằm trên đoạn đường nào (không bám lại theo hình học). */
internal fun shortest_path_between(graph: RoadGraph, se: EdgePoint, ge: EdgePoint): List<LatLng>? =
    graph.road_index().shortest_path(se, ge)

/**
 * Mô hình người đi bộ: ở mỗi nút, các nhánh đường xếp theo góc chia mặt đất thành các "góc phố" (sector i nằm
 * giữa nhánh i và nhánh i+1, theo chiều kim đồng hồ). Zombie đi dọc một cạnh ở lề trái hoặc lề phải.
 * Đổi góc phố tại một nút = băng qua các nhánh nằm giữa; băng qua nhánh đường lớn chỉ được phép khi nút là
 * vạch qua đường / đèn tín hiệu (hoặc gần đó).
 */
private class Arms(val ids: List<String>, val major: List<Boolean>, val index: Map<String, Int>)

private fun arms_of(graph: RoadGraph, n: RoadNode, cache: MutableMap<String, Arms>): Arms {
    cache[n.id]?.let { return it }
    class A(val id: String, val b: Double, val m: Boolean)
    val list = n.neighbors
        .mapNotNull { id -> graph.nodes[id]?.let { nb -> A(id, bearing(n.pos, nb.pos), n.major?.contains(id) ?: false) } }
        .sortedWith { p, q ->
            val d = js_truthy_sign(p.b - q.b)
            if (d != 0) d else if (p.id < q.id) -1 else 1
        }
    val index = LinkedHashMap<String, Int>()
    list.forEachIndexed { i, x -> index[x.id] = i }
    val a = Arms(list.map { it.id }, list.map { it.m }, index)
    cache[n.id] = a
    return a
}

/** Góc phố phía trước nhánh m (ngược chiều kim đồng hồ). Nút cụt (1 nhánh) có hai lề riêng: 0 và 1. */
internal fun before(m: Int, k: Int): Int = if (k == 1) 1 else (m - 1 + k) % k

/** Đi từ góc phố `from` sang góc phố `to` tại nút có được không (một chiều quay nào đó không cắt đường lớn). */
private fun sector_reachable(arms: Arms, cross: Boolean, from: Int, to: Int): Boolean {
    if (from == to || cross) return true
    val k = arms.ids.size
    if (k == 1) return !arms.major[0] // đường cụt: vòng qua đầu đường = băng qua chính nó
    var cw = true
    run {
        var i = from
        while (i != to) {
            if (arms.major[(i + 1) % k]) cw = false // qua nhánh from+1 … to
            i = (i + 1) % k
        }
    }
    if (cw) return true
    var i = from
    while (i != to) {
        if (arms.major[i]) return false // qua nhánh from … to+1
        i = (i - 1 + k) % k
    }
    return true
}

/**
 * Có đi được qua nút `x` từ `prev` sang `next` không (cho phép chọn lề tốt nhất ở cả hai cạnh)?
 * Dùng cho kiểm tra nhanh / test; shortest_path dùng mô hình đầy đủ có lề.
 */
fun can_pass(graph: RoadGraph, prev: String?, x: RoadNode, next: String): Boolean {
    if (prev == null || x.cross || x.major.isNullOrEmpty()) return true
    val arms = arms_of(graph, x, HashMap())
    val k = arms.ids.size
    val pi = arms.index[prev]
    val ni = arms.index[next]
    if (pi == null || ni == null) return true
    for (f in intArrayOf(pi, before(pi, k))) for (t in intArrayOf(ni, before(ni, k))) {
        if (sector_reachable(arms, x.cross, f, t)) return true
    }
    return false
}

/**
 * A* theo mạng lưới đường từ `from` tới `to`. Cả hai được chiếu lên cạnh gần nhất (≤ maxSnapM).
 * Zombie chỉ đi trên đường, và chỉ băng qua đường lớn tại vạch qua đường / đèn tín hiệu.
 * Trả các điểm phải đi (điểm chiếu đầu nếu `from` nằm ngoài đường, các nút, điểm chiếu cuối); null nếu không có đường.
 */
fun shortest_path(graph: RoadGraph, from: LatLng, to: LatLng, cfg: RoadConfig = RoadNetworkConfig.road): List<LatLng>? {
    val se = nearest_edge_point(graph, from, cfg.maxSnapM) ?: return null
    val ge = nearest_edge_point(graph, to, cfg.maxSnapM) ?: return null
    // Trạng thái = (nút hiện tại, góc phố đang đứng); góc phố -1 = chưa xác định (điểm xuất phát tại nút).
    // A* trên trạng thái số nguyên, xem RoadGraphIndex.shortest_path (cùng thứ tự heap, cùng kết quả với bản TS).
    return graph.road_index().shortest_path(se, ge)
}
