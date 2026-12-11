// Màn hình chờ: nút Bắt đầu to (solo hay ghép theo "Chế độ" + điện thoại có ở gần, core plan_watch_start), dòng trạng
// thái chế độ, thẻ "dùng Ghép để tiết kiệm pin" (core should_suggest_paired, bỏ qua được), Tiếp tục phiên dở, chip chế
// độ / bảng màu / EXP, Cài đặt, vài phiên gần đây + Lịch sử. Không chạy gì nền ở đây (GPS, cảm biến đều tắt).
import SwiftUI
import ZombieCore

struct WatchHomeView: View {
    let session: WatchSession
    let text: WatchText
    let palette: WatchPalette
    @State private var showModes = false

    var body: some View {
        let modes = session.modes
        let c = session.connector
        let plan = modes.plan(c)
        ScrollView {
            VStack(spacing: 8) {
                if session.hasSaved {
                    Button(text.resumeSaved) { session.startSolo(resume: true) }
                        .font(.system(size: 14))
                } else {
                    Text("Run or Rot")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(palette.accent)
                }
                Button(action: { session.startPressed() }) {
                    Text(text.start)
                        .font(.system(size: 20, weight: .bold))
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .foregroundColor(palette.onAccent)
                }
                .buttonStyle(.plain)
                .background(Capsule().fill(palette.accent))
                .accessibilityIdentifier("home.start")
                statusLine(plan)
                if modes.shouldSuggestPaired(c) {
                    WatchSuggestCard(text: text, palette: palette,
                                onAnswer: { session.answerSuggest(usePaired: $0) })
                }
                HStack(spacing: 6) {
                    WatchChip(label: text.modeName(modes.mode.id), palette: palette) { showModes = true }
                    // Chấm màu: chạm để đổi sang bảng màu kế tiếp (7 bảng).
                    WatchChip(label: "●", palette: palette) { session.cycleTheme() }
                        .accessibilityLabel(text.theme)
                    Text("EXP \(session.wallet)")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(palette.accent)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }
                NavigationLink(text.settings) {
                    WatchSettingsView(session: session)
                }
                .accessibilityIdentifier("home.settings")
                recentRuns
            }
        }
        .navigationDestination(isPresented: $showModes) {
            WatchModePickerView(session: session)
        }
        .onAppear {
            #if DEBUG
            if session.demoScreen == "modes" {
                session.demoScreen = nil
                showModes = true
            }
            #endif
        }
    }

    /** Dòng nhỏ dưới nút Bắt đầu: sẽ chạy ghép (tiết kiệm pin) hay không thấy điện thoại. */
    @ViewBuilder
    private func statusLine(_ plan: WatchStartPlan) -> some View {
        if ModeSelection.isPlan(plan, "PAIRED") {
            Text(text.pairedSaving).font(.system(size: 12)).foregroundColor(palette.accent)
                .multilineTextAlignment(.center)
        } else if ModeSelection.isPlan(plan, "ASK_SOLO") {
            Text(text.noPhoneShort).font(.system(size: 12)).foregroundColor(palette.warning)
        }
        if session.workout.authDenied {
            Text(text.healthDenied).font(.system(size: 11)).foregroundColor(palette.muted)
                .multilineTextAlignment(.center)
        }
    }

    /** 3 phiên solo gần nhất + liên kết Lịch sử. */
    @ViewBuilder
    private var recentRuns: some View {
        let runs = session.runs
        VStack(alignment: .leading, spacing: 4) {
            Text(text.lastRuns).font(.system(size: 13, weight: .semibold)).foregroundColor(palette.muted)
            if runs.isEmpty {
                Text(text.historyEmpty).font(.system(size: 13)).foregroundColor(palette.muted)
            } else {
                ForEach(Array(runs.prefix(3).enumerated()), id: \.offset) { _, r in
                    WatchRunRow(record: r, text: text, palette: palette)
                }
            }
            NavigationLink(text.history) {
                WatchHistoryView(session: session)
            }
            .accessibilityIdentifier("home.history")
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.top, 4)
    }
}

/** Thẻ "Điện thoại ở gần: dùng Ghép để tiết kiệm pin đồng hồ" (Dùng Ghép / Để sau). */
struct WatchSuggestCard: View {
    let text: WatchText
    let palette: WatchPalette
    let onAnswer: (Bool) -> Void

    var body: some View {
        VStack(spacing: 6) {
            Text(text.suggestBody)
                .font(.system(size: 13))
                .foregroundColor(palette.text)
                .multilineTextAlignment(.center)
            HStack(spacing: 6) {
                Button(text.usePaired) { onAnswer(true) }
                    .buttonStyle(.borderedProminent)
                Button(text.later) { onAnswer(false) }
            }
            .font(.system(size: 13))
        }
        .padding(8)
        .background(RoundedRectangle(cornerRadius: 12).fill(palette.surfaceRaised))
    }
}

/** Nút nhỏ dạng viên thuốc. */
struct WatchChip: View {
    let label: String
    let palette: WatchPalette
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 13))
                .foregroundColor(palette.accent)
                .lineLimit(1)
                .padding(.horizontal, 10)
                .frame(height: 30)
                .background(Capsule().fill(palette.surfaceRaised))
        }
        .buttonStyle(.plain)
    }
}
