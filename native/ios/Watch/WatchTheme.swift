// Màu theo bảng màu người dùng chọn (7 bảng ThemePalettes của :shared, mặc định "neon" = màu gốc của PWA).
// AppModel.palette đổi → mọi view đọc WatchPalette vẽ lại. Màu loại zombie / mức nguy hiểm giống radar Wear OS.
import SwiftUI
import ZombieCore

struct WatchPalette {
    let accent, onAccent, bg, surface, surfaceRaised, outline, text, muted, warning, danger: Color

    // ThemePalette (:shared) màu ARGB Long → Int64; Color(argb:) ở ios/Shared/ThemeColors.swift.
    init(_ p: ThemePalette) {
        accent = Color(argb: p.accent)
        onAccent = Color(argb: p.onAccent)
        bg = Color(argb: p.bg)
        surface = Color(argb: p.surface)
        surfaceRaised = Color(argb: p.surfaceRaised)
        outline = Color(argb: p.outline)
        text = Color(argb: p.text)
        muted = Color(argb: p.muted)
        warning = Color(argb: p.warning)
        danger = Color(argb: p.danger)
    }

    /** Màu vòng mức nguy hiểm quanh mép radar. */
    func threat(_ th: String) -> Color {
        switch th {
        case "warning": return warning
        case "approach": return WatchPalette.orange
        case "danger", "caught": return danger
        default: return accent.opacity(0.45)
        }
    }

    static let orange = Color(red: 1.0, green: 0.604, blue: 0.235)
    /** Xanh băng của vật phẩm Đóng băng. */
    static let icy = Color(red: 0.545, green: 0.89, blue: 1.0)
    static let radarDisc = Color(red: 0.047, green: 0.071, blue: 0.086)

    /** Màu chấm zombie theo loại: walker xanh lá, runner đỏ, tank tím. */
    static func kind(_ k: String) -> Color {
        switch k {
        case "runner": return Color(red: 1.0, green: 0.353, blue: 0.306)
        case "tank": return Color(red: 0.753, green: 0.518, blue: 0.988)
        default: return Color(red: 0.486, green: 0.988, blue: 0.416)
        }
    }
}
