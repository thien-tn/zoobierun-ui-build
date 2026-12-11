// Kiểm tra liên thông Kotlin/Native ↔ Swift: AppController (:shared) chạy trên cổng giả, phiên mock GPS
// start → đếm ngược → chạy → kết thúc phải ghi đúng 1 lần chạy vào lịch sử.
import XCTest
import ZombieCore

final class AppControllerSmokeTests: XCTestCase {
    private static let hanoi = LatLng(lat: 21.0285, lng: 105.8542)

    @MainActor
    func testMockRunCountdownFinishRecordsRun() {
        let ports = FakePorts()
        let ctl = AppController(platform: ports.platform())
        let listener = RecordingListener()
        let sub = ctl.addListener(l: listener)
        defer {
            sub.cancel()
            ctl.onTerminate()
        }
        XCTAssertTrue(ctl.view == nil || ctl.view?.phase == SessionPhase.idle)
        XCTAssertEqual(ctl.runs.count, 0)

        ctl.startSession(mock: true, mockStart: Self.hanoi)
        XCTAssertTrue(waitUntil(timeout: 3) { ctl.view?.phase == SessionPhase.arming }, "không vào ARMING")
        XCTAssertEqual(ctl.view?.mock, true)

        ctl.startCountdown()
        // Đếm ngược 3-2-1-GO (~1 s mỗi số) rồi RUNNING.
        XCTAssertTrue(waitUntil(timeout: 3) { ctl.countdown != nil || ctl.view?.phase == SessionPhase.running },
                      "không thấy đếm ngược")
        XCTAssertTrue(waitUntil(timeout: 10) { ctl.view?.phase == SessionPhase.running }, "không vào RUNNING")
        XCTAssertGreaterThan(listener.changes, 0, "AppListener.onStateChanged chưa được gọi")

        // Chạy thêm chút cho vòng tick 1 Hz.
        _ = waitUntil(timeout: 1.5) { false }
        ctl.finish()
        XCTAssertTrue(waitUntil(timeout: 3) { ctl.runs.count == 1 }, "runs = \(ctl.runs.count)")
        XCTAssertEqual(ctl.view?.phase, SessionPhase.ended)
        XCTAssertEqual(ctl.runs.first?.result, RunResult.aborted)
        XCTAssertEqual(ctl.runs.first?.mock, true)
        XCTAssertTrue(waitUntil(timeout: 2) { listener.events.contains { $0 is SessionEvent.RunEnd } },
                      "thiếu SessionEvent.RunEnd")
        XCTAssertGreaterThanOrEqual(ports.feedback.beeps.filter { $0 == "count" }.count, 1, "\(ports.feedback.beeps)")

        ctl.resetToIdle()
        XCTAssertTrue(waitUntil(timeout: 2) { ctl.view == nil || ctl.view?.phase == SessionPhase.idle })
        XCTAssertEqual(ctl.runs.count, 1)
    }

    /// Lịch sử nằm trong KV: controller mới trên cùng KV đọc lại được lần chạy.
    @MainActor
    func testRunsPersistAcrossControllers() {
        let ports = FakePorts()
        let first = AppController(platform: ports.platform())
        first.startSession(mock: true, mockStart: Self.hanoi)
        first.startCountdown()
        XCTAssertTrue(waitUntil(timeout: 10) { first.view?.phase == SessionPhase.running })
        first.finish()
        XCTAssertTrue(waitUntil(timeout: 3) { first.runs.count == 1 })
        first.resetToIdle()
        first.onTerminate()

        let second = AppController(platform: ports.platform())
        defer { second.onTerminate() }
        XCTAssertEqual(second.runs.count, 1)
        second.clearHistory()
        XCTAssertEqual(second.runs.count, 0)
    }

    @MainActor
    func testLanguageAndTheme() {
        let ports = FakePorts()
        let ctl = AppController(platform: ports.platform())
        defer { ctl.onTerminate() }
        ctl.setLanguage(lang: Lang.ja)
        XCTAssertEqual(ctl.prefs.lang, Lang.ja)
        ctl.setLanguage(lang: Lang.vi)
        XCTAssertEqual(ctl.prefs.lang, Lang.vi)
        ctl.setTheme(id: "mint")
        XCTAssertEqual(ctl.palette.id, "mint")
        XCTAssertFalse(ctl.itemName(k: ItemKind.freeze).isEmpty)
    }

    /// Mọi trạng thái demo dùng cho ảnh chụp màn hình (ScreenshotTests, -zr_demo) phải nạp được.
    @MainActor
    func testDemoScenariosLoad() {
        let names = ["home", "arming", "countdown", "run_start", "run_zombies", "run_items", "run_freeze",
                     "run_compact", "run_expanded", "end_confirm", "results", "history"]
        for name in names {
            let ports = FakePorts()
            let ctl = AppController(platform: ports.platform())
            XCTAssertTrue(ctl.loadDemo(name: name), "loadDemo(\(name))")
            ctl.onTerminate()
        }
        let ctl = AppController(platform: FakePorts().platform())
        XCTAssertFalse(ctl.loadDemo(name: "khong_ton_tai"))
        ctl.onTerminate()
    }
}
