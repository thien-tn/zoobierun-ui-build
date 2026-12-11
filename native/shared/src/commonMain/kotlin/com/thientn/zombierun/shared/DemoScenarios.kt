package com.thientn.zombierun.shared

import com.thientn.zombierun.core.Difficulty
import com.thientn.zombierun.core.GameSettings
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.MemoryKV
import com.thientn.zombierun.core.PresetId
import com.thientn.zombierun.core.RoadGraph
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.RunStats
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.SessionView
import com.thientn.zombierun.core.ThreatLevel
import com.thientn.zombierun.core.build_graph
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Cảnh demo tất định (CHỈ bản debug) cho ảnh chụp App Store và UI test: launch argument `-zr_demo <name>` →
 * AppController.loadDemo(name). Cách dựng: phiên Mock GPS thật của core tại [START] trên một lưới đường tổng hợp
 * (không gọi Overpass), zombie dùng RNG có seed cố định, thời gian mô phỏng tăng từng giây bằng đồng hồ giả; xong thì
 * đồng hồ đứng yên (tick 1 Hz không chạy) để màn hình không đổi khi chụp. Dữ liệu (lịch sử, ví, phiên dở dang) nằm
 * trong KV tạm trong bộ nhớ: không đụng dữ liệu thật của người dùng. Thao tác của người dùng (tạm dừng, dùng vật phẩm,
 * kết thúc...) vẫn chạy bình thường trên phiên demo. Cảnh demo kéo dài tới khi tắt app.
 *
 * Màn hình không có trạng thái core tương ứng (HUD gọn/mở rộng, hộp thoại xác nhận kết thúc, lịch sử, chọn chế độ đồng hồ,
 * gợi ý ghép) do Swift mở theo AppController.demoName.
 */
object DemoScenarios {
    /** Tên cảnh demo của iPhone (thứ tự như brief). */
    val PHONE_NAMES: List<String> = listOf(
        "home", "arming", "countdown", "run_start", "run_zombies", "run_items", "run_freeze", "run_compact",
        "run_expanded", "end_confirm", "results", "history",
    )

    /** Tên cảnh demo của Apple Watch. */
    val WATCH_NAMES: List<String> = listOf(
        "watch_home", "watch_modes", "watch_solo_run", "watch_paired_run", "watch_danger", "watch_results",
        "watch_suggest_paired",
    )

    val NAMES: List<String> = PHONE_NAMES + WATCH_NAMES

    /** Hồ Hoàn Kiếm (tâm mặc định của core). */
    val START: LatLng = LatLng(21.0285, 105.8542)

    /** Giờ giả cố định của cảnh demo (2026-05-28). */
    const val BASE_MS: Long = 1_780_000_000_000L
    private const val SEED = 20_261_210
    private const val GRID_N = 25
    private const val STEP_LAT = 0.0009 // ~100 m
    private const val STEP_LNG = 0.00096 // ~100 m ở vĩ độ 21°

    private val GAME = GameSettings(PresetId.JOG, Difficulty.NORMAL, 15, 4.5, 30, false)

    /** Dựng cảnh [name] trên [c]. false nếu tên lạ. */
    internal fun load(c: AppController, name: String): Boolean {
        if (name !in NAMES) return false
        val s = c.session
        c.demoBuilding = true
        c.demoMuteFeedback(true)
        c.coach.set_muted(true)
        c.demoNowMs = BASE_MS
        // Store trỏ sang KV tạm TRƯỚC khi dọn phiên cũ: lịch sử / phiên dở dang thật không bị đụng tới.
        val mem = MemoryKV()
        c.store.init_store(mem) { c.clock() }
        c.storeKv = mem
        when (s.get_phase()) {
            SessionPhase.ARMING -> c.cancelArming()
            SessionPhase.RUNNING, SessionPhase.PAUSED -> s.end_session(RunResult.ABORTED)
            else -> Unit
        }
        s.reset_to_idle()
        c.demoGraph = grid(START)
        c.rng = mulberry32(SEED)
        c.demoPrefs(c.prefs.copy(onboarded = true))
        val history = sampleRuns()
        for (r in history.asReversed()) c.store.append_run(r)
        c.demoSet(countdown = null, runs = history, wallet = 37)
        try {
            build(c, name)
        } finally {
            c.coach.flush_alerts()
            c.coach.set_muted(!c.prefs.voice)
            c.demoBuilding = false
            c.demoMuteFeedback(false)
        }
        c.demoName = name
        c.demoPublish()
        return true
    }

    private fun build(c: AppController, name: String) {
        val s = c.session
        when (name) {
            "home", "history", "watch_home", "watch_modes", "watch_suggest_paired" -> Unit
            "arming" -> arm(c)
            "countdown" -> {
                arm(c)
                c.demoSet(countdown = 3, runs = null, wallet = null)
            }
            "run_start" -> {
                run(c)
                simulate(c, 6) { false }
            }
            "run_zombies", "run_compact", "run_expanded", "end_confirm", "watch_solo_run", "watch_paired_run" -> {
                run(c)
                simulateUntilZombies(c)
            }
            "run_items" -> {
                c.demoSet(countdown = null, runs = null, wallet = 60)
                run(c)
                simulateUntilZombies(c)
            }
            "run_freeze" -> {
                c.demoSet(countdown = null, runs = null, wallet = 60)
                run(c)
                simulateUntilZombies(c)
                s.use_item(ItemKind.FREEZE)
                simulate(c, 3) { false }
            }
            "watch_danger" -> {
                run(c)
                simulateUntilZombies(c)
                // Đứng lại cho zombie đuổi tới vùng nguy hiểm (dừng trước khi bị bắt).
                s.mock_set_speed(0.0)
                simulate(c, 300) { it.threat == ThreatLevel.DANGER }
            }
            "results", "watch_results" -> {
                run(c)
                simulateUntilZombies(c)
                if (s.get_phase() == SessionPhase.RUNNING) s.end_session(RunResult.SURVIVED)
            }
        }
    }

    private fun arm(c: AppController) {
        c.session.start_session(mock = true, mockStart = START, game = GAME)
        c.session.mock_set_speed(3.0)
    }

    private fun run(c: AppController) {
        arm(c)
        c.session.begin_run()
        // Chạy thẳng lên phía bắc dọc một cột của lưới.
        c.session.mock_move_to(LatLng(START.lat + STEP_LAT * (GRID_N / 2 - 1), START.lng))
    }

    private fun simulateUntilZombies(c: AppController) {
        simulate(c, 240) { it.zombies.size >= 3 && it.elapsedS >= 60.0 }
    }

    /** Tăng đồng hồ giả từng giây (tối đa [maxS]) cho tới khi [until] đúng hoặc phiên thôi RUNNING. */
    private fun simulate(c: AppController, maxS: Int, until: (SessionView) -> Boolean) {
        val s = c.session
        repeat(maxS) {
            c.demoNowMs += 1_000
            s.tick(c.demoNowMs)
            if (s.get_phase() != SessionPhase.RUNNING) return
            if (until(s.get_view())) return
        }
    }

    /** Lưới đường GRID_N × GRID_N nút (~100 m) có tâm tại [center], dựng qua build_graph như dữ liệu Overpass thật. */
    internal fun grid(center: LatLng): RoadGraph {
        val n = GRID_N
        val half = n / 2
        fun id(r: Int, col: Int) = 1_000_000 + r * n + col
        val json = buildJsonObject {
            putJsonArray("elements") {
                for (r in 0 until n) for (col in 0 until n) {
                    addJsonObject {
                        put("type", "node")
                        put("id", id(r, col))
                        put("lat", center.lat + (r - half) * STEP_LAT)
                        put("lon", center.lng + (col - half) * STEP_LNG)
                    }
                }
                var w = 1
                for (r in 0 until n) {
                    addJsonObject {
                        put("type", "way")
                        put("id", w++)
                        putJsonArray("nodes") { for (col in 0 until n) add(id(r, col)) }
                        putJsonObject("tags") { put("highway", "residential") }
                    }
                }
                for (col in 0 until n) {
                    addJsonObject {
                        put("type", "way")
                        put("id", w++)
                        putJsonArray("nodes") { for (r in 0 until n) add(id(r, col)) }
                        putJsonObject("tags") { put("highway", "residential") }
                    }
                }
            }
        }
        return build_graph(json)
    }

    /** Lịch sử mẫu (mới nhất trước) cho Home / Lịch sử. */
    internal fun sampleRuns(): List<RunRecord> {
        val day = 24L * 60 * 60 * 1000
        fun rec(i: Int, distM: Double, durS: Double, res: RunResult, exp: Int, items: Int, defeated: Int): RunRecord {
            val start = BASE_MS - (i + 1) * day - 3_600_000L
            val route = (0..20).map { k ->
                listOf(START.lat + k * 0.0004 * (if (i % 2 == 0) 1 else -1), START.lng + (k % 7) * 0.0003)
            }
            return RunRecord(
                id = "run-demo$i",
                startedAt = start,
                endedAt = start + (durS * 1000).toLong(),
                distanceM = distM,
                durationS = durS,
                avgSpeedMps = distM / durS,
                result = res,
                mock = false,
                game = GAME.copy(durationMin = (durS / 60).toInt().coerceAtLeast(5)),
                stats = RunStats(closeCalls = i + 1, zombiesSeen = 6 + i * 2, maxSpeedMps = 4.2),
                route = route,
                exp = exp,
                itemsUsed = items,
                defeated = defeated,
            )
        }
        return listOf(
            rec(0, 3_240.0, 1_200.0, RunResult.SURVIVED, 32, 2, 3),
            rec(1, 1_480.0, 600.0, RunResult.CAUGHT, 14, 1, 1),
            rec(2, 5_020.0, 1_800.0, RunResult.SURVIVED, 50, 3, 6),
            rec(3, 820.0, 420.0, RunResult.ABORTED, 8, 0, 0),
            rec(4, 2_610.0, 1_200.0, RunResult.SURVIVED, 26, 1, 2),
            rec(5, 4_100.0, 1_800.0, RunResult.CAUGHT, 41, 2, 4),
        )
    }

    /** mulberry32 (như golden test của core): số ngẫu nhiên tất định trong [0, 1). */
    internal fun mulberry32(seed: Int): () -> Double {
        var state = seed
        return {
            state += 0x6d2b79f5
            var t = state
            t = (t xor (t ushr 15)) * (t or 1)
            t = t xor (t + (t xor (t ushr 7)) * (t or 61))
            ((t xor (t ushr 14)).toLong() and 0xffffffffL).toDouble() / 4294967296.0
        }
    }
}
