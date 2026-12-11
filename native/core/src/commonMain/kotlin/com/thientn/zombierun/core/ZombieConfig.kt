// Tham số zombie và vòng mô phỏng, port từ CONFIG.zombie / CONFIG.sim trong src/config.ts. Giữ nguyên giá trị.
// Nguồn duy nhất: FeedbackConfig (bán kính bắt/lại gần/nguy hiểm) và RoadConfig.zombieSpawnMaxM tham chiếu tới đây.
package com.thientn.zombierun.core

/** Hệ số tốc độ và trọng số xuất hiện của một loại zombie. */
data class ZombieKindConfig(val multiplier: Double, val weight: Double)

data class ZombieConfig(
    val baseSpeedKmh: Double = 4.5, // R06 (app tham chiếu). DERIVE-03: công thức tốc độ
    /** Theo thứ tự trong config.ts (walker, runner, tank): quyết định cách pick_kind dùng số ngẫu nhiên. */
    val kinds: Map<ZombieKind, ZombieKindConfig> = linkedMapOf(
        ZombieKind.WALKER to ZombieKindConfig(multiplier = 1.0, weight = 0.7),
        ZombieKind.RUNNER to ZombieKindConfig(multiplier = 1.8, weight = 0.2),
        ZombieKind.TANK to ZombieKindConfig(multiplier = 0.6, weight = 0.1),
    ),
    val hordeSize: Int = 15,
    val spawnIntervalS: Double = 20.0, // khoảng cách tối thiểu giữa hai lần cảnh báo sinh
    val firstSpawnDelayS: Double = 5.0,
    val spawnMinM: Double = 150.0, // DERIVE-04
    val spawnMaxM: Double = 400.0, // DERIVE-04
    val warnLeadS: Double = 10.0, // báo trước bao nhiêu giây trước khi zombie xuất hiện
    val catchRadiusM: Double = 5.0,
    val approachM: Double = 100.0, // ngưỡng "đang lại gần"
    val dangerM: Double = 40.0, // ngưỡng "nguy hiểm"
    val speedUpM: Double = 60.0, // zombie gần hơn mức này + người chạy chậm => nhắc tăng tốc
    val minUserSpeedMps: Double = 1.5, // dưới mức này coi là đứng yên / quá chậm
    val repathIntervalS: Double = 5.0,
    val nearHysteresisM: Double = 10.0,
)

data class SimConfig(
    val tickMs: Long = 500, // vòng mô phỏng tách khỏi render (W5)
    val maxDtS: Double = 2.0, // dt lớn hơn bị chặn (tab ngủ/resume)
)

object ZombieEngineConfig {
    val zombie = ZombieConfig()
    val sim = SimConfig()
}
