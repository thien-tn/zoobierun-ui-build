// Chọn màn hình theo WatchView đang hiện (solo ưu tiên, không thì phiên điện thoại):
// không có / idle → màn hình chờ (hoặc thẻ chế độ Ghép), solo arming → chờ GPS, arming/running/paused → radar + vật phẩm
// + điều khiển (trang dọc), ended → kết quả. Đếm ngược và câu ngắn (toast) phủ lên trên.
// Always-on: isLuminanceReduced → bản tối giản; cổ tay hạ / app không active → controller.setScreenOn(false).
import SwiftUI
import ZombieCore

struct WatchRootView: View {
    let session: WatchSession
    @Environment(\.isLuminanceReduced) private var reduced
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        let pal = session.palette
        let t = session.text
        ZStack {
            pal.bg.ignoresSafeArea()
            content(pal, t)
            if session.isSolo, let n = session.countdown {
                WatchCountdownView(n: n, text: t, palette: pal)
            }
            if let toast = session.toast, !reduced {
                VStack {
                    Spacer()
                    WatchToastView(text: toast.text, palette: pal)
                }
                .allowsHitTesting(false)
            }
        }
        .tint(pal.accent)
        .onAppear {
            session.boot()
            session.updateScreen(phase: scenePhase, reduced: reduced)
        }
        .onChange(of: reduced) { _, r in
            session.updateScreen(phase: scenePhase, reduced: r)
        }
        .onChange(of: scenePhase) { _, p in
            session.updateScreen(phase: p, reduced: reduced)
        }
    }

    @ViewBuilder
    private func content(_ pal: WatchPalette, _ t: WatchText) -> some View {
        if let s = session.shown, s.ph != "idle" {
            if s.isEnded {
                WatchResultsView(state: s, result: session.isSolo ? session.soloResult : nil, text: t, palette: pal,
                            onDone: { session.dismissResult() })
            } else if session.isSolo && s.ph == "arming" {
                WatchArmingView(session: session, text: t, palette: pal)
            } else if reduced {
                WatchLowPowerRunView(state: s, heartRate: session.heartRateBpm, text: t, palette: pal)
            } else {
                WatchRunPagerView(session: session, state: s, text: t, palette: pal)
            }
        } else if let p = session.prompt {
            WatchPromptView(prompt: p, text: t, palette: pal, onAnswer: { session.promptAction(primary: $0) })
        } else {
            NavigationStack {
                WatchHomeView(session: session, text: t, palette: pal)
            }
        }
    }
}

/** Câu ngắn ở đáy màn hình (3 s). */
struct WatchToastView: View {
    let text: String
    let palette: WatchPalette

    var body: some View {
        Text(text)
            .font(WatchFont.semibold(12))
            .foregroundColor(palette.text)
            .multilineTextAlignment(.center)
            .lineLimit(3)
            .minimumScaleFactor(0.8)
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .background(WatchCardBackground(palette: palette, radius: 14))
            .padding(.horizontal, 6)
            .padding(.bottom, 6)
    }
}

/** 3, 2, 1 trong vòng tròn màu nhấn (như điện thoại), rồi "Chạy!". */
struct WatchCountdownView: View {
    let n: Int
    let text: WatchText
    let palette: WatchPalette

    var body: some View {
        ZStack {
            palette.bg.opacity(0.97).ignoresSafeArea()
            Circle()
                .strokeBorder(palette.accent.opacity(n > 0 ? 0.35 : 1), lineWidth: 6)
                .frame(width: 132, height: 132)
            if n > 0 {
                Circle()
                    .trim(from: 0, to: CGFloat(min(n, 3)) / 3)
                    .stroke(palette.accent, style: StrokeStyle(lineWidth: 6, lineCap: .round))
                    .rotationEffect(.degrees(-90))
                    .frame(width: 126, height: 126)
            }
            Text(n > 0 ? "\(n)" : text.go.uppercased())
                .font(WatchFont.extrabold(n > 0 ? 68 : 28))
                .foregroundColor(n > 0 ? palette.text : palette.accent)
                .lineLimit(1)
                .minimumScaleFactor(0.5)
                .frame(maxWidth: 110)
        }
    }
}

/** Thẻ toàn màn hình của chế độ Ghép (chờ iPhone / không thấy điện thoại). */
struct WatchPromptView: View {
    let prompt: StartPrompt
    let text: WatchText
    let palette: WatchPalette
    let onAnswer: (Bool) -> Void

    var body: some View {
        let wait = prompt == .waitPhone
        ScrollView {
            VStack(spacing: 6) {
                WatchBadgeIcon(systemName: wait ? "iphone" : "iphone.slash",
                               color: wait ? palette.accent : palette.warning, diameter: 32)
                Text(wait ? text.waitPhoneTitle : text.noPhoneTitle)
                    .font(WatchFont.bold(15))
                    .foregroundColor(wait ? palette.accent : palette.warning)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                Text(wait ? text.waitPhoneBody : text.noPhoneBody)
                    .font(WatchFont.regular(12))
                    .foregroundColor(palette.text)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                if prompt == .noPhone {
                    WatchPrimaryButton(title: text.runSolo, icon: "figure.run", palette: palette, height: 40,
                                       size: 14) { onAnswer(true) }
                        .padding(.top, 2)
                }
                WatchOutlineButton(title: text.cancel, palette: palette) { onAnswer(false) }
            }
            .padding(.horizontal, 4)
        }
    }
}
