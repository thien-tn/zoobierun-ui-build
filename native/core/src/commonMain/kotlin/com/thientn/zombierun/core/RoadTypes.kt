// Kiểu dữ liệu mạng lưới đường, port từ src/types.ts (RoadNode, RoadGraph, Intersection) và src/road_network.ts.
package com.thientn.zombierun.core

import kotlin.concurrent.Volatile

/**
 * Nút của đồ thị đường (từ OSM). Cạnh vô hướng: [neighbors] chứa id nút kề, theo thứ tự thêm vào.
 * [major]: các láng giềng nối bằng đường lớn (RoadConfig.majorRegex) — muốn băng qua phải có chỗ qua đường.
 * null tương ứng `major` undefined ở bản TS. [cross]: nút là (hoặc rất gần) vạch qua đường / đèn tín hiệu.
 * Có thể thay đổi (merge_graph thêm láng giềng), giống object ở bản TS.
 */
class RoadNode(
    val id: String,
    val pos: LatLng,
    val neighbors: MutableList<String> = mutableListOf(),
    var major: MutableList<String>? = null,
    var cross: Boolean = false,
) {
    override fun toString() = "RoadNode(id=$id, pos=$pos, neighbors=$neighbors, major=$major, cross=$cross)"
}

/**
 * Đồ thị đường. Thứ tự chèn của [nodes] (LinkedHashMap) quyết định thứ tự duyệt, như Map ở JS.
 * Truy vấn (nearest_*, query_intersections, shortest_path) dùng một chỉ mục dựng lười và giữ trong đồ thị;
 * build_graph / merge_graph tự bỏ chỉ mục khi sửa đồ thị. Ai sửa [nodes] hoặc nút (neighbors, major, pos) bằng tay
 * thì phải gọi [invalidate_index] sau đó. Đọc đồng thời từ nhiều luồng không được hỗ trợ (như phần còn lại của core).
 */
class RoadGraph(val nodes: LinkedHashMap<String, RoadNode> = LinkedHashMap()) {
    @Volatile
    internal var index: RoadGraphIndex? = null

    /** Bỏ chỉ mục truy vấn (dựng lại ở lần truy vấn kế tiếp). */
    fun invalidate_index() {
        index = null
    }
}

/** Ngã đường tìm được quanh một vị trí. */
data class Intersection(
    val id: String,
    val pos: LatLng,
    /** Số nhánh đường gặp nhau tại nút. */
    val degree: Int,
    /** Từ vị trí truy vấn. */
    val distanceM: Double,
    /** Từ vị trí truy vấn tới nút. */
    val bearingDeg: Double,
)

/** Điểm gần nhất trên cạnh a–b của mạng lưới (a < b theo so sánh chuỗi). */
data class EdgePoint(val a: String, val b: String, val pos: LatLng, val distM: Double)

/** Kết quả load_area: ok = mọi ô cần thiết đã có; offline = ít nhất một ô lỗi mạng / hết giờ. */
data class LoadOutcome(val ok: Boolean, val offline: Boolean)

/** Sự kiện log của mạng lưới đường (bản TS: object { type: 'overpass_loaded' | 'overpass_error', ... }). */
sealed class RoadLog {
    data class OverpassLoaded(val cell: String, val nodes: Int) : RoadLog()

    /** reason: no_fetch | http | remark (HTTP 200 nhưng dữ liệu thiếu) | timeout | network | internal. cell = null khi reason = internal. */
    data class OverpassError(
        val cell: String?,
        val reason: String,
        val status: Int? = null,
        val message: String? = null,
    ) : RoadLog()
}

/** Yêu cầu HTTP tới Overpass (POST form-urlencoded). */
data class OverpassRequest(val url: String, val method: String, val body: String, val headers: Map<String, String>)

/** Phản hồi HTTP. [text] chỉ được gọi khi ok (giống `res.json()` ở bản TS); có thể ném lỗi. */
class OverpassResponse(val ok: Boolean, val status: Int, private val readText: suspend () -> String) {
    suspend fun text(): String = readText()
}

/**
 * Lớp mạng do app tiêm vào (core không tự làm I/O). Ném exception khi lỗi mạng.
 * Khi hết giờ (OverpassConfig.timeoutMs) coroutine bị huỷ — tương đương AbortController ở bản TS;
 * cài đặt nên dùng hàm suspend có thể huỷ (ví dụ Ktor / OkHttp + suspendCancellableCoroutine).
 */
fun interface OverpassFetcher {
    suspend fun fetch(request: OverpassRequest): OverpassResponse
}
