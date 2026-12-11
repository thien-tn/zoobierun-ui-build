// Chọn chế độ (Tự động / Độc lập / Ghép) và Cài đặt của đồng hồ (ngôn ngữ VI → JA → EN, giọng đọc, lưu vào Apple Health).
import SwiftUI
import ZombieCore

struct WatchModePickerView: View {
    let session: WatchSession
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let t = session.text
        let pal = session.palette
        let current = session.modes.mode.id
        List {
            ForEach(ModeSelection.all, id: \.id) { m in
                Button(action: {
                    session.modes.set(m)
                    dismiss()
                }) {
                    VStack(alignment: .leading, spacing: 2) {
                        HStack {
                            Text(t.modeName(m.id)).font(.system(size: 16, weight: .semibold))
                            Spacer()
                            if m.id == current {
                                Image(systemName: "checkmark").foregroundColor(pal.accent)
                            }
                        }
                        Text(t.modeDescription(m.id))
                            .font(.system(size: 12))
                            .foregroundColor(pal.muted)
                    }
                }
            }
        }
        .navigationTitle(t.modeTitle)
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
        List {
            Section(t.language) {
                ForEach(WatchSettingsView.langs, id: \.id) { l in
                    Button(action: { session.setLanguage(l.id) }) {
                        HStack {
                            Text(l.label)
                            Spacer()
                            if l.id == lang {
                                Image(systemName: "checkmark").foregroundColor(pal.accent)
                            }
                        }
                    }
                    .accessibilityIdentifier("settings.lang.\(l.id)")
                }
            }
            Section {
                Toggle(t.voice, isOn: Binding(
                    get: { session.voiceOn },
                    set: { session.setVoice($0) }
                ))
                Toggle(t.saveHealth, isOn: $saveHealth)
                    .onChange(of: saveHealth) { _, v in WorkoutManager.saveToHealth = v }
                Button(action: { session.cycleTheme() }) {
                    HStack {
                        Text(t.theme)
                        Spacer()
                        Circle().fill(pal.accent).frame(width: 14, height: 14)
                    }
                }
            }
        }
        .navigationTitle(t.settings)
    }
}

struct WatchHistoryView: View {
    let session: WatchSession

    var body: some View {
        let t = session.text
        let pal = session.palette
        let runs = session.runs
        List {
            if runs.isEmpty {
                Text(t.historyEmpty).foregroundColor(pal.muted)
            } else {
                ForEach(Array(runs.prefix(20).enumerated()), id: \.offset) { _, r in
                    WatchRunRow(record: r, text: t, palette: pal)
                }
            }
        }
        .accessibilityIdentifier("history.list")
        .navigationTitle(t.history)
    }
}

/** Một dòng lịch sử: ngày, quãng đường · kết quả. */
struct WatchRunRow: View {
    let record: RunRecord
    let text: WatchText
    let palette: WatchPalette

    var body: some View {
        let o = WatchRunRow.outcome(record.result, text, palette)
        VStack(alignment: .leading, spacing: 1) {
            Text(Fmt.runDate(record.startedAt)).font(.system(size: 11)).foregroundColor(palette.muted)
            Text("\(Fmt.distance(Int(record.distanceM.rounded()))) · \(o.0)")
                .font(.system(size: 13))
                .foregroundColor(o.1)
                .lineLimit(1)
        }
    }

    static func outcome(_ r: RunResult, _ t: WatchText, _ p: WatchPalette) -> (String, Color) {
        if r == RunResult.survived { return (t.survived, p.accent) }
        if r == RunResult.caught { return (t.caught, p.danger) }
        return (t.ended, p.muted)
    }
}
