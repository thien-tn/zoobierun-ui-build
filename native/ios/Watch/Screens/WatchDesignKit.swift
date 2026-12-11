// Bộ thành phần giao diện kiểu mới của Apple Watch (12/2026), theo kiểu đã duyệt trên Android (ui/DesignKit.kt) và
// thống nhất với Wear OS: phông Be Vietnam Pro, thẻ nền surface có viền mảnh, nút chính dạng viên thuốc màu nhấn chữ
// in hoa, nút phụ viền mảnh, nút tròn biểu tượng (SF Symbols), ô số liệu (số đậm + nhãn mờ), nhãn dạng viên thuốc.
// Màu lấy từ WatchPalette nên đổi theo "Bảng màu". Chỉ là hình thức: không có trạng thái hay logic ở đây.
import SwiftUI

/** Be Vietnam Pro (Watch/Fonts, khai trong Info.plist UIAppFonts). Cỡ cố định như bản cũ (.system(size:)). */
enum WatchFont {
    static func regular(_ s: CGFloat) -> Font { .custom("BeVietnamPro-Regular", fixedSize: s) }
    static func semibold(_ s: CGFloat) -> Font { .custom("BeVietnamPro-SemiBold", fixedSize: s) }
    static func bold(_ s: CGFloat) -> Font { .custom("BeVietnamPro-Bold", fixedSize: s) }
    static func extrabold(_ s: CGFloat) -> Font { .custom("BeVietnamPro-ExtraBold", fixedSize: s) }
}

enum WatchMetrics {
    static let cardRadius: CGFloat = 16
}

/** Nền thẻ: surface + viền mảnh (viền màu nhấn khi được chọn). */
struct WatchCardBackground: View {
    let palette: WatchPalette
    var selected = false
    var radius: CGFloat = WatchMetrics.cardRadius

    var body: some View {
        RoundedRectangle(cornerRadius: radius, style: .continuous)
            .fill(palette.surface)
            .overlay(
                RoundedRectangle(cornerRadius: radius, style: .continuous)
                    .strokeBorder(selected ? palette.accent : palette.outline, lineWidth: selected ? 1.5 : 1)
            )
    }
}

extension View {
    /** Bọc nội dung trong thẻ (đệm 10 × 8). */
    func watchCard(_ palette: WatchPalette, selected: Bool = false) -> some View {
        self.padding(.horizontal, 10)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(WatchCardBackground(palette: palette, selected: selected))
    }
}

/** Nhãn nút chính: viên thuốc tô đặc, chữ in hoa đậm, biểu tượng tuỳ chọn. Dùng làm label của Button. */
struct WatchPrimaryLabel: View {
    let title: String
    var icon: String? = nil
    let palette: WatchPalette
    var fill: Color? = nil
    var foreground: Color? = nil
    var height: CGFloat = 44
    var size: CGFloat = 16

    var body: some View {
        HStack(spacing: 6) {
            if let i = icon {
                Image(systemName: i).font(.system(size: size, weight: .bold))
            }
            Text(title.uppercased())
                .font(WatchFont.extrabold(size))
                .lineLimit(1)
                .minimumScaleFactor(0.6)
        }
        .foregroundColor(foreground ?? palette.onAccent)
        .padding(.horizontal, 12)
        .frame(maxWidth: .infinity, minHeight: height)
        .background(Capsule().fill(fill ?? palette.accent))
        .contentShape(Capsule())
    }
}

/** Nhãn nút phụ: viên thuốc viền mảnh. */
struct WatchOutlineLabel: View {
    let title: String
    var icon: String? = nil
    let palette: WatchPalette
    var color: Color? = nil
    var height: CGFloat = 38

    var body: some View {
        let c = color ?? palette.text
        HStack(spacing: 6) {
            if let i = icon {
                Image(systemName: i).font(.system(size: 13, weight: .semibold))
            }
            Text(title)
                .font(WatchFont.semibold(14))
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .foregroundColor(c)
        .padding(.horizontal, 12)
        .frame(maxWidth: .infinity, minHeight: height)
        .background(Capsule().fill(palette.surface))
        .overlay(Capsule().strokeBorder(color == nil ? palette.outline : c.opacity(0.7), lineWidth: 1))
        .contentShape(Capsule())
    }
}

struct WatchPrimaryButton: View {
    let title: String
    var icon: String? = nil
    let palette: WatchPalette
    var fill: Color? = nil
    var foreground: Color? = nil
    var height: CGFloat = 44
    var size: CGFloat = 16
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            WatchPrimaryLabel(title: title, icon: icon, palette: palette, fill: fill, foreground: foreground,
                              height: height, size: size)
        }
        .buttonStyle(.plain)
    }
}

struct WatchOutlineButton: View {
    let title: String
    var icon: String? = nil
    let palette: WatchPalette
    var color: Color? = nil
    var height: CGFloat = 38
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            WatchOutlineLabel(title: title, icon: icon, palette: palette, color: color, height: height)
        }
        .buttonStyle(.plain)
    }
}

/** Hình nút tròn có biểu tượng (vùng chạm 44 pt theo hướng dẫn watchOS). Dùng làm label của Button / NavigationLink. */
struct WatchCircleIcon: View {
    let systemName: String
    let palette: WatchPalette
    var tint: Color? = nil
    var diameter: CGFloat = 44

    var body: some View {
        Image(systemName: systemName)
            .font(.system(size: diameter * 0.4, weight: .semibold))
            .foregroundColor(tint ?? palette.text)
            .frame(width: diameter, height: diameter)
            .background(Circle().fill(palette.surface))
            .overlay(Circle().strokeBorder(palette.outline, lineWidth: 1))
            .contentShape(Circle())
    }
}

/** Huy hiệu tròn lớn ở đầu màn (kết quả, chờ GPS, thẻ ghép): nền màu nhạt + viền cùng màu. */
struct WatchBadgeIcon: View {
    let systemName: String
    let color: Color
    var diameter: CGFloat = 44

    var body: some View {
        Image(systemName: systemName)
            .font(.system(size: diameter * 0.42, weight: .bold))
            .foregroundColor(color)
            .frame(width: diameter, height: diameter)
            .background(Circle().fill(color.opacity(0.16)))
            .overlay(Circle().strokeBorder(color, lineWidth: 1.5))
            .accessibilityHidden(true)
    }
}

/** Nhãn nhỏ dạng viên thuốc (vd. "GPS giả", "Tạm dừng"): tô đặc màu cảnh báo, chữ tối. */
struct WatchTag: View {
    let text: String
    let color: Color
    var foreground: Color = .black

    var body: some View {
        Text(text)
            .font(WatchFont.bold(11))
            .foregroundColor(foreground)
            .lineLimit(1)
            .padding(.horizontal, 8)
            .padding(.vertical, 2)
            .background(Capsule().fill(color))
    }
}

/** Viên EXP: tia sét + số (như đầu màn hình chính của điện thoại). */
struct WatchExpPill: View {
    let value: String
    let palette: WatchPalette
    var height: CGFloat = 32

    var body: some View {
        HStack(spacing: 3) {
            Image(systemName: "bolt.fill").font(.system(size: 12, weight: .bold)).foregroundColor(palette.accent)
            Text(value)
                .font(WatchFont.bold(14))
                .foregroundColor(palette.text)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .monospacedDigit()
        }
        .padding(.horizontal, 10)
        .frame(height: height)
        .background(Capsule().fill(palette.surface))
        .overlay(Capsule().strokeBorder(palette.outline, lineWidth: 1))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("EXP \(value)")
    }
}

/** Ô số liệu: số đậm + nhãn mờ, trong thẻ. */
struct WatchStatTile: View {
    let value: String
    let label: String
    let palette: WatchPalette
    var valueColor: Color? = nil

    var body: some View {
        VStack(spacing: 0) {
            Text(value)
                .font(WatchFont.bold(15))
                .foregroundColor(valueColor ?? palette.text)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .monospacedDigit()
            Text(label)
                .font(WatchFont.regular(10))
                .foregroundColor(palette.muted)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .padding(.horizontal, 4)
        .frame(maxWidth: .infinity, minHeight: 38)
        .background(WatchCardBackground(palette: palette, radius: 12))
    }
}

/** Tiêu đề mục nhỏ (in hoa, mờ). */
struct WatchSectionTitle: View {
    let text: String
    let palette: WatchPalette

    var body: some View {
        Text(text.uppercased())
            .font(WatchFont.bold(11))
            .foregroundColor(palette.muted)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, 4)
    }
}
