// Lịch sử chạy: tổng, tỉ lệ sống sót, kỷ lục, biểu đồ 10 lần gần nhất, danh sách (chạm để xem lại kết quả), xoá.
import SwiftUI
import ZombieCore

struct HistoryView: View {
    @Environment(AppModel.self) private var model
    let onClose: () -> Void
    let onOpen: (String) -> Void
    @State private var confirmClear = false

    var body: some View {
        let c = model.colors
        let runs = model.runs
        ZStack {
            VStack(alignment: .leading, spacing: 12) {
                ScreenHeader(title: model.t(StrKey.historytitle), closeTitle: model.t(StrKey.close), onClose: onClose)
                if runs.isEmpty {
                    Text(model.t(StrKey.historyempty)).foregroundStyle(c.muted)
                    Spacer()
                } else {
                    summary(runs)
                    DistanceBars(runs: Array(runs.prefix(10)))
                    List {
                        ForEach(runs, id: \.id) { r in
                            Button {
                                onOpen(r.id)
                            } label: {
                                HistoryRow(record: r)
                            }
                            .buttonStyle(.plain)
                            .listRowBackground(c.surface)
                            .listRowSeparatorTint(c.outline)
                        }
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                    .accessibilityIdentifier("history.list")
                    OutlineButton(title: model.t(StrKey.historyclear), color: c.danger) { confirmClear = true }
                        .accessibilityIdentifier("history.clear")
                }
            }
            .padding(20)
            if confirmClear {
                OverlayDialog(message: model.t(StrKey.historyclearconfirm)) {
                    OutlineButton(title: model.t(StrKey.cancel)) { confirmClear = false }
                    FilledButton(title: model.t(StrKey.confirm), color: c.danger, height: 52) {
                        confirmClear = false
                        model.controller.clearHistory()
                        model.refresh()
                    }
                    .accessibilityIdentifier("history.clear.confirm")
                }
            }
        }
    }

    private func summary(_ runs: [RunRecord]) -> some View {
        let c = model.colors
        var total = 0.0
        var time = 0.0
        var survived = 0
        var best = 0.0
        var longest: Double? = nil
        for r in runs {
            total += r.distanceM
            time += r.durationS
            best = max(best, r.distanceM)
            if r.result == RunResult.survived {
                survived += 1
                longest = max(longest ?? 0, r.durationS)
            }
        }
        let pct = Int((100.0 * Double(survived) / Double(max(1, runs.count))).rounded())
        let bestText: String
        if let l = longest {
            bestText = model.t(StrKey.historybest, ["dist": Formatters.distance(best), "time": Formatters.duration(l)])
        } else {
            bestText = model.t(StrKey.historybestdist, ["dist": Formatters.distance(best)])
        }
        return VStack(alignment: .leading, spacing: 4) {
            Text(model.t(StrKey.historytotals, [
                "runs": String(runs.count),
                "dist": Formatters.distance(total),
                "time": Formatters.duration(time),
            ]))
            .foregroundStyle(c.text)
            Text(model.t(StrKey.historysurvivalrate, ["pct": String(pct)])).foregroundStyle(c.muted)
            Text(bestText).foregroundStyle(c.muted)
        }
    }
}

struct HistoryRow: View {
    @Environment(AppModel.self) private var model
    let record: RunRecord

    var body: some View {
        let c = model.colors
        let r = record
        let color: Color = r.result == RunResult.survived ? c.accent : (r.result == RunResult.caught ? c.danger : c.warning)
        var line = "\(Formatters.distance(r.distanceM)) · \(Formatters.duration(r.durationS)) · \(Formatters.pace(r.avgSpeedMps))"
        if r.mock {
            line += " · " + model.t(StrKey.mocktag)
        }
        return VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(Formatters.dateTime(r.startedAt, lang: model.langId)).font(.footnote).foregroundStyle(c.muted)
                Spacer()
                Text(model.t(Labels.result(r.result))).font(.footnote.weight(.bold)).foregroundStyle(color)
            }
            Text(line).foregroundStyle(c.text)
        }
        .padding(.vertical, 6)
        .accessibilityElement(children: .combine)
    }
}

/// Biểu đồ cột quãng đường của tối đa 10 lần gần nhất (cũ bên trái).
struct DistanceBars: View {
    @Environment(AppModel.self) private var model
    let runs: [RunRecord]

    var body: some View {
        let c = model.colors
        let items = Array(runs.reversed())
        let maxD = max(1.0, items.map { $0.distanceM }.max() ?? 1.0)
        VStack(alignment: .leading, spacing: 6) {
            Text(model.t(StrKey.historychart)).font(.caption).foregroundStyle(c.muted)
            HStack(alignment: .bottom, spacing: 6) {
                ForEach(items, id: \.id) { r in
                    let h = CGFloat(max(0.04, r.distanceM / maxD)) * 64
                    RoundedRectangle(cornerRadius: 3)
                        .fill(r.result == RunResult.caught ? c.danger : c.accent)
                        .frame(maxWidth: .infinity)
                        .frame(height: h)
                }
            }
            .frame(height: 64, alignment: .bottom)
        }
        .accessibilityHidden(true)
    }
}
