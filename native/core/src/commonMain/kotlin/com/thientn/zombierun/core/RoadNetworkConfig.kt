// Tham số mạng lưới đường, port từ CONFIG.road / CONFIG.overpass trong src/config.ts. Giữ nguyên giá trị.
package com.thientn.zombierun.core

data class OverpassConfig(
    val url: String = "https://overpass-api.de/api/interpreter",
    val timeoutMs: Long = 12_000,
    // Loại đường đi bộ/chạy được (trunk có vỉa hè; motorway bị loại).
    val highwayRegex: String =
        "^(trunk|trunk_link|primary|primary_link|secondary|secondary_link|tertiary|tertiary_link|unclassified|residential|living_street|service|pedestrian|footway|path|track|cycleway|steps)$",
)

data class RoadConfig(
    val cellSizeDeg: Double = 0.01, // ô lưới cache (~1.1 km)
    val intersectionMinDegree: Int = 3,
    val intersectionRadiusM: Double = 400.0,
    val maxCachedCells: Int = 16,
    val maxSnapM: Double = 150.0, // xa mạng lưới hơn mức này => coi như không bám được đường
    // Đường lớn: zombie chỉ được băng qua tại 横断歩道 / đèn tín hiệu (OSM highway=crossing|traffic_signals, crossing=*)
    val majorRegex: String = "^(trunk|trunk_link|primary|primary_link|secondary|secondary_link|tertiary|tertiary_link)$",
    val crossingNearM: Double = 20.0, // ngã đường cách vạch/đèn trên đường lớn trong bán kính này coi như có chỗ qua đường
    val finalHopMaxM: Double = 20.0, // từ mạng lưới, zombie chỉ được rời đường tối đa chừng này để chạm người chơi
    // = CONFIG.zombie.spawnMaxM: load_area phủ cả bán kính sinh zombie (audit #6).
    val zombieSpawnMaxM: Double = ZombieEngineConfig.zombie.spawnMaxM,
    // Chỉ bản native (bản TS không có): ô tải lỗi chờ retryBaseMs, gấp đôi sau mỗi lần lỗi liên tiếp, tối đa retryMaxMs
    // rồi mới thử lại (5 s, 10 s, 20 s, 40 s, 60 s...). Chỉ áp dụng khi RoadNetwork.retryNow được đặt.
    val retryBaseMs: Long = 5_000,
    val retryMaxMs: Long = 60_000,
)

object RoadNetworkConfig {
    val road = RoadConfig()
    val overpass = OverpassConfig()
}
