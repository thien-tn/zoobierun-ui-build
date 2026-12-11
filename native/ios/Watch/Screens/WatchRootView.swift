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
            .font(.system(size: 13))
            .foregroundColor(palette.text)
            .multilineTextAlignment(.center)
            .lineLimit(2)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(Capsule().fill(palette.surface.opacity(0.9)))
            .padding(.bottom, 6)
    }
}

/** 3, 2, 1, rồi "Chạy!". */
struct WatchCountdownView: View {
    let n: Int
    let text: WatchText
    let palette: WatchPalette

    var body: some View {
        ZStack {
            palette.bg.opacity(0.85).ignoresSafeArea()
            Text(n > 0 ? "\(n)" : text.go)
                .font(.system(size: n > 0 ? 72 : 36, weight: .heavy, design: .rounded))
                .foregroundColor(n > 0 ? palette.text : palette.accent)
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
        ScrollView {
            VStack(spacing: 8) {
                Text(prompt == .waitPhone ? text.waitPhoneTitle : text.noPhoneTitle)
                    .font(.headline)
                    .foregroundColor(palette.accent)
                    .multilineTextAlignment(.center)
                Text(prompt == .waitPhone ? text.waitPhoneBody : text.noPhoneBody)
                    .font(.system(size: 14))
                    .foregroundColor(palette.text)
                    .multilineTextAlignment(.center)
                if prompt == .noPhone {
                    Button(text.runSolo) { onAnswer(true) }
                        .buttonStyle(.borderedProminent)
                }
                Button(text.cancel) { onAnswer(false) }
            }
            .padding(.horizontal, 4)
        }
    }
}
