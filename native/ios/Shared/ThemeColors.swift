// Màu SwiftUI từ bảng màu ThemePalette của :shared (ARGB dạng Long). Màu cảnh báo / zombie cố định ở mọi bảng màu.
import SwiftUI
import ZombieCore

extension Color {
    /// Màu từ số ARGB 0xAARRGGBB (Kotlin Long → Int64).
    init(argb: Int64) {
        let v = UInt64(bitPattern: argb) & 0xFFFF_FFFF
        let a = Double((v >> 24) & 0xFF) / 255.0
        let r = Double((v >> 16) & 0xFF) / 255.0
        let g = Double((v >> 8) & 0xFF) / 255.0
        let b = Double(v & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: a)
    }

    /// Màu từ 0xRRGGBB (đục).
    init(rgb: UInt32) {
        self.init(argb: Int64(0xFF00_0000) | Int64(rgb))
    }
}

/// Bộ màu giao diện hiện tại (tính lại khi palette đổi).
struct ThemeColors: Equatable {
    let id: String
    let accent: Color
    let onAccent: Color
    let bg: Color
    let surface: Color
    let surfaceRaised: Color
    let outline: Color
    let text: Color
    let muted: Color
    let warning: Color
    let danger: Color
    /// ARGB gốc của accent (vẽ ảnh UIImage cho bản đồ).
    let accentARGB: Int64

    init(palette p: ThemePalette) {
        id = p.id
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
        accentARGB = p.accent
    }

    /// Màu SwiftUI từ ARGB (Long của Kotlin), dùng chung iPhone + đồng hồ.
    static func color(argb: Int64) -> Color {
        return Color(argb: argb)
    }

    static func == (a: ThemeColors, b: ThemeColors) -> Bool {
        return a.id == b.id
    }

    /// Nền bảng HUD trên bản đồ (gần đục để đọc được dưới nắng).
    static let panel = Color(argb: 0xF00E_1419)
    /// Màu băng (FREEZE).
    static let ice = Color(rgb: 0x7DD3FC)
    /// Màu lộ trình trên bản đồ / mũi tên radar.
    static let track = Color(rgb: 0x4FC3FF)

    /// Màu theo loại zombie (KIND_COLOR của radar PWA), giống mọi bảng màu.
    static func kindColor(_ k: ZombieKind) -> Color {
        if k == ZombieKind.runner { return Color(rgb: 0xFF5A4E) }
        if k == ZombieKind.tank { return Color(rgb: 0xC084FC) }
        return Color(rgb: 0x7CFC6A)
    }
}
