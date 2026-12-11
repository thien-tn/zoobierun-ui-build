// Màn hình chờ (kiểu mới 12/2026): tiêu đề "Run or Rot" màu nhấn cạnh đồng hồ hệ thống, nút BẮT ĐẦU to dạng viên thuốc
// (solo hay ghép theo "Chế độ" + điện thoại có ở gần, core plan_watch_start), dòng trạng thái chế độ, thẻ "dùng Ghép để
// tiết kiệm pin" (core should_suggest_paired, bỏ qua được), Tiếp tục phiên dở, viên chế độ + viên EXP, hàng nút tròn
// (bảng màu / Lịch sử / Cài đặt), vài phiên gần đây. Không chạy gì nền ở đây (GPS, cảm biến đều tắt).
import SwiftUI
import ZombieCore

struct WatchHomeView: View {
    let session: WatchSession
    let text: WatchText
    let palette: WatchPalette
    @State private var showModes = false
    @State private var showSettings = false
    @State private var showHistory = false

    var body: some View {
        let modes = session.modes
        let c = session.connector
        let plan = modes.plan(c)
        ScrollView {
            VStack(spacing: 8) {
                if session.hasSaved {
                    WatchOutlineButton(title: text.resumeSaved, icon: "arrow.clockwise", palette: palette,
                                       color: palette.accent) { session.startSolo(resume: true) }
                }
                WatchPrimaryButton(title: text.start, icon: "figure.run", palette: palette, height: 54, size: 19) {
                    session.startPressed()
                }
                .accessibilityIdentifier("home.start")
                statusLine(plan)
                if modes.shouldSuggestPaired(c) {
                    WatchSuggestCard(text: text, palette: palette,
                                onAnswer: { session.answerSuggest(usePaired: $0) })
                }
                HStack(spacing: 6) {
                    WatchChip(label: text.modeName(modes.mode.id), palette: palette) { showModes = true }
                        .accessibilityLabel("\(text.modeTitle): \(text.modeName(modes.mode.id))")
                    WatchExpPill(value: "\(session.wallet)", palette: palette)
                }
                HStack(spacing: 0) {
                    // Chấm màu: chạm để đổi sang bảng màu kế tiếp (7 bảng).
                    Button(action: { session.cycleTheme() }) {
                        WatchCircleIcon(systemName: "circle.fill", palette: palette, tint: palette.accent)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(text.theme)
                    Spacer(minLength: 4)
                    Button(action: { showHistory = true }) {
                        WatchCircleIcon(systemName: "clock", palette: palette)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(text.history)
                    .accessibilityIdentifier("home.history")
                    Spacer(minLength: 4)
                    Button(action: { showSettings = true }) {
                        WatchCircleIcon(systemName: "gearshape.fill", palette: palette)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(text.settings)
                    .accessibilityIdentifier("home.settings")
                }
                .padding(.horizontal, 14)
                recentRuns
            }
            .padding(.horizontal, 2)
        }
        .navigationTitle {
            Text("Run or Rot")
                .font(WatchFont.extrabold(15))
                .foregroundColor(palette.accent)
        }
        .navigationDestination(isPresented: $showModes) {
            WatchModePickerView(session: session)
        }
        .navigationDestination(isPresented: $showSettings) {
            WatchSettingsView(session: session)
        }
        .navigationDestination(isPresented: $showHistory) {
            WatchHistoryView(session: session)
        }
        .onAppear {
            #if DEBUG
            if let d = session.demoScreen, ["modes", "settings", "history"].contains(d) {
                session.demoScreen = nil
                switch d {
                case "modes": showModes = true
                case "settings": showSettings = true
                default: showHistory = true
                }
            }
            #endif
        }
    }

    /** Dòng nhỏ dưới nút Bắt đầu: sẽ chạy ghép (tiết kiệm pin) hay không thấy điện thoại; thẻ thiếu quyền Sức khoẻ. */
    @ViewBuilder
    private func statusLine(_ plan: WatchStartPlan) -> some View {
        if ModeSelection.isPlan(plan, "PAIRED") {
            statusRow("iphone", text.pairedSaving, palette.accent)
        } else if ModeSelection.isPlan(plan, "ASK_SOLO") {
            statusRow("iphone.slash", text.noPhoneShort, palette.warning)
        }
        if session.workout.authDenied {
            HStack(alignment: .top, spacing: 6) {
                Image(systemName: "heart.slash.fill")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(palette.warning)
                Text(text.healthDenied)
                    .font(WatchFont.regular(11))
                    .foregroundColor(palette.text)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .watchCard(palette)
        }
    }

    private func statusRow(_ icon: String, _ label: String, _ color: Color) -> some View {
        HStack(spacing: 4) {
            Image(systemName: icon).font(.system(size: 11, weight: .semibold))
            Text(label).font(WatchFont.semibold(11)).multilineTextAlignment(.center)
        }
        .foregroundColor(color)
    }

    /** 3 phiên solo gần nhất (Lịch sử đầy đủ: nút tròn đồng hồ phía trên). */
    @ViewBuilder
    private var recentRuns: some View {
        let runs = session.runs
        VStack(alignment: .leading, spacing: 4) {
            WatchSectionTitle(text: text.lastRuns, palette: palette)
            if runs.isEmpty {
                Text(text.historyEmpty)
                    .font(WatchFont.regular(12))
                    .foregroundColor(palette.muted)
                    .watchCard(palette)
            } else {
                ForEach(Array(runs.prefix(3).enumerated()), id: \.offset) { _, r in
                    WatchRunRow(record: r, text: text, palette: palette)
                        .watchCard(palette)
                }
            }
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
            HStack(alignment: .top, spacing: 6) {
                Image(systemName: "battery.75percent")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(palette.accent)
                Text(text.suggestBody)
                    .font(WatchFont.regular(12))
                    .foregroundColor(palette.text)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            WatchPrimaryButton(title: text.usePaired, palette: palette, height: 34, size: 13) { onAnswer(true) }
            WatchOutlineButton(title: text.later, palette: palette, height: 32) { onAnswer(false) }
        }
        .padding(8)
        .background(WatchCardBackground(palette: palette, selected: true))
    }
}

/** Viên chọn (nhãn + mũi tên): mở màn hình chọn. */
struct WatchChip: View {
    let label: String
    let palette: WatchPalette
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 4) {
                Text(label)
                    .font(WatchFont.semibold(13))
                    .foregroundColor(palette.text)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.system(size: 10, weight: .bold))
                    .foregroundColor(palette.muted)
            }
            .padding(.horizontal, 10)
            .frame(maxWidth: .infinity, minHeight: 32)
            .background(Capsule().fill(palette.surface))
            .overlay(Capsule().strokeBorder(palette.outline, lineWidth: 1))
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}
