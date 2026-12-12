// Lịch sử chạy (kiểu mới, giống Android ui/History.kt): thẻ tổng kết (tổng, tỉ lệ sống sót, kỷ lục), thẻ biểu đồ 10 lần
// gần nhất, mỗi lần chạy là một thẻ bo tròn (chạm để xem lại kết quả), nút xoá cố định ở đáy.
import SwiftUI
import ZombieCore

/// Màu + biểu tượng theo kết quả phiên (dùng chung Lịch sử và Kết quả).
enum ResultStyle {
    static func color(_ r: RunResult, _ c: ThemeColors) -> Color {
        if r == RunResult.survived { return c.accent }
        if r == RunResult.caught { return c.danger }
        return c.warning
    }

    static func symbol(_ r: RunResult) -> String {
        if r == RunResult.survived { return "checkmark" }
        if r == RunResult.caught { return "xmark" }
        return "flag.fill"
    }
}

struct HistoryView: View {
    @Environment(AppModel.self) private var model
    let onClose: () -> Void
    let onOpen: (String) -> Void
    @State private var confirmClear = false

    var body: some View {
        let c = model.colors
        let runs = model.runs
        ZStack {
            VStack(alignment: .leading, spacing: 10) {
                ScreenHeader(title: model.t(StrKey.historytitle), closeTitle: model.t(StrKey.back), onClose: onClose)
                if runs.isEmpty {
                    emptyState
                } else {
                    list(runs)
                    OutlineButton(title: model.t(StrKey.historyclear), color: c.danger) { confirmClear = true }
                        .accessibilityIdentifier("history.clear")
                }
            }
            .padding(.horizontal, ZShape.side)
            .padding(.vertical, 8)
            if confirmClear {
                OverlayDialog(message: model.t(StrKey.historyclearconfirm), symbol: "trash.fill") {
                    OutlineButton(title: model.t(StrKey.cancel), height: 52) { confirmClear = false }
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

    /// Chưa có lần chạy nào: biểu tượng đồng hồ trong vòng tròn + câu báo, canh giữa.
    private var emptyState: some View {
        let c = model.colors
        return VStack(spacing: 16) {
            Spacer()
            Image(systemName: "clock")
                .font(.system(size: 40, weight: .semibold))
                .foregroundStyle(c.muted)
                .frame(width: 104, height: 104)
                .background(c.surface, in: Circle())
                .overlay(Circle().stroke(c.outline, lineWidth: 1))
                .accessibilityHidden(true)
            Text(model.t(StrKey.historyempty))
                .font(ZFont.ui(16))
                .foregroundStyle(c.muted)
                .multilineTextAlignment(.center)
            Spacer()
            Spacer()
        }
        .frame(maxWidth: .infinity)
    }

    private func list(_ runs: [RunRecord]) -> some View {
        ScrollView {
            LazyVStack(spacing: 10) {
                summary(runs)
                PanelCard {
                    DistanceBars(runs: Array(runs.prefix(10)))
                }
                ForEach(runs, id: \.id) { r in
                    Button {
                        onOpen(r.id)
                    } label: {
                        HistoryRow(record: r)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.bottom, 4)
        }
        .scrollIndicators(.hidden)
        .accessibilityIdentifier("history.list")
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
        let totals = model.t(StrKey.historytotals, [
            "runs": String(runs.count),
            "dist": Formatters.distance(total),
            "time": Formatters.duration(time),
        ])
        return PanelCard {
            Text(totals).font(ZFont.digits(18, .heavy)).foregroundStyle(c.text)
            RowDivider()
            summaryLine("checkmark", model.t(StrKey.historysurvivalrate, ["pct": String(pct)]))
            summaryLine("flag.fill", bestText)
        }
    }

    private func summaryLine(_ symbol: String, _ text: String) -> some View {
        let c = model.colors
        return HStack(spacing: 10) {
            Image(systemName: symbol)
                .font(.system(size: 15, weight: .bold))
                .foregroundStyle(c.accent)
                .frame(width: 24)
                .accessibilityHidden(true)
            Text(text).font(ZFont.ui(15)).foregroundStyle(c.text)
        }
    }
}

/// Một lần chạy: vòng tròn biểu tượng theo kết quả, ngày giờ, nhãn kết quả, dòng số liệu, mũi tên.
struct HistoryRow: View {
    @Environment(AppModel.self) private var model
    let record: RunRecord

    var body: some View {
        let c = model.colors
        let r = record
        let color = ResultStyle.color(r.result, c)
        let shape = RoundedRectangle(cornerRadius: ZShape.card, style: .continuous)
        HStack(spacing: 12) {
            Image(systemName: ResultStyle.symbol(r.result))
                .font(.system(size: 18, weight: .heavy))
                .foregroundStyle(c.onAccent)
                .frame(width: 44, height: 44)
                .background(color, in: Circle())
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text(Formatters.dateTime(r.startedAt, lang: model.langId))
                        .font(ZFont.ui(13))
                        .foregroundStyle(c.muted)
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    Text(model.t(Labels.result(r.result)))
                        .font(ZFont.ui(13, .heavy))
                        .foregroundStyle(color)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }
                Text(line).font(ZFont.digits(16, .bold)).foregroundStyle(c.text)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Image(systemName: "chevron.right")
                .font(.system(size: 14, weight: .bold))
                .foregroundStyle(c.muted)
                .accessibilityHidden(true)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(c.surface, in: shape)
        .overlay(shape.stroke(c.outline, lineWidth: 1))
        .contentShape(shape)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }

    private var line: String {
        let r = record
        var s = "\(Formatters.distance(r.distanceM)) · \(Formatters.duration(r.durationS)) · \(Formatters.pace(r.avgSpeedMps))"
        if r.mock {
            s += " · " + model.t(StrKey.mocktag)
        }
        return s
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
        VStack(alignment: .leading, spacing: 8) {
            Text(model.t(StrKey.historychart)).font(ZFont.ui(13)).foregroundStyle(c.muted)
            HStack(alignment: .bottom, spacing: 6) {
                ForEach(items, id: \.id) { r in
                    let h = CGFloat(max(0.04, r.distanceM / maxD)) * 64
                    RoundedRectangle(cornerRadius: 4, style: .continuous)
                        .fill(ResultStyle.color(r.result, c))
                        .frame(maxWidth: 28)
                        .frame(height: h)
                        .frame(maxWidth: .infinity)
                }
            }
            .frame(height: 64, alignment: .bottom)
        }
        .accessibilityHidden(true)
    }
}
