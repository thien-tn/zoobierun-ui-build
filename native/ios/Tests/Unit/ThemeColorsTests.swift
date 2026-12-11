// ThemeColors (Shared/): màu ARGB (Long của Kotlin = Int64) → SwiftUI Color. Kiểm từng kênh qua UIColor.
import SwiftUI
import UIKit
import XCTest
import ZombieCore
@testable import ZombieRun

final class ThemeColorsTests: XCTestCase {
    private func rgba(_ argb: Int64) -> (r: CGFloat, g: CGFloat, b: CGFloat, a: CGFloat) {
        let ui = UIColor(ThemeColors.color(argb: argb))
        var r: CGFloat = -1, g: CGFloat = -1, b: CGFloat = -1, a: CGFloat = -1
        XCTAssertTrue(ui.getRed(&r, green: &g, blue: &b, alpha: &a))
        return (r, g, b, a)
    }

    private func assertChannels(_ argb: Int64, file: StaticString = #filePath, line: UInt = #line) {
        let c = rgba(argb)
        let tol: CGFloat = 0.6 / 255
        XCTAssertEqual(c.a, CGFloat((argb >> 24) & 0xFF) / 255, accuracy: tol, "alpha", file: file, line: line)
        XCTAssertEqual(c.r, CGFloat((argb >> 16) & 0xFF) / 255, accuracy: tol, "red", file: file, line: line)
        XCTAssertEqual(c.g, CGFloat((argb >> 8) & 0xFF) / 255, accuracy: tol, "green", file: file, line: line)
        XCTAssertEqual(c.b, CGFloat(argb & 0xFF) / 255, accuracy: tol, "blue", file: file, line: line)
    }

    @MainActor
    func testKnownColors() {
        assertChannels(0xFFBCFF36) // accent neon
        assertChannels(0xFF080B0E) // nền neon
        assertChannels(0xFFFFFFFF)
        assertChannels(0xFF000000)
        assertChannels(0x80FF0000) // alpha 50 %
        assertChannels(0x00000000) // trong suốt
    }

    /// Mọi màu của 7 bảng màu (ThemePalettes trong :shared) đổi đúng kênh.
    @MainActor
    func testAllPaletteColors() {
        let all = ThemePalettes.shared.ALL
        XCTAssertEqual(all.count, 7)
        for p in all {
            for argb in [p.accent, p.onAccent, p.bg, p.surface, p.surfaceRaised, p.outline,
                         p.text, p.muted, p.warning, p.danger] {
                assertChannels(argb)
            }
        }
    }
}
