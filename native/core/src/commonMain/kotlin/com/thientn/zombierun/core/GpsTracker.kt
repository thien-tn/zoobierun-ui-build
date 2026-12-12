// Nguồn vị trí: GPS thật (nền tảng tiêm vào qua LocationSource) hoặc Mock GPS. Cả hai đi qua cùng đường lọc
// smooth_position (W1). Port từ src/gps_tracker.ts.
// Khác TS: không có setInterval. Watchdog mất tín hiệu và bước Mock GPS chạy khi app gọi tick() mỗi giây
// (GpsMockConfig.fixIntervalMs = 1000 ms, cùng nhịp với watchdog 1 s của bản TS).
package com.thientn.zombierun.core

import kotlin.math.max

/** CONFIG.mock (src/config.ts). */
object GpsMockConfig {
    const val speedMps: Double = 3.0 // tốc độ chạy giả lập mặc định khi click bản đồ
    val speedOptionsMps: List<Double> = listOf(0.0, 1.5, 3.0, 4.5)
    const val fixIntervalMs: Long = 1_000
    const val accuracyM: Double = 5.0
}

enum class GpsStatus(val id: String) {
    IDLE("idle"),
    WAITING("waiting"), // đã xin quyền, chưa có mẫu hợp lệ
    OK("ok"),
    WEAK("weak"), // quá Config.gps.noFixWarnS giây không có mẫu hợp lệ
    DENIED("denied"),
    UNAVAILABLE("unavailable"),
    TIMEOUT("timeout"),
    UNSUPPORTED("unsupported"),
    MOCK("mock"),
}

/** Mã lỗi như GeolocationPositionError: 1 PERMISSION_DENIED, 2 POSITION_UNAVAILABLE, 3 TIMEOUT. */
enum class GpsErrorCode(val code: Int) {
    PERMISSION_DENIED(1),
    POSITION_UNAVAILABLE(2),
    TIMEOUT(3),
}

/** Tham số xin vị trí (enableHighAccuracy, timeout, maximumAge của watchPosition). */
data class LocationRequestSpec(val highAccuracy: Boolean, val timeoutMs: Long, val maximumAgeMs: Long)

/**
 * Nguồn vị trí của nền tảng (Android: Fused Location trong RunService). Giống navigator.geolocation.watchPosition:
 * gọi onFix cho mỗi mẫu thô, onError khi lỗi; trả Cancellable để dừng (clearWatch).
 */
fun interface LocationSource {
    fun watch(onFix: (RawFix) -> Unit, onError: (GpsErrorCode) -> Unit, spec: LocationRequestSpec): Cancellable
}

/**
 * onLog nhận các sự kiện như bản TS: {ev: "gps_status", status}, {ev: "gps_rejected", accuracy}, {ev: "gps_error", code}.
 * locationSource = null: thiết bị không có GPS → start_real() báo UNSUPPORTED.
 */
class GpsTracker(
    private val onFix: (SmoothedFix) -> Unit,
    private val now: () -> Long,
    /** Có thể đổi giữa các lần start_real (như navigator.geolocation). */
    var locationSource: LocationSource? = null,
    private val onStatus: ((GpsStatus) -> Unit)? = null,
    private val onLog: (Map<String, Any?>) -> Unit = {},
    /** Vị trí vừa được ĐẶT LẠI theo một mẫu tốt (bước nhảy không phải quãng đường chạy); gọi ngay trước onFix. */
    private val onReseed: (() -> Unit)? = null,
    /** Xem GpsConfig.firstFixAccuracyM; 0 = hành vi bản web (test đối chiếu với TS). */
    firstFixAccuracyM: Double = Config.gps.firstFixAccuracyM,
) {
    private var prev: SmoothedFix? = null
    private var status: GpsStatus = GpsStatus.IDLE
    private var watch: Cancellable? = null
    private var watchdog = false
    private var mockTimer = false
    private var mockPos: LatLng? = null
    private var mockTarget: LatLng? = null
    private var mockSpeed: Double = GpsMockConfig.speedMps
    private var mockHeading: Double? = null
    private var lastGoodAt: Long = 0
    private var rejectedCount = 0
    private var rawAccuracy: Double? = null
    // Tốc độ Doppler do hệ điều hành báo (RawFix.speed) của mẫu thô gần nhất, nếu hợp lệ; lúc nhận (now()).
    private var reportedSpeed: Double? = null
    private var reportedAt: Long = 0
    private val relaxedCfg = Config.gps.copy(maxAccuracyM = Config.gps.relaxedAccuracyM)
    private val firstCfg: GpsConfig? =
        if (firstFixAccuracyM > Config.gps.maxAccuracyM) Config.gps.copy(maxAccuracyM = firstFixAccuracyM) else null

    private fun setStatus(s: GpsStatus) {
        if (s == status) return
        status = s
        onLog(linkedMapOf("ev" to "gps_status", "status" to s.id))
        onStatus?.invoke(s)
    }

    /** Đưa một mẫu thô vào đường lọc (dùng cho Mock GPS, nguồn nền tảng và test). */
    fun feed_raw(raw: RawFix): SmoothedFix? {
        rawAccuracy = if (raw.accuracy.isFinite()) raw.accuracy else rawAccuracy
        note_reported_speed(raw)
        // Lâu không có mẫu đạt chuẩn → nới ngưỡng accuracy (EMA đã tự giảm trọng số mẫu kém)
        val real = status != GpsStatus.MOCK
        val relaxed = real && now() - lastGoodAt > Config.gps.relaxAfterS * 1000
        val before = prev
        var out = when {
            // Chưa có vị trí nào, hoặc vị trí đang giữ vẫn là mẫu yếu: nhận cả mẫu hơi yếu (không chờ relaxAfterS) để
            // vào ván nhanh và vị trí vẫn được cập nhật trong lúc chờ mẫu tốt.
            real && firstCfg != null && (before == null || before.accuracy > Config.gps.maxAccuracyM) ->
                smooth_position(raw, before, firstCfg)
            else -> smooth_position(raw, before, if (relaxed) relaxedCfg else Config.gps)
        }
        // Vị trí đang giữ là mẫu yếu (sai số > maxAccuracyM), nay có mẫu tốt nằm trong vùng sai số của nó: đặt lại
        // theo mẫu tốt thay vì làm mượt (cổng tốc độ sẽ loại bước nhảy này và giữ vị trí sai hàng chục giây).
        if (real && firstCfg != null && before != null && before.accuracy > Config.gps.maxAccuracyM &&
            raw.accuracy.isFinite() && raw.accuracy <= Config.gps.maxAccuracyM && raw.timestamp > before.timestamp &&
            haversine_distance(before.pos(), LatLng(raw.lat, raw.lng)) <= before.accuracy + raw.accuracy
        ) {
            val seeded = smooth_position(raw, null, Config.gps)
            if (seeded != null) {
                out = seeded
                onLog(linkedMapOf("ev" to "gps_reseed", "accuracy" to js_round(raw.accuracy)))
                onReseed?.invoke()
            }
        }
        if (out == null) {
            rejectedCount++
            onLog(linkedMapOf("ev" to "gps_rejected", "accuracy" to js_round(raw.accuracy)))
            if (status == GpsStatus.WAITING) setStatus(GpsStatus.WEAK) // có tín hiệu nhưng kém: cho UI biết ngay
            else onStatus?.invoke(status)
            return null
        }
        prev = out
        lastGoodAt = now()
        if (status != GpsStatus.MOCK) setStatus(GpsStatus.OK)
        onFix(out)
        return out
    }

    /**
     * Ghi tốc độ Doppler của mẫu thô (kể cả mẫu bị smooth_position loại: Doppler không phụ thuộc sai số vị trí). Chỉ
     * nhận khi mẫu đủ chính xác (≤ maxAccuracyM) và tốc độ hợp lý (0..maxSpeedMps); mẫu không có tốc độ xoá giá trị cũ.
     */
    private fun note_reported_speed(raw: RawFix) {
        val sp = raw.speed
        val ok = sp != null && sp.isFinite() && sp >= 0 && sp <= Config.gps.maxSpeedMps &&
            raw.accuracy.isFinite() && raw.accuracy <= Config.gps.maxAccuracyM
        reportedSpeed = if (ok) sp else null
        if (ok) reportedAt = now()
    }

    /** Tốc độ Doppler (m/s) của mẫu thô gần nhất nếu hợp lệ và nhận trong vòng [maxAgeMs]; null nếu không có / cũ. */
    fun reported_speed(maxAgeMs: Long): Double? {
        val sp = reportedSpeed ?: return null
        return if (now() - reportedAt <= maxAgeMs) sp else null
    }

    private fun clearAll() {
        watch?.cancel()
        watch = null
        watchdog = false
        mockTimer = false
        reportedSpeed = null
    }

    fun start_real() {
        clearAll()
        prev = null
        rawAccuracy = null
        val src = locationSource
        if (src == null) {
            setStatus(GpsStatus.UNSUPPORTED)
            return
        }
        setStatus(GpsStatus.WAITING)
        lastGoodAt = now()
        var handle: Cancellable? = null
        var active = true
        handle = src.watch(
            { raw -> if (active) feed_raw(raw) },
            { err ->
                if (active) {
                    val s = when (err) {
                        GpsErrorCode.PERMISSION_DENIED -> GpsStatus.DENIED
                        GpsErrorCode.TIMEOUT -> GpsStatus.TIMEOUT
                        GpsErrorCode.POSITION_UNAVAILABLE -> GpsStatus.UNAVAILABLE
                    }
                    onLog(linkedMapOf("ev" to "gps_error", "code" to err.code))
                    setStatus(s)
                    if (s == GpsStatus.DENIED) clearAll()
                }
            },
            LocationRequestSpec(highAccuracy = true, timeoutMs = Config.gps.timeoutMs, maximumAgeMs = Config.gps.maximumAgeMs),
        )
        // Mẫu đến sau khi đã dừng (clearWatch) bị bỏ qua
        watch = Cancellable {
            active = false
            handle.cancel()
        }
        // Theo dõi mất tín hiệu lâu (nguồn có thể im lặng không báo lỗi): xem tick()
        watchdog = true
    }

    /**
     * Gọi mỗi giây (thay setInterval 1 s của TS): watchdog GPS thật, hoặc một bước Mock GPS.
     * nowMs mặc định là đồng hồ đã tiêm.
     */
    fun tick(nowMs: Long = now()) {
        if (watchdog) {
            if ((status == GpsStatus.OK || status == GpsStatus.WAITING) && nowMs - lastGoodAt > Config.gps.noFixWarnS * 1000) {
                setStatus(GpsStatus.WEAK)
            }
        }
        if (mockTimer) mockStep(nowMs)
    }

    private fun mockStep(nowMs: Long) {
        var pos = mockPos ?: return
        val dt = GpsMockConfig.fixIntervalMs / 1000.0
        val target = mockTarget
        if (target != null && mockSpeed > 0) {
            val d = haversine_distance(pos, target)
            if (d > 0.5) mockHeading = bearing(pos, target)
            pos = move_toward(pos, target, mockSpeed * dt)
            mockPos = pos
            if (haversine_distance(pos, target) < 0.5) mockTarget = null
        }
        feed_raw(RawFix(lat = pos.lat, lng = pos.lng, accuracy = GpsMockConfig.accuracyM, timestamp = nowMs, heading = mockHeading, speed = null))
    }

    fun start_mock(start: LatLng) {
        clearAll()
        prev = null
        mockPos = start.copy()
        mockTarget = null
        setStatus(GpsStatus.MOCK)
        mockStep(now())
        mockTimer = true
    }

    /** Mock: đặt đích, mock sẽ chạy tới đó với tốc độ hiện tại. */
    fun mock_move_to(target: LatLng) {
        mockTarget = target.copy()
    }

    fun mock_set_speed(mps: Double) {
        mockSpeed = max(0.0, mps)
    }

    fun stop() {
        clearAll()
        setStatus(GpsStatus.IDLE)
    }

    fun last(): SmoothedFix? = prev
    fun status(): GpsStatus = status
    fun rejected(): Int = rejectedCount

    /** Độ chính xác của mẫu thô gần nhất (kể cả mẫu bị loại), null nếu chưa có. */
    fun raw_accuracy(): Double? = rawAccuracy
}
