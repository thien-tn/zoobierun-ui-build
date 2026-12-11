// Hằng số game, port từ src/config.ts. Giữ nguyên giá trị để hành vi giống bản PWA.
package com.thientn.zombierun.core

data class GpsConfig(
    val maxAccuracyM: Double = 35.0,
    val relaxAfterS: Double = 6.0,
    val relaxedAccuracyM: Double = 120.0,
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
