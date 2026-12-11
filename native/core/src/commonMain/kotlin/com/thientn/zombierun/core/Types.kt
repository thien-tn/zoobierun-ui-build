// Kiểu dữ liệu dùng chung, port từ src/types.ts. Không chứa logic.
package com.thientn.zombierun.core

const val CORE_VERSION = "0.1.0"

data class LatLng(val lat: Double, val lng: Double)

/** Mẫu GPS thô. timestamp = ms epoch, accuracy = mét, heading độ (0 = Bắc), speed m/s. */
data class RawFix(
    val lat: Double,
    val lng: Double,
    val accuracy: Double,
    val timestamp: Long,
    val heading: Double? = null,
    val speed: Double? = null,
)

/** Mẫu đã lọc/làm mượt. headingDeg = null khi chưa đủ dữ liệu để biết hướng. */
data class SmoothedFix(
    val lat: Double,
    val lng: Double,
    val accuracy: Double,
    val timestamp: Long,
    val speedMps: Double,
    val headingDeg: Double?,
)

enum class RelDir(val id: String) { FRONT("front"), RIGHT("right"), BACK("back"), LEFT("left") }

internal fun SmoothedFix.pos() = LatLng(lat, lng)
