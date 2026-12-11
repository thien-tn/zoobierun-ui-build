// Luồng chính trên iPhone (simulator, mock GPS): onboarding, chạy mock đầy đủ, cài đặt, lịch sử, vật phẩm, HUD.
import XCTest

final class FlowTests: ZRUITestCase {
    @MainActor
    func testOnboardingCanBeSkipped() {
        let app = launch(skipOnboarding: false)
        // Máy ảo đã chạy test khác có thể đã qua onboarding: chỉ bấm khi nút xuất hiện.
        let skip = app.el("onboarding.skip")
        if skip.waitForExistence(timeout: 6) {
            skip.tap()
        }
        expect(app, "home.start")
    }

    @MainActor
    func testMockRunFullFlow() {
        let app = launch()
        startMockRun(app)
        // Mock GPS: ARMING rất ngắn, tự đếm ngược ~4 s rồi vào màn chạy.
        // Nút Tạm dừng đã hiện trong lúc đếm ngược (core chỉ tạm dừng khi RUNNING): bấm lại tới khi có nút Tiếp tục.
        tap(app, "run.pause", timeout: 20)
        let resume = app.descendants(matching: .any)["run.resume"]
        var tries = 0
        while !resume.waitForExistence(timeout: 3) && tries < 5 {
            app.descendants(matching: .any)["run.pause"].tap()
            tries += 1
        }
        tap(app, "run.resume")
        tap(app, "run.end")
        tap(app, "end.confirm")
        expect(app, "results.share")
        tap(app, "results.done")
        expect(app, "home.start")
    }

    @MainActor
    func testArmingCanBeCancelled() {
        // Cảnh demo "arming" giữ ARMING (đồng hồ giả, không tự đếm ngược như phiên mock thật).
        let app = launch(demo: "arming")
        tap(app, "arming.cancel", timeout: 15)
        expect(app, "home.start")
    }

    @MainActor
    func testSettingsLanguageAndTheme() {
        let app = launch()
        tap(app, "home.settings")
        tap(app, "settings.lang.en")
        tap(app, "settings.lang.ja")
        tap(app, "settings.lang.vi")
        let mint = app.el("settings.theme.mint")
        if !mint.waitForExistence(timeout: 5) {
            app.swipeUp()
        }
        tap(app, "settings.theme.mint")
        tap(app, "settings.theme.neon")
    }

    @MainActor
    func testHistoryOpensFromHome() {
        let app = launch(demo: "home")
        tap(app, "home.history")
        expect(app, "history.list")
    }

    @MainActor
    func testItemsVisibleInRun() {
        let app = launch(demo: "run_items")
        for id in ["run.item.freeze", "run.item.decoy", "run.item.smite", "run.item.bomb"] {
            expect(app, id)
        }
        tap(app, "run.item.freeze")
        expect(app, "run.pause")
    }

    @MainActor
    func testHudToggle() {
        let app = launch(demo: "run_start")
        tap(app, "run.hud.toggle")
        tap(app, "run.hud.toggle")
        expect(app, "run.end")
    }

    @MainActor
    func testResultsDemo() {
        let app = launch(demo: "results")
        expect(app, "results.share")
        tap(app, "results.done")
        expect(app, "home.start")
    }
}
