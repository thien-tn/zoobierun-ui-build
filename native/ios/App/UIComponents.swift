// Bộ thành phần giao diện kiểu mới (thiết kế "thẻ lớn vuốt ngang", 12/2026), cùng phong cách với app Android
// (ui/DesignKit.kt): thẻ bo tròn 20 pt có viền mảnh, nút tròn biểu tượng, đầu màn con có mũi tên quay lại, phông
// Be Vietnam Pro. Khác Android theo HIG: biểu tượng là SF Symbols, công tắc là Toggle của hệ thống, cỡ chữ theo
// Dynamic Type. Màu lấy từ bảng màu đang chọn (model.colors) nên đổi theo "Màu giao diện".
import SwiftUI
import UIKit
import ZombieCore

/// Phông chữ của app: Be Vietnam Pro (SIL OFL 1.1, App/Resources/Fonts, khai báo UIAppFonts). Chữ Nhật không có
/// trong phông nên hệ thống tự dùng phông dự phòng. Cỡ chữ co giãn theo Dynamic Type (relativeTo: .body).
enum ZFont {
    static func name(_ w: Font.Weight) -> String {
        switch w {
        case .heavy, .black: return "BeVietnamPro-ExtraBold"
        case .bold: return "BeVietnamPro-Bold"
        case .semibold: return "BeVietnamPro-SemiBold"
        case .medium: return "BeVietnamPro-Medium"
        default: return "BeVietnamPro-Regular"
        }
    }

    /// Chữ giao diện cỡ [size] pt, độ đậm [weight] (.regular / .medium / .semibold / .bold / .heavy).
    static func ui(_ size: CGFloat, _ weight: Font.Weight = .regular) -> Font {
        return Font.custom(name(weight), size: size, relativeTo: .body)
    }

    /// Như [ui] nhưng chữ số rộng đều (đồng hồ, quãng đường đổi liên tục không bị giật ngang).
    static func digits(_ size: CGFloat, _ weight: Font.Weight = .bold) -> Font {
        return ui(size, weight).monospacedDigit()
    }
}

enum ZShape {
    /// Bo góc thẻ (CardShape của Android).
    static let card: CGFloat = 20
    /// Bo góc nút lớn.
    static let button: CGFloat = 24
    /// Lề ngang màn hình.
    static let side: CGFloat = 20
}

/// Tranh minh hoạ chế độ chơi (App/Resources/Art, dùng chung với Android).
enum PresetArt {
    static func name(_ id: PresetId) -> String {
        if id == PresetId.walk { return "preset_walk.jpg" }
        if id == PresetId.jog { return "preset_jog.jpg" }
        if id == PresetId.run { return "preset_run.jpg" }
        return "preset_custom.jpg"
    }

    static func image(_ id: PresetId) -> Image {
        return image(named: name(id))
    }

    static func image(named n: String) -> Image {
        if let ui = UIImage(named: n) {
            return Image(uiImage: ui)
        }
        return Image(systemName: "photo")
    }
}

/// Số đầu lâu theo độ khó (💀 / 💀💀 / 💀💀💀).
enum Skulls {
    static func text(_ d: Difficulty) -> String {
        if d == Difficulty.easy { return "💀" }
        if d == Difficulty.normal { return "💀💀" }
        return "💀💀💀"
    }
}

// MARK: - Thẻ, nhãn

/// Thẻ bo tròn có viền mảnh (PanelCard của Android).
struct PanelCard<Content: View>: View {
    @Environment(AppModel.self) private var model
    var border: Color? = nil
    var spacing: CGFloat = 10
    let content: Content

    init(border: Color? = nil, spacing: CGFloat = 10, @ViewBuilder content: () -> Content) {
        self.border = border
        self.spacing = spacing
        self.content = content()
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: ZShape.card, style: .continuous)
        VStack(alignment: .leading, spacing: spacing) {
            content
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(model.colors.surface, in: shape)
        .overlay(shape.stroke(border ?? model.colors.outline, lineWidth: 1))
    }
}

/// Tên cũ của thẻ: giữ để các màn hình dùng chung một kiểu thẻ.
struct CardView<Content: View>: View {
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        PanelCard { content }
    }
}

/// Nhãn nhóm (chữ thường, màu mờ) phía trên một thẻ.
struct GroupLabel: View {
    @Environment(AppModel.self) private var model
    let text: String

    var body: some View {
        Text(text)
            .font(ZFont.ui(15, .bold))
            .foregroundStyle(model.colors.muted)
            .padding(.leading, 4)
            .padding(.top, 6)
            .accessibilityAddTraits(.isHeader)
    }
}

/// Tên cũ của nhãn nhóm.
struct SectionLabel: View {
    let text: String

    var body: some View {
        GroupLabel(text: text)
    }
}

/// Đường kẻ mảnh giữa các hàng trong một thẻ.
struct RowDivider: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Rectangle()
            .fill(model.colors.outline.opacity(0.5))
            .frame(height: 1)
            .accessibilityHidden(true)
    }
}

/// Thẻ cảnh báo viền cam (thiếu quyền, thông báo tạm...).
struct WarnCard: View {
    @Environment(AppModel.self) private var model
    let text: String

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        HStack(alignment: .top, spacing: 8) {
            Image(systemName: "exclamationmark.triangle.fill")
                .foregroundStyle(model.colors.warning)
                .accessibilityHidden(true)
            Text(text)
                .font(ZFont.ui(14))
                .foregroundStyle(model.colors.text)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(12)
        .background(model.colors.surface, in: shape)
        .overlay(shape.stroke(model.colors.warning, lineWidth: 1))
    }
}

// MARK: - Nút

/// Nút tròn có biểu tượng SF Symbol (vùng chạm 48 pt); VoiceOver đọc [label].
struct CircleIconButton: View {
    @Environment(AppModel.self) private var model
    let symbol: String
    let label: String
    var ring: Color? = nil
    var tint: Color? = nil
    let action: () -> Void

    var body: some View {
        let c = model.colors
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 19, weight: .semibold))
                .foregroundStyle(tint ?? c.text)
                .frame(width: 48, height: 48)
                .background(c.surface, in: Circle())
                .overlay(Circle().stroke(ring ?? c.outline, lineWidth: 1))
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

/// Nút chính (nền accent, bo 24 pt). [symbol] = SF Symbol đứng trước chữ, [trailingSymbol] đứng sau.
struct FilledButton: View {
    @Environment(AppModel.self) private var model
    let title: String
    var subtitle: String? = nil
    var color: Color? = nil
    var height: CGFloat = 60
    var symbol: String? = nil
    var trailingSymbol: String? = nil
    let action: () -> Void

    var body: some View {
        let c = model.colors
        Button(action: action) {
            VStack(spacing: 2) {
                HStack(spacing: 8) {
                    if let s = symbol {
                        Image(systemName: s).font(.system(size: 17, weight: .bold)).accessibilityHidden(true)
                    }
                    Text(title).font(ZFont.ui(19, .heavy)).lineLimit(1).minimumScaleFactor(0.7)
                    if let s = trailingSymbol {
                        Image(systemName: s).font(.system(size: 17, weight: .bold)).accessibilityHidden(true)
                    }
                }
                if let s = subtitle {
                    Text(s).font(ZFont.ui(12)).lineLimit(1).minimumScaleFactor(0.7)
                }
            }
            .padding(.horizontal, 12)
            .frame(maxWidth: .infinity, minHeight: height)
            .foregroundStyle(c.onAccent)
            .background(color ?? c.accent, in: RoundedRectangle(cornerRadius: ZShape.button, style: .continuous))
            .contentShape(RoundedRectangle(cornerRadius: ZShape.button, style: .continuous))
        }
        .buttonStyle(.plain)
    }
}

/// Nút phụ (nền thẻ, viền mảnh, bo 24 pt).
struct OutlineButton: View {
    @Environment(AppModel.self) private var model
    let title: String
    var color: Color? = nil
    var height: CGFloat = 56
    var symbol: String? = nil
    let action: () -> Void

    var body: some View {
        let c = model.colors
        let shape = RoundedRectangle(cornerRadius: ZShape.button, style: .continuous)
        Button(action: action) {
            HStack(spacing: 8) {
                if let s = symbol {
                    Image(systemName: s).font(.system(size: 16, weight: .bold)).accessibilityHidden(true)
                }
                Text(title)
                    .font(ZFont.ui(17, .bold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            .padding(.horizontal, 12)
            .frame(maxWidth: .infinity, minHeight: height)
            .foregroundStyle(color ?? c.text)
            .background(c.surface, in: shape)
            .overlay(shape.stroke(c.outline, lineWidth: 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
    }
}

/// Nút chọn một trong nhiều dạng viên (tốc độ giả lập, thời lượng...). Báo trạng thái chọn cho VoiceOver.
struct ChoiceButton: View {
    @Environment(AppModel.self) private var model
    let label: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        let c = model.colors
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        Button(action: action) {
            Text(label)
                .font(ZFont.ui(15, .bold))
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .frame(maxWidth: .infinity, minHeight: 46)
                .padding(.horizontal, 6)
                .foregroundStyle(selected ? c.onAccent : c.text)
                .background(selected ? c.accent : c.surface, in: shape)
                .overlay(shape.stroke(selected ? c.accent : c.outline, lineWidth: 1))
                .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? AccessibilityTraits.isSelected : AccessibilityTraits())
    }
}

/// Một ô của dãy lựa chọn liền nhau.
struct SegmentOption<T: Hashable>: Identifiable {
    let value: T
    /// Chữ hiện trong ô (nil = chỉ có ký hiệu [prefix]).
    let label: String?
    /// Ký hiệu đứng trước chữ (emoji), không đọc cho VoiceOver.
    var prefix: String? = nil
    /// Nhãn VoiceOver (bắt buộc có nghĩa khi ô chỉ có ký hiệu).
    let spoken: String
    var testId: String? = nil

    var id: T { return value }
}

/// Dãy lựa chọn liền nhau (một được chọn): ô chọn tô màu nhấn (Segmented của Android).
struct Segmented<T: Hashable>: View {
    @Environment(AppModel.self) private var model
    let options: [SegmentOption<T>]
    let selected: T
    var minHeight: CGFloat = 48
    let onSelect: (T) -> Void

    var body: some View {
        let c = model.colors
        let outer = RoundedRectangle(cornerRadius: 16, style: .continuous)
        HStack(spacing: 4) {
            ForEach(options) { o in
                let on = o.value == selected
                let inner = RoundedRectangle(cornerRadius: 12, style: .continuous)
                Button {
                    onSelect(o.value)
                } label: {
                    HStack(spacing: 4) {
                        if let p = o.prefix {
                            Text(p).font(.system(size: o.label == nil ? 17 : 13)).lineLimit(1)
                        }
                        if let l = o.label {
                            Text(l)
                                .font(ZFont.ui(16, .bold))
                                .foregroundStyle(on ? c.onAccent : c.text)
                                .lineLimit(1)
                                .minimumScaleFactor(0.6)
                        }
                    }
                    .padding(.horizontal, 6)
                    .frame(maxWidth: .infinity, minHeight: minHeight)
                    .background(on ? c.accent : Color.clear, in: inner)
                    .contentShape(inner)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(o.spoken)
                .accessibilityAddTraits(on ? AccessibilityTraits.isSelected : AccessibilityTraits())
                .accessibilityIdentifier(o.testId ?? "")
            }
        }
        .padding(4)
        .background(c.surface, in: outer)
        .overlay(outer.stroke(c.outline, lineWidth: 1))
    }
}

// MARK: - Hàng trong thẻ

/// Hàng công tắc: biểu tượng (tuỳ chọn) + nhãn (+ mô tả) + công tắc hệ thống tô màu nhấn.
struct ToggleRow: View {
    @Environment(AppModel.self) private var model
    var symbol: String? = nil
    let label: String
    var desc: String? = nil
    let isOn: Bool
    let onChange: (Bool) -> Void

    var body: some View {
        let c = model.colors
        Toggle(isOn: Binding(get: { isOn }, set: { onChange($0) })) {
            HStack(spacing: 12) {
                if let s = symbol {
                    Image(systemName: s)
                        .font(.system(size: 20, weight: .medium))
                        .foregroundStyle(c.text)
                        .frame(width: 28)
                        .accessibilityHidden(true)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(label).font(ZFont.ui(16, .bold)).foregroundStyle(c.text)
                    if let d = desc {
                        Text(d).font(ZFont.ui(13)).foregroundStyle(c.muted)
                    }
                }
            }
        }
        .tint(c.accent)
        .frame(minHeight: 52)
    }
}

/// Hàng điều hướng: biểu tượng + nhãn + giá trị hiện tại + mũi tên.
struct NavRow: View {
    @Environment(AppModel.self) private var model
    var symbol: String? = nil
    let label: String
    var value: String? = nil
    let action: () -> Void

    var body: some View {
        let c = model.colors
        Button(action: action) {
            HStack(spacing: 12) {
                if let s = symbol {
                    Image(systemName: s)
                        .font(.system(size: 20, weight: .medium))
                        .foregroundStyle(c.text)
                        .frame(width: 28)
                        .accessibilityHidden(true)
                }
                Text(label)
                    .font(ZFont.ui(16, .bold))
                    .foregroundStyle(c.text)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if let v = value {
                    Text(v).font(ZFont.ui(15)).foregroundStyle(c.muted).lineLimit(1)
                }
                Image(systemName: "chevron.right")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(c.muted)
                    .accessibilityHidden(true)
            }
            .frame(minHeight: 52)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Số liệu, đầu màn, hộp thoại

/// Một số liệu: nhãn nhỏ + giá trị lớn; VoiceOver đọc gộp "Quãng đường, 1.2 km".
struct StatView: View {
    @Environment(AppModel.self) private var model
    let label: String
    let value: String
    var size: CGFloat = 26

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label).font(ZFont.ui(13)).foregroundStyle(model.colors.muted)
            Text(value)
                .font(ZFont.digits(size, .heavy))
                .foregroundStyle(model.colors.text)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

/// Ô số liệu trong lưới kết quả: giá trị lớn ở trên, nhãn mờ ở dưới, canh giữa, có viền.
struct StatTile: View {
    @Environment(AppModel.self) private var model
    let label: String
    let value: String
    var valueColor: Color? = nil

    var body: some View {
        let c = model.colors
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        VStack(spacing: 2) {
            Text(value)
                .font(ZFont.digits(20, .heavy))
                .foregroundStyle(valueColor ?? c.text)
                .lineLimit(1)
                .minimumScaleFactor(0.5)
            Text(label)
                .font(ZFont.ui(13))
                .foregroundStyle(c.muted)
                .multilineTextAlignment(.center)
                .lineLimit(2)
                .minimumScaleFactor(0.8)
        }
        .padding(.horizontal, 6)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, minHeight: 68)
        .background(c.surface, in: shape)
        .overlay(shape.stroke(c.outline, lineWidth: 1))
        .accessibilityElement(children: .combine)
    }
}

/// Đầu màn con: nút tròn quay lại + tiêu đề lớn. Màn gọi nằm trong vùng an toàn nên không bị tai thỏ /
/// Dynamic Island che; thêm 8 pt phía trên cho thoáng.
struct ScreenHeader: View {
    @Environment(AppModel.self) private var model
    let title: String
    let closeTitle: String
    let onClose: () -> Void

    var body: some View {
        HStack(spacing: 14) {
            CircleIconButton(symbol: "chevron.left", label: closeTitle, action: onClose)
            Text(title)
                .font(ZFont.ui(30, .heavy))
                .foregroundStyle(model.colors.accent)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityAddTraits(.isHeader)
        }
        .padding(.top, 8)
        .padding(.bottom, 4)
    }
}

/// Lớp phủ hộp thoại tự vẽ (accessibility id ổn định cho XCUITest, khác với .alert). [detail] = dòng phụ mờ.
struct OverlayDialog<Buttons: View>: View {
    @Environment(AppModel.self) private var model
    let message: String
    var detail: String? = nil
    var symbol: String? = nil
    let buttons: Buttons

    init(message: String, detail: String? = nil, symbol: String? = nil, @ViewBuilder buttons: () -> Buttons) {
        self.message = message
        self.detail = detail
        self.symbol = symbol
        self.buttons = buttons()
    }

    var body: some View {
        let c = model.colors
        let shape = RoundedRectangle(cornerRadius: 28, style: .continuous)
        ZStack {
            Color.black.opacity(0.6).ignoresSafeArea()
            VStack(spacing: 14) {
                if let s = symbol {
                    Image(systemName: s)
                        .font(.system(size: 26, weight: .bold))
                        .foregroundStyle(c.danger)
                        .frame(width: 64, height: 64)
                        .background(c.danger.opacity(0.15), in: Circle())
                        .overlay(Circle().stroke(c.danger, lineWidth: 2))
                        .accessibilityHidden(true)
                }
                Text(message)
                    .font(ZFont.ui(22, .heavy))
                    .multilineTextAlignment(.center)
                    .foregroundStyle(c.text)
                if let d = detail {
                    Text(d)
                        .font(ZFont.digits(16, .medium))
                        .multilineTextAlignment(.center)
                        .foregroundStyle(c.muted)
                }
                HStack(spacing: 10) { buttons }
                    .padding(.top, 4)
            }
            .padding(22)
            .frame(maxWidth: .infinity)
            .background(c.surface, in: shape)
            .overlay(shape.stroke(c.outline, lineWidth: 1))
            .padding(24)
            .accessibilityElement(children: .contain)
            .accessibilityAddTraits(.isModal)
        }
    }
}
