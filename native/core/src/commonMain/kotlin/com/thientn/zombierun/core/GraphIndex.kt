// Chỉ mục của một RoadGraph cho truy vấn nhanh (không có ở bản TS: chỉ là tối ưu hiệu năng, kết quả giữ nguyên y hệt).
// - Lưới không gian cho nút và cạnh: nearest_node / nearest_edge_point / query_intersections chỉ xét các ô quanh điểm
//   truy vấn, mở rộng theo vòng tới khi cận dưới khoảng cách của phần chưa xét vượt ngưỡng. Khi bằng nhau, chọn phần tử
//   có thứ tự duyệt gốc nhỏ nhất (thứ tự chèn của nút / thứ tự cạnh như vòng lặp gốc) → giống hệt bản quét toàn bộ.
// - A*: trạng thái (nút, góc phố) là số nguyên, mảng nguyên thuỷ dùng lại giữa các lần gọi; nhánh đường (arms) tính
//   một lần cho mỗi đồ thị.
// Chỉ mục dựng lười ở lần truy vấn đầu, bị bỏ khi đồ thị đổi (build_graph / merge_graph gọi invalidate_index()).
@file:Suppress("FunctionName", "FunctionNaming")

package com.thientn.zombierun.core

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Chỉ mục hiện tại của đồ thị; dựng lại nếu chưa có hoặc số nút đã đổi (lưới an toàn khi ai đó sửa nodes tay). */
internal fun RoadGraph.road_index(): RoadGraphIndex {
    val ix = index
    if (ix != null && ix.nodeCount == nodes.size) return ix
    return RoadGraphIndex(this).also { index = it }
}

internal class RoadGraphIndex(graph: RoadGraph) {
    val nodeCount: Int = graph.nodes.size
    val nodes: Array<RoadNode> = graph.nodes.values.toTypedArray()
    private val idOf = HashMap<String, Int>(nodeCount * 2)

    // Cạnh theo đúng thứ tự vòng lặp gốc của nearest_edge_point: nút theo thứ tự chèn, láng giềng theo thứ tự,
    // chỉ khi id láng giềng >= id nút, bỏ láng giềng không có trong đồ thị.
    private val edgeA: IntArray
    private val edgeB: IntArray

    // ---- lưới không gian
    /** false → các truy vấn không gian quét toàn bộ như bản gốc (đồ thị rỗng / gần cực). */
    val spatial: Boolean
    private var lat0 = 0.0
    private var lng0 = 0.0
    private var minLng = 0.0
    private var maxLng = 0.0
    private var cellLat = 1.0
    private var cellLng = 1.0
    private var rows = 0
    private var cols = 0
    private var nodeStart = IntArray(1)
    private var nodeItems = IntArray(0)
    private var edgeStart = IntArray(1)
    private var edgeItems = IntArray(0)

    init {
        nodes.forEachIndexed { i, n -> idOf[n.id] = i }
        var ea = IntArray(16)
        var eb = IntArray(16)
        var ec = 0
        for ((i, n) in nodes.withIndex()) {
            for (nbId in n.neighbors) {
                if (nbId < n.id) continue
                val j = idOf[nbId] ?: continue
                if (ec == ea.size) {
                    ea = ea.copyOf(ec * 2)
                    eb = eb.copyOf(ec * 2)
                }
                ea[ec] = i
                eb[ec] = j
                ec++
            }
        }
        edgeA = ea.copyOf(ec)
        edgeB = eb.copyOf(ec)

        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var mnLng = Double.POSITIVE_INFINITY
        var mxLng = Double.NEGATIVE_INFINITY
        var ok = nodeCount > 0
        for (n in nodes) {
            val la = n.pos.lat
            val ln = n.pos.lng
            if (!la.isFinite() || !ln.isFinite() || la < -MAX_LAT || la > MAX_LAT || ln < -180.0 || ln > 180.0) ok = false
            minLat = min(minLat, la)
            maxLat = max(maxLat, la)
            mnLng = min(mnLng, ln)
            mxLng = max(mxLng, ln)
        }
        if (ok && mxLng - mnLng >= 180.0) ok = false // khác biệt kinh độ thô phải là khác biệt thật
        spatial = ok
        if (ok) build_grid(minLat, maxLat, mnLng, mxLng)
    }

    private fun build_grid(minLat: Double, maxLat: Double, mnLng: Double, mxLng: Double) {
        lat0 = minLat
        lng0 = mnLng
        minLng = mnLng
        maxLng = mxLng
        val spanLat = maxLat - minLat
        val spanLng = mxLng - mnLng
        val kx = max(cos(((minLat + maxLat) / 2) * DEG), 0.05)
        var cLat = max(CELL_DEG, spanLat / MAX_DIM)
        var cLng = max(CELL_DEG / kx, spanLng / MAX_DIM)
        // Đồ thị thưa trên vùng rộng: nới ô để số ô không vượt quá ~ số phần tử
        val budget = 4.0 * (nodeCount + edgeA.size) + 256
        val cells = (floor(spanLat / cLat) + 1) * (floor(spanLng / cLng) + 1)
        if (cells > budget) {
            val f = sqrt(cells / budget)
            cLat *= f
            cLng *= f
        }
        cellLat = cLat
        cellLng = cLng
        rows = floor(spanLat / cLat).toInt() + 1
        cols = floor(spanLng / cLng).toInt() + 1
        val nCells = rows * cols

        // nút: mỗi nút một ô; trong ô theo thứ tự chèn tăng dần
        val nodeCell = IntArray(nodeCount) { cell_of(nodes[it].pos.lat, nodes[it].pos.lng) }
        nodeStart = IntArray(nCells + 1)
        for (c in nodeCell) nodeStart[c + 1]++
        for (c in 0 until nCells) nodeStart[c + 1] += nodeStart[c]
        nodeItems = IntArray(nodeCount)
        val fill = nodeStart.copyOf(nCells)
        for (i in 0 until nodeCount) nodeItems[fill[nodeCell[i]]++] = i

        // cạnh: vào mọi ô mà hình chữ nhật bao của cạnh chạm tới; trong ô theo thứ tự cạnh tăng dần
        edgeStart = IntArray(nCells + 1)
        for_edge_cells { _, c -> edgeStart[c + 1]++ }
        for (c in 0 until nCells) edgeStart[c + 1] += edgeStart[c]
        edgeItems = IntArray(edgeStart[nCells])
        val efill = edgeStart.copyOf(nCells)
        for_edge_cells { e, c -> edgeItems[efill[c]++] = e }
    }

    private inline fun for_edge_cells(f: (e: Int, cell: Int) -> Unit) {
        for (e in edgeA.indices) {
            val a = nodes[edgeA[e]].pos
            val b = nodes[edgeB[e]].pos
            val i0 = row_of(min(a.lat, b.lat))
            val i1 = row_of(max(a.lat, b.lat))
            val j0 = col_of(min(a.lng, b.lng))
            val j1 = col_of(max(a.lng, b.lng))
            for (i in i0..i1) for (j in j0..j1) f(e, i * cols + j)
        }
    }

    private fun row_of(lat: Double): Int = floor((lat - lat0) / cellLat).toInt().coerceIn(0, rows - 1)
    private fun col_of(lng: Double): Int = floor((lng - lng0) / cellLng).toInt().coerceIn(0, cols - 1)
    private fun cell_of(lat: Double, lng: Double): Int = row_of(lat) * cols + col_of(lng)

    /** Điểm truy vấn dùng được lưới (hữu hạn, xa cực, khác biệt kinh độ thô với mọi nút < 180°). */
    fun accepts(p: LatLng): Boolean =
        spatial && p.lat.isFinite() && p.lng.isFinite() && p.lat >= -MAX_LAT && p.lat <= MAX_LAT &&
            p.lng - minLng < 180.0 && maxLng - p.lng < 180.0

    /**
     * Cận dưới (m, đã trừ biên sai số) của khoảng cách haversine từ p tới mọi điểm nằm ngoài hình chữ nhật ô
     * [i0..i1]×[j0..j1] (p nằm trong). Ra ngoài theo vĩ độ: ≥ R·Δφ; theo kinh độ: ≥ R·asin(cos φp · sin Δλ).
     */
    private fun lower_bound(p: LatLng, i0: Int, i1: Int, j0: Int, j1: Int): Double {
        val gLat = min(p.lat - (lat0 + i0 * cellLat), (lat0 + (i1 + 1) * cellLat) - p.lat) - EPS_DEG
        val gLng = min(p.lng - (lng0 + j0 * cellLng), (lng0 + (j1 + 1) * cellLng) - p.lng) - EPS_DEG
        if (!(gLat > 0) || !(gLng > 0)) return 0.0
        val bLng = asin(min(1.0, cos(p.lat * DEG) * sin(min(gLng, 90.0) * DEG)))
        val b = EARTH_RADIUS_M * min(gLat * DEG, bLng)
        return b - b * 1e-9 - 1e-6
    }

    /**
     * Duyệt các ô theo vòng vuông quanh ô chứa p. Dừng khi đã phủ hết lưới, hoặc khi mọi phần tử chưa xét chắc chắn
     * xa hơn limit() (cận dưới > limit, so sánh nghiêm ngặt nên phần tử bằng limit vẫn được xét).
     */
    private inline fun rings(p: LatLng, limit: () -> Double, visit: (cell: Int) -> Unit) {
        val pi = floor((p.lat - lat0) / cellLat).toInt()
        val pj = floor((p.lng - lng0) / cellLng).toInt()
        val di = if (pi < 0) -pi else if (pi >= rows) pi - rows + 1 else 0
        val dj = if (pj < 0) -pj else if (pj >= cols) pj - cols + 1 else 0
        val r0 = max(di, dj)
        // Các vòng < r0 không chạm lưới: kiểm tra cận trước khi vào
        if (r0 > 0 && lower_bound(p, pi - r0 + 1, pi + r0 - 1, pj - r0 + 1, pj + r0 - 1) > limit()) return
        var r = r0
        while (true) {
            if (r == 0) {
                visit(pi * cols + pj)
            } else {
                val jlo = max(pj - r, 0)
                val jhi = min(pj + r, cols - 1)
                val top = pi - r
                val bot = pi + r
                if (top in 0 until rows) for (j in jlo..jhi) visit(top * cols + j)
                if (bot in 0 until rows) for (j in jlo..jhi) visit(bot * cols + j)
                val ilo = max(pi - r + 1, 0)
                val ihi = min(pi + r - 1, rows - 1)
                val lft = pj - r
                val rgt = pj + r
                if (lft in 0 until cols) for (i in ilo..ihi) visit(i * cols + lft)
                if (rgt in 0 until cols) for (i in ilo..ihi) visit(i * cols + rgt)
            }
            if (pi - r <= 0 && pi + r >= rows - 1 && pj - r <= 0 && pj + r >= cols - 1) return
            if (lower_bound(p, pi - r, pi + r, pj - r, pj + r) > limit()) return
            r++
        }
    }

    // ------------------------------------------------------------ truy vấn không gian (gọi khi accepts(p))

    fun nearest_node(p: LatLng, maxDistM: Double): RoadNode? {
        var best = -1
        var bestD = Double.POSITIVE_INFINITY
        rings(p, { min(bestD, maxDistM) }) { c ->
            for (k in nodeStart[c] until nodeStart[c + 1]) {
                val i = nodeItems[k]
                val d = haversine_distance(p, nodes[i].pos)
                if (d < bestD || (d == bestD && i < best)) {
                    bestD = d
                    best = i
                }
            }
        }
        return if (best >= 0 && bestD <= maxDistM) nodes[best] else null
    }

    fun nearest_edge_point(p: LatLng, maxDistM: Double): EdgePoint? {
        val kx = cos((p.lat * PI) / 180)
        var best = -1
        var bestD = Double.POSITIVE_INFINITY
        var bestQ: LatLng? = null
        rings(p, { min(bestD, maxDistM) }) { c ->
            for (k in edgeStart[c] until edgeStart[c + 1]) {
                val e = edgeItems[k]
                if (e == best) continue
                val n = nodes[edgeA[e]]
                val m = nodes[edgeB[e]]
                // Phép tính giống hệt vòng lặp gốc (cùng thứ tự phép toán → cùng kết quả số học)
                val ax = n.pos.lng * kx
                val ay = n.pos.lat
                val dx = m.pos.lng * kx - ax
                val dy = m.pos.lat - ay
                val len2 = dx * dx + dy * dy
                var t = if (len2 > 0) ((p.lng * kx - ax) * dx + (p.lat - ay) * dy) / len2 else 0.0
                t = max(0.0, min(1.0, t))
                val q = LatLng(n.pos.lat + t * (m.pos.lat - n.pos.lat), n.pos.lng + t * (m.pos.lng - n.pos.lng))
                val d = haversine_distance(p, q)
                if (d < bestD || (d == bestD && e < best)) {
                    bestD = d
                    best = e
                    bestQ = q
                }
            }
        }
        if (best < 0 || !(bestD <= maxDistM)) return null
        return EdgePoint(nodes[edgeA[best]].id, nodes[edgeB[best]].id, bestQ!!, bestD)
    }

    /** Mọi đoạn đường cách p không quá maxDistM (mỗi đoạn một điểm chiếu), không theo thứ tự nào. */
    fun edge_points_within(p: LatLng, maxDistM: Double): List<EdgePoint> {
        val kx = cos((p.lat * PI) / 180)
        val out = ArrayList<EdgePoint>()
        val seen = HashSet<Int>()
        fun consider(e: Int) {
            if (!seen.add(e)) return
            val n = nodes[edgeA[e]]
            val m = nodes[edgeB[e]]
            val ax = n.pos.lng * kx
            val ay = n.pos.lat
            val dx = m.pos.lng * kx - ax
            val dy = m.pos.lat - ay
            val len2 = dx * dx + dy * dy
            var t = if (len2 > 0) ((p.lng * kx - ax) * dx + (p.lat - ay) * dy) / len2 else 0.0
            t = max(0.0, min(1.0, t))
            val q = LatLng(n.pos.lat + t * (m.pos.lat - n.pos.lat), n.pos.lng + t * (m.pos.lng - n.pos.lng))
            val d = haversine_distance(p, q)
            if (d <= maxDistM) out.add(EdgePoint(n.id, m.id, q, d))
        }
        if (spatial && accepts(p)) {
            rings(p, { maxDistM }) { c -> for (k in edgeStart[c] until edgeStart[c + 1]) consider(edgeItems[k]) }
        } else {
            for (e in edgeA.indices) consider(e)
        }
        return out
    }

    private var comp: IntArray? = null

    /** Nhãn thành phần liên thông của nút (bỏ qua luật qua đường); -1 nếu nút không có trong đồ thị. */
    fun component_of(id: String): Int {
        val i = idOf[id] ?: return -1
        val c = comp ?: build_components().also { comp = it }
        return c[i]
    }

    private fun build_components(): IntArray {
        val parent = IntArray(nodeCount) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            var y = x
            while (parent[y] != r) {
                val nx = parent[y]
                parent[y] = r
                y = nx
            }
            return r
        }
        for (e in edgeA.indices) {
            val a = find(edgeA[e])
            val b = find(edgeB[e])
            if (a != b) parent[a] = b
        }
        return IntArray(nodeCount) { find(it) }
    }

    /**
     * Nút bậc >= minDegree cách p không quá radius, gọi out(nút, khoảng cách) theo thứ tự chèn (như vòng lặp gốc).
     */
    fun intersections_in(p: LatLng, radius: Double, minDegree: Int, out: (RoadNode, Double) -> Unit) {
        var hits = IntArray(32)
        var dists = DoubleArray(32)
        var cnt = 0
        rings(p, { radius }) { c ->
            for (k in nodeStart[c] until nodeStart[c + 1]) {
                val i = nodeItems[k]
                val n = nodes[i]
                if (n.neighbors.size < minDegree) continue
                val d = haversine_distance(p, n.pos)
                if (d > radius) continue
                if (cnt == hits.size) {
                    hits = hits.copyOf(cnt * 2)
                    dists = dists.copyOf(cnt * 2)
                }
                hits[cnt] = i
                dists[cnt] = d
                cnt++
            }
        }
        // về thứ tự chèn: chỉ số nút là duy nhất nên sắp theo chỉ số là đủ (khoá = chỉ số nút << 32 | vị trí)
        val order = LongArray(cnt) { (hits[it].toLong() shl 32) or it.toLong() }
        order.sort()
        for (o in order) out(nodes[(o ushr 32).toInt()], dists[(o and 0xffffffffL).toInt()])
    }

    // ------------------------------------------------------------ A* (shortest_path)

    fun id_index(id: String): Int = idOf[id] ?: -1

    private var routingData: Routing? = null
    private fun routing(): Routing = routingData ?: Routing().also { routingData = it }

    /**
     * Nhánh đường của mỗi nút (như arms_of: láng giềng có trong đồ thị, sắp theo bearing rồi id) và đánh số trạng thái
     * (nút, góc phố): slot 0 = góc phố -1 (chưa xác định), slot 1 + s = góc phố s. Nút cụt có 2 góc phố (0 và 1).
     */
    private inner class Routing {
        val armsStart = IntArray(nodeCount + 1)
        val armsNode: IntArray
        val armsMajor: BooleanArray
        val slotBase = IntArray(nodeCount + 1)
        val stateNode: IntArray
        val stateSector: IntArray
        val goal: Int

        init {
            class A(val idx: Int, val id: String, val b: Double, val m: Boolean)
            val lists = ArrayList<List<A>>(nodeCount)
            var total = 0
            for (n in nodes) {
                val list = n.neighbors
                    .mapNotNull { id -> idOf[id]?.let { j -> A(j, id, bearing(n.pos, nodes[j].pos), n.major?.contains(id) ?: false) } }
                    .sortedWith { p, q ->
                        val d = js_truthy_sign(p.b - q.b)
                        if (d != 0) d else if (p.id < q.id) -1 else 1
                    }
                lists.add(list)
                total += list.size
            }
            armsNode = IntArray(total)
            armsMajor = BooleanArray(total)
            var k = 0
            var slots = 0
            for ((i, list) in lists.withIndex()) {
                armsStart[i] = k
                for (a in list) {
                    armsNode[k] = a.idx
                    armsMajor[k] = a.m
                    k++
                }
                slotBase[i] = slots
                slots += 1 + max(list.size, 2)
            }
            armsStart[nodeCount] = k
            slotBase[nodeCount] = slots
            goal = slots
            stateNode = IntArray(slots + 1)
            stateSector = IntArray(slots + 1)
            for (i in 0 until nodeCount) {
                for (s in slotBase[i] until slotBase[i + 1]) {
                    stateNode[s] = i
                    stateSector[s] = s - slotBase[i] - 1
                }
            }
            stateNode[goal] = -1
            stateSector[goal] = -1
        }

        fun k_of(i: Int) = armsStart[i + 1] - armsStart[i]
        fun state(i: Int, sector: Int) = slotBase[i] + 1 + sector

        /** Vị trí của nhánh tới nút `cur` trong các nhánh của nút `nb` (arms.index[cur]). */
        fun arm_index(nb: Int, cur: Int): Int {
            for (k in armsStart[nb] until armsStart[nb + 1]) if (armsNode[k] == cur) return k - armsStart[nb]
            return -1
        }

        fun sector_reachable(i: Int, cross: Boolean, from: Int, to: Int): Boolean {
            if (from == to || cross) return true
            val base = armsStart[i]
            val k = armsStart[i + 1] - base
            if (k == 1) return !armsMajor[base] // đường cụt: vòng qua đầu đường = băng qua chính nó
            var cw = true
            run {
                var x = from
                while (x != to) {
                    if (armsMajor[base + (x + 1) % k]) cw = false
                    x = (x + 1) % k
                }
            }
            if (cw) return true
            var x = from
            while (x != to) {
                if (armsMajor[base + x]) return false
                x = (x - 1 + k) % k
            }
            return true
        }
    }

    /** Bộ đệm A* dùng lại giữa các lần gọi (đánh dấu theo lượt thay vì xoá mảng). */
    private class AStarBuf(nStates: Int, nNodes: Int) {
        var stamp = 0
        val gStamp = IntArray(nStates)
        val g = DoubleArray(nStates)
        val came = IntArray(nStates)
        val closed = IntArray(nStates)
        val hStamp = IntArray(nNodes)
        val h = DoubleArray(nNodes)
        var heapIds = IntArray(64)
        var heapKeys = DoubleArray(64)
        var heapSize = 0

        fun next_stamp() {
            heapSize = 0
            stamp++
            if (stamp == Int.MAX_VALUE) { // quay vòng: xoá dấu cũ
                gStamp.fill(0)
                closed.fill(0)
                hStamp.fill(0)
                stamp = 1
            }
        }

        // MinHeap nhị phân theo khoá, nguyên văn bản TS (để thứ tự lấy ra khi bằng nhau giống hệt).
        fun push(id: Int, k: Double) {
            if (heapSize == heapIds.size) {
                heapIds = heapIds.copyOf(heapSize * 2)
                heapKeys = heapKeys.copyOf(heapSize * 2)
            }
            heapIds[heapSize] = id
            heapKeys[heapSize] = k
            heapSize++
            var i = heapSize - 1
            while (i > 0) {
                val p = (i - 1) shr 1
                if (heapKeys[p] <= heapKeys[i]) break
                swap(i, p)
                i = p
            }
        }

        fun pop(): Int {
            val n = heapSize
            val top = heapIds[0]
            swap(0, n - 1)
            heapSize--
            var i = 0
            val m = heapSize
            while (true) {
                val l = 2 * i + 1
                val r = l + 1
                var s = i
                if (l < m && heapKeys[l] < heapKeys[s]) s = l
                if (r < m && heapKeys[r] < heapKeys[s]) s = r
                if (s == i) break
                swap(i, s)
                i = s
            }
            return top
        }

        private fun swap(a: Int, b: Int) {
            val ti = heapIds[a]; heapIds[a] = heapIds[b]; heapIds[b] = ti
            val tk = heapKeys[a]; heapKeys[a] = heapKeys[b]; heapKeys[b] = tk
        }
    }

    private var spareBuf: AStarBuf? = null

    /**
     * A* giống hệt shortest_path gốc (cùng thứ tự đẩy/lấy heap, cùng chi phí), trên trạng thái số nguyên.
     * se/ge: điểm chiếu đầu/cuối (đã có từ nearest_edge_point).
     */
    fun shortest_path(se: EdgePoint, ge: EdgePoint): List<LatLng>? {
        val rt = routing()
        // Lấy bộ đệm (gọi lồng / song song thì cấp bộ đệm mới thay vì dùng chung)
        val buf = spareBuf?.also { spareBuf = null } ?: AStarBuf(rt.goal + 1, nodeCount)
        try {
            return run_astar(rt, buf, se, ge)
        } finally {
            spareBuf = buf
        }
    }

    private fun node_idx(id: String): Int = idOf[id] ?: error("shortest_path: thiếu nút $id")

    private fun run_astar(rt: Routing, b: AStarBuf, se: EdgePoint, ge: EdgePoint): List<LatLng>? {
        b.next_stamp()
        val stamp = b.stamp
        val seA = node_idx(se.a)
        val seB = node_idx(se.b)
        val geA = node_idx(ge.a)
        val geB = node_idx(ge.b)
        fun at_node(e: EdgePoint, a: Int, bb: Int): Int =
            if (haversine_distance(e.pos, nodes[a].pos) <= SAME_POINT_M) a
            else if (haversine_distance(e.pos, nodes[bb].pos) <= SAME_POINT_M) bb
            else -1
        val startNode = at_node(se, seA, seB)
        val goalNode = at_node(ge, geA, geB)
        val goalPos = if (goalNode >= 0) nodes[goalNode].pos else ge.pos
        val GOAL = rt.goal

        fun h(i: Int): Double {
            if (b.hStamp[i] != stamp) {
                b.hStamp[i] = stamp
                b.h[i] = haversine_distance(nodes[i].pos, goalPos)
            }
            return b.h[i]
        }
        fun push(k: Int, cost: Double, parent: Int) {
            if (b.gStamp[k] == stamp && cost >= b.g[k]) return
            b.gStamp[k] = stamp
            b.g[k] = cost
            b.came[k] = parent
            b.push(k, cost + (if (k == GOAL) 0.0 else h(rt.stateNode[k])))
        }
        /** Đi dọc cạnh cur→nb ở lề side → góc phố tại nb (như arrive gốc). */
        fun arrive(cur: Int, nb: Int, side: Int): Int {
            val k = rt.k_of(nb)
            val j = rt.arm_index(nb, cur)
            if (j < 0) error("shortest_path: đồ thị không đối xứng (${nodes[nb].id} không kề ${nodes[cur].id})")
            return if (side == 0) before(j, k) else j
        }
        fun same_edge(x: Int, y: Int) = (x == geA && y == geB) || (x == geB && y == geA)

        if (startNode >= 0) {
            push(rt.state(startNode, -1), 0.0, -1)
        } else {
            for (pass in 0..1) {
                val x = if (pass == 0) seA else seB
                val y = if (pass == 0) seB else seA
                val d = haversine_distance(se.pos, nodes[y].pos)
                for (side in 0..1) push(rt.state(y, arrive(x, y, side)), d, -1)
            }
            if (goalNode < 0 && ((seA == geA && seB == geB) || (seA == geB && seB == geA))) {
                push(GOAL, haversine_distance(se.pos, ge.pos), -1)
            }
        }

        while (b.heapSize > 0) {
            val k = b.pop()
            if (b.closed[k] == stamp) continue
            b.closed[k] = stamp
            val curI = rt.stateNode[k]
            if (k == GOAL || (goalNode >= 0 && curI == goalNode)) {
                val chain = ArrayList<LatLng>()
                var c = if (k == GOAL) b.came[k] else k
                while (c >= 0) {
                    chain.add(nodes[rt.stateNode[c]].pos)
                    c = b.came[c]
                }
                val out = ArrayList<LatLng>(chain.size + 2)
                if (se.distM > SAME_POINT_M) out.add(se.pos)
                for (x in chain.indices.reversed()) out.add(chain[x])
                if (k == GOAL) out.add(ge.pos)
                return out
            }
            val cur = nodes[curI]
            val sector = rt.stateSector[k]
            val base = rt.armsStart[curI]
            val n = rt.armsStart[curI + 1] - base
            val gc = b.g[k]
            val cross = cur.cross
            for (m in 0 until n) {
                val nbI = rt.armsNode[base + m]
                for (side in 0..1) {
                    val sec = if (side == 0) m else before(m, n)
                    if (!(sector < 0 || rt.sector_reachable(curI, cross, sector, sec))) continue
                    if (goalNode < 0 && same_edge(curI, nbI)) {
                        push(GOAL, gc + haversine_distance(cur.pos, ge.pos), k)
                        continue
                    }
                    val nk = rt.state(nbI, arrive(curI, nbI, side))
                    if (b.closed[nk] == stamp) continue
                    push(nk, gc + haversine_distance(cur.pos, nodes[nbI].pos), k)
                }
            }
        }
        return null
    }

    companion object {
        private const val DEG = PI / 180
        private const val MAX_LAT = 85.0
        private const val CELL_DEG = 0.001 // ~110 m theo vĩ độ
        private const val MAX_DIM = 256.0
        private const val EPS_DEG = 1e-9
    }
}
