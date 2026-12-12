// Hướng dẫn lần đầu (5 bước như Android ui/Onboarding.kt): luật chơi, chạy thế nào, an toàn khi chạy, mồi quyền vị
// trí, thử âm thanh. "Xem lại hướng dẫn" ở Cài đặt đặt prefs.onboarded = false để hiện lại.
// Kiểu mới: thẻ tranh lớn bo tròn có huy hiệu tròn, tiêu đề màu nhấn, chấm tiến độ, nút lớn ghim ở đáy.
import SwiftUI
import ZombieCore

/// Một bước giới thiệu: biểu tượng huy hiệu, tiêu đề, nội dung, tranh (dùng lại tranh các chế độ như Android).
private struct ObStep {
    let icon: String
    let title: StrKey
    let body: StrKey
    let art: String
}

struct OnboardingView: View {
    @Environment(AppModel.self) private var model
    @Environment(RunStarter.self) private var starter
    @State private var page = 0
    @State private var granted = false
    @State private var denied = false

    private let steps: [ObStep] = [
        ObStep(icon: "🧟", title: StrKey.ob1title, body: StrKey.ob1body, art: "preset_jog.jpg"),
        ObStep(icon: "🏃", title: StrKey.ob2title, body: StrKey.ob2body, art: "preset_run.jpg"),
        ObStep(icon: "🎧", title: StrKey.ob3title, body: StrKey.ob3body, art: "preset_walk.jpg"),
        ObStep(icon: "📍", title: StrKey.ob4title, body: StrKey.ob4body, art: "preset_custom.jpg"),
        ObStep(icon: "🔊", title: StrKey.ob5title, body: StrKey.ob5body, art: "preset_jog.jpg"),
    ]

    private var pageCount: Int { return steps.count }
    private var isLast: Bool { return page == pageCount - 1 }

    var body: some View {
        VStack(spacing: 14) {
            topRow
            if page == 0 {
                languageRow
            }
            GeometryReader { geo in
                ScrollView {
                    pageContent
                        .frame(maxWidth: .infinity)
                        .frame(minHeight: geo.size.height)
                }
                .scrollIndicators(.hidden)
            }
            dots
            bottomRow
        }
        .padding(.horizontal, ZShape.side)
        .padding(.top, 12)
        .padding(.bottom, 12)
        .onAppear {
            granted = starter.locationGranted
            denied = starter.permissionDenied
        }
    }

    // MARK: - Hàng trên: Bỏ qua (góc phải); bước đầu thêm hàng chọn ngôn ngữ

    private var topRow: some View {
        HStack {
            Spacer()
            if !isLast {
                Button {
                    finish()
                } label: {
                    Text(model.t(StrKey.skip))
                        .font(ZFont.ui(17, .bold))
                        .foregroundStyle(model.colors.accent)
                        .frame(minWidth: 48, minHeight: 48)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("onboarding.skip")
            }
        }
        .frame(minHeight: 48)
    }

    private var languageRow: some View {
        var options: [SegmentOption<Lang>] = []
        for pair in GameSetup.langs {
            options.append(SegmentOption(value: pair.0, label: pair.1, prefix: nil, spoken: pair.1,
                                         testId: "onboarding.lang." + pair.0.id))
        }
        return Segmented(options: options, selected: model.prefs.lang) { l in
            model.setLanguage(l)
        }
    }

    // MARK: - Nội dung một bước

    private var pageContent: some View {
        let c = model.colors
        let s = steps[min(max(page, 0), pageCount - 1)]
        // Hai bước đầu chỉ có tranh + chữ nên tranh cao hơn; các bước sau còn thẻ / nút bên dưới nên tranh thấp lại.
        let ratio: CGFloat = page < 2 ? 4.0 / 3.0 : 16.0 / 9.0
        return VStack(spacing: 14) {
            ObHeroCard(art: s.art, icon: s.icon, ratio: ratio)
            Text(model.t(s.title))
                .font(ZFont.ui(30, .heavy))
                .foregroundStyle(c.accent)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .accessibilityAddTraits(.isHeader)
            Text(model.t(s.body))
                .font(ZFont.ui(16))
                .lineSpacing(3)
                .foregroundStyle(c.text)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 4)
            extras
        }
    }

    @ViewBuilder
    private var extras: some View {
        if page == 2 {
            safetyCard
        } else if page == 3 {
            permissionBlock
        } else if page == 4 {
            soundBlock
        }
    }

    /// Thẻ nhắc an toàn giao thông: viền cam, chữ đậm.
    private var safetyCard: some View {
        let c = model.colors
        let shape = RoundedRectangle(cornerRadius: ZShape.card, style: .continuous)
        return HStack(alignment: .top, spacing: 10) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.system(size: 18, weight: .bold))
                .foregroundStyle(c.warning)
                .accessibilityHidden(true)
            Text(model.t(StrKey.ob3safety))
                .font(ZFont.ui(16, .bold))
                .lineSpacing(3)
                .foregroundStyle(c.text)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(16)
        .background(c.surface, in: shape)
        .overlay(shape.stroke(c.warning, lineWidth: 2))
    }

    /// Giải thích quyền trước, rồi mới hiện hộp thoại hệ thống (vị trí; kèm thông báo).
    @ViewBuilder
    private var permissionBlock: some View {
        let c = model.colors
        Text(model.ios(.permNote))
            .font(ZFont.ui(14))
            .foregroundStyle(c.muted)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 4)
        if granted {
            grantedPill
            if starter.coarseOnly {
                WarnCard(text: model.text(AppStr.coarseOnly))
            }
        } else if denied {
            WarnCard(text: model.text(AppStr.obDenied))
            OutlineButton(title: model.text(AppStr.obSettings), color: c.accent, symbol: "gearshape") {
                RunStarter.openSettings()
            }
        } else {
            FilledButton(title: model.t(StrKey.ob4allow), symbol: "location.fill") {
                starter.requestOnly { ok in
                    granted = ok
                    denied = !ok
                    // Như Android xin POST_NOTIFICATIONS cùng lúc: để báo khi mất quyền vị trí lúc app ở nền.
                    RunNotifications.requestPermission()
                }
            }
            .accessibilityIdentifier("onboarding.allow")
        }
    }

    /// "Đã cho phép": viên mờ không bấm được (nút Cho phép của Android ở trạng thái tắt).
    private var grantedPill: some View {
        let c = model.colors
        let shape = RoundedRectangle(cornerRadius: ZShape.button, style: .continuous)
        return HStack(spacing: 8) {
            Image(systemName: "checkmark")
                .font(.system(size: 17, weight: .bold))
                .accessibilityHidden(true)
            Text(model.t(StrKey.ob4allowed))
                .font(ZFont.ui(18, .heavy))
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .foregroundStyle(c.accent)
        .padding(.horizontal, 12)
        .frame(maxWidth: .infinity, minHeight: 60)
        .background(c.surface, in: shape)
        .overlay(shape.stroke(c.outline, lineWidth: 1))
        .accessibilityElement(children: .combine)
    }

    /// Nút tròn lớn "Nghe thử": phát câu mẫu bằng gói giọng đang chọn của ngôn ngữ hiện tại.
    private var soundBlock: some View {
        let c = model.colors
        return Button {
            model.controller.testVoice(packId: nil)
        } label: {
            VStack(spacing: 10) {
                Image(systemName: "play.fill")
                    .font(.system(size: 38, weight: .bold))
                    .foregroundStyle(c.accent)
                    .frame(width: 96, height: 96)
                    .background(c.surface, in: Circle())
                    .overlay(Circle().stroke(c.accent, lineWidth: 4))
                    .accessibilityHidden(true)
                Text(model.t(StrKey.ob5test))
                    .font(ZFont.ui(18, .bold))
                    .foregroundStyle(c.text)
            }
            .padding(.horizontal, 28)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("onboarding.sound")
    }

    // MARK: - Chấm tiến độ + Quay lại / Tiếp / Xong

    private var dots: some View {
        HStack(spacing: 10) {
            ForEach(0..<pageCount, id: \.self) { i in
                Circle()
                    .fill(i == page ? model.colors.accent : model.colors.outline)
                    .frame(width: 10, height: 10)
            }
        }
        .padding(.vertical, 2)
        .accessibilityHidden(true)
    }

    private var bottomRow: some View {
        // Bước xin quyền: chưa có quyền thì nút "Cho phép" là nút chính, "Tiếp" là nút viền.
        let nextPrimary = page != 3 || granted
        let nextTitle = model.t(isLast ? StrKey.done : StrKey.next)
        return HStack(spacing: 12) {
            if page > 0 {
                OutlineButton(title: model.t(StrKey.back), height: 60, symbol: "arrow.left") { page -= 1 }
                    .frame(maxWidth: 150)
                    .accessibilityIdentifier("onboarding.back")
            }
            if nextPrimary {
                FilledButton(title: nextTitle, height: 60, trailingSymbol: isLast ? nil : "arrow.right") { next() }
                    .accessibilityIdentifier("onboarding.next")
            } else {
                OutlineButton(title: nextTitle, height: 60, symbol: nil) { next() }
                    .accessibilityIdentifier("onboarding.next")
            }
        }
    }

    private func next() {
        if isLast {
            finish()
        } else {
            page += 1
        }
    }

    private func finish() {
        model.updatePrefs { $0.onboarded = true }
    }
}

/// Thẻ tranh lớn bo tròn, góc dưới trái có huy hiệu tròn mang biểu tượng của bước. Chỉ để trang trí.
private struct ObHeroCard: View {
    @Environment(AppModel.self) private var model
    let art: String
    let icon: String
    let ratio: CGFloat

    var body: some View {
        let c = model.colors
        let shape = RoundedRectangle(cornerRadius: ZShape.card, style: .continuous)
        Color.clear
            .frame(maxWidth: .infinity)
            .aspectRatio(ratio, contentMode: .fit)
            .overlay {
                PresetArt.image(named: art).resizable().scaledToFill()
            }
            .clipShape(shape)
            .overlay(shape.stroke(c.outline, lineWidth: 1))
            .overlay(alignment: .bottomLeading) {
                Text(icon)
                    .font(.system(size: 28))
                    .frame(width: 56, height: 56)
                    .background(c.surface, in: Circle())
                    .overlay(Circle().stroke(c.accent, lineWidth: 2))
                    .padding(12)
            }
            .accessibilityHidden(true)
    }
}
