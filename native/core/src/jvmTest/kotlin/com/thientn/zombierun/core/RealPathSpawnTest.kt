package com.thientn.zombierun.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Zombie phải xuất hiện khi đi qua ĐÚNG đường chạy của app: RoadNetwork tải từng ô lưới (OSM thật) + SessionManager mặc
 * định + Mock GPS / mẫu GPS thật ở nhịp 1 Hz (xem RealPathHarness). Các test gọi thẳng ZombieEngine với một đồ thị dựng
 * sẵn không thấy được lỗi ở khâu tải dữ liệu đường — nơi gây ra "vào ván mà không có zombie" trên máy thật.
 */
class RealPathSpawnTest {
    private fun grid(n: Int) = (0 until n).flatMap { a -> (0 until n).map { b -> (0.1 + 0.8 * a / (n - 1)) to (0.1 + 0.8 * b / (n - 1)) } }

    @Test
    fun zombies_appear_quickly_in_every_mode_on_real_road_data() {
        for (name in RealOsm.names) {
            val net = RealPathApp(name).net // một RoadNetwork cho mọi ván (như app): fixture chỉ parse một lần
            for ((k, f) in grid(4).withIndex()) {
                val p = RealOsm.at(name, f.first, f.second)
                val diff = Difficulty.entries[k % Difficulty.entries.size]
                for (mode in listOf("mockStill", "mockMove", "realStill", "realWalk")) {
                    val app = RealPathApp(name, seed = k + 1, sharedNet = net)
                    val g = app.game(difficulty = diff, durationMin = 30)
                    val started = if (mode.startsWith("mock")) app.start_mock(p, game = g) else app.start_real(p, game = g)
                    assertTrue(started, "$name $mode #$k: có dữ liệu đường mà app không cho vào ván")
                    when (mode) {
                        "mockStill" -> app.run(40)
                        "mockMove" -> {
                            app.sm.mock_move_to(destination_point(p, 45.0, 300.0))
                            app.run(40)
                        }
                        "realStill" -> app.run(40) { p }
                        else -> app.run(40) { t -> destination_point(p, 120.0, 1.4 * t) }
                    }
                    val s = app.stats
                    assertTrue(s.firstWarnS in 0.0..12.0, "$name $mode #$k ($diff): không có cảnh báo zombie trong 12 s đầu ($s)")
                    assertTrue(s.firstZombieS in 0.0..30.0 || s.result == RunResult.CAUGHT, "$name $mode #$k ($diff): không có zombie trong 30 s đầu ($s)")
                }
            }
        }
    }

    /** Máy chủ từ chối app (HTTP 200 + {"error": ...}) hoặc trả trang lỗi: app KHÔNG được coi là đã có dữ liệu đường. */
    @Test
    fun a_refused_or_broken_road_server_never_counts_as_loaded_roads() {
        val banned = """{"error": "Your queries are permanently banned from overpass-api.de."}"""
        for (body in listOf(banned, "<html><body>Error: runtime error</body></html>", "null")) {
            val name = RealOsm.names.first()
            val app = RealPathApp(name, serve = { OverpassResponse(true, 200) { body } })
            val p = RealOsm.at(name, 0.5, 0.5)
            assertFalse(app.start_mock(p), "thân '$body': không được vào ván")
            assertFalse(app.sm.roads_ready())
            val v = app.sm.get_view()
            assertEquals(SessionPhase.ARMING, v.phase)
            assertTrue(v.roadOffline && !v.roadReady, "màn hình chuẩn bị phải báo lỗi dữ liệu đường")
            assertEquals(0, app.net.get_graph().nodes.size)
        }
    }

    /** Máy chủ thử trước hỏng, máy kia chạy: vẫn vào được ván và có zombie. */
    @Test
    fun one_broken_server_does_not_block_the_run() {
        val name = RealOsm.names.first()
        val first = RoadNetworkConfig.overpass.url
        val app = RealPathApp(name, serve = { req -> if (req.url == first) OverpassResponse(true, 200) { "<html>Error</html>" } else null })
        assertTrue(app.start_mock(RealOsm.at(name, 0.5, 0.5)))
        app.run(40)
        assertTrue(app.stats.firstZombieS in 0.0..30.0, "không có zombie: ${app.stats}")
    }
}
