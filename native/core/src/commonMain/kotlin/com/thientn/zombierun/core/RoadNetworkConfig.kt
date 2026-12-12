// Tham số mạng lưới đường, port từ CONFIG.road / CONFIG.overpass trong src/config.ts. Giữ nguyên giá trị.
package com.thientn.zombierun.core

data class OverpassConfig(
    val url: String = "https://overpass-api.de/api/interpreter",
    /**
     * Máy chủ Overpass dự phòng (cùng API). Máy chủ chính hay trả 429 / 502 / 504 khi quá tải; mỗi lần một ô tải
     * thất bại, lần thử kế tiếp chuyển sang máy chủ kế tiếp trong danh sách [url] + [mirrors] (xoay vòng).
     */
    val mirrors: List<String> = listOf("https://overpass.private.coffee/api/interpreter"),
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
    /**
     * Luật chặt (mặc định của app native): zombie CHỈ di chuyển trên (1) các đoạn đường của mạng lưới và (2) vệt đường
     * người chạy đã đi qua (trail). Không bao giờ đuổi thẳng, kể cả khi mất dữ liệu đường; chỉ được nối giữa đường và
     * vệt chạy một đoạn ≤ [trailJoinM]. false = hành vi của bản web (đuổi thẳng khi offline, bước cuối finalHopMaxM)
     * — chỉ dùng cho test đối chiếu với bản TS.
     */
    val strictRoads: Boolean = true,
    val trailStepM: Double = 5.0, // ghi một điểm vệt chạy mỗi khi người chạy đi được chừng này
    val trailMaxPoints: Int = 4000, // ~20 km
    val trailJoinM: Double = 20.0, // điểm vệt chạy cách đường ≤ mức này = "điểm nối" giữa đường và vệt chạy
    /** Bỏ các way không đi bộ được / không thấy trên bản đồ (cấm vào, trong nhà, ngầm) khi dựng đồ thị. */
    val walkableFilter: Boolean = true,
    // = CONFIG.zombie.spawnMaxM: load_area phủ cả bán kính sinh zombie (audit #6).
    val zombieSpawnMaxM: Double = ZombieEngineConfig.zombie.spawnMaxM,
)

object RoadNetworkConfig {
    val road = RoadConfig()
    val overpass = OverpassConfig()
}
