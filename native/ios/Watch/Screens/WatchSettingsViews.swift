// Chọn chế độ (Tự động / Độc lập / Ghép), Cài đặt của đồng hồ (ngôn ngữ VI → JA → EN, giọng đọc, lưu vào Apple Health,
// bảng màu) và Lịch sử. Kiểu mới 12/2026: mỗi dòng là một thẻ viền mảnh, dòng đang chọn viền màu nhấn + dấu tích.
import SwiftUI
import ZombieCore

/** Dấu tích tròn màu nhấn của dòng đang chọn. */
private struct WatchCheckMark: View {
    let palette: WatchPalette

    var body: some View {
        Image(systemName: "checkmark")
            .font(.system(size: 10, weight: .heavy))
            .foregroundColor(palette.onAccent)
            .frame(width: 20, height: 20)
            .background(Circle().fill(palette.accent))
    }
}

struct WatchModePickerView: View {
    let session: WatchSession
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let t = session.text
        let pal = session.palette
        let current = session.modes.mode.id
        ScrollView {
            VStack(spacing: 6) {
                ForEach(ModeSelection.all, id: \.id) { m in
                    Button(action: {
                        session.modes.set(m)
                        dismiss()
                    }) {
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Image(systemName: WatchModePickerView.icon(m.id))
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(m.id == current ? pal.accent : pal.text)
                                    .frame(width: 18)
                                Text(t.modeName(m.id))
                                    .font(WatchFont.bold(15))
                                    .foregroundColor(pal.text)
                                Spacer(minLength: 0)
                                if m.id == current {
                                    WatchCheckMark(palette: pal)
                                }
                            }
                            Text(t.modeDescription(m.id))
                                .font(WatchFont.regular(11))
                                .foregroundColor(pal.muted)
                                .multilineTextAlignment(.leading)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .watchCard(pal, selected: m.id == current)
                        .contentShape(RoundedRectangle(cornerRadius: WatchMetrics.cardRadius))
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("modes.\(m.id)")
                }
            }
            .padding(.horizontal, 2)
        }
        .navigationTitle(t.modeTitle)
    }

    static func icon(_ id: String) -> String {
        switch id {
        case "solo": return "applewatch"
        case "paired": return "iphone"
        default: return "arrow.triangle.2.circlepath"
        }
    }
}

struct WatchSettingsView: View {
    let session: WatchSession
    @State private var saveHealth = WorkoutManager.saveToHealth

    private struct LangOption: Hashable {
        let id: String
        let label: String
    }

    /** Thứ tự VI, JA, EN (tên ngôn ngữ viết bằng chính ngôn ngữ đó). */
    private static let langs: [LangOption] = [
        LangOption(id: "vi", label: "Tiếng Việt"),
        LangOption(id: "ja", label: "日本語"),
        LangOption(id: "en", label: "English"),
    ]

    var body: some View {
        let t = session.text
        let pal = session.palette
        let lang = session.langId
        ScrollView {
            VStack(spacing: 6) {
                WatchSectionTitle(text: t.language, palette: pal)
                ForEach(WatchSettingsView.langs, id: \.id) { l in
                    Button(action: { session.setLanguage(l.id) }) {
                        HStack {
                            Text(l.label)
                                .font(WatchFont.semibold(14))
                                .foregroundColor(pal.text)
                            Spacer(minLength: 0)
                            if l.id == lang {
                                WatchCheckMark(palette: pal)
                            }
                        }
                        .frame(minHeight: 24)
                        .watchCard(pal, selected: l.id == lang)
                        .contentShape(RoundedRectangle(cornerRadius: WatchMetrics.cardRadius))
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("settings.lang.\(l.id)")
                }
                WatchSectionTitle(text: t.settings, palette: pal)
                    .padding(.top, 4)
                toggleRow("speaker.wave.2.fill", t.voice, pal, Binding(
                    get: { session.voiceOn },
                    set: { session.setVoice($0) }
                ))
                toggleRow("heart.fill", t.saveHealth, pal, $saveHealth)
                    .onChange(of: saveHealth) { _, v in WorkoutManager.saveToHealth = v }
                Button(action: { session.cycleTheme() }) {
                    HStack(spacing: 6) {
                        Image(systemName: "paintpalette.fill")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(pal.text)
                            .frame(width: 18)
                        Text(t.theme)
                            .font(WatchFont.semibold(14))
                            .foregroundColor(pal.text)
                        Spacer(minLength: 0)
                        Circle().fill(pal.accent).frame(width: 18, height: 18)
                            .overlay(Circle().strokeBorder(pal.text.opacity(0.8), lineWidth: 1.5))
                    }
                    .frame(minHeight: 24)
                    .watchCard(pal)
                    .contentShape(RoundedRectangle(cornerRadius: WatchMetrics.cardRadius))
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("settings.theme")
            }
            .padding(.horizontal, 2)
        }
        .navigationTitle(t.settings)
    }

    /** Dòng bật / tắt: biểu tượng + nhãn + công tắc màu nhấn, trong thẻ. */
    private func toggleRow(_ icon: String, _ label: String, _ pal: WatchPalette, _ isOn: Binding<Bool>) -> some View {
        Toggle(isOn: isOn) {
            HStack(spacing: 6) {
                Image(systemName: icon)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(pal.text)
                    .frame(width: 18)
                Text(label)
                    .font(WatchFont.semibold(13))
                    .foregroundColor(pal.text)
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)
            }
        }
        .toggleStyle(WatchSwitchStyle(palette: pal))
        .frame(minHeight: 24)
        .watchCard(pal)
    }
}

/** Công tắc như điện thoại: nút trượt trắng trên rãnh màu nhấn (tắt: rãnh viền mờ). Chạm cả dòng để đổi. */
struct WatchSwitchStyle: ToggleStyle {
    let palette: WatchPalette

    func makeBody(configuration: Configuration) -> some View {
        Button(action: { configuration.isOn.toggle() }) {
            HStack(spacing: 6) {
                configuration.label
                Spacer(minLength: 0)
                ZStack(alignment: configuration.isOn ? .trailing : .leading) {
                    Capsule()
                        .fill(configuration.isOn ? palette.accent : palette.surfaceRaised)
                        .overlay(Capsule().strokeBorder(configuration.isOn ? Color.clear : palette.outline,
                                                        lineWidth: 1))
                    Circle()
                        .fill(configuration.isOn ? Color.white : palette.muted)
                        .padding(2.5)
                }
                .frame(width: 36, height: 22)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(.isToggle)
        .accessibilityValue(configuration.isOn ? "1" : "0")
    }
}

struct WatchHistoryView: View {
    let session: WatchSession

    var body: some View {
        let t = session.text
        let pal = session.palette
        let runs = session.runs
        ScrollView {
            VStack(spacing: 6) {
                if runs.isEmpty {
                    WatchBadgeIcon(systemName: "figure.run", color: pal.muted, diameter: 40)
                        .padding(.top, 8)
                    Text(t.historyEmpty)
                        .font(WatchFont.semibold(13))
                        .foregroundColor(pal.muted)
                        .multilineTextAlignment(.center)
                } else {
                    ForEach(Array(runs.prefix(20).enumerated()), id: \.offset) { _, r in
                        WatchRunRow(record: r, text: t, palette: pal)
                            .watchCard(pal)
                    }
                }
            }
            .padding(.horizontal, 2)
        }
        .accessibilityIdentifier("history.list")
        .navigationTitle(t.history)
    }
}

/** Một dòng lịch sử: chấm màu kết quả, quãng đường · kết quả, ngày. */
struct WatchRunRow: View {
    let record: RunRecord
    let text: WatchText
    let palette: WatchPalette

    var body: some View {
        let o = WatchRunRow.outcome(record.result, text, palette)
        HStack(spacing: 8) {
            Circle().fill(o.1).frame(width: 8, height: 8)
            VStack(alignment: .leading, spacing: 0) {
                Text("\(Fmt.distance(Int(record.distanceM.rounded()))) · \(o.0)")
                    .font(WatchFont.bold(13))
                    .foregroundColor(o.1 == palette.muted ? palette.text : o.1)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                Text(Fmt.runDate(record.startedAt))
                    .font(WatchFont.regular(11))
                    .foregroundColor(palette.muted)
                    .monospacedDigit()
            }
            Spacer(minLength: 0)
        }
    }

    static func outcome(_ r: RunResult, _ t: WatchText, _ p: WatchPalette) -> (String, Color) {
        if r == RunResult.survived { return (t.survived, p.accent) }
        if r == RunResult.caught { return (t.caught, p.danger) }
        return (t.ended, p.muted)
    }
}
