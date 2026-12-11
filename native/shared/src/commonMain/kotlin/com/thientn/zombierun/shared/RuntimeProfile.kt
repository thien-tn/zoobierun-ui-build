package com.thientn.zombierun.shared

/**
 * Thông số pin theo loại thiết bị (iPhone / Apple Watch). Port từ native/runtime RuntimeProfile, thêm các trường riêng
 * của Apple. Logic phiên dùng chung (parity với core); chỉ các giới hạn chờ và cách giữ GPS khi tự tạm dừng khác nhau.
 *
 * Đồng hồ (bài học 3 của bản Wear OS: đồng hồ KHÔNG dùng lại chính sách GPS của điện thoại): pin nhỏ, GNSS là khoản tốn
 * nhất, nên
 * - chờ GPS (ARMING) tối đa 3 phút thay vì 10 (bấm Bắt đầu trong nhà rồi quên),
 * - tự tạm dừng: CoreMotion xác nhận đứng yên → STILL_LOW như điện thoại; chưa xác nhận thì sau [autoPauseProbeAfterMs]
 *   màn hình tắt chuyển sang PROBE (GNSS dò mỗi 15 s) thay vì giữ GNSS 1 s, và kết thúc phiên sau 10 phút thay vì 20,
 * - tạm dừng tay tối đa 30 phút (GPS đã ở chế độ thấp, nhưng phiên treo vẫn giữ HKWorkoutSession và cảm biến),
 * - radar: nhịp rung ngắn thay cho tiếng bíp ([radarHaptic]).
 */
data class RuntimeProfile(
    val name: String,
    val armingMaxMs: Long,
    val autoPauseMaxMs: Long,
    val userPauseMaxMs: Long,
    /** < 0: không dùng PROBE (điện thoại: CoreMotion → STILL_LOW là đủ). */
    val autoPauseProbeAfterMs: Long,
    /** true = radar (bíp Geiger) phát bằng FeedbackPort.vibratePattern(RADAR_HAPTIC) thay vì beep("radar"). */
    val radarHaptic: Boolean,
) {
    /** Hồ sơ đồng hồ? */
    val isWatch: Boolean get() = autoPauseProbeAfterMs >= 0

    companion object {
        val PHONE = RuntimeProfile(
            name = "phone",
            armingMaxMs = 10 * 60_000L,
            autoPauseMaxMs = 20 * 60_000L,
            userPauseMaxMs = 45 * 60_000L,
            autoPauseProbeAfterMs = -1L,
            radarHaptic = false,
        )
        val WATCH = RuntimeProfile(
            name = "watch",
            armingMaxMs = 3 * 60_000L,
            autoPauseMaxMs = 10 * 60_000L,
            userPauseMaxMs = 30 * 60_000L,
            autoPauseProbeAfterMs = 60_000L,
            radarHaptic = true,
        )

        /** Nhịp rung "tick" của radar trên đồng hồ. */
        val RADAR_HAPTIC: List<Long> = listOf(15L)
    }
}
