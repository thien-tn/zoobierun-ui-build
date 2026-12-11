// Thành phần giao diện dùng chung (thẻ, nhãn mục, nút chọn, số liệu) theo bảng màu đang chọn.
import SwiftUI
import ZombieCore

struct CardView<Content: View>: View {
    @Environment(AppModel.self) private var model
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            content
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(model.colors.surface, in: RoundedRectangle(cornerRadius: 14))
    }
}

struct SectionLabel: View {
    @Environment(AppModel.self) private var model
    let text: String

    var body: some View {
        Text(text.uppercased())
            .font(.footnote.weight(.bold))
            .foregroundStyle(model.colors.muted)
            .accessibilityAddTraits(.isHeader)
    }
}

/// Nút chọn một trong nhiều (preset, độ khó, ngôn ngữ...). Báo trạng thái chọn cho VoiceOver.
struct ChoiceButton: View {
    @Environment(AppModel.self) private var model
    let label: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        let c = model.colors
        Button(action: action) {
            Text(label)
                .font(.subheadline.weight(selected ? .bold : .regular))
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .frame(maxWidth: .infinity, minHeight: 44)
                .padding(.horizontal, 8)
                .foregroundStyle(selected ? c.onAccent : c.text)
                .background(selected ? c.accent : Color.clear, in: Capsule())
                .overlay(Capsule().stroke(selected ? c.accent : c.outline, lineWidth: 1))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? AccessibilityTraits.isSelected : AccessibilityTraits())
    }
}

/// Nút chính (nền accent) và nút phụ (viền).
struct FilledButton: View {
    @Environment(AppModel.self) private var model
    let title: String
    var subtitle: String? = nil
    var color: Color? = nil
    var height: CGFloat = 56
    let action: () -> Void

    var body: some View {
        let c = model.colors
        Button(action: action) {
            VStack(spacing: 2) {
                Text(title).font(.title3.weight(.bold)).lineLimit(1)
                if let s = subtitle {
                    Text(s).font(.caption).lineLimit(1).minimumScaleFactor(0.7)
                }
            }
            .frame(maxWidth: .infinity, minHeight: height)
            .foregroundStyle(c.onAccent)
            .background(color ?? c.accent, in: RoundedRectangle(cornerRadius: 28))
        }
        .buttonStyle(.plain)
    }
}

struct OutlineButton: View {
    @Environment(AppModel.self) private var model
    let title: String
    var color: Color? = nil
    var height: CGFloat = 52
    let action: () -> Void

    var body: some View {
        let c = model.colors
        Button(action: action) {
            Text(title)
                .font(.body.weight(.semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .frame(maxWidth: .infinity, minHeight: height)
                .foregroundStyle(color ?? c.text)
                .contentShape(RoundedRectangle(cornerRadius: 28))
                .overlay(RoundedRectangle(cornerRadius: 28).stroke(c.outline, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

/// Một số liệu: nhãn nhỏ + giá trị lớn; VoiceOver đọc gộp "Quãng đường, 1.2 km".
struct StatView: View {
    @Environment(AppModel.self) private var model
    let label: String
    let value: String
    var size: CGFloat = 26

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label).font(.footnote).foregroundStyle(model.colors.muted)
            Text(value)
                .font(.system(size: size, weight: .bold))
                .foregroundStyle(model.colors.text)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

/// Công tắc cả hàng (nhãn + mô tả).
struct ToggleRow: View {
    @Environment(AppModel.self) private var model
    let label: String
    var desc: String? = nil
    let isOn: Bool
    let onChange: (Bool) -> Void

    var body: some View {
        Toggle(isOn: Binding(get: { isOn }, set: { onChange($0) })) {
            VStack(alignment: .leading, spacing: 2) {
                Text(label).foregroundStyle(model.colors.text)
                if let d = desc {
                    Text(d).font(.caption).foregroundStyle(model.colors.muted)
                }
            }
        }
        .tint(model.colors.accent)
        .frame(minHeight: 44)
    }
}

/// Thanh tiêu đề màn hình phụ: tiêu đề lớn + nút đóng.
struct ScreenHeader: View {
    @Environment(AppModel.self) private var model
    let title: String
    let closeTitle: String
    let onClose: () -> Void

    var body: some View {
        HStack {
            Text(title)
                .font(.system(size: 28, weight: .heavy))
                .foregroundStyle(model.colors.accent)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            Button(closeTitle, action: onClose)
                .foregroundStyle(model.colors.accent)
                .frame(minHeight: 44)
        }
    }
}

/// Lớp phủ hộp thoại tự vẽ (accessibility id ổn định cho XCUITest, khác với .alert).
struct OverlayDialog<Buttons: View>: View {
    @Environment(AppModel.self) private var model
    let message: String
    let buttons: Buttons

    init(message: String, @ViewBuilder buttons: () -> Buttons) {
        self.message = message
        self.buttons = buttons()
    }

    var body: some View {
        ZStack {
            Color.black.opacity(0.55).ignoresSafeArea()
            VStack(spacing: 18) {
                Text(message)
                    .font(.title3.weight(.semibold))
                    .multilineTextAlignment(.center)
                    .foregroundStyle(model.colors.text)
                HStack(spacing: 12) { buttons }
            }
            .padding(22)
            .background(model.colors.surfaceRaised, in: RoundedRectangle(cornerRadius: 20))
            .padding(28)
            .accessibilityElement(children: .contain)
            .accessibilityAddTraits(.isModal)
        }
    }
}
