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
            let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
            shot.name = name
            shot.lifetime = .keepAlways
            add(shot)
            app.terminate()
        }
    }
}
