package com.thientn.zombierun.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Luật "zombie chỉ đi trên đường": khi có dữ liệu đường, zombie không bao giờ rời mạng lưới, trừ bước cuối
 * (≤ finalHopMaxM) để chạm người chạy. Các ca từng làm zombie cắt ngang (audit 2026-12-11).
 */
class OffRoadRulesTest {
    private val dt = 0.5
    private val road = RoadNetworkConfig.road

    private fun us(p: LatLng, t: Double, h: Double? = 0.0) = UserState(SmoothedFix(p.lat, p.lng, 5.0, (t * 1000).toLong(), 2.5, h), false, t)

    /** Các way là danh sách (lat, lon); way đầu tiên dùng loại [hw]. */
    private fun osm(vararg ways: List<Pair<Double, Double>>, remark: String? = null): JsonElement = buildJsonObject {
        put("elements", buildJsonArray {
            var id = 1
            val refs = ArrayList<List<Int>>()
            for (w in ways) {
                val ids = ArrayList<Int>()
                for ((la, lo) in w) {
                    add(buildJsonObject { put("type", "node"); put("id", id); put("lat", la); put("lon", lo) })
                    ids.add(id++)
                }
                refs.add(ids)
            }
            refs.forEachIndexed { k, ids ->
                add(buildJsonObject {
                    put("type", "way"); put("id", 1000 + k)
                    put("nodes", buildJsonArray { ids.forEach { add(it) } })
                    put("tags", buildJsonObject { put("highway", "residential") })
                })
            }
        })
        if (remark != null) put("remark", remark)
    }

    private fun one_zombie(pos: LatLng, graph: RoadGraph, t0: Double = 10.0): ZombieEngine {
        val e = ZombieEngine()
        e.init_engine(rng = ZombieMulberry32(1), graph = graph, hordeSize = 1)
        val s = e.get_engine_state().copy(
            clockS = t0,
            nextSpawnAtS = 1e9,
            zombies = listOf(Zombie("z1", ZombieKind.WALKER, pos, emptyList(), true, 0.0)),
            spawnedCount = 1,
            levels = mapOf("z1" to AlertLevel.NONE),
            repathAtS = mapOf("z1" to t0),
        )
        assertTrue(e.restore_engine_state(s))
        return e
    }

    private fun off_road_m(g: RoadGraph, p: LatLng) = nearest_edge_point(g, p)!!.distM

    @Test
    fun decoy_at_dead_end_holds_position_instead_of_leaving_the_road() {
        // Đường thẳng đông-tây 600 m, nút cách 50 m. Zombie ở đầu phía đông (ngõ cụt), người chạy cách 50 m về phía tây.
        val pts = (0..12).map { 35.0 to 139.0 + it * 0.00055 }
        val g = build_graph(osm(pts))
        val zPos = LatLng(35.0, 139.0 + 12 * 0.00055)
        val user = LatLng(35.0, 139.0 + 11 * 0.00055)
        val e = one_zombie(zPos, g)
        val until = 10.0 + RewardsConfig.decoyMaxS
        assertEquals(listOf("z1"), e.lure_zombies(user, RewardsConfig.decoyRadiusM, RewardsConfig.decoyDistM, until))
        var t = 10.0
        var ended = -1.0
        while (t < until + 5) {
            t += dt
            val r = e.step_simulation(dt, us(user, t, 270.0))
            if (r.events.any { it is SimEvent.Caught }) break
            assertTrue(off_road_m(g, r.zombies.single().pos) < 1.0, "zombie rời đường lúc t=$t")
            if (ended < 0 && e.take_decoy_ended().isNotEmpty()) ended = t
            if (ended < 0) assertEquals(zPos, r.zombies.single().pos, "bị dụ ở ngõ cụt: đứng yên")
        }
        assertEquals(until, ended, "hết bị dụ đúng hạn rồi đuổi tiếp")
    }

    @Test
    fun zombie_mid_long_edge_waits_on_road_when_user_unreachable() {
        // Hai đoạn ~500 m (nút xa nhau hơn maxSnapM). Người chơi cách đường 200 m: không bám được đường → không có lối.
        val g = build_graph(osm(listOf(35.0 to 139.0, 35.0 to 139.0055, 35.0 to 139.011)))
        val zPos = LatLng(35.0, 139.00275)
        val user = LatLng(35.0018, 139.00275)
        assertTrue(nearest_node(g, zPos, road.maxSnapM) == null, "tiền đề: không có nút nào trong maxSnapM")
        val e = one_zombie(zPos, g)
        var t = 10.0
        while (t < 120) {
            t += dt
            val z = e.step_simulation(dt, us(user, t)).zombies.single()
            assertTrue(z.snapped, "vẫn bám đường lúc t=$t")
            assertTrue(off_road_m(g, z.pos) < 1.0, "zombie rời đường lúc t=$t")
        }
    }

    @Test
    fun overpass_remark_response_is_used_but_retried() = runTest {
        val pts = (0..12).map { 21.035 to 105.855 + it * 0.0005 }
        val logs = mutableListOf<RoadLog>()
        var calls = 0
        var body = osm(pts.take(3), remark = "runtime error: Query timed out in \"query\" at line 1 after 13 seconds.").toString()
        val net = RoadNetwork(scope = backgroundScope)
        net.init_road_network({ calls++; OverpassResponse(true, 200) { body } }) { logs.add(it) }
        val c = LatLng(21.035, 105.855)
        assertEquals(LoadOutcome(ok = false, offline = false), net.load_area(c))
        assertTrue(logs.any { it is RoadLog.OverpassError && it.reason == "remark" })
        assertEquals(3, net.get_graph().nodes.size) // phần dữ liệu có được vẫn dùng tạm
        val first = calls
        body = osm(pts).toString()
        assertEquals(LoadOutcome(ok = true, offline = false), net.load_area(c)) // thử lại, lần này trọn vẹn
        assertTrue(calls > first)
        assertEquals(13, net.get_graph().nodes.size)
        val done = calls
        net.load_area(c)
        assertEquals(done, calls) // đã tải xong: không gọi lại
    }

    @Test
    fun failed_cell_load_switches_to_the_mirror_server() = runTest {
        val pts = (0..12).map { 21.035 to 105.855 + it * 0.0005 }
        val urls = mutableListOf<String>()
        val net = RoadNetwork(scope = backgroundScope)
        val main = RoadNetworkConfig.overpass.url
        net.init_road_network({ req ->
            urls.add(req.url)
            if (req.url == main) OverpassResponse(false, 504) { "" } else OverpassResponse(true, 200) { osm(pts).toString() }
        })
        val c = LatLng(21.035, 105.855)
        assertEquals(LoadOutcome(ok = false, offline = false), net.load_area(c))
        assertTrue(urls.all { it == main }, "lần đầu dùng máy chủ chính")
        val n = urls.size
        net.load_area(c)
        assertTrue(urls.drop(n).isNotEmpty() && urls.drop(n).any { it in RoadNetworkConfig.overpass.mirrors }, "lần thử lại dùng máy chủ dự phòng")
        assertEquals(13, net.get_graph().nodes.size)
    }

    /** Mô phỏng dài trên "thành phố" tổng hợp: người chạy đi ngẫu nhiên trên đường và cắt ngang các dãy nhà, có vật phẩm. */
    @Test
    fun zombies_never_leave_roads_while_road_data_is_loaded() {
        val g = PerfFixtures.city().first
        val c = PerfFixtures.center(g)
        for (seed in 1..4) {
            val e = ZombieEngine()
            e.init_engine(rng = ZombieMulberry32(seed), graph = g)
            var t = 0.0
            var pos = c
            var h = 37.0 + seed * 40
            while (t < 600) {
                t += dt
                if (haversine_distance(pos, c) > 500) h = bearing(pos, c) + 25
                pos = destination_point(pos, h, 3.0 * dt)
                val r = e.step_simulation(dt, us(pos, t, h))
                if (r.events.any { it is SimEvent.Caught }) break
                val k = (t / dt).toInt()
                if (k % 180 == 60) e.lure_zombies(pos, RewardsConfig.decoyRadiusM, RewardsConfig.decoyDistM, t + 30)
                if (k % 180 == 120) e.freeze_all(t + 10)
                for (z in r.zombies) {
                    val off = off_road_m(g, z.pos)
                    assertTrue(
                        off <= 1.0 || haversine_distance(z.pos, pos) <= road.finalHopMaxM + 0.5,
                        "seed=$seed t=$t ${z.id} cách đường ${off.toInt()} m, cách người chạy ${haversine_distance(z.pos, pos).toInt()} m",
                    )
                }
            }
        }
    }
}
