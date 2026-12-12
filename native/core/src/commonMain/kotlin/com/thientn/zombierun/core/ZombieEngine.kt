// Động cơ zombie, port 1:1 từ src/zombie_engine.ts: cảnh báo → sinh tại ngã đường thật → đuổi theo mạng lưới đường.
// Bản TS là singleton cấp module; ở đây là một instance ZombieEngine (giữ tên hàm snake_case).
// Tất định khi tiêm rng: thứ tự gọi rng giống hệt bản TS.
// Thời gian lịch (spawn, repath, speed_up) dùng user_state.elapsedS; quãng di chuyển dùng dt.
// Luồng: KHÔNG an toàn đa luồng; gọi mọi hàm từ cùng một luồng (giống module TS đơn luồng).
@file:Suppress("FunctionName", "FunctionNaming")

package com.thientn.zombierun.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * @param graphProvider đồ thị dùng khi không đặt tường minh (bản TS: get_graph() của road_network),
 *   ví dụ `roadNetwork::get_graph`. Mặc định: đồ thị rỗng.
 */
class ZombieEngine(
    private val cfg: ZombieConfig = ZombieEngineConfig.zombie,
    private val sim: SimConfig = ZombieEngineConfig.sim,
    private val road: RoadConfig = RoadNetworkConfig.road,
    private val graphProvider: () -> RoadGraph = { EMPTY_GRAPH },
) {
    // ------------------------------------------------------------ trạng thái nội bộ (có thể sửa)
    private class MZombie(
        val id: String,
        val kind: ZombieKind,
        var pos: LatLng,
        route: List<LatLng>,
        var snapped: Boolean,
        val spawnedAt: Double,
    ) {
        // Đường còn lại = route[head..]. route không bao giờ bị sửa sau khi gán (danh sách riêng của zombie), nên
        // ảnh chụp (freeze) dùng chung được một view thay vì sao chép đường mỗi bước.
        private var route: List<LatLng> = route
        private var head = 0
        private var view: List<LatLng>? = null

        /** Điểm mốc vừa đi qua (đầu kia của đoạn đang đi); null khi chưa đi qua điểm nào. Không lưu snapshot. */
        var prev: LatLng? = null

        fun set_path(p: List<LatLng>) {
            route = p
            head = 0
            view = null
        }

        fun path_empty() = head >= route.size
        fun path_first() = route[head]
        fun path_last() = route[route.size - 1]
        fun path_pop() {
            prev = route[head]
            head++
            view = null
        }

        private fun path_view(): List<LatLng> =
            view ?: (if (head == 0) route else route.subList(head, route.size)).also { view = it }

        fun freeze() = Zombie(id, kind, pos, path_view(), snapped, spawnedAt)
    }

    private class St(
        val difficulty: Difficulty?,
        val hordeSize: Int,
        val baseSpeedKmh: Double,
        var clockS: Double,
        var nextSpawnAtS: Double,
        var spawnedCount: Int,
        var idCounter: Int,
        val zombies: MutableList<MZombie>,
        var pending: MutableList<PendingSpawn>,
        val levels: LinkedHashMap<String, AlertLevel>,
        val repathAtS: LinkedHashMap<String, Double>,
        var lastSpeedUpAtS: Double?,
        var lastHeading: Double?,
        var caught: Boolean,
        var caughtBy: String?,
        // Phần thưởng (vật phẩm). Mặc định = chưa dùng: không ảnh hưởng mô phỏng.
        var removed: Int = 0,
        var freezeUntilS: Double = Double.NEGATIVE_INFINITY,
        val decoys: LinkedHashMap<String, DecoyState> = LinkedHashMap(),
    )

    private val kinds: List<ZombieKind> = cfg.kinds.keys.toList()
    private var rng: () -> Double = { Random.Default.nextDouble() }
    private var explicitGraph: RoadGraph? = null
    private var onLog: (EngineLog) -> Unit = {}
    private var st: St = fresh_state(cfg.hordeSize, cfg.baseSpeedKmh)

    /** Zombie vừa lập đường thất bại (không có lối đi hợp lệ): chờ tới lần lập lại kế tiếp. Không lưu snapshot. */
    private var noRoute = HashSet<String>()

    /**
     * Vệt đường người chạy đã đi (điểm cách nhau ≥ trailStepM, cũ → mới). Luật chặt: ngoài mạng lưới đường, zombie chỉ
     * được đi theo vệt này. Không nằm trong snapshot của động cơ: SessionManager nạp lại từ track khi khôi phục ván.
     */
    private val trail = ArrayList<LatLng>()
    private val strict = road.strictRoads
    private val strictCfg = road.copy(maxSnapM = road.trailJoinM)
    private var anchorsAtS = Double.NaN
    private var anchorsSize = -1
    private var anchorsGraph: RoadGraph? = null
    private var anchorsNodes = -1
    private val anchorCache = HashMap<Int, List<Anchor>>()

    /** Dữ liệu đường đang được tải (xem set_roads_pending). Không lưu snapshot. */
    private var roadsPending = false

    /** Zombie hết bị dụ kể từ lần take_decoy_ended() trước (dùng lại một danh sách, không cấp phát mỗi bước). */
    private val decoyEnded = ArrayList<String>()

    private fun fresh_state(hordeSize: Int, baseSpeedKmh: Double, difficulty: Difficulty? = Difficulty.HARD) = St(
        difficulty = difficulty,
        hordeSize = hordeSize,
        baseSpeedKmh = baseSpeedKmh,
        clockS = 0.0,
        nextSpawnAtS = cfg.firstSpawnDelayS,
        spawnedCount = 0,
        idCounter = 0,
        zombies = mutableListOf(),
        pending = mutableListOf(),
        levels = LinkedHashMap(),
        repathAtS = LinkedHashMap(),
        lastSpeedUpAtS = null,
        lastHeading = null,
        caught = false,
        caughtBy = null,
    )

    /**
     * Khởi tạo lại ván. rng mặc định = ngẫu nhiên thật; graph null → dùng graphProvider.
     * difficulty null → 'hard' (như bản TS khi thiếu).
     */
    fun init_engine(
        rng: (() -> Double)? = null,
        graph: RoadGraph? = null,
        hordeSize: Int? = null,
        baseSpeedKmh: Double? = null,
        difficulty: Difficulty? = null,
        onLog: ((EngineLog) -> Unit)? = null,
    ) {
        this.rng = rng ?: { Random.Default.nextDouble() }
        explicitGraph = graph
        this.onLog = onLog ?: {}
        st = fresh_state(hordeSize ?: cfg.hordeSize, baseSpeedKmh ?: cfg.baseSpeedKmh, difficulty ?: Difficulty.HARD)
        noRoute = HashSet()
        decoyEnded.clear()
        trail.clear()
    }

    /** Tiện ích: khởi tạo theo thông số ván chơi (như engine_opts ở session_manager.ts). */
    fun init_engine(game: GameSettings, rng: (() -> Double)? = null, graph: RoadGraph? = null, onLog: ((EngineLog) -> Unit)? = null) =
        init_engine(rng, graph, game.hordeSize, game.zombieSpeedKmh, game.difficulty ?: Difficulty.HARD, onLog)

    fun set_engine_graph(g: RoadGraph) {
        explicitGraph = g
    }

    /** Nạp lại vệt chạy (khôi phục ván dở): các điểm người chạy đã đi qua, cũ → mới. */
    fun seed_trail(points: List<LatLng>) {
        trail.clear()
        for (p in points) add_trail(p)
    }

    /** Vệt chạy hiện có (bản sao; dùng cho test / gỡ lỗi). */
    fun trail_points(): List<LatLng> = trail.toList()

    private fun add_trail(p: LatLng) {
        if (trail.isNotEmpty() && haversine_distance(trail[trail.size - 1], p) < road.trailStepM) return
        trail.add(p)
        if (trail.size > road.trailMaxPoints) trail.subList(0, trail.size - road.trailMaxPoints * 3 / 4).clear()
    }

    private class Anchor(val idx: Int, val ge: EdgePoint)

    /**
     * "Điểm nối" cho một thành phần liên thông của mạng lưới: các điểm vệt chạy mới nhất nằm sát (≤ trailJoinM) một đoạn
     * đường THUỘC thành phần đó, mới → cũ, tối đa ANCHOR_COUNT điểm cách nhau ≥ ANCHOR_GAP_M dọc vệt. Zombie đi đường
     * tới điểm nối rồi theo vệt chạy tới người chạy. Xét theo thành phần để một đoạn đường cô lập / khác tầng nằm cạnh
     * người chạy (sân trên cao, lối đã bị lọc) không làm zombie mất lối.
     */
    private var stalkAtS = -1.0
    private var stalkGraph: RoadGraph? = null
    private var stalkNodes = -1
    private var stalkUser: LatLng? = null
    private var stalkNear: List<EdgePoint> = emptyList()

    private fun anchors_for(g: RoadGraph, comp: Int): List<Anchor> {
        if (anchorsAtS != st.clockS || anchorsSize != trail.size || anchorsGraph !== g || anchorsNodes != g.nodes.size) {
            anchorCache.clear()
            anchorsAtS = st.clockS
            anchorsSize = trail.size
            anchorsGraph = g
            anchorsNodes = g.nodes.size
        }
        return anchorCache.getOrPut(comp) {
            val out = ArrayList<Anchor>(ANCHOR_COUNT)
            var i = trail.size - 1
            val stop = max(0, trail.size - ANCHOR_SCAN)
            var sinceLast = Double.POSITIVE_INFINITY
            while (i >= stop && out.size < ANCHOR_COUNT) {
                if (sinceLast >= ANCHOR_GAP_M) {
                    val ge = edge_points_within(g, trail[i], road.trailJoinM)
                        .filter { component_of(g, it.a) == comp }
                        .minByOrNull { it.distM }
                    if (ge != null) {
                        out.add(Anchor(i, ge))
                        sinceLast = 0.0
                    }
                }
                if (i > 0) sinceLast += haversine_distance(trail[i], trail[i - 1])
                i--
            }
            out
        }
    }

    /** Đoạn vệt chạy gần p nhất (trong maxM): trả chỉ số điểm CUỐI của đoạn (đi tiếp từ đó), -1 nếu không có. */
    private fun trail_segment_near(p: LatLng, maxM: Double): Int {
        if (trail.isEmpty()) return -1
        if (trail.size == 1) return if (haversine_distance(p, trail[0]) <= maxM) 0 else -1
        var minD = Double.POSITIVE_INFINITY
        for (i in 1 until trail.size) minD = min(minD, segment_distance(p, trail[i - 1], trail[i]))
        if (minD > maxM) return -1
        // Nhiều đoạn gần như nhau (vệt tự cắt / chạy lại đường cũ) → lấy đoạn mới nhất: gần người chạy hơn dọc vệt.
        val limit = min(maxM, minD + TRAIL_TIE_M)
        for (i in trail.size - 1 downTo 1) if (segment_distance(p, trail[i - 1], trail[i]) <= limit) return i
        return -1
    }

    private fun segment_distance(p: LatLng, a: LatLng, b: LatLng): Double {
        val kx = kotlin.math.cos(p.lat * kotlin.math.PI / 180)
        val ax = a.lng * kx
        val dx = b.lng * kx - ax
        val dy = b.lat - a.lat
        val len2 = dx * dx + dy * dy
        val t = if (len2 > 0) (((p.lng * kx - ax) * dx + (p.lat - a.lat) * dy) / len2).coerceIn(0.0, 1.0) else 0.0
        return haversine_distance(p, LatLng(a.lat + t * (b.lat - a.lat), a.lng + t * (b.lng - a.lng)))
    }

    /** Luật chặt: lối đi hợp lệ từ một điểm trên đường tới người chạy (đường → điểm nối → vệt chạy), null nếu không có. */
    private fun strict_route(g: RoadGraph, from: LatLng, user: LatLng): List<LatLng>? {
        if (g.nodes.isEmpty()) return null
        val se = nearest_edge_point(g, from, road.trailJoinM) ?: return null
        val comp = component_of(g, se.a)
        for (a in anchors_for(g, comp)) {
            val p = shortest_path_between(g, se, a.ge) ?: continue
            val out = ArrayList<LatLng>(p.size + trail.size - a.idx + 1)
            for (q in p) push_point(out, q)
            for (i in a.idx until trail.size) push_point(out, trail[i])
            push_point(out, user)
            return out
        }
        // Người chạy đang ở ngoài đường và chưa từng đi sát một đoạn đường nào của thành phần này (đứng trong nhà, sân,
        // công viên chưa có lối trên bản đồ): zombie đi đường tới điểm trên đường gần người chạy nhất rồi ĐỨNG CHỜ ở đó,
        // không băng qua chỗ không phải đường. Người chạy ra tới sát đường (≤ trailJoinM) là có điểm nối và bị đuổi tiếp.
        val ge = stalk_point(g, comp, user) ?: return null
        val p = shortest_path_between(g, se, ge) ?: return null
        val out = ArrayList<LatLng>(p.size)
        for (q in p) push_point(out, q)
        return out
    }

    /**
     * Điểm "rình": điểm trên đường (thuộc thành phần comp) gần người chạy nhất, trong maxSnapM. Bỏ qua nếu thành phần này
     * xa người chạy hơn hẳn mạng lưới gần nhất (đảo đường cô lập ở xa không được dùng làm chỗ rình).
     */
    private fun stalk_point(g: RoadGraph, comp: Int, user: LatLng): EdgePoint? {
        if (stalkAtS != st.clockS || stalkGraph !== g || stalkNodes != g.nodes.size || stalkUser != user) {
            stalkAtS = st.clockS
            stalkGraph = g
            stalkNodes = g.nodes.size
            stalkUser = user
            stalkNear = edge_points_within(g, user, road.maxSnapM)
        }
        val best = stalkNear.minByOrNull { it.distM } ?: return null
        val mine = stalkNear.filter { component_of(g, it.a) == comp }.minByOrNull { it.distM } ?: return null
        return if (mine.distM <= best.distM + road.trailJoinM) mine else null
    }

    private fun push_point(out: ArrayList<LatLng>, p: LatLng) {
        if (out.isEmpty() || haversine_distance(out[out.size - 1], p) > POINT_EPS_M) out.add(p)
    }

    private fun reachable(g: RoadGraph, from: LatLng, user: LatLng): Boolean =
        if (strict) strict_route(g, from, user) != null else shortest_path(g, from, user, road) != null

    /** Luật chặt, không có lối đi trên đường: điểm sinh nằm trên vệt chạy, phía sau người chạy [spawnMinM, spawnMaxM] dọc vệt. */
    private fun trail_spawn(user: LatLng): SpawnPoint? {
        val cands = ArrayList<Int>()
        var along = 0.0
        var i = trail.size - 1
        while (i > 0 && along <= cfg.spawnMaxM) {
            along += haversine_distance(trail[i], trail[i - 1])
            i--
            if (along >= cfg.spawnMinM && along <= cfg.spawnMaxM && haversine_distance(trail[i], user) >= cfg.spawnMinM / 2) cands.add(i)
        }
        if (cands.isEmpty()) return null
        return SpawnPoint(trail[cands[rnd_index(cands.size)]], null)
    }

    /**
     * Báo dữ liệu đường đang được tải (đầu ván / vừa khôi phục ván, mạng chậm). Khi true, ở những chỗ CHƯA có dữ liệu
     * đường: hoãn sinh zombie thay vì sinh ngoài đường, và zombie đi hết đường cũ rồi đứng chờ thay vì đuổi thẳng.
     * Người gọi (SessionManager) tự giới hạn thời gian chờ; false = hành vi dự phòng offline như cũ.
     */
    fun set_roads_pending(pending: Boolean) {
        roadsPending = pending
    }

    /** Đồ thị: cái được đặt tường minh, nếu không thì đồ thị hiện tại của road_network. */
    private fun graph(): RoadGraph = explicitGraph ?: graphProvider()

    fun get_engine_state(): EngineState = EngineState(
        version = EngineState.ENGINE_VERSION,
        hordeSize = st.hordeSize,
        baseSpeedKmh = st.baseSpeedKmh,
        clockS = st.clockS,
        nextSpawnAtS = st.nextSpawnAtS,
        spawnedCount = st.spawnedCount,
        idCounter = st.idCounter,
        zombies = st.zombies.map { it.freeze() },
        pending = st.pending.toList(),
        levels = LinkedHashMap(st.levels),
        repathAtS = LinkedHashMap(st.repathAtS),
        lastSpeedUpAtS = st.lastSpeedUpAtS,
        lastHeading = st.lastHeading,
        caught = st.caught,
        caughtBy = st.caughtBy,
        difficulty = st.difficulty,
        removedCount = st.removed.takeIf { it > 0 },
        freezeUntilS = st.freezeUntilS.takeIf { it.isFinite() },
        decoys = if (st.decoys.isEmpty()) null else LinkedHashMap(st.decoys),
    )

    /** get_engine_state() dạng chuỗi JSON (đọc lại được bằng restore_engine_state ở cả bản TS và Kotlin). */
    fun get_engine_state_json(): String = engine_state_to_json(get_engine_state())

    /** Khôi phục từ trạng thái Kotlin. Kiểm tra như bản TS; sai → false, trạng thái giữ nguyên. */
    fun restore_engine_state(s: EngineState): Boolean = restore_engine_state(ENGINE_JSON.encodeToJsonElement(EngineState.serializer(), s))

    /** Khôi phục từ chuỗi JSON (snapshot của bản TS hoặc Kotlin). */
    fun restore_engine_state(json: String): Boolean {
        val el = try {
            Json.parseToJsonElement(json)
        } catch (_: Exception) {
            return false
        }
        return restore_engine_state(el)
    }

    /** Khôi phục từ JSON đã parse (ví dụ trường `engine` của SessionSnapshot). */
    fun restore_engine_state(s: JsonElement?): Boolean {
        if (!valid_state(s)) return false
        val parsed = try {
            ENGINE_JSON.decodeFromJsonElement(EngineState.serializer(), s!!)
        } catch (_: Exception) {
            return false
        }
        st = St(
            difficulty = parsed.difficulty,
            hordeSize = parsed.hordeSize,
            baseSpeedKmh = parsed.baseSpeedKmh,
            clockS = parsed.clockS,
            nextSpawnAtS = parsed.nextSpawnAtS,
            spawnedCount = parsed.spawnedCount,
            idCounter = parsed.idCounter,
            zombies = parsed.zombies.mapTo(mutableListOf()) { MZombie(it.id, it.kind, it.pos, it.path.toList(), it.snapped, it.spawnedAt) },
            pending = parsed.pending.toMutableList(),
            levels = LinkedHashMap(parsed.levels),
            repathAtS = LinkedHashMap(parsed.repathAtS),
            lastSpeedUpAtS = parsed.lastSpeedUpAtS,
            lastHeading = parsed.lastHeading,
            caught = parsed.caught,
            caughtBy = parsed.caughtBy,
            removed = parsed.removedCount ?: 0,
            freezeUntilS = parsed.freezeUntilS ?: Double.NEGATIVE_INFINITY,
            decoys = LinkedHashMap(parsed.decoys?.filterKeys { id -> parsed.zombies.any { it.id == id } } ?: emptyMap()),
        )
        noRoute = HashSet()
        decoyEnded.clear()
        return true
    }

    // ------------------------------------------------------------ helpers
    private fun pick_kind(): ZombieKind {
        val total = kinds.fold(0.0) { a, k -> a + cfg.kinds.getValue(k).weight }
        var r = rng() * total
        for (k in kinds) {
            r -= cfg.kinds.getValue(k).weight
            if (r < 0) return k
        }
        return kinds.last()
    }

    private fun speed_mps(kind: ZombieKind): Double =
        (st.baseSpeedKmh / 3.6) * cfg.kinds.getValue(kind).multiplier // 3.6 = km/h → m/s (đơn vị, không phải tham số)

    /** Có dữ liệu đường quanh điểm này không (không có = mất mạng / Overpass lỗi → chế độ dự phòng). */
    // Xét theo ĐOẠN đường (cạnh), không theo nút: trên đoạn dài ít nút (đường quê, cầu) zombie đứng giữa đoạn có thể
    // cách mọi nút hơn radiusM dù đang ở ngay trên đường; nếu coi là "mất dữ liệu" nó sẽ đuổi thẳng băng qua đồng.
    private fun has_roads_near(p: LatLng, radiusM: Double): Boolean = nearest_edge_point(graph(), p, radiusM) != null

    private fun rnd_index(n: Int): Int = min(n - 1, floor(rng() * n).toInt())

    private class SpawnPoint(val pos: LatLng, val intersectionId: String?)

    /**
     * Chọn điểm sinh: ngã đường trong [spawnMinM, spawnMaxM], chỉ ở các hướng độ khó cho phép,
     * ưu tiên nhóm hướng theo DIR_GROUPS, random đều trong nhóm. Bỏ ngã đường đang có pending.
     * Không có ngã đường hợp lệ → một nút đường bất kỳ trong cung hướng cho phép.
     * Luôn nằm trên đường và có lối đi (theo luật qua đường) tới người dùng; không có → null (thử lại sau).
     * Chỉ khi hoàn toàn không có dữ liệu đường quanh người dùng mới dùng điểm ngoài đường (dự phòng offline).
     */
    private fun pick_spawn_point(user: LatLng, heading: Double): SpawnPoint? {
        val difficulty = st.difficulty ?: Difficulty.HARD
        val spawnMinM = cfg.spawnMinM
        val spawnMaxM = cfg.spawnMaxM
        val g = graph()
        val used = st.pending.mapNotNullTo(HashSet()) { it.intersectionId }
        val cands = query_intersections(g, user, heading, spawnMaxM, road).filter { it.distanceM >= spawnMinM && it.id !in used }
        if (cands.isNotEmpty()) {
            // Thử theo thứ tự nhóm hướng, random trong nhóm; bỏ ngã đường không có đường đi tới người dùng — audit #5.
            for (dirs in DIR_GROUPS.getValue(difficulty)) {
                val group = cands.filterTo(mutableListOf()) { bearing_to_direction(heading, it.bearingDeg) in dirs }
                while (group.isNotEmpty()) {
                    val c = group.removeAt(rnd_index(group.size))
                    if (reachable(g, c.pos, user)) return SpawnPoint(c.pos, c.id)
                }
            }
        }
        val (lo, hi) = FALLBACK_ARC.getValue(difficulty)
        fun in_arc(b: Double) = (((b - heading - lo) % 360) + 360) % 360 <= hi - lo
        if (has_roads_near(user, spawnMaxM)) {
            val nodes = g.nodes.values.filterTo(mutableListOf()) { n ->
                if (n.id in used) return@filterTo false
                val d = haversine_distance(user, n.pos)
                d >= spawnMinM && d <= spawnMaxM && in_arc(bearing(user, n.pos))
            }
            var k = 0
            while (k < SPAWN_NODE_TRIES && nodes.isNotEmpty()) {
                val n = nodes.removeAt(rnd_index(nodes.size))
                if (reachable(g, n.pos, user)) return SpawnPoint(n.pos, n.id)
                k++
            }
            // Có đường nhưng không lối nào tới được người chạy (vd đang ở giữa công viên): luật chặt → sinh trên vệt chạy.
            return if (strict) trail_spawn(user) else null
        }
        if (roadsPending) return null // dữ liệu đường đang tải: chờ, không sinh ngoài đường
        if (strict) return trail_spawn(user) // không có dữ liệu đường: zombie đuổi theo đúng vệt người chạy đã đi
        val dist = spawnMinM + rng() * (spawnMaxM - spawnMinM)
        val brg = (heading + lo + rng() * (hi - lo)) % 360
        return SpawnPoint(destination_point(user, brg, dist), null)
    }

    private fun rel_dir(user: LatLng, heading: Double, target: LatLng) = bearing_to_direction(heading, bearing(user, target))

    /**
     * Lập đường theo mạng lưới (chỉ trên đường, qua đường lớn tại vạch/đèn). Không có lối đi:
     * còn đường quanh zombie → đứng chờ; không có dữ liệu đường (offline) → snapped=false, đuổi thẳng.
     */
    private fun plan_path(z: MZombie, user: LatLng) {
        if (strict) {
            plan_path_strict(z, user)
            return
        }
        val p = shortest_path(graph(), z.pos, user, road)
        if (p != null) {
            z.snapped = true
            z.set_path(p) // danh sách mới của shortest_path, không ai khác giữ
            noRoute.remove(z.id)
            return
        }
        val onRoads = has_roads_near(z.pos, road.maxSnapM)
        if (!onRoads && roadsPending && z.snapped) {
            // Dữ liệu đường đang tải (vd vừa khôi phục ván): giữ đường cũ, đi hết thì đứng chờ; không đuổi thẳng.
            noRoute.add(z.id)
            return
        }
        z.set_path(emptyList())
        noRoute.add(z.id)
        if (z.snapped && !onRoads) onLog(EngineLog.ZombieUnsnapped(z.id))
        z.snapped = onRoads
    }

    /**
     * Luật chặt: (1) đang ở trên đường → đi đường tới điểm nối rồi theo vệt chạy; (2) đang ở trên vệt chạy → đi tiếp
     * theo vệt; (3) không có lối nào → đứng chờ tại chỗ. Không bao giờ đi thẳng tới người chạy.
     */
    private fun plan_path_strict(z: MZombie, user: LatLng) {
        val g = graph()
        val onEdge = g.nodes.isNotEmpty() && nearest_edge_point(g, z.pos, SAME_POINT_M) != null
        if (!onEdge && !z.path_empty()) {
            // Đang ở ngoài đường (trên vệt chạy hoặc trên đoạn nối): đi tiếp tới điểm mốc đang hướng tới rồi mới tính
            // tiếp từ đó. Nếu lập lại từ vị trí hiện tại, zombie sẽ quay về mép đường mỗi lần lập đường và không bao
            // giờ đi hết đoạn nối.
            val t = z.path_first()
            val ti = trail_segment_near(t, road.trailStepM)
            val rest: List<LatLng>? = if (ti >= 0) trail.subList(ti, trail.size) + user else strict_route(g, t, user)
            if (rest != null) {
                val out = ArrayList<LatLng>(rest.size + 1)
                out.add(t)
                for (q in rest) push_point(out, q)
                z.snapped = ti < 0
                z.set_path(out)
                noRoute.remove(z.id)
                return
            }
        }
        if (g.nodes.isNotEmpty()) {
            val p = route_from_segment(g, z, user) ?: strict_route(g, z.pos, user)
            if (p != null) {
                z.snapped = true
                z.set_path(p)
                noRoute.remove(z.id)
                return
            }
        }
        val ti = trail_segment_near(z.pos, road.trailJoinM)
        if (ti >= 0) {
            val out = ArrayList<LatLng>(trail.size - ti + 1)
            for (i in ti until trail.size) push_point(out, trail[i])
            push_point(out, user)
            z.snapped = false
            z.set_path(out)
            noRoute.remove(z.id)
            return
        }
        if (roadsPending && !z.path_empty()) {
            noRoute.add(z.id) // dữ liệu đường đang tải: đi hết đường cũ rồi chờ
            return
        }
        z.set_path(emptyList())
        noRoute.add(z.id)
    }

    private fun is_node(g: RoadGraph, p: LatLng): Boolean = nearest_node(g, p, SAME_POINT_M) != null

    private fun path_len(from: LatLng, p: List<LatLng>): Double {
        var d = 0.0
        var a = from
        for (b in p) {
            d += haversine_distance(a, b)
            a = b
        }
        return d
    }

    /**
     * Zombie đang ở giữa một đoạn đường P→T (hai nút nó vừa rời và đang tới): lập đường từ chính hai đầu đoạn đó thay vì
     * "bám" lại theo hình học. Bám theo hình học có thể nhảy sang một đường khác tầng chạy ngang qua (cầu vượt, cầu đi
     * bộ, đường dưới gầm cầu) dù hai đường không nối nhau. null = không xác định được đoạn đang đi.
     */
    private fun route_from_segment(g: RoadGraph, z: MZombie, user: LatLng): List<LatLng>? {
        val p = z.prev ?: return null
        if (z.path_empty()) return null
        val t = z.path_first()
        if (haversine_distance(p, t) <= SAME_POINT_M || !is_node(g, p) || !is_node(g, t)) return null
        if (segment_distance(z.pos, p, t) > SAME_POINT_M) return null
        val viaT = strict_route(g, t, user)
        val viaP = strict_route(g, p, user)
        if (viaT == null && viaP == null) return null
        val costT = if (viaT != null) path_len(z.pos, viaT) else Double.POSITIVE_INFINITY
        val costP = if (viaP != null) path_len(z.pos, viaP) else Double.POSITIVE_INFINITY
        if (costP < costT) {
            z.prev = t // quay đầu: đoạn đang đi giờ là T→P
            return viaP
        }
        return viaT
    }

    private fun move_zombie(z: MZombie, user: LatLng, dt: Double, now: Double) {
        if (st.decoys.isNotEmpty()) {
            val d = st.decoys[z.id]
            if (d != null && move_decoy(z, d, dt, now)) return
        }
        val due = now >= (st.repathAtS[z.id] ?: 0.0)
        if (due || (z.path_empty() && z.id !in noRoute)) {
            plan_path(z, user)
            if (due) st.repathAtS[z.id] = now + cfg.repathIntervalS
        }
        var remaining = speed_mps(z.kind) * dt
        while (remaining > 0) {
            val target: LatLng = when {
                !z.path_empty() -> z.path_first()
                strict -> break // luật chặt: hết đường thì chờ lập đường mới, không bao giờ đi thẳng
                // Hết đường: chỉ rời đường một đoạn ngắn (sai số GPS) để chạm người chơi; offline thì đuổi thẳng.
                !z.snapped || haversine_distance(z.pos, user) <= road.finalHopMaxM -> user
                else -> break
            }
            val d = haversine_distance(z.pos, target)
            if (d <= remaining) {
                z.pos = target
                remaining -= d
                if (!z.path_empty()) z.path_pop() else break // đã tới người dùng
            } else {
                z.pos = move_toward(z.pos, target, remaining)
                remaining = 0.0
            }
        }
    }

    /**
     * Zombie bị dụ: đi theo đường tới điểm dụ (không lập lại đường). Tới nơi hoặc hết hạn → hết bị dụ, lập đường đuổi
     * ngay. Trả false nếu zombie hết bị dụ trước khi đi (bước này đuổi như thường).
     */
    private fun move_decoy(z: MZombie, d: DecoyState, dt: Double, now: Double): Boolean {
        if (now >= d.untilS) {
            end_decoy(z.id, now)
            return false
        }
        if (z.path_empty()) {
            // Bị dụ đứng yên (không có lối ra xa trên đường): giữ nguyên vị trí tới hết hạn.
            if (haversine_distance(z.pos, d.target) <= SAME_POINT_M) return true
            end_decoy(z.id, now)
            return false
        }
        var remaining = speed_mps(z.kind) * dt
        while (remaining > 0 && !z.path_empty()) {
            val target = z.path_first()
            val dist = haversine_distance(z.pos, target)
            if (dist <= remaining) {
                z.pos = target
                remaining -= dist
                z.path_pop()
            } else {
                z.pos = move_toward(z.pos, target, remaining)
                remaining = 0.0
            }
        }
        if (z.path_empty()) end_decoy(z.id, now)
        return true
    }

    private fun end_decoy(id: String, now: Double) {
        st.decoys.remove(id)
        st.repathAtS[id] = now // lập đường đuổi ở lần di chuyển kế tiếp
        noRoute.remove(id)
        decoyEnded.add(id)
    }

    // ------------------------------------------------------------ vật phẩm (phần thưởng, chỉ bản native)
    /** FREEZE: mọi zombie (kể cả zombie xuất hiện trong lúc này) đứng yên tới elapsedS [untilS]. */
    fun freeze_all(untilS: Double) {
        st.freezeUntilS = untilS
    }

    /** Số giây đóng băng còn lại tính từ elapsedS [nowS] (0 = không đóng băng). */
    fun freeze_left_s(nowS: Double): Double = max(0.0, st.freezeUntilS - nowS)

    fun decoy_ids(): Set<String> = if (st.decoys.isEmpty()) emptySet() else st.decoys.keys.toSet()

    /** Zombie hiện có (ảnh chụp), ví dụ sau remove_zombies / lure_zombies. */
    fun current_zombies(): List<Zombie> = st.zombies.map { it.freeze() }

    /** Id zombie hết bị dụ kể từ lần gọi trước (rỗng: không cấp phát). */
    fun take_decoy_ended(): List<String> {
        if (decoyEnded.isEmpty()) return emptyList()
        val out = decoyEnded.toList()
        decoyEnded.clear()
        return out
    }

    /** Tiêu diệt các zombie theo id (SMITE / BOMB). Chỗ trống trong giới hạn bầy được sinh bù như thường. Trả id đã xoá. */
    fun remove_zombies(ids: Collection<String>): List<String> {
        val out = ArrayList<String>()
        val it = st.zombies.iterator()
        while (it.hasNext()) {
            val z = it.next()
            if (z.id in ids) {
                it.remove()
                st.levels.remove(z.id)
                st.repathAtS.remove(z.id)
                st.decoys.remove(z.id)
                noRoute.remove(z.id)
                out.add(z.id)
            }
        }
        st.removed += out.size
        return out
    }

    /**
     * DECOY: mọi zombie (chưa bị dụ) trong [radiusM] quanh người chạy đi theo mạng lưới đường tới một nút ở phía xa
     * người chạy, cách vị trí hiện tại của nó ≥ [awayM]; hết hạn ở elapsedS [untilS]. Có đường nhưng không có lối ra xa
     * (ngõ cụt) → đứng yên tại chỗ tới hết hạn. Chỉ khi không có dữ liệu đường (offline) mới đi thẳng tới điểm cách
     * [awayM] theo hướng ra xa. Trả id các zombie bị dụ.
     */
    fun lure_zombies(user: LatLng, radiusM: Double, awayM: Double, untilS: Double): List<String> {
        val out = ArrayList<String>()
        val g = graph()
        for (z in st.zombies) {
            if (z.id in st.decoys) continue
            val dUser = haversine_distance(user, z.pos)
            if (dUser > radiusM) continue
            val away = bearing(user, z.pos)
            val ideal = destination_point(z.pos, away, awayM * DECOY_IDEAL_FACTOR)
            val path = decoy_path(g, user, z.pos, dUser, away, ideal, awayM)
            val target: LatLng
            if (path != null) {
                z.set_path(path)
                z.snapped = true
                target = z.path_last()
            } else if (strict) {
                // Luật chặt: không có lối ra xa trên đường → lùi theo vệt chạy (ra xa người chạy); không có thì đứng yên.
                val back = trail_back_path(z.pos, awayM)
                z.set_path(back ?: emptyList())
                target = if (back != null) z.path_last() else z.pos
            } else if (has_roads_near(z.pos, road.maxSnapM)) {
                // Có đường nhưng không có lối ra xa (ngõ cụt...): đứng yên tại chỗ tới hết hạn, KHÔNG rời đường.
                z.set_path(emptyList())
                target = z.pos
            } else {
                z.set_path(listOf(destination_point(z.pos, away, awayM))) // không có dữ liệu đường (offline)
                target = z.path_last()
            }
            noRoute.remove(z.id)
            st.decoys[z.id] = DecoyState(target, untilS)
            out.add(z.id)
        }
        return out
    }

    /** Lùi theo vệt chạy (về phía điểm cũ) chừng [awayM] kể từ đoạn vệt gần [from] nhất; null nếu không ở trên vệt. */
    private fun trail_back_path(from: LatLng, awayM: Double): List<LatLng>? {
        val ti = trail_segment_near(from, road.trailJoinM)
        if (ti <= 0) return null
        val out = ArrayList<LatLng>()
        var acc = 0.0
        var prev = from
        var i = ti - 1
        while (i >= 0 && acc < awayM) {
            acc += haversine_distance(prev, trail[i])
            push_point(out, trail[i])
            prev = trail[i]
            i--
        }
        return out.ifEmpty { null }
    }

    /** Đường trên mạng lưới tới nút dụ tốt nhất (gần điểm lý tưởng nhất, ở phía xa người chạy), null nếu không có. */
    private fun decoy_path(g: RoadGraph, user: LatLng, from: LatLng, dUser: Double, away: Double, ideal: LatLng, awayM: Double): List<LatLng>? {
        if (g.nodes.isEmpty()) return null
        class Cand(val pos: LatLng, val score: Double)
        val cands = ArrayList<Cand>()
        for (n in g.nodes.values) {
            val d = haversine_distance(from, n.pos)
            if (d < awayM || d > awayM * DECOY_MAX_FACTOR) continue
            if (haversine_distance(user, n.pos) <= dUser + awayM / 2) continue
            val diff = abs(((bearing(from, n.pos) - away + 540) % 360) - 180)
            if (diff > DECOY_MAX_ANGLE_DEG) continue
            cands.add(Cand(n.pos, haversine_distance(ideal, n.pos)))
        }
        cands.sortBy { it.score }
        for (c in cands.take(DECOY_PATH_TRIES)) {
            val p = shortest_path(g, from, c.pos, if (strict) strictCfg else road)
            if (!p.isNullOrEmpty()) return p
        }
        return null
    }

    // ------------------------------------------------------------ step
    private fun snapshot(events: List<SimEvent>) = SimResult(st.zombies.map { it.freeze() }, st.pending.toList(), events)

    fun step_simulation(dt: Double, user_state: UserState): SimResult {
        if (user_state.paused || st.caught) return snapshot(emptyList())
        val step = min(sim.maxDtS, max(0.0, if (dt.isFinite()) dt else 0.0))
        val now = if (user_state.elapsedS.isFinite()) user_state.elapsedS else st.clockS + step
        st.clockS = now
        val user = LatLng(user_state.fix.lat, user_state.fix.lng)
        if (strict) add_trail(user)
        val fh = user_state.fix.headingDeg
        if (fh != null && fh.isFinite()) st.lastHeading = fh
        val heading = st.lastHeading ?: 0.0
        val events = mutableListOf<SimEvent>()
        val z0 = cfg

        // 1) Di chuyển zombie hiện có + sự kiện
        var nearestD = 0.0
        var nearestZ: MZombie? = null
        val frozen = now < st.freezeUntilS
        for (z in st.zombies) {
            if (!frozen) move_zombie(z, user, step, now)
            val d = haversine_distance(user, z.pos)
            if (nearestZ == null || d < nearestD) {
                nearestD = d
                nearestZ = z
            }
            if (d <= z0.catchRadiusM) {
                st.caught = true
                st.caughtBy = z.id
                events.add(SimEvent.Caught(z.id))
                onLog(EngineLog.Caught(z.id, now))
                return snapshot(events)
            }
            val lvl = st.levels[z.id] ?: AlertLevel.NONE
            val dir = rel_dir(user, heading, z.pos)
            var next = lvl
            if (lvl != AlertLevel.DANGER && d <= z0.dangerM) {
                next = AlertLevel.DANGER
                events.add(SimEvent.ZombieNear(z.id, d, dir, AlertLevel.DANGER))
            } else if (lvl == AlertLevel.NONE && d <= z0.approachM) {
                next = AlertLevel.APPROACH
                events.add(SimEvent.ZombieNear(z.id, d, dir, AlertLevel.APPROACH))
            } else if (lvl == AlertLevel.DANGER && d > z0.dangerM + z0.nearHysteresisM) {
                next = if (d <= z0.approachM) AlertLevel.APPROACH else AlertLevel.NONE // lùi mức: không phát sự kiện
            } else if (lvl == AlertLevel.APPROACH && d > z0.approachM + z0.nearHysteresisM) {
                next = AlertLevel.NONE
            }
            st.levels[z.id] = next
        }

        // 2) Nhắc tăng tốc. Giới hạn tần suất: tối đa 1 lần mỗi repathIntervalS (không có khóa config riêng).
        val lastUp = st.lastSpeedUpAtS
        if (nearestZ != null &&
            !frozen &&
            nearestD <= z0.speedUpM &&
            user_state.fix.speedMps < z0.minUserSpeedMps &&
            (lastUp == null || now - lastUp >= z0.repathIntervalS)
        ) {
            st.lastSpeedUpAtS = now
            events.add(SimEvent.SpeedUp(nearestD, max(z0.minUserSpeedMps, speed_mps(nearestZ.kind))))
        }

        // 3) Pending đến hạn → zombie
        val due = st.pending.filter { it.spawnAtS <= now }
        st.pending = st.pending.filterTo(mutableListOf()) { it.spawnAtS > now }
        for (p in due) {
            var pos = p.pos
            var snapped = p.intersectionId != null
            if (haversine_distance(user, pos) < z0.catchRadiusM * 4) {
                // Không bao giờ sinh đè lên người dùng: chọn lại điểm từ vị trí hiện tại (>= spawnMinM)
                val alt = pick_spawn_point(user, heading)
                if (alt != null) {
                    pos = alt.pos
                    snapped = alt.intersectionId != null
                    onLog(EngineLog.SpawnRepicked(p.id))
                }
            }
            val z = MZombie(p.id, p.kind, pos, emptyList(), snapped, now)
            st.zombies.add(z)
            st.spawnedCount++
            st.levels[z.id] = AlertLevel.NONE
            st.repathAtS[z.id] = now // lập đường ở tick kế tiếp
            events.add(SimEvent.ZombieSpawned(z.freeze(), haversine_distance(user, z.pos), rel_dir(user, heading, z.pos)))
        }

        // 4) Cảnh báo sinh mới
        if (now >= st.nextSpawnAtS && st.spawnedCount - st.removed + st.pending.size < st.hordeSize) {
            val sp = pick_spawn_point(user, heading)
            if (sp == null) {
                st.nextSpawnAtS = now + SPAWN_RETRY_S // chưa có điểm sinh hợp lệ trên đường: thử lại sau
                onLog(EngineLog.SpawnDeferred)
                return snapshot(events)
            }
            val spawn = PendingSpawn(
                id = "z${++st.idCounter}",
                kind = pick_kind(),
                pos = sp.pos,
                intersectionId = sp.intersectionId,
                spawnAtS = now + z0.warnLeadS,
            )
            st.pending.add(spawn)
            st.nextSpawnAtS = now + z0.spawnIntervalS
            events.add(SimEvent.IntersectionWarning(spawn, z0.warnLeadS, haversine_distance(user, spawn.pos), rel_dir(user, heading, spawn.pos)))
        }

        return snapshot(events)
    }

    companion object {
        private val EMPTY_GRAPH = RoadGraph()
        private const val SPAWN_NODE_TRIES = 8
        private const val SPAWN_RETRY_S = 2.0
        private const val ANCHOR_COUNT = 3
        private const val ANCHOR_GAP_M = 30.0
        private const val ANCHOR_SCAN = 800
        private const val TRAIL_TIE_M = 1.0
        private const val POINT_EPS_M = 0.05

        // DECOY: điểm lý tưởng = awayM × hệ số theo hướng ra xa; nút ứng viên trong [awayM, awayM × MAX] và lệch ≤ góc này.
        private const val DECOY_IDEAL_FACTOR = 1.25
        private const val DECOY_MAX_FACTOR = 2.5
        private const val DECOY_MAX_ANGLE_DEG = 75.0
        private const val DECOY_PATH_TRIES = 6

        /** Nhóm hướng theo độ khó, xếp theo thứ tự ưu tiên khi chọn điểm sinh. */
        private val DIR_GROUPS: Map<Difficulty, List<List<RelDir>>> = mapOf(
            Difficulty.EASY to listOf(listOf(RelDir.BACK)),
            Difficulty.NORMAL to listOf(listOf(RelDir.LEFT, RelDir.RIGHT), listOf(RelDir.BACK)),
            Difficulty.HARD to listOf(listOf(RelDir.FRONT), listOf(RelDir.LEFT, RelDir.RIGHT), listOf(RelDir.BACK)),
        )

        /** Cung góc tương đối (độ, so với hướng chạy) cho điểm sinh dự phòng khi không có ngã đường hợp lệ. */
        private val FALLBACK_ARC: Map<Difficulty, Pair<Double, Double>> = mapOf(
            Difficulty.EASY to (135.0 to 225.0),
            Difficulty.NORMAL to (45.0 to 315.0),
            Difficulty.HARD to (0.0 to 360.0),
        )
    }
}

/** Json dùng cho EngineState: ghi cả giá trị mặc định (version) và null (bản TS bắt buộc), bỏ qua khoá lạ. */
val ENGINE_JSON = Json {
    encodeDefaults = true
    explicitNulls = true
    ignoreUnknownKeys = true
}

fun engine_state_to_json(s: EngineState): String = ENGINE_JSON.encodeToString(EngineState.serializer(), s)

// ---------------------------------------------------------------- kiểm tra (giống restore_engine_state bản TS)
private fun JsonElement?.isNum(): Boolean = this is JsonPrimitive && !isString && this !is JsonNull && doubleOrNull?.isFinite() == true
private fun JsonElement?.num(): Double = (this as JsonPrimitive).doubleOrNull!!
private fun JsonElement?.isStr(): Boolean = this is JsonPrimitive && isString
private fun JsonElement?.isBool(): Boolean = this is JsonPrimitive && !isString && booleanOrNull != null
private fun JsonElement?.isNull(): Boolean = this == null || this is JsonNull

/** Số nguyên (Kotlin giữ hordeSize/spawnedCount/idCounter kiểu Int; bản TS nhận mọi số hữu hạn). */
private fun JsonElement?.isInt(): Boolean = isNum() && num().let { it == floor(it) && abs(it) <= Int.MAX_VALUE }

private fun JsonElement?.isLatLng(): Boolean =
    this is JsonObject && this["lat"].isNum() && this["lng"].isNum() && abs(this["lat"].num()) <= 90 && abs(this["lng"].num()) <= 180

private fun JsonElement?.isKind(): Boolean = isStr() && ZombieKind.from_id((this as JsonPrimitive).content) != null

private fun valid_zombie(z: JsonElement): Boolean =
    z is JsonObject &&
        z["id"].isStr() &&
        z["kind"].isKind() &&
        z["pos"].isLatLng() &&
        z["path"].let { p -> p is JsonArray && p.all { it.isLatLng() } } &&
        z["snapped"].isBool() &&
        z["spawnedAt"].isNum()

private fun valid_pending(p: JsonElement): Boolean =
    p is JsonObject &&
        p["id"].isStr() &&
        p["kind"].isKind() &&
        p["pos"].isLatLng() &&
        (p["intersectionId"] is JsonNull || p["intersectionId"].isStr()) &&
        p["spawnAtS"].isNum()

private fun valid_state(s: JsonElement?): Boolean {
    if (s !is JsonObject) return false
    val v = s["version"]
    if (!v.isNum() || v.num() != EngineState.ENGINE_VERSION.toDouble()) return false
    if (!listOf("baseSpeedKmh", "clockS", "nextSpawnAtS").all { s[it].isNum() }) return false
    if (!listOf("hordeSize", "spawnedCount", "idCounter").all { s[it].isInt() }) return false
    if (s["hordeSize"].num() < 0 || s["baseSpeedKmh"].num() < 0) return false
    val zombies = s["zombies"]
    if (zombies !is JsonArray || !zombies.all(::valid_zombie)) return false
    val pending = s["pending"]
    if (pending !is JsonArray || !pending.all(::valid_pending)) return false
    val levels = s["levels"]
    if (levels !is JsonObject || !levels.values.all { it.isStr() && AlertLevel.from_id((it as JsonPrimitive).content) != null }) return false
    val repath = s["repathAtS"]
    if (repath !is JsonObject || !repath.values.all { it.isNum() }) return false
    if (!(s["lastSpeedUpAtS"] is JsonNull || s["lastSpeedUpAtS"].isNum())) return false
    if (!(s["lastHeading"] is JsonNull || s["lastHeading"].isNum())) return false
    if (!s["caught"].isBool() || !(s["caughtBy"] is JsonNull || s["caughtBy"].isStr())) return false
    val removed = s["removedCount"]
    if (!(removed.isNull() || (removed.isInt() && removed.num() >= 0))) return false
    val removedN = if (removed.isNull()) 0.0 else removed.num()
    if (s["spawnedCount"].num() - removedN + pending.size > s["hordeSize"].num()) return false
    val fz = s["freezeUntilS"]
    if (!(fz.isNull() || fz.isNum())) return false
    val dc = s["decoys"]
    if (!(dc.isNull() || (dc is JsonObject && dc.values.all { it is JsonObject && it["target"].isLatLng() && it["untilS"].isNum() })))
        return false
    val d = s["difficulty"]
    if (!(d == null || (d.isStr() && Difficulty.from_id((d as JsonPrimitive).content) != null))) return false
    return true
}
