// Port nguyên văn từ native/runtime/.../run/LocationPolicy.kt (không phụ thuộc Android). Ý nghĩa trên iOS/watchOS:
// bảng LocationMode → CLLocationManager ở BRIEF / README; nowMs là Clocks.monotonicMs().
package com.thientn.zombierun.shared

import com.thientn.zombierun.core.PauseReason
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.SessionView

/**
 * Chế độ xin vị trí của LocationEngine (CoreLocation trên iOS/watchOS; kế hoạch pin, xem native/shared/README.md).
 *
 * - [REALTIME]: HIGH_ACCURACY 1 s, giao ngay. Zombie gần (≤ [LocationPolicy.NEAR_M]), sắp có zombie xuất hiện,
 *   đang ARMING hoặc màn hình đang bật (bản đồ phải mượt).
 * - [BATCHED]: HIGH_ACCURACY 1 s nhưng gom mẫu, giao tối đa mỗi [BATCH_DELAY_MS] (chip GNSS giữ mẫu, CPU ngủ giữa
 *   các lần giao). Mọi zombie ở xa (> [LocationPolicy.FAR_M]) và màn hình tắt.
 * - [PAUSED_LOW]: BALANCED_POWER 5 s (không bật GNSS). Người dùng tự tạm dừng: tiếp tục bằng tay, mẫu thô vẫn đưa vào
 *   core (chấm trên bản đồ, quãng đường không cộng khi PAUSED).
 * - [PROBE]: HIGH_ACCURACY nhưng 15 s một mẫu (GNSS được tắt giữa các lần dò). Chỉ trên đồng hồ (khi CoreMotion chưa
 *   xác nhận đứng yên): tự tạm dừng lâu, màn hình tắt, không có zombie gần. Mẫu vẫn đưa vào core nên core tự tiếp tục khi
 *   người dùng chạy lại (trễ tối đa vài mẫu), rồi chính sách quay về BATCHED / REALTIME.
 * - [STILL_LOW]: BALANCED_POWER 5 s, KHÔNG đưa mẫu vào core. Tự tạm dừng (auto-pause) và CoreMotion (CMMotionActivity) xác nhận
 *   đứng yên, màn hình tắt. Mẫu Wi-Fi/cell nhảy 20-50 m có thể làm core tự tiếp tục sai (check_auto_resume dựa vào tốc
 *   độ làm mượt), nên giữ mẫu lại; khi AR báo đi/chạy (hoặc mẫu thô có tốc độ rõ ràng) thì quay về HIGH_ACCURACY và
 *   core tự tiếp tục bằng mẫu GNSS thật.
 */
enum class LocationMode(val intervalMs: Long, val maxDelayMs: Long, val highAccuracy: Boolean, val forwardFixes: Boolean) {
    REALTIME(1_000, 0, true, true),
    BATCHED(1_000, BATCH_DELAY_MS, true, true),
    PAUSED_LOW(5_000, 0, false, true),
    PROBE(15_000, 0, true, true),
    STILL_LOW(5_000, 0, false, false),
    ;

    /** Khoảng lâu nhất bình thường giữa hai lần giao mẫu. */
    val deliveryGapMs: Long get() = maxOf(intervalMs, maxDelayMs)
}

/** Giao mẫu gom tối đa mỗi 4 s: CPU thức ~0,25 lần/s thay vì 1 lần/s, độ trễ cảnh báo zombie xa ≤ 4 s. */
const val BATCH_DELAY_MS: Long = 4_000

/**
 * Chọn [LocationMode] từ SessionView, có trễ (hysteresis) để không xin lại vị trí liên tục:
 * - vào REALTIME ngay khi có lý do (zombie ≤ 150 m, có PendingSpawn, màn hình bật, ARMING);
 * - từ REALTIME sang BATCHED chỉ khi mọi zombie > 300 m, không có PendingSpawn, màn hình tắt, liên tục ≥ 10 s;
 *   trong dải 150-300 m giữ nguyên chế độ hiện tại;
 * - chế độ thấp (PAUSED_LOW / STILL_LOW) vào/ra ngay theo pha (pha đổi hiếm và do người dùng / core quyết định).
 * Thuần Kotlin, gọi trên main thread. nowMs là Clocks.monotonicMs().
 */
class LocationPolicy(
    /** Tự tạm dừng liên tục bao lâu (màn hình tắt) thì chuyển sang PROBE; < 0 = không dùng (điện thoại). */
    private val probeAfterMs: Long = -1L,
) {
    var mode: LocationMode = LocationMode.REALTIME
        private set
    private var batchEligibleSince: Long = -1
    private var autoPausedSince: Long = -1

    fun reset() {
        mode = LocationMode.REALTIME
        batchEligibleSince = -1
        autoPausedSince = -1
    }

    fun evaluate(v: SessionView, screenOn: Boolean, deviceStill: Boolean, nowMs: Long): LocationMode {
        val autoPaused = v.phase == SessionPhase.PAUSED && v.pauseReason == PauseReason.AUTO
        if (!autoPaused) autoPausedSince = -1 else if (autoPausedSince < 0) autoPausedSince = nowMs
        val next = when (v.phase) {
            SessionPhase.RUNNING -> threatMode(v, screenOn, nowMs)
            SessionPhase.PAUSED -> when {
                v.pauseReason == PauseReason.USER -> LocationMode.PAUSED_LOW
                deviceStill && !screenOn -> LocationMode.STILL_LOW
                probeEligible(v, screenOn, nowMs) -> LocationMode.PROBE
                // Tự tạm dừng nhưng chưa chắc đứng yên: giữ GNSS để core tự tiếp tục khi chạy lại.
                else -> threatMode(v, screenOn, nowMs)
            }
            else -> LocationMode.REALTIME
        }
        // Đồng hồ chờ BATCHED chỉ sống khi đang REALTIME và đủ điều kiện liên tục.
        if (next != LocationMode.REALTIME) batchEligibleSince = -1
        mode = next
        return next
    }

    /** Đồng hồ: tự tạm dừng ≥ probeAfterMs, màn hình tắt, không zombie gần / sắp xuất hiện. */
    private fun probeEligible(v: SessionView, screenOn: Boolean, nowMs: Long): Boolean {
        if (probeAfterMs < 0 || screenOn || autoPausedSince < 0) return false
        if (nowMs - autoPausedSince < probeAfterMs) return false
        val d = v.nearest?.distanceM
        return v.pending.isEmpty() && (d == null || d > NEAR_M)
    }

    private fun threatMode(v: SessionView, screenOn: Boolean, nowMs: Long): LocationMode {
        val d = v.nearest?.distanceM
        val urgent = screenOn || v.pending.isNotEmpty() || (d != null && d <= NEAR_M)
        if (urgent) {
            batchEligibleSince = -1
            return LocationMode.REALTIME
        }
        val far = d == null || d > FAR_M
        val cur = mode
        if (!far) {
            batchEligibleSince = -1
            // Dải trễ 150-300 m: giữ chế độ đang chạy (từ chế độ thấp thì lên REALTIME cho chắc).
            return if (cur == LocationMode.BATCHED) LocationMode.BATCHED else LocationMode.REALTIME
        }
        if (cur == LocationMode.BATCHED) return LocationMode.BATCHED
        if (cur != LocationMode.REALTIME) return LocationMode.BATCHED // từ PAUSED_LOW / STILL_LOW: không có gì gần
        if (batchEligibleSince < 0) batchEligibleSince = nowMs
        return if (nowMs - batchEligibleSince >= BATCH_ENTER_DWELL_MS) LocationMode.BATCHED else LocationMode.REALTIME
    }

    companion object {
        const val NEAR_M = 150.0
        const val FAR_M = 300.0
        const val BATCH_ENTER_DWELL_MS = 10_000L
    }
}
