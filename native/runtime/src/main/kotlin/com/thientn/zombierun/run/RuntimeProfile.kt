package com.thientn.zombierun.run

import android.content.Context
import android.content.pm.PackageManager

/**
 * Thông số pin của :runtime theo loại thiết bị (điện thoại / đồng hồ). Logic phiên dùng chung (parity với core); chỉ các
 * giới hạn chờ và cách giữ GPS khi tự tạm dừng khác nhau.
 *
 * Đồng hồ: pin nhỏ, GNSS là khoản tốn nhất và không có Activity Recognition (không biết người dùng đứng yên), nên
 * - chờ GPS (ARMING) tối đa 3 phút thay vì 10 (bấm Bắt đầu trong nhà rồi quên),
 * - tự tạm dừng: sau [autoPauseProbeAfterMs] màn hình tắt thì chuyển sang PROBE (GNSS dò mỗi 15 s) thay vì giữ GNSS 1 s,
 *   và kết thúc phiên sau 10 phút thay vì 20,
 * - tạm dừng tay tối đa 30 phút (GPS đã ở chế độ thấp, nhưng phiên treo vẫn giữ dịch vụ và cảm biến).
 */
data class RuntimeProfile(
    val name: String,
    val armingMaxMs: Long,
    val autoPauseMaxMs: Long,
    val userPauseMaxMs: Long,
    /** < 0: không dùng PROBE (điện thoại có Activity Recognition → STILL_LOW). */
    val autoPauseProbeAfterMs: Long,
) {
    companion object {
        val PHONE = RuntimeProfile(
            name = "phone",
            armingMaxMs = 10 * 60_000L,
            autoPauseMaxMs = 20 * 60_000L,
            userPauseMaxMs = 45 * 60_000L,
            autoPauseProbeAfterMs = -1L,
        )
        val WATCH = RuntimeProfile(
            name = "watch",
            armingMaxMs = 3 * 60_000L,
            autoPauseMaxMs = 10 * 60_000L,
            userPauseMaxMs = 30 * 60_000L,
            autoPauseProbeAfterMs = 60_000L,
        )

        fun detect(context: Context): RuntimeProfile =
            if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH)) WATCH else PHONE
    }
}
