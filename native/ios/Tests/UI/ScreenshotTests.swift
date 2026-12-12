// Chụp màn hình từng trạng thái demo (-zr_demo <tên>) để xem trên CI. Ảnh gắn vào .xcresult (giữ lại cả khi pass);
// native/ios/scripts/export_screens.sh xuất ra PNG và in base64 vào log.
// CI chỉ chạy lớp này khi bật "screens" (workflow_dispatch) hoặc commit có "[screens]".
import XCTest

final class ScreenshotTests: ZRUITestCase {
    static let demos = ["home", "arming", "countdown", "run_start", "run_zombies", "run_items", "run_freeze",
                        "run_compact", "run_expanded", "end_confirm", "results", "history"]

    @MainActor
    func testCaptureDemoScreens() {
        continueAfterFailure = true
        for name in Self.demos {
            let app = launch(demo: name, skipOnboarding: true, lang: "vi")
            // Chờ bản đồ / animation ổn định (tile bản đồ tải qua mạng).
            _ = app.wait(for: .runningForeground, timeout: 10)
            Thread.sleep(forTimeInterval: name.hasPrefix("run") ? 4 : 2)
            shoot(name)
            app.terminate()
        }
    }

    /// Các màn không có cảnh demo riêng: hướng dẫn 5 bước, ví EXP, cài đặt, chọn giọng, tạm dừng.
    @MainActor
    func testCaptureFlowScreens() {
        continueAfterFailure = true

        var app = launch(skipOnboarding: false, lang: "vi", extra: ["-zr_onboarding", "YES"])
        if app.el("onboarding.next").waitForExistence(timeout: 10) {
            for i in 1...5 {
                Thread.sleep(forTimeInterval: 1)
                shoot("onboarding_\(i)")
                if i < 5 { app.el("onboarding.next").tap() }
            }
        }
        app.terminate()

        app = launch(demo: "home", skipOnboarding: true, lang: "vi")
        if app.el("home.wallet").waitForExistence(timeout: 10) {
            app.el("home.wallet").tap()
            Thread.sleep(forTimeInterval: 1.5)
            shoot("home_wallet")
            if app.el("wallet.close").waitForExistence(timeout: 3) { app.el("wallet.close").tap() }
            Thread.sleep(forTimeInterval: 1)
        }
        if app.el("home.settings").waitForExistence(timeout: 5) {
            app.el("home.settings").tap()
            Thread.sleep(forTimeInterval: 1.5)
            shoot("settings")
            if app.el("settings.voices").waitForExistence(timeout: 3) {
                app.el("settings.voices").tap()
                Thread.sleep(forTimeInterval: 1.5)
                shoot("settings_voices")
            }
        }
        app.terminate()

        app = launch(demo: "home", skipOnboarding: true, lang: "vi")
        if app.el("home.settings").waitForExistence(timeout: 10) {
            app.el("home.settings").tap()
            Thread.sleep(forTimeInterval: 1)
            app.swipeUp()
            Thread.sleep(forTimeInterval: 1.5)
            shoot("settings_bottom")
        }
        app.terminate()

        app = launch(demo: "run_start", skipOnboarding: true, lang: "vi")
        if app.el("run.pause").waitForExistence(timeout: 15) {
            Thread.sleep(forTimeInterval: 3)
            app.el("run.pause").tap()
            if app.el("run.resume").waitForExistence(timeout: 5) {
                Thread.sleep(forTimeInterval: 1)
                shoot("run_paused")
            }
        }
        app.terminate()
    }

    @MainActor
    private func shoot(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
