// Hình học cầu và lọc GPS, port 1:1 từ src/geo.ts. Thuần hàm: không trạng thái, không I/O.
// Giữ tên hàm snake_case như bản TS (hợp đồng trong docs/01) để dễ đối chiếu.
@file:Suppress("FunctionName", "FunctionNaming")

package com.thientn.zombierun.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Bán kính Trái Đất trung bình (m), theo WGS-84 (IUGG). */
const val EARTH_RADIUS_M = 6371008.8

private const val DEG = PI / 180

private fun sq(x: Double) = x * x

/** Khoảng cách Haversine giữa hai toạ độ (mét). */
fun haversine_distance(p1: LatLng, p2: LatLng): Double {
    val phi1 = p1.lat * DEG
    val phi2 = p2.lat * DEG
    val dPhi = (p2.lat - p1.lat) * DEG
    val dLambda = (p2.lng - p1.lng) * DEG
    val a = sq(sin(dPhi / 2)) + cos(phi1) * cos(phi2) * sq(sin(dLambda / 2))
    return 2 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt(1 - a))
}

/** Hướng ban đầu từ p1 tới p2, độ trong [0,360), 0 = Bắc, theo chiều kim đồng hồ. */
fun bearing(p1: LatLng, p2: LatLng): Double {
    val phi1 = p1.lat * DEG
    val phi2 = p2.lat * DEG
    val dLambda = (p2.lng - p1.lng) * DEG
    val y = sin(dLambda) * cos(phi2)
    val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
    return normalize_deg(atan2(y, x) / DEG)
}

/** Điểm cách p distM mét theo hướng bearingDeg (đường tròn lớn). */
fun destination_point(p: LatLng, bearingDeg: Double, distM: Double): LatLng {
    val delta = distM / EARTH_RADIUS_M
    val theta = bearingDeg * DEG
    val phi1 = p.lat * DEG
    val lambda1 = p.lng * DEG
    val sinPhi2 = sin(phi1) * cos(delta) + cos(phi1) * sin(delta) * cos(theta)
    val phi2 = asin(min(1.0, max(-1.0, sinPhi2)))
    val lambda2 = lambda1 + atan2(sin(theta) * sin(delta) * cos(phi1), cos(delta) - sin(phi1) * sinPhi2)
    return LatLng(phi2 / DEG, wrapLng(lambda2 / DEG))
}

/** Di chuyển từ `from` về phía `to` một khoảng distM. distM >= khoảng cách thì trả về `to`. */
fun move_toward(from: LatLng, to: LatLng, distM: Double): LatLng {
    val total = haversine_distance(from, to)
    if (distM >= total) return LatLng(to.lat, to.lng)
    if (!(distM > 0)) return LatLng(from.lat, from.lng)
    return destination_point(from, bearing(from, to), distM)
}

/** Phần dư kiểu JS (%): cùng dấu với số bị chia. Kotlin `%` trên Double cũng vậy. */
private fun jsMod(a: Double, b: Double) = a % b

/** Đưa góc về [0,360). Giá trị không hữu hạn trả về NaN. */
fun normalize_deg(d: Double): Double {
    if (!d.isFinite()) return Double.NaN
    val r = jsMod(jsMod(d, 360.0) + 360, 360.0)
    return if (r >= 360) 0.0 else r
}

/** Hiệu góc có dấu b - a, nhỏ nhất, thuộc (-180, 180]. */
fun angle_diff(a: Double, b: Double): Double {
    var d = normalize_deg(b - a)
    if (d > 180) d -= 360
    return d
}

/**
 * Vị trí mục tiêu so với hướng người dùng đang nhìn.
 * |rel| <= 45 -> front; 45 < rel <= 135 -> right; -135 <= rel < -45 -> left; còn lại -> back.
 */
fun bearing_to_direction(user_heading: Double, target_bearing: Double): RelDir {
    val rel = angle_diff(user_heading, target_bearing)
    if (abs(rel) <= 45) return RelDir.FRONT
    if (rel > 45 && rel <= 135) return RelDir.RIGHT
    if (rel >= -135 && rel < -45) return RelDir.LEFT
    return RelDir.BACK
}

/**
 * Chỉ số 8 hướng la bàn (0 = Bắc, 1 = Đông Bắc, ... 7 = Tây Bắc), mỗi hướng 45 độ quanh tâm.
 * Bản TS trả nhãn tiếng Việt (compass_label); ở native nhãn thuộc về i18n.
 */
fun compass_index(bearingDeg: Double): Int {
    val d = normalize_deg(bearingDeg)
    return (floor((d + 22.5) / 45).toInt()) % 8
}

private fun wrapLng(lng: Double): Double = jsMod(jsMod(lng + 180, 360.0) + 360, 360.0) - 180

private fun clamp(x: Double, lo: Double, hi: Double) = min(hi, max(lo, x))

/**
 * Lọc jitter GPS. Trả về null nếu mẫu bị loại. Xem mô tả đầy đủ ở src/geo.ts (smooth_position).
 */
fun smooth_position(raw_fix: RawFix, prev: SmoothedFix?, cfg: GpsConfig = Config.gps): SmoothedFix? {
    if (!raw_fix.lat.isFinite() || !raw_fix.lng.isFinite()) return null
    if (!raw_fix.accuracy.isFinite() || raw_fix.accuracy > cfg.maxAccuracyM) return null

    if (prev == null) {
        val speed = raw_fix.speed
        val heading = raw_fix.heading
        return SmoothedFix(
            lat = raw_fix.lat,
            lng = raw_fix.lng,
            accuracy = raw_fix.accuracy,
            timestamp = raw_fix.timestamp,
            speedMps = if (speed != null && speed.isFinite() && speed >= 0) speed else 0.0,
            headingDeg = if (heading != null && heading.isFinite()) normalize_deg(heading) else null,
        )
    }

    val dt = (raw_fix.timestamp - prev.timestamp) / 1000.0
    if (!(dt > 0)) return null

    val rawPos = LatLng(raw_fix.lat, raw_fix.lng)
    val implied = haversine_distance(prev.pos(), rawPos) / dt
    if (!(implied <= cfg.maxSpeedMps)) return null

    val alpha = clamp(
        cfg.smoothingAlpha * (prev.accuracy / max(raw_fix.accuracy, 1.0)),
        cfg.smoothingAlphaMin,
        cfg.smoothingAlphaMax,
    )
    val lat = prev.lat + alpha * (raw_fix.lat - prev.lat)
    val lng = wrapLng(prev.lng + alpha * wrapLng(raw_fix.lng - prev.lng))
    val newPos = LatLng(lat, lng)

    val moved = haversine_distance(prev.pos(), newPos)
    val instSpeed = moved / dt
    val speedMps = prev.speedMps + cfg.speedAlpha * (instSpeed - prev.speedMps)

    // Cổng hướng dùng quãng đường thô (prev -> raw), hướng lấy từ hai vị trí đã làm mượt (xem geo.ts).
    val observedM = haversine_distance(prev.pos(), rawPos)
    val headingDeg = if (observedM >= cfg.minMoveForHeadingM) bearing(prev.pos(), newPos) else prev.headingDeg

    val blend = alpha * raw_fix.accuracy + (1 - alpha) * prev.accuracy
    val accuracy = min(raw_fix.accuracy, blend)

    return SmoothedFix(lat, lng, accuracy, raw_fix.timestamp, speedMps, headingDeg)
}
