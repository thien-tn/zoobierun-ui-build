// Phần có trạng thái của src/road_network.ts: cache ô lưới (LRU), tải Overpass theo ô, đồ thị gộp.
// Bản TS là singleton cấp module; ở đây là một instance RoadNetwork (app giữ một cái cho cả ván chơi).
@file:Suppress("FunctionName", "FunctionNaming")

package com.thientn.zombierun.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Mạng lưới đường có cache: tải OSM theo ô lưới (RoadConfig.cellSizeDeg) qua [OverpassFetcher] do app tiêm vào,
 * giữ tối đa maxCachedCells ô (LRU) và một đồ thị gộp ([get_graph]) cho zombie_engine.
 *
 * Luồng: KHÔNG an toàn đa luồng, giống module TS chạy đơn luồng. Gọi mọi hàm từ cùng một luồng / dispatcher đơn
 * luồng (ví dụ Dispatchers.Main). Việc tải ô chạy trên [scope] nhưng dùng lại dispatcher của coroutine gọi
 * load_area, nên vẫn ở luồng đó; fetcher tự chuyển sang IO nếu cần (withContext).
 *
 * @param scope sống suốt vòng đời app; các lượt tải đang chạy dùng chung giữa nhiều lần gọi load_area
 *   (giống Promise trong `inflight` ở bản TS) nên không gắn với coroutine của người gọi.
 */
class RoadNetwork(
    fetcher: OverpassFetcher? = null,
    onLog: (RoadLog) -> Unit = {},
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob()),
    val road: RoadConfig = RoadNetworkConfig.road,
    val overpass: OverpassConfig = RoadNetworkConfig.overpass,
) {
    private var fetchFn: OverpassFetcher? = fetcher
    private var onLog: (RoadLog) -> Unit = onLog
    private var cells = LinkedHashMap<String, RoadGraph>() // thứ tự chèn = LRU (cũ nhất trước)
    private var inflight = HashMap<String, Deferred<LoadOutcome>>()
    private var baseGraph: RoadGraph = empty_graph() // từ set_graph (mock/test)
    private var merged: RoadGraph = empty_graph()
    private var generation = 0 // tăng mỗi lần init: kết quả fetch của phiên cũ bị bỏ

    /** Máy chủ Overpass đang dùng: chỉ số trong [url] + mirrors; xoay sang máy kế tiếp sau mỗi lần tải ô thất bại. */
    private var serverIdx = 0
    private val servers: List<String> = listOf(overpass.url) + overpass.mirrors
    private fun next_server() {
        serverIdx = (serverIdx + 1) % servers.size
    }

    /**
     * Nơi parse JSON Overpass và dựng đồ thị của một ô (hàm thuần, không đụng trạng thái chung). Mặc định
     * (EmptyCoroutineContext) = luồng gọi load_area như bản TS (test tất định). App đặt Dispatchers.Default để phản hồi
     * vài MB không chặn main thread (khung hình / mẫu GPS); gộp vào đồ thị chung (merge_graph) vẫn ở luồng gọi.
     */
    var parseContext: CoroutineContext = EmptyCoroutineContext

    /**
     * Khởi tạo lại (bản TS: init_road_network). Xoá cache và đồ thị. Lượt tải cũ đang chạy không bị huỷ nhưng
     * kết quả bị bỏ. Khác bản TS: không có fetch mặc định (globalThis.fetch); fetcher = null → mọi ô báo no_fetch.
     */
    fun init_road_network(fetcher: OverpassFetcher? = null, onLog: (RoadLog) -> Unit = {}) {
        fetchFn = fetcher
        this.onLog = onLog
        cells = LinkedHashMap()
        inflight = HashMap()
        baseGraph = empty_graph()
        merged = empty_graph()
        generation++
    }

    /** Đồ thị gộp hiện tại (base + các ô đã tải). Được sửa tại chỗ khi ô mới tải xong; đừng giữ để duyệt song song. */
    fun get_graph(): RoadGraph = merged

    /** Đặt đồ thị (test / mock). Xóa cache ô; các ô tải sau sẽ được gộp thêm vào đồ thị này. */
    fun set_graph(g: RoadGraph) {
        baseGraph = g
        cells = LinkedHashMap()
        rebuild_merged()
    }

    private fun rebuild_merged() {
        val m = empty_graph()
        merge_graph(m, baseGraph)
        for (c in cells.values) merge_graph(m, c)
        merged = m
    }

    private class Fetched(val status: Int, val json: JsonElement?, val graph: RoadGraph? = null)

    /** parse JSON (+ dựng đồ thị nếu chạy ngoài luồng gọi) trên [parseContext]. */
    private suspend fun parse_cell(res: OverpassResponse): Fetched {
        val ctx = parseContext
        if (ctx == EmptyCoroutineContext) return Fetched(res.status, parse_overpass_json(res.text()))
        return withContext(ctx) {
            val json = parse_overpass_json(res.text())
            val g = if (json is JsonNull) null else build_graph(json, road)
            Fetched(res.status, json, g)
        }
    }

    /**
     * Tải một ô: thử máy chủ đang dùng, lỗi thì thử NGAY các máy chủ còn lại (mỗi máy một lần). Các máy chủ Overpass
     * công cộng hỏng theo nhiều kiểu khác nhau (quá tải, HTTP 200 kèm trang lỗi, chặn theo User-Agent...), nên một máy
     * lỗi không được làm cả lượt tải thất bại khi máy kia còn chạy.
     */
    private suspend fun fetch_cell(key: String, i: Int, j: Int): LoadOutcome {
        val gen = generation
        val start = serverIdx
        var last = LoadOutcome(ok = false, offline = true)
        for (k in servers.indices) {
            last = fetch_cell_from(servers[(start + k) % servers.size], key, i, j)
            if (last.ok || gen != generation || fetchFn == null) break
        }
        return last
    }

    private suspend fun fetch_cell_from(url: String, key: String, i: Int, j: Int): LoadOutcome {
        val f = fetchFn
        if (f == null) {
            onLog(RoadLog.OverpassError(key, "no_fetch"))
            return LoadOutcome(ok = false, offline = true)
        }
        val gen = generation
        try {
            // Hết giờ → huỷ coroutine fetch (tương đương AbortController + Promise.race ở bản TS)
            val r = withTimeout(overpass.timeoutMs) {
                val res = f.fetch(
                    OverpassRequest(
                        url = url,
                        method = "POST",
                        body = "data=" + encode_uri_component(build_query(i, j, road, overpass)),
                        headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"),
                    ),
                )
                if (!res.ok) Fetched(res.status, null) else parse_cell(res)
            }
            // JSON `null` cũng bị coi là lỗi http như bản TS (r.json === null)
            if (r.json == null || r.json is JsonNull) {
                onLog(RoadLog.OverpassError(key, "http", status = r.status))
                return LoadOutcome(ok = false, offline = false)
            }
            // Phản hồi 200 nhưng KHÔNG phải kết quả Overpass (không có mảng "elements"): vd overpass-api.de trả
            // {"error": "Your queries are permanently banned..."} cho User-Agent mặc định của Android. Trước đây thân
            // này được coi là "ô đã tải, không có con đường nào" → app tưởng có dữ liệu đường, zombie không bao giờ
            // có đường để xuất hiện. Phải là lỗi để thử máy chủ khác / báo người dùng.
            if (overpass.requireElements && (r.json as? JsonObject)?.get("elements") !is JsonArray) {
                val msg = ((r.json as? JsonObject)?.get("error") as? JsonPrimitive)?.content?.take(160)
                onLog(RoadLog.OverpassError(key, "bad_body", status = r.status, message = msg))
                return LoadOutcome(ok = false, offline = false)
            }
            val g = r.graph ?: build_graph(r.json, road)
            if (gen != generation) return LoadOutcome(ok = false, offline = false)
            // Overpass quá tải trả HTTP 200 kèm "remark" (runtime error: timeout / hết bộ nhớ) với dữ liệu thiếu hoặc
            // rỗng. Dùng tạm phần đường có được nhưng KHÔNG coi ô là đã tải: lần load_area sau sẽ thử lại.
            if (r.json is JsonObject && r.json["remark"] is JsonPrimitive) {
                if (g.nodes.isNotEmpty()) merge_graph(merged, g)
                onLog(RoadLog.OverpassError(key, "remark", status = r.status))
                return LoadOutcome(ok = false, offline = false)
            }
            cells.remove(key)
            cells[key] = g
            merge_graph(merged, g)
            onLog(RoadLog.OverpassLoaded(key, g.nodes.size))
            return LoadOutcome(ok = true, offline = false)
        } catch (e: TimeoutCancellationException) {
            onLog(RoadLog.OverpassError(key, "timeout"))
            return LoadOutcome(ok = false, offline = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onLog(RoadLog.OverpassError(key, "network"))
            return LoadOutcome(ok = false, offline = true)
        }
    }

    private fun evict(needed: List<Cell>) {
        if (cells.size <= road.maxCachedCells) return // đường thường gặp (mỗi mẫu GPS): không dựng tập / danh sách khoá
        val keep = needed.mapTo(HashSet()) { it.key }
        var removed = false
        for (key in cells.keys.toList()) {
            if (cells.size <= road.maxCachedCells) break
            if (keep.contains(key)) continue
            cells.remove(key)
            removed = true
        }
        if (removed) rebuild_merged()
    }

    /**
     * Đảm bảo các ô phủ max(intersectionRadiusM, zombieSpawnMaxM) quanh center đã tải. Không ném lỗi
     * (trừ CancellationException của chính người gọi). ok = mọi ô có; offline = có ô lỗi mạng / hết giờ.
     */
    suspend fun load_area(center: LatLng): LoadOutcome {
        try {
            val needed = cells_for(center, road)
            val jobs = ArrayList<Deferred<LoadOutcome>>()
            val dispatcher = currentCoroutineContext()[ContinuationInterceptor] ?: EmptyCoroutineContext
            for ((key, i, j) in needed) {
                val cached = cells[key]
                if (cached != null) {
                    cells.remove(key) // LRU touch
                    cells[key] = cached
                    continue
                }
                var p = inflight[key]
                if (p == null) {
                    val map = inflight
                    // LAZY: đăng ký vào map trước khi chạy, để fetch xong ngay vẫn xoá đúng mục
                    val d = scope.async(dispatcher, start = CoroutineStart.LAZY) {
                        try {
                            fetch_cell(key, i, j)
                        } finally {
                            map.remove(key)
                        }
                    }
                    map[key] = d
                    d.start()
                    p = d
                }
                jobs.add(p)
            }
            val results = jobs.awaitAll()
            if (results.any { !it.ok }) next_server() // một lần cho cả lượt tải (các ô tải song song cùng một máy chủ)
            evict(needed)
            return LoadOutcome(ok = results.all { it.ok }, offline = results.any { it.offline })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onLog(RoadLog.OverpassError(null, "internal", message = e.toString()))
            return LoadOutcome(ok = false, offline = true)
        }
    }

    /** Tải vùng quanh pos (lỗi được chấp nhận: dùng đồ thị hiện có) rồi tìm ngã đường. */
    suspend fun find_upcoming_intersections(pos: LatLng, heading: Double?, radius: Double): List<Intersection> {
        load_area(pos)
        return query_intersections(get_graph(), pos, heading, radius, road)
    }
}
