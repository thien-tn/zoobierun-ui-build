// Hướng dẫn lần đầu (4 trang): luật chơi, an toàn khi chạy, mồi quyền vị trí, thử âm thanh (như bước 5 của Android). "Xem lại hướng dẫn" ở Cài đặt đặt
// prefs.onboarded = false để hiện lại.
import SwiftUI
import ZombieCore

struct OnboardingView: View {
    @Environment(AppModel.self) private var model
    @Environment(RunStarter.self) private var starter
    @State private var page = 0
    @State private var granted = false
    @State private var denied = false

    private let pageCount = 4

    var body: some View {
        let c = model.colors
        VStack(spacing: 16) {
            HStack {
                Text(model.t(StrKey.appname))
                    .font(.headline.weight(.heavy))
                    .foregroundStyle(c.accent)
                Spacer()
                if page < pageCount - 1 {
                    Button(model.t(StrKey.skip)) { finish() }
                        .foregroundStyle(c.muted)
                        .frame(minHeight: 44)
                        .accessibilityIdentifier("onboarding.skip")
                }
            }
            ScrollView {
                VStack(spacing: 18) {
                    pageContent
                }
                .frame(maxWidth: .infinity)
                .padding(.top, 24)
            }
            dots
            HStack(spacing: 12) {
                if page > 0 {
                    OutlineButton(title: model.t(StrKey.back), height: 56) { page -= 1 }
                        .frame(maxWidth: 140)
                }
                FilledButton(title: model.t(page == pageCount - 1 ? StrKey.done : StrKey.next)) {
                    if page == pageCount - 1 {
                        finish()
                    } else {
                        page += 1
                    }
                }
                .accessibilityIdentifier("onboarding.next")
            }
        }
        .padding(24)
        .onAppear {
            granted = starter.locationGranted
            denied = starter.permissionDenied
        }
    }

    @ViewBuilder
    private var pageContent: some View {
        let c = model.colors
        switch page {
        case 0:
            Text("🧟").font(.system(size: 72)).accessibilityHidden(true)
            block(model.t(StrKey.ob1title), model.t(StrKey.ob1body))
            block(model.t(StrKey.ob2title), model.t(StrKey.ob2body))
        case 1:
            Text("🎧").font(.system(size: 72)).accessibilityHidden(true)
            block(model.t(StrKey.ob3title), model.t(StrKey.ob3body))
            Text("⚠️ " + model.t(StrKey.ob3safety))
                .font(.body.weight(.semibold))
                .foregroundStyle(c.warning)
                .multilineTextAlignment(.center)
                .padding(14)
                .background(c.surface, in: RoundedRectangle(cornerRadius: 14))
        case 2:
            Text("📍").font(.system(size: 72)).accessibilityHidden(true)
            block(model.t(StrKey.ob4title), model.t(StrKey.ob4body))
            Text(model.ios(.permNote))
                .font(.callout)
                .foregroundStyle(c.muted)
                .multilineTextAlignment(.center)
            if granted {
                Text(model.t(StrKey.ob4allowed))
                    .font(.headline)
                    .foregroundStyle(c.accent)
                if starter.coarseOnly {
                    Text(model.text(AppStr.coarseOnly))
                        .foregroundStyle(c.warning)
                        .multilineTextAlignment(.center)
                }
            } else if denied {
                Text(model.text(AppStr.obDenied))
                    .foregroundStyle(c.warning)
                    .multilineTextAlignment(.center)
                OutlineButton(title: model.text(AppStr.obSettings)) { RunStarter.openSettings() }
            } else {
                FilledButton(title: model.t(StrKey.ob4allow), color: c.accent) {
                    starter.requestOnly { ok in
                        granted = ok
                        denied = !ok
                        // Như Android xin POST_NOTIFICATIONS cùng lúc: để báo khi mất quyền vị trí lúc app ở nền.
                        RunNotifications.requestPermission()
                    }
                }
                .accessibilityIdentifier("onboarding.allow")
            }
        default:
            Text("🔊").font(.system(size: 72)).accessibilityHidden(true)
            block(model.t(StrKey.ob5title), model.t(StrKey.ob5body))
            FilledButton(title: "▶ " + model.t(StrKey.ob5test), color: c.accent) {
                model.controller.testVoice(packId: nil)
            }
            .accessibilityIdentifier("onboarding.sound")
        }
    }

    private func block(_ title: String, _ body: String) -> some View {
        VStack(spacing: 8) {
            Text(title)
                .font(.title.weight(.heavy))
                .foregroundStyle(model.colors.text)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)
            Text(body)
                .font(.body)
                .foregroundStyle(model.colors.muted)
                .multilineTextAlignment(.center)
        }
    }

    private var dots: some View {
        HStack(spacing: 8) {
            ForEach(0..<pageCount, id: \.self) { i in
                Circle()
                    .fill(i == page ? model.colors.accent : model.colors.outline)
                    .frame(width: 8, height: 8)
            }
        }
        .accessibilityHidden(true)
    }

    private func finish() {
        model.updatePrefs { $0.onboarded = true }
    }
}
