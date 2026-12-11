package com.thientn.zombierun.debug

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thientn.zombierun.core.Difficulty
import com.thientn.zombierun.core.GameSettings
import com.thientn.zombierun.core.GpsStatus
import com.thientn.zombierun.core.I18n
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.NearestZombie
import com.thientn.zombierun.core.PauseReason
import com.thientn.zombierun.core.PendingSpawn
import com.thientn.zombierun.core.PresetId
import com.thientn.zombierun.core.RelDir
import com.thientn.zombierun.core.RewardsView
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.RunStats
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.SessionView
import com.thientn.zombierun.core.SmoothedFix
import com.thientn.zombierun.core.ThreatLevel
import com.thientn.zombierun.core.TrackPoint
import com.thientn.zombierun.core.Zombie
import com.thientn.zombierun.core.ZombieKind
import com.thientn.zombierun.run.RunRepository
import com.thientn.zombierun.theme.ThemeStore
import com.thientn.zombierun.ui.AccountActions
import com.thientn.zombierun.ui.AccountError
import com.thientn.zombierun.ui.AccountScreen
import com.thientn.zombierun.ui.AccountUi
import com.thientn.zombierun.ui.ArmingScreen
import com.thientn.zombierun.ui.Bg
import com.thientn.zombierun.ui.CountdownOverlay
import com.thientn.zombierun.ui.LocalI18n
import com.thientn.zombierun.ui.ResultsScreen
import com.thientn.zombierun.ui.RunScreen
import com.thientn.zombierun.ui.ZoobieTheme
import org.maplibre.android.MapLibre

/**
 * CHỈ bản debug (thư mục src/debug, không có trong bản phát hành): dựng một màn hình ở trạng thái cố định với dữ liệu
 * mẫu, để CI chụp được những trạng thái khó tạo trên máy ảo (GPS yếu, mất bản đồ, mất quyền vị trí, tự tạm dừng, kết
 * quả sống sót / bị bắt...). Màn hình là đúng composable của app (ArmingScreen, RunScreen, ResultsScreen), chỉ dữ liệu
 * là mẫu. Các nút trên màn xem trước không gắn với phiên chạy thật.
 *
 *     adb shell am start -n com.thientn.zombierun/.debug.PreviewActivity -e state run_gps_weak
 *
 * state "seed_history": ghi 6 phiên mẫu vào lịch sử (để chụp Trang chủ có thống kê, Lịch sử, chi tiết phiên) rồi đóng.
 */
class PreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RunRepository.init(applicationContext)
        ThemeStore.load(applicationContext)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        val state = intent.getStringExtra("state").orEmpty()
        if (state == "seed_history") {
            RunRepository.clearHistory()
            // append_run thêm vào đầu danh sách: ghi phiên cũ trước.
            sampleHistory().sortedBy { it.startedAt }.forEach { RunRepository.store.append_run(it) }
            RunRepository.reloadRuns()
            finish()
            return
        }
        if (state.startsWith("run_")) MapLibre.getInstance(applicationContext)
        setContent {
            ZoobieTheme {
                val prefs by RunRepository.prefs.collectAsStateWithLifecycle()
                val i18n = remember(prefs.lang) { I18n(prefs.lang) }
                CompositionLocalProvider(LocalI18n provides i18n) {
                    Box(Modifier.fillMaxSize().background(Bg)) { Preview(state) }
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Preview(state: String) {
        when (state) {
            "arming_weak" -> ArmingScreen(view(SessionPhase.ARMING, gps = GpsStatus.WEAK, fix = false, rawAccuracy = 48.0))
            "arming_ready" -> ArmingScreen(view(SessionPhase.ARMING, accuracy = 6.0))
            "arming_ready_mock" -> ArmingScreen(view(SessionPhase.ARMING, mock = true, accuracy = 5.0))
            "arming_gps_off" -> ArmingScreen(view(SessionPhase.ARMING, gps = GpsStatus.UNAVAILABLE, fix = false, rawAccuracy = null))
            "countdown_3", "countdown_1", "countdown_go" -> {
                ArmingScreen(view(SessionPhase.ARMING, accuracy = 6.0))
                CountdownOverlay(if (state == "countdown_3") 3 else if (state == "countdown_1") 1 else 0)
            }
            "run_safe" -> RunScreen(view(SessionPhase.RUNNING))
            "run_danger" -> RunScreen(danger())
            "run_gps_weak" -> RunScreen(
                view(SessionPhase.RUNNING, gps = GpsStatus.WEAK, accuracy = 42.0, roadOffline = true, threat = ThreatLevel.WARNING),
                mapFailedInitially = true,
            )
            "run_gps_lost" -> RunScreen(view(SessionPhase.RUNNING, gps = GpsStatus.TIMEOUT, accuracy = 30.0))
            "run_paused" -> RunScreen(view(SessionPhase.PAUSED, pauseReason = PauseReason.USER))
            "run_autopause" -> RunScreen(view(SessionPhase.PAUSED, pauseReason = PauseReason.AUTO))
            "run_perm_lost" -> RunScreen(view(SessionPhase.PAUSED, pauseReason = PauseReason.PERMISSION, gps = GpsStatus.DENIED))
            "results_survived" -> ResultsScreen(record(RunResult.SURVIVED, mock = false), onHome = { finish() }, showAgain = true)
            "results_caught" -> ResultsScreen(record(RunResult.CAUGHT, mock = false), onHome = { finish() }, showAgain = true)
            "results_caught_mock" -> ResultsScreen(record(RunResult.CAUGHT, mock = true), onHome = { finish() }, showAgain = true)
            "results_aborted" -> ResultsScreen(record(RunResult.ABORTED, mock = false), onHome = { finish() }, showAgain = true)
            "account_signed_out" -> AccountScreen(AccountUi(configured = true), object : AccountActions {}, onBack = { finish() })
            "account_signed_in", "account_delete" -> AccountScreen(
                AccountUi(
                    configured = true,
                    who = "runner@example.com",
                    lastSyncAt = System.currentTimeMillis() - 420_000L,
                    syncRoutes = true,
                ),
                object : AccountActions {},
                onBack = { finish() },
                confirmDeleteInitially = state == "account_delete",
            )
            "account_error" -> AccountScreen(
                AccountUi(configured = true, who = "runner@example.com", lastSyncAt = System.currentTimeMillis() - 7_200_000L, error = AccountError.NETWORK),
                object : AccountActions {},
                onBack = { finish() },
            )
            else -> finish()
        }
    }

    private companion object {
        // Hồ Gươm, Hà Nội (cùng điểm với tools/screens.py).
        const val LAT = 21.0285
        const val LNG = 105.8542

        val GAME = GameSettings(PresetId.JOG, Difficulty.NORMAL, 15, 4.5, 5, true)

        fun at(northM: Double, eastM: Double) = LatLng(LAT + northM / 111_320.0, LNG + eastM / 103_900.0)

        fun view(
            phase: SessionPhase,
            pauseReason: PauseReason? = null,
            mock: Boolean = false,
            gps: GpsStatus = if (mock) GpsStatus.MOCK else GpsStatus.OK,
            fix: Boolean = true,
            accuracy: Double = 8.0,
            rawAccuracy: Double? = accuracy,
            roadOffline: Boolean = false,
            threat: ThreatLevel = ThreatLevel.NONE,
        ): SessionView {
            val now = System.currentTimeMillis()
            val running = phase != SessionPhase.ARMING
            return SessionView(
                phase = phase,
                pauseReason = pauseReason,
                mock = mock,
                game = GAME,
                gps = gps,
                rawAccuracy = rawAccuracy,
                elapsedS = if (running) 125.0 else 0.0,
                remainingS = if (running) 175.0 else 300.0,
                durationS = 300.0,
                distanceM = if (running) 342.0 else 0.0,
                speedMps = if (phase == SessionPhase.RUNNING) 2.9 else 0.0,
                avgSpeedMps = if (running) 2.74 else 0.0,
                fix = if (fix) SmoothedFix(LAT, LNG, accuracy, now, if (phase == SessionPhase.RUNNING) 2.9 else 0.0, 20.0) else null,
                track = if (running) (0..12).map { i -> at(-240.0 + i * 20.0, -80.0 + i * 6.7).let { TrackPoint(it.lat, it.lng, now - (12 - i) * 8_000L) } } else emptyList(),
                zombies = emptyList(),
                pending = emptyList(),
                nearest = null,
                threat = threat,
                lastMessage = null,
                result = null,
                roadOffline = roadOffline,
                rewards = RewardsView(
                    wallet = 23,
                    runExp = if (running) 3 else 0,
                    mockExp = mock,
                    toNextExpM = 58.0,
                    freezeLeftS = 0.0,
                    decoyIds = emptySet(),
                    cooldownLeftS = 0.0,
                    bombUsed = false,
                    usable = emptySet(),
                ),
            )
        }

        /** Zombie áp sát: nhãn NGUY HIỂM, dòng zombie gần nhất, radar lớn, thanh vật phẩm mở với đủ EXP. */
        fun danger(): SessionView {
            val zs = listOf(
                Zombie("z1", ZombieKind.RUNNER, at(-34.0, -8.0), emptyList(), true, 60.0),
                Zombie("z2", ZombieKind.WALKER, at(-90.0, 45.0), emptyList(), true, 40.0),
                Zombie("z3", ZombieKind.TANK, at(60.0, -120.0), emptyList(), true, 80.0),
                Zombie("z4", ZombieKind.WALKER, at(-150.0, -60.0), emptyList(), true, 20.0),
            )
            val base = view(SessionPhase.RUNNING, threat = ThreatLevel.DANGER)
            return base.copy(
                zombies = zs,
                pending = listOf(PendingSpawn("p1", ZombieKind.WALKER, at(120.0, 70.0), null, base.elapsedS + 8.0)),
                nearest = NearestZombie("z1", ZombieKind.RUNNER, 35.0, RelDir.BACK, 180.0, 4),
                rewards = base.rewards.copy(wallet = 42, usable = ItemKind.entries.toSet()),
            )
        }

        fun record(result: RunResult, mock: Boolean): RunRecord {
            val now = System.currentTimeMillis()
            val dur = when (result) {
                RunResult.SURVIVED -> 600.0
                RunResult.CAUGHT -> 252.0
                RunResult.ABORTED -> 141.0
            }
            val dist = when (result) {
                RunResult.SURVIVED -> 1_840.0
                RunResult.CAUGHT -> 655.0
                RunResult.ABORTED -> 362.0
            }
            return RunRecord(
                id = "preview-${result.name}-$mock",
                startedAt = now - (dur * 1000).toLong(),
                endedAt = now,
                distanceM = dist,
                durationS = dur,
                avgSpeedMps = dist / dur,
                result = result,
                mock = mock,
                game = GAME.copy(durationMin = 10),
                stats = RunStats(closeCalls = if (result == RunResult.SURVIVED) 4 else 2, zombiesSeen = if (result == RunResult.SURVIVED) 15 else 9, maxSpeedMps = 4.3),
                route = null,
                exp = (dist / 100).toInt(),
                itemsUsed = if (result == RunResult.SURVIVED) 2 else 1,
                defeated = if (result == RunResult.SURVIVED) 3 else 1,
            )
        }

        /** 6 phiên mẫu cho Lịch sử: đủ ba loại kết quả, có phiên Giả lập. */
        fun sampleHistory(): List<RunRecord> {
            val day = 86_400_000L
            val now = System.currentTimeMillis()
            fun r(i: Int, result: RunResult, dist: Double, dur: Double, mock: Boolean = false) = RunRecord(
                id = "sample-$i",
                startedAt = now - i * day - 3_600_000L,
                endedAt = now - i * day - 3_600_000L + (dur * 1000).toLong(),
                distanceM = dist,
                durationS = dur,
                avgSpeedMps = dist / dur,
                result = result,
                mock = mock,
                game = GAME,
                stats = RunStats(closeCalls = i % 4, zombiesSeen = 6 + i, maxSpeedMps = 3.6 + i * 0.1),
                route = null,
                exp = (dist / 100).toInt(),
                itemsUsed = i % 3,
                defeated = i % 2,
            )
            return listOf(
                r(1, RunResult.SURVIVED, 1_210.0, 300.0),
                r(2, RunResult.CAUGHT, 480.0, 171.0),
                r(3, RunResult.ABORTED, 260.0, 95.0, mock = true),
                r(5, RunResult.SURVIVED, 1_530.0, 600.0),
                r(6, RunResult.CAUGHT, 905.0, 388.0),
                r(8, RunResult.SURVIVED, 760.0, 300.0),
            )
        }
    }
}
