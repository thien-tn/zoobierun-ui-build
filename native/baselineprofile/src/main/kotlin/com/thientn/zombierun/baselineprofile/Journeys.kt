package com.thientn.zombierun.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

/**
 * Hành trình người dùng quan trọng dùng chung cho BaselineProfileGenerator và StartupBenchmark. Điều khiển app bằng
 * UiAutomator theo chữ trên nút (tiếng Việt hoặc tiếng Anh: máy ảo CI mặc định en-US, app lấy ngôn ngữ theo máy), như
 * native/tools/screens.py. Không cần mã riêng trong app (bản release không đổi): onboarding được "Bỏ qua" bằng giao diện.
 */
const val PACKAGE = "com.thientn.zombierun"

private const val WAIT_MS = 5_000L

/** Khớp nguyên văn một trong các chữ (VI / EN). */
private fun text(vararg labels: String): BySelector =
    By.text(Pattern.compile(labels.joinToString("|", "^(", ")$") { Pattern.quote(it) }))

private val SKIP = text("Bỏ qua", "Skip")
// Trang chủ / Cài đặt kiểu mới: nút biểu tượng, tìm theo mô tả (content-desc).
private fun desc(vararg labels: String): BySelector =
    By.desc(Pattern.compile(labels.joinToString("|", "^(", ")$") { Pattern.quote(it) }))

private val SETTINGS = desc("Cài đặt", "Settings")
private val HISTORY = desc("Lịch sử", "History")
private val CLOSE = text("Đóng", "Close")
private val BACK = desc("Quay lại", "Back")
private val MOCK = text("Giả lập", "Simulation")
private val START = text("BẮT ĐẦU", "START")
private val START_NOW = text("Bắt đầu ngay", "Start now")
private val END = text("Kết thúc", "End")
private val END_CONFIRM = text("Kết thúc phiên chạy?", "End this run?")
private val HOME = text("Trang chính", "Home")
private val RESUME_NO = text("Bỏ phiên này", "Discard")

/** Quyền runtime cấp sẵn (shell có GRANT_RUNTIME_PERMISSIONS) để hộp thoại hệ thống không chen vào hành trình. */
fun MacrobenchmarkScope.grantPermissions() {
    for (p in listOf("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "POST_NOTIFICATIONS", "ACTIVITY_RECOGNITION")) {
        device.executeShellCommand("pm grant $packageName android.permission.$p")
    }
}

private fun UiDevice.find(sel: BySelector, timeoutMs: Long = WAIT_MS): UiObject2? = wait(Until.findObject(sel), timeoutMs)

/** Tìm [sel], cuộn xuống (vuốt lên) tối đa vài lần nếu chưa thấy. */
private fun UiDevice.findScrolling(sel: BySelector): UiObject2? {
    repeat(5) {
        find(sel, 1_500)?.let { return it }
        swipe(displayWidth / 2, displayHeight * 3 / 4, displayWidth / 2, displayHeight / 4, 20)
        waitForIdle()
    }
    return find(sel, 1_000)
}

private fun UiDevice.tap(sel: BySelector, scroll: Boolean = false): Boolean {
    val o = (if (scroll) findScrolling(sel) else find(sel)) ?: return false
    o.click()
    waitForIdle()
    return true
}

/** Lần đầu mở app: onboarding (5 bước) → Bỏ qua. Đã qua rồi thì không làm gì. */
fun MacrobenchmarkScope.skipOnboardingIfShown() {
    device.find(SKIP, 2_000)?.let {
        it.click()
        device.waitForIdle()
    }
}

/** Home → Cài đặt (cuộn hết) → Quay lại → Lịch sử → Đóng. */
fun MacrobenchmarkScope.browseSettingsAndHistory() {
    if (device.tap(SETTINGS)) {
        device.findScrolling(BACK)?.click() ?: device.pressBack()
        device.waitForIdle()
    }
    if (device.tap(HISTORY)) {
        device.find(CLOSE)?.click() ?: device.pressBack()
        device.waitForIdle()
    }
}

/**
 * Ván Mock GPS (Giả lập): BẮT ĐẦU → chờ GPS giả (tự đếm ngược 3 s, hoặc bấm "Bắt đầu ngay") → màn hình chạy (bản đồ
 * MapLibre, thanh vật phẩm) vài giây → Kết thúc → xác nhận → Trang chính.
 */
fun MacrobenchmarkScope.mockRun() {
    // Phiên dở dang của lần lặp trước (tiến trình bị giết giữa ván): bỏ đi để Home như bình thường.
    device.find(RESUME_NO, 500)?.let { it.click(); device.waitForIdle() }
    device.tap(MOCK, scroll = true)
    if (!device.tap(START, scroll = true)) return
    // ARMING: Mock GPS có mẫu ngay nên tự đếm ngược; nếu chưa thì bấm "Bắt đầu ngay".
    if (device.find(END, 6_000) == null) device.tap(START_NOW)
    val end = device.find(END, 20_000) ?: return
    Thread.sleep(5_000) // vài khung hình bản đồ + vài nhịp mô phỏng
    end.click()
    val dialog = device.find(END_CONFIRM) ?: return
    // Nút xác nhận cùng chữ "Kết thúc" với nút trên màn hình chạy: chọn nút gần ngay dưới câu hỏi.
    val top = dialog.visibleBounds.bottom
    device.findObjects(END)
        .filter { it.visibleBounds.top >= top }
        .minByOrNull { it.visibleBounds.top - top }
        ?.click()
    device.waitForIdle()
    device.tap(HOME, scroll = true)
}
