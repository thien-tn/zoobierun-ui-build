// Tiện ích chung cho XCUITest: mở app với tham số launch (chỉ có hiệu lực ở bản Debug) và tìm phần tử theo
// accessibility identifier (BRIEF: home.start, run.pause, ...), không phụ thuộc loại phần tử hay chữ hiển thị.
import XCTest

extension XCUIApplication {
    /// Phần tử bất kỳ có identifier `id`.
    func el(_ id: String) -> XCUIElement {
        descendants(matching: .any).matching(identifier: id).firstMatch
    }
}

class ZRUITestCase: XCTestCase {
    override func setUpWithError() throws {
        try super.setUpWithError()
        // Luồng UI: dừng ở bước hỏng đầu tiên (ScreenshotTests tự bật lại để chụp đủ ảnh).
        continueAfterFailure = false
    }

    /// Mở app. `demo` = tên trạng thái demo (DemoScenarios), nil = trạng thái thật.
    @MainActor
    func launch(demo: String? = nil, skipOnboarding: Bool = true, lang: String = "vi",
                theme: String? = nil, extra: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        // -zr_roads stub: Overpass giả (không phụ thuộc mạng); app chỉ vào ván khi đã tải được dữ liệu đường.
        var args: [String] = ["-zr_lang", lang, "-zr_roads", "stub"]
        if skipOnboarding { args += ["-zr_skip_onboarding", "YES"] }
        if let demo { args += ["-zr_demo", demo] }
        if let theme { args += ["-zr_theme", theme] }
        app.launchArguments = args + extra
        // Hộp thoại quyền (vị trí, thông báo, chuyển động): chấp nhận để luồng test chạy tiếp.
        _ = addUIInterruptionMonitor(withDescription: "system alerts") { alert in
            for label in ["Allow While Using App", "Allow Once", "Allow", "OK",
                          "Cho phép khi dùng ứng dụng", "Cho phép một lần", "Cho phép"] {
                let b = alert.buttons[label]
                if b.exists {
                    b.tap()
                    return true
                }
            }
            return false
        }
        app.launch()
        return app
    }

    /// Chờ phần tử xuất hiện rồi bấm; báo lỗi rõ ràng kèm cây phần tử khi không thấy.
    @MainActor
    func tap(_ app: XCUIApplication, _ id: String, timeout: TimeInterval = 10,
             file: StaticString = #filePath, line: UInt = #line) {
        let e = app.el(id)
        guard e.waitForExistence(timeout: timeout) else {
            XCTFail("không thấy '\(id)'\n\(app.debugDescription)", file: file, line: line)
            return
        }
        e.tap()
    }

    @MainActor
    func expect(_ app: XCUIApplication, _ id: String, timeout: TimeInterval = 10,
                file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(app.el(id).waitForExistence(timeout: timeout),
                      "không thấy '\(id)'\n\(app.debugDescription)", file: file, line: line)
    }

    /// Bật "Giả lập" ở Home (nút chỉ có biểu tượng, id home.mock; accessibilityValue "1"/"0") rồi bấm home.start.
    /// Mock GPS không cần quyền vị trí; AppController tự đếm ngược ngay khi có mẫu giả đầu tiên (không cần bấm arming.go).
    @MainActor
    func startMockRun(_ app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) {
        let toggle = app.el("home.mock")
        guard toggle.waitForExistence(timeout: 10) else {
            XCTFail("không thấy 'home.mock'\n\(app.debugDescription)", file: file, line: line)
            return
        }
        if (toggle.value as? String) != "1" {
            toggle.tap()
        }
        XCTAssertEqual(app.el("home.mock").value as? String, "1", "Giả lập chưa bật", file: file, line: line)
        tap(app, "home.start", file: file, line: line)
    }
}
