package com.thientn.zombierun.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.util.zip.GZIPInputStream

/**
 * Bộ dựng "đường thật của app" cho test: RoadNetwork (tải từng ô lưới qua OverpassFetcher giả phục vụ fixture OSM thật)
 * + ZombieEngine(graphProvider = roadNetwork::get_graph) + SessionManager(SessionConfig() mặc định, LoopMode.EVENT),
 * đúng như RunRepository (Android) / AppController (iOS) dựng. Khác các test gọi thẳng ZombieEngine với build_graph:
 * ở đây đồ thị là đồ thị gộp nhiều ô, phiên được lái bằng tick 1 Hz + Mock GPS hoặc mẫu GPS thô.
 */
object RealOsm {
    /** Tên fixture → (chỉ số ô i theo vĩ độ, j theo kinh độ) như native/tools/osm-fixture/cells.txt. */
    val cells: Map<String, Pair<Int, Int>> = linkedMapOf(
        "tokyo_shibuya" to (3565 to 13970),
        "tokyo_setagaya" to (3564 to 13965),
        "tokyo_riverside" to (3561 to 13962),
        "hanoi_hoankiem" to (2102 to 10585),
    )
    val names: List<String> get() = cells.keys.toList()

    private val texts = HashMap<String, String>()

    fun text(name: String): String = synchronized(texts) {
        texts.getOrPut(name) {
            val s = RealOsm::class.java.getResourceAsStream("/osm/$name.json.gz") ?: error("thiếu fixture $name")
            GZIPInputStream(s).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
    }

    private val BBOX = Regex("""\(([-\d.]+),([-\d.]+),([-\d.]+),([-\d.]+)\)""")

    /** Ô (i, j) mà một yêu cầu Overpass của app hỏi (đọc bbox trong câu truy vấn). */
    fun cell_of(req: OverpassRequest): Pair<Int, Int> {
        val q = java.net.URLDecoder.decode(req.body.removePrefix("data="), "UTF-8")
        val m = BBOX.find(q) ?: error("không thấy bbox: $q")
        val c = RoadNetworkConfig.road.cellSizeDeg
        return Math.round(m.groupValues[1].toDouble() / c).toInt() to Math.round(m.groupValues[2].toDouble() / c).toInt()
    }

    /** Điểm trong ô của fixture: fx, fy ∈ [0,1] tính từ góc tây nam. */
    fun at(name: String, fx: Double, fy: Double): LatLng {
        val (i, j) = cells.getValue(name)
        val c = RoadNetworkConfig.road.cellSizeDeg
        return LatLng((i + fy) * c, (j + fx) * c)
    }
}

/** Kết quả một ván mô phỏng qua đường thật của app. */
class RealRunStats {
    var firstWarnS = -1.0
    var firstZombieS = -1.0
    var minDistM = Double.MAX_VALUE
    var maxZombies = 0
    var endPhase: SessionPhase? = null
    var result: RunResult? = null
    var deferred = 0
    override fun toString() =
        "warn=${firstWarnS.toInt()}s zombie=${firstZombieS.toInt()}s minDist=${if (minDistM == Double.MAX_VALUE) -1 else minDistM.toInt()}m " +
            "max=$maxZombies deferred=$deferred end=$endPhase/$result"
}

/**
 * Một app thu nhỏ: [fixture] phục vụ cho ô của nó, các ô khác trả `{"elements":[]}` (hàng xóm không có trong fixture).
 * [road] = cấu hình đường (mặc định của app; LEGACY_ROAD = luật cũ của origin/main để đối chiếu).
 */
class RealPathApp(
    val fixture: String,
    val road: RoadConfig = RoadNetworkConfig.road,
    seed: Int = 1,
    /** Phản hồi cho ô không phải ô của fixture; null = `{"elements":[]}`. */
    val other: ((Pair<Int, Int>) -> OverpassResponse)? = null,
    /** Dùng lại một RoadNetwork đã tải (như app giữ một RoadNetwork cho nhiều ván): bỏ qua bước parse lại fixture. */
    sharedNet: RoadNetwork? = null,
    /** Trả lời thay cho máy chủ (null = phục vụ fixture như thường): giả lập máy chủ hỏng / từ chối. */
    val serve: ((OverpassRequest) -> OverpassResponse?)? = null,
) {
    var clock = 1_796_713_200_000L
    val stats = RealRunStats()
    val requests = ArrayList<Pair<Int, Int>>()
    private val own = RealOsm.cells.getValue(fixture)
    val fetcher = OverpassFetcher { req ->
        serve?.invoke(req)?.let { return@OverpassFetcher it }
        val c = RealOsm.cell_of(req)
        requests.add(c)
        if (c == own) OverpassResponse(true, 200) { RealOsm.text(fixture) }
        else other?.invoke(c) ?: OverpassResponse(true, 200) { """{"elements":[]}""" }
    }
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    val net = sharedNet ?: RoadNetwork(fetcher = fetcher, scope = scope, road = road)
    val engine = ZombieEngine(road = road, graphProvider = net::get_graph)

    private class Src : LocationSource {
        var onFix: ((RawFix) -> Unit)? = null
        override fun watch(onFix: (RawFix) -> Unit, onError: (GpsErrorCode) -> Unit, spec: LocationRequestSpec): Cancellable {
            this.onFix = onFix
            return Cancellable { this.onFix = null }
        }
    }

    private val src = Src()
    val sm = SessionManager(
        engine = engine,
        audio = AudioCoach(ManualScheduler()).also { it.init_audio(null, { clock }) },
        store = Store(MemoryKV()) { clock },
        i18n = I18n(),
        now = { clock },
        roadNetwork = net,
        scope = scope,
        locationSource = src,
        cfg = SessionConfig(),
        engineOpts = EngineOverrides(rng = ZombieMulberry32(seed), onLog = { if (it is EngineLog.SpawnDeferred) stats.deferred++ }),
        onEvent = { e ->
            if (e is SessionEvent.Sim) {
                if (e.event is SimEvent.IntersectionWarning && stats.firstWarnS < 0) stats.firstWarnS = elapsed()
                if (e.event is SimEvent.ZombieSpawned && stats.firstZombieS < 0) stats.firstZombieS = elapsed()
            }
        },
    )

    private var startedAt = 0L
    private fun elapsed() = (clock - startedAt) / 1000.0

    fun game(preset: PresetId = PresetId.JOG, difficulty: Difficulty = Difficulty.NORMAL, durationMin: Int? = null): GameSettings {
        val g = game_settings(default_prefs().copy(preset = preset, difficulty = difficulty))
        return if (durationMin == null) g else g.copy(durationMin = durationMin)
    }

    /** Màn hình chuẩn bị (Mock GPS) → chờ roads_ready như app → begin_run. false = app không cho vào ván. */
    fun start_mock(at: LatLng, speed: Double = GpsMockConfig.speedMps, game: GameSettings = game()): Boolean {
        sm.start_session(mock = true, mockStart = at, game = game)
        sm.mock_set_speed(speed)
        return begin()
    }

    /** Màn hình chuẩn bị (GPS thật): một mẫu đầu tại [at] → chờ roads_ready → begin_run. */
    fun start_real(at: LatLng, game: GameSettings = game()): Boolean {
        sm.start_session(mock = false, game = game)
        fix(at)
        return begin()
    }

    private fun begin(): Boolean {
        if (!sm.gps_ready() || !sm.roads_ready()) return false
        sm.begin_run()
        startedAt = clock
        return sm.get_phase() == SessionPhase.RUNNING
    }

    /** Một mẫu GPS thô từ "hệ điều hành" (không kèm hướng / tốc độ, như nhiều máy khi đứng yên). */
    fun fix(p: LatLng, acc: Double = 5.0, heading: Double? = null, speed: Double? = null) {
        src.onFix?.invoke(RawFix(p.lat, p.lng, acc, clock, heading, speed))
    }

    private fun observe() {
        val v = sm.get_view()
        stats.endPhase = v.phase
        stats.result = v.result?.result
        if (v.phase != SessionPhase.RUNNING) return
        stats.maxZombies = maxOf(stats.maxZombies, v.zombies.size)
        val u = v.fix?.pos() ?: return
        for (z in v.zombies) stats.minDistM = minOf(stats.minDistM, haversine_distance(u, z.pos))
    }

    /** [s] giây theo nhịp 1 Hz của RunService: (mẫu GPS thật nếu [real] trả vị trí) + tick. Dừng khi ván kết thúc. */
    fun run(s: Int, real: ((t: Int) -> LatLng?)? = null) {
        for (t in 1..s) {
            if (sm.get_phase() != SessionPhase.RUNNING) break
            clock += 1000
            real?.invoke(t)?.let { fix(it) }
            sm.tick(clock)
            observe()
        }
    }
}
