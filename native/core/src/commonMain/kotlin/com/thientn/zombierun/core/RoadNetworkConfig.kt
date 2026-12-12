// Tham số mạng lưới đường, port từ CONFIG.road / CONFIG.overpass trong src/config.ts. Giữ nguyên giá trị.
package com.thientn.zombierun.core

data class OverpassConfig(
    /**
     * Máy chủ Overpass thử trước. Đo ngày 2026-12-12 (workflow overpass-probe): overpass.private.coffee trả lời ~1 s
     * nhưng có lúc trả HTTP 200 kèm trang lỗi; overpass-api.de ổn định hơn nhưng mất 30–40 s mỗi ô khi đông và CHẶN hẳn
     * User-Agent mặc định của Android ("Dalvik/...": HTTP 200 + {"error": "...permanently banned..."}). Vì vậy: thử
     * máy nhanh trước, lỗi thì thử ngay máy kia (RoadNetwork.fetch_cell), và app phải gửi User-Agent riêng.
     */
    val url: String = "https://overpass.private.coffee/api/interpreter",
    /** Các máy chủ Overpass còn lại (cùng API), thử lần lượt khi máy trước lỗi. */
    val mirrors: List<String> = listOf("https://overpass-api.de/api/interpreter"),
    /** Hạn cho MỘT lần gọi một máy chủ (cũng là [timeout:N] của truy vấn). Bản web: 12 s. */
    val timeoutMs: Long = 45_000,
    /** Chỉ nhận phản hồi có mảng "elements" (false = như bản web: mọi JSON khác null đều coi là ô đã tải). */
    val requireElements: Boolean = true,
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
