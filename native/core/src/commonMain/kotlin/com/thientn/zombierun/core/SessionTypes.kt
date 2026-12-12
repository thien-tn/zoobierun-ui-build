// Kiểu dữ liệu và cấu hình của session_manager, port từ src/session_manager.ts và CONFIG.run / CONFIG.map trong
// src/config.ts. Không chứa logic.
package com.thientn.zombierun.core

enum class SessionPhase(val id: String) { IDLE("idle"), ARMING("arming"), RUNNING("running"), PAUSED("paused"), ENDED("ended") }

enum class ThreatLevel(val id: String) { NONE("none"), WARNING("warning"), APPROACH("approach"), DANGER("danger"), CAUGHT("caught") }

/** Lý do tạm dừng (null ở SessionView = không tạm dừng). */
/** PERMISSION: mất quyền vị trí giữa lúc chạy (GpsStatus.DENIED); tiếp tục bằng tay sau khi cấp lại quyền. */
enum class PauseReason(val id: String) { USER("user"), AUTO("auto"), PERMISSION("permission") }

/** Sự kiện cho lớp phản hồi (rung, hiệu ứng). [type] giống trường type ở bản TS. */
sealed class SessionEvent {
    abstract val type: String

    /** Sự kiện mô phỏng từ zombie_engine (intersection_warning, zombie_spawned, zombie_near, speed_up, caught). */
    data class Sim(val event: SimEvent) : SessionEvent() {
        override val type get() = event.type
    }

    data class RunEnd(val result: RunResult) : SessionEvent() {
        override val type get() = "run_end"
    }

    data object AutoPause : SessionEvent() {
        override val type get() = "auto_pause"
    }

    data object AutoResume : SessionEvent() {
        override val type get() = "auto_resume"
    }

    /**
     * Mất nguồn vị trí giữa ván ([status] = GpsStatus.DENIED: bị thu hồi quyền vị trí). Phiên đã tự tạm dừng
     * (PauseReason.PERMISSION); người dùng cấp lại quyền rồi bấm tiếp tục (resume_running bật lại GPS).
     */
    data class LocationLost(val status: GpsStatus) : SessionEvent() {
        override val type get() = "location_lost"
    }

    /** Nhận thêm EXP (mỗi RewardsConfig.expStepM mét). [wallet] = ví bền sau khi cộng (ván Mock GPS: không đổi). */
    data class ExpGained(val runExp: Int, val wallet: Int) : SessionEvent() {
        override val type get() = "exp_gained"
    }

    /** Đã dùng vật phẩm. [affected] = id zombie bị ảnh hưởng (FREEZE: zombie đang có), [at] = vị trí người chạy. */
    data class ItemUsed(val kind: ItemKind, val affected: List<String>, val at: LatLng?) : SessionEvent() {
        override val type get() = "item_used"
    }

    /** Zombie hết bị dụ (tới điểm dụ hoặc hết giờ), quay lại đuổi. */
    data class DecoyEnded(val id: String) : SessionEvent() {
        override val type get() = "decoy_end"
    }

    /** Hết đóng băng (FREEZE hết hạn), zombie lại di chuyển. Phát đúng một lần mỗi lần hết hạn. */
    data object FreezeEnded : SessionEvent() {
        override val type get() = "freeze_end"
    }
}

/**
 * Zombie gần nhất cho UI. Khác TS: [compass] là chỉ số 8 hướng (0 = Bắc, 1 = Đông Bắc, ... theo compass_index) thay cho
 * nhãn tiếng Việt; i18n đổi ra chữ.
 */
data class NearestZombie(
    val id: String,
    val kind: ZombieKind,
    val distanceM: Double,
    val dir: RelDir,
    val relDeg: Double,
    val compass: Int,
)

/** Dữ liệu cho UI (get_view()). */
data class SessionView(
    val phase: SessionPhase,
    val pauseReason: PauseReason?,
    val mock: Boolean,
    val game: GameSettings,
    val gps: GpsStatus,
    /** Mẫu thô gần nhất, kể cả mẫu bị loại vì kém chính xác. */
    val rawAccuracy: Double?,
    val elapsedS: Double,
    val remainingS: Double,
    val durationS: Double,
    val distanceM: Double,
    val speedMps: Double,
    val avgSpeedMps: Double,
    val fix: SmoothedFix?,
    val track: List<TrackPoint>,
    val zombies: List<Zombie>,
    val pending: List<PendingSpawn>,
    val nearest: NearestZombie?,
    val threat: ThreatLevel,
    val lastMessage: String?,
    val result: RunRecord?,
    val roadOffline: Boolean,
    /** EXP + vật phẩm (bản native). */
    val rewards: RewardsView = RewardsView.EMPTY,
    /**
     * Đã có dữ liệu đường quanh người chạy (SessionManager.roads_ready). Ở pha ARMING: false + roadOffline = tải lỗi
     * (báo lỗi + nút thử lại), false + !roadOffline = đang tải. App không cho bắt đầu ván khi false.
     */
    val roadReady: Boolean = true,
)

/** CONFIG.run (src/config.ts). */
data class RunConfig(
    val durationMin: Int = 5, // R06
    val durationOptionsMin: List<Int> = listOf(5, 10, 20, 30),
    val countdownS: Int = 3, // UI đếm ngược trước begin_run()
    val autoPauseAfterS: Double = 10.0, // đứng yên lâu hơn mức này thì tự tạm dừng (nếu bật)
    val autoPauseSpeedMps: Double = 0.5,
    val autoResumeSpeedMps: Double = 1.5,
    val autoResumeAfterS: Double = 2.0,
)

/**
 * Cách vòng mô phỏng được gọi.
 * - [INTERVAL]: giống hệt bản TS (setInterval CONFIG.sim.tickMs = 500 ms): tick(nowMs) chạy một bước cho mỗi mốc 500 ms
 *   đã qua kể từ khi vòng lặp bắt đầu, và một bước Mock GPS / watchdog cho mỗi mốc 1 s kể từ khi nguồn vị trí bật
 *   (thứ tự như hẹn giờ giả). Dùng cho đáp án vàng; app gọi tick đúng mỗi 500 ms.
 * - [EVENT]: kế hoạch pin: mỗi mẫu GPS (on_fix) chạy một bước mô phỏng, tick(nowMs) (~1 Hz) chạy watchdog/Mock GPS và
 *   một bước nếu đã quá [SessionConfig.minStepMs] kể từ bước trước (khi mất GPS zombie vẫn đuổi). Không cần timer 500 ms.
 * - [MANUAL]: như autoLoop = false của bản TS: không tự chạy bước nào, người gọi (test) gọi sim_tick(dt).
 */
enum class LoopMode { INTERVAL, EVENT, MANUAL }

data class SessionConfig(
    val run: RunConfig = RunConfig(),
    val sim: SimConfig = ZombieEngineConfig.sim,
    val zombie: ZombieConfig = ZombieEngineConfig.zombie,
    val gps: GpsConfig = Config.gps,
    /** CONFIG.map.defaultCenter: dùng khi chưa có GPS / Mock GPS. */
    val defaultCenter: LatLng = LatLng(21.0285, 105.8542),
    val loopMode: LoopMode = LoopMode.EVENT,
    /** LoopMode.EVENT: tick() chỉ chạy bước mô phỏng nếu bước trước đã cách ít nhất chừng này. */
    val minStepMs: Long = 400,
    /** Chu kỳ watchdog / Mock GPS của gps_tracker (CONFIG.mock.fixIntervalMs). */
    val trackerIntervalMs: Long = GpsMockConfig.fixIntervalMs,
    /**
     * Lối chơi phần thưởng (EXP + vật phẩm, chỉ bản native). false = như bản web: không EXP, không sự kiện / trường
     * phần thưởng trong snapshot và lịch sử (đáp án vàng so với bản TS chạy với false).
     */
    val rewards: Boolean = true,
    /**
     * Dùng tốc độ Doppler do hệ điều hành báo (RawFix.speed, nếu có và mẫu đủ chính xác) cho tự tạm dừng / tự tiếp tục
     * và tốc độ hiển thị, thay cho tốc độ làm mượt từ vị trí (trễ vài giây vì EMA speedAlpha): tự tiếp tục còn ~2 s
     * (autoResumeAfterS) thay vì 6-10 s. Không có / quá cũ ([reportedSpeedMaxAgeMs]) thì lùi về tốc độ làm mượt.
     * false = như bản web (đáp án vàng chạy với false).
     */
    val useReportedSpeed: Boolean = true,
    val reportedSpeedMaxAgeMs: Long = 3_000,
    /**
     * Chờ dữ liệu đường: trong chừng này giây đầu ván (và sau khi khôi phục ván dở), nếu mạng lưới đường quanh người
     * chạy chưa tải xong thì zombie chưa xuất hiện / không đuổi thẳng ngoài đường (ZombieEngine.set_roads_pending).
     * Hết thời gian mà vẫn không có dữ liệu → chế độ dự phòng offline như cũ. 0 = không chờ (như bản web).
     */
    val roadWaitS: Double = 20.0,
    /** Màn hình chuẩn bị: sau một lần tải dữ liệu đường lỗi, tự thử lại sau chừng này (người dùng bấm Thử lại thì ngay). */
    val roadRetryMs: Long = 8_000,
)

/** Ghi đè thông số zombie_engine (bản TS: SessionDeps.engineOpts), cho test cố định rng/đồ thị. */
data class EngineOverrides(
    val rng: (() -> Double)? = null,
    val graph: RoadGraph? = null,
    val hordeSize: Int? = null,
    val baseSpeedKmh: Double? = null,
    val difficulty: Difficulty? = null,
    val onLog: ((EngineLog) -> Unit)? = null,
)
