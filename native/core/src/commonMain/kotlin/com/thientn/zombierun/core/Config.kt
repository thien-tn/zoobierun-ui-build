// Hằng số game, port từ src/config.ts. Giữ nguyên giá trị để hành vi giống bản PWA.
package com.thientn.zombierun.core

data class GpsConfig(
    val maxAccuracyM: Double = 35.0,
    val relaxAfterS: Double = 6.0,
    val relaxedAccuracyM: Double = 120.0,
    /**
     * Mẫu ĐẦU TIÊN của một lần theo dõi (chưa có vị trí nào): nhận ngay nếu sai số ≤ ngưỡng này, không chờ
     * [relaxAfterS]. Mục đích: biết người chơi ở đâu là cho vào ván, tín hiệu hơi yếu cũng được; khi có mẫu tốt
     * (≤ [maxAccuracyM]) vị trí được đặt lại theo mẫu tốt (GpsTracker.feed_raw). 0 = tắt (như bản web).
     */
    val firstFixAccuracyM: Double = 200.0,
    val maxSpeedMps: Double = 9.0,
    val smoothingAlpha: Double = 0.5,
    val smoothingAlphaMin: Double = 0.15,
    val smoothingAlphaMax: Double = 0.95,
    val speedAlpha: Double = 0.35,
    val minMoveForHeadingM: Double = 3.0,
    val distanceStepM: Double = 4.0,
    val timeoutMs: Long = 20_000,
    val maximumAgeMs: Long = 2_000,
    val noFixWarnS: Double = 15.0,
)

object Config {
    val gps = GpsConfig()
}
