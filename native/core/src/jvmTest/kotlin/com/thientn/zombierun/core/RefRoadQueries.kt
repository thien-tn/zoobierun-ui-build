// Bản sao NGUYÊN VĂN các hàm truy vấn của RoadNetwork.kt trước khi tối ưu (quét toàn bộ nút/cạnh, A* khoá chuỗi).
// Dùng làm "oracle" trong GraphIndexEquivalenceTest: bản tối ưu phải cho kết quả giống hệt (cả thứ tự khi bằng nhau).
@file:Suppress("FunctionName", "FunctionNaming", "LocalVariableName")

package com.thientn.zombierun.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

object RefRoad {
    // ---------------------------------------------------------------- queries

    private fun dir_rank(d: RelDir): Int = when (d) {
        RelDir.FRONT -> 0
        RelDir.LEFT, RelDir.RIGHT -> 1
        RelDir.BACK -> 2
    }

    /** So sánh chuỗi kiểu JS (a < b ? -1 : a > b ? 1 : 0): theo đơn vị UTF-16, giống String.compareTo. */
    private fun js_cmp(a: String, b: String): Int = a.compareTo(b).let { if (it < 0) -1 else if (it > 0) 1 else 0 }

    /** Phần `x || ...` của comparator JS: 0 và NaN đều "falsy". */
    private fun js_truthy_sign(d: Double): Int = if (d > 0) 1 else if (d < 0) -1 else 0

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
        for (n in graph.nodes.values) {
            if (n.neighbors.size < cfg.intersectionMinDegree) continue
            val d = haversine_distance(pos, n.pos)
            if (d > radius) continue
            val b = bearing(pos, n.pos)
            val rank = if (heading == null) 0 else dir_rank(bearing_to_direction(heading, b))
            out.add(Ranked(Intersection(n.id, n.pos, n.neighbors.size, d, b), rank))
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

    /** Binary min-heap theo f (port nguyên văn để thứ tự lấy ra khi bằng nhau giống bản TS). */
    private class MinHeap {
        private val ids = ArrayList<String>()
        private val keys = ArrayList<Double>()
        val size: Int get() = ids.size

        fun push(id: String, k: Double) {
            ids.add(id)
            keys.add(k)
            var i = ids.size - 1
            while (i > 0) {
                val p = (i - 1) shr 1
                if (keys[p] <= keys[i]) break
                swap(i, p)
                i = p
            }
        }

        fun pop(): String? {
            val n = ids.size
            if (n == 0) return null
            val top = ids[0]
            swap(0, n - 1)
            ids.removeAt(ids.size - 1)
            keys.removeAt(keys.size - 1)
            var i = 0
            val m = ids.size
            while (true) {
                val l = 2 * i + 1
                val r = l + 1
                var s = i
                if (l < m && keys[l] < keys[s]) s = l
                if (r < m && keys[r] < keys[s]) s = r
                if (s == i) break
                swap(i, s)
                i = s
            }
            return top
        }

        private fun swap(a: Int, b: Int) {
            val ti = ids[a]; ids[a] = ids[b]; ids[b] = ti
            val tk = keys[a]; keys[a] = keys[b]; keys[b] = tk
        }
    }

    // ---------------------------------------------------------------- road-constrained routing

    /** Điểm gần nhất trên một cạnh của mạng lưới (chiếu vuông góc, hệ tọa độ phẳng cục bộ). */
    fun nearest_edge_point(graph: RoadGraph, p: LatLng, maxDistM: Double = Double.POSITIVE_INFINITY): EdgePoint? {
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

    private const val SAME_POINT_M = 1.0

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
    private fun before(m: Int, k: Int): Int = if (k == 1) 1 else (m - 1 + k) % k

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
        fun node(id: String): RoadNode = graph.nodes[id] ?: error("shortest_path: thiếu nút $id")
        fun at_node(e: EdgePoint): String? =
            if (haversine_distance(e.pos, node(e.a).pos) <= SAME_POINT_M) e.a
            else if (haversine_distance(e.pos, node(e.b).pos) <= SAME_POINT_M) e.b
            else null
        val startNode = at_node(se)
        val goalNode = at_node(ge)
        val lead: List<LatLng> = if (se.distM > SAME_POINT_M) listOf(se.pos) else emptyList()
        val goalPos = if (goalNode != null) node(goalNode).pos else ge.pos
        fun h(p: LatLng) = haversine_distance(p, goalPos)
        val armCache = HashMap<String, Arms>()

        // Trạng thái = (nút hiện tại, góc phố đang đứng). Góc phố -1 = chưa xác định (điểm xuất phát tại nút).
        class St(val cur: String, val sector: Int)
        val GOAL = "#goal"
        fun key(cur: String, sector: Int) = "$cur#$sector"
        val g = HashMap<String, Double>()
        val came = HashMap<String, String>()
        val info = HashMap<String, St>()
        val closed = HashSet<String>()
        val heap = MinHeap()
        fun push(k: String, s: St, cost: Double, parent: String?) {
            if (cost >= (g[k] ?: Double.POSITIVE_INFINITY)) return
            g[k] = cost
            info[k] = s
            if (parent != null) came[k] = parent else came.remove(k)
            heap.push(k, cost + (if (k == GOAL) 0.0 else h(node(s.cur).pos)))
        }
        /** Đi dọc cạnh cur→nb ở lề "sau nhánh" (side 0, bên phải) hoặc "trước nhánh" (side 1, bên trái) → góc phố tại nb. */
        fun arrive(cur: String, nb: String, side: Int): Int {
            val arms = arms_of(graph, node(nb), armCache)
            val k = arms.ids.size
            val j = arms.index[cur] ?: error("shortest_path: đồ thị không đối xứng ($nb không kề $cur)")
            return if (side == 0) before(j, k) else j // bên phải khi đi tới = phía trước nhánh khi nhìn ngược lại
        }
        fun same_edge(a: String, b: String, e: EdgePoint) = (a == e.a && b == e.b) || (a == e.b && b == e.a)

        if (startNode != null) {
            push(key(startNode, -1), St(startNode, -1), 0.0, null)
        } else {
            for ((x, y) in listOf(se.a to se.b, se.b to se.a)) {
                val d = haversine_distance(se.pos, node(y).pos)
                for (side in 0..1) {
                    val sec = arrive(x, y, side)
                    push(key(y, sec), St(y, sec), d, null)
                }
            }
            if (goalNode == null && same_edge(se.a, se.b, ge)) push(GOAL, St(GOAL, -1), haversine_distance(se.pos, ge.pos), null)
        }

        while (heap.size > 0) {
            val k = heap.pop()!!
            if (closed.contains(k)) continue
            closed.add(k)
            val s = info[k]!!
            if (k == GOAL || (goalNode != null && s.cur == goalNode)) {
                val nodes = ArrayList<LatLng>()
                var c: String? = if (k == GOAL) came[k] else k
                while (c != null) {
                    nodes.add(node(info[c]!!.cur).pos)
                    c = came[c]
                }
                nodes.reverse()
                val tail = if (k == GOAL) listOf(ge.pos) else emptyList()
                return lead + nodes + tail
            }
            val cur = node(s.cur)
            val arms = arms_of(graph, cur, armCache)
            val n = arms.ids.size
            val gc = g[k]!!
            fun reach(i: Int) = s.sector < 0 || sector_reachable(arms, cur.cross, s.sector, i)
            for (m in 0 until n) {
                val nbId = arms.ids[m]
                val nb = graph.nodes[nbId] ?: continue
                // Lề phải khi rời theo nhánh m = góc phố m (sau nhánh); lề trái = góc phố m-1
                for (side in 0..1) {
                    val sec = if (side == 0) m else before(m, n)
                    if (!reach(sec)) continue
                    if (goalNode == null && same_edge(cur.id, nbId, ge)) {
                        push(GOAL, St(GOAL, -1), gc + haversine_distance(cur.pos, ge.pos), k)
                        continue
                    }
                    val nsec = arrive(cur.id, nbId, side)
                    val nk = key(nbId, nsec)
                    if (closed.contains(nk)) continue
                    push(nk, St(nbId, nsec), gc + haversine_distance(cur.pos, nb.pos), k)
                }
            }
        }
        return null
    }
}
