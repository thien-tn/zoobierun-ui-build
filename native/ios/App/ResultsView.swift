// Kết quả một lần chạy (vừa kết thúc hoặc xem lại từ lịch sử): số liệu, kỷ lục, EXP, chia sẻ ảnh (ShareLink +
// ImageRenderer), chạy lại.
import SwiftUI
import UIKit
import ZombieCore

struct ResultsView: View {
    @Environment(AppModel.self) private var model
    @Environment(RunStarter.self) private var starter
    let record: RunRecord
    /// true = vừa kết thúc (có hiệu ứng, nút chạy lại); false = xem lại từ lịch sử.
    let fresh: Bool
    let onDone: () -> Void
    @State private var shareImage: Image? = nil
    @State private var showFx = false

    var body: some View {
        let c = model.colors
        let r = record
        ZStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Text(model.t(Labels.result(r.result)))
                        .font(.system(size: 32, weight: .heavy))
                        .foregroundStyle(resultColor)
                        .accessibilityAddTraits(.isHeader)
                    Text(model.t(subKey)).foregroundStyle(c.muted)
                    if r.mock {
                        Text(model.t(StrKey.mocktag)).font(.footnote).foregroundStyle(c.warning)
                    }
                    records
                    stats
                    expBlock
                    shareButton
                    if fresh {
                        FilledButton(title: model.t(StrKey.playagain)) {
                            model.controller.resetToIdle()
                            model.refresh()
                            starter.start(model)
                        }
                        .accessibilityIdentifier("results.again")
                    }
                    OutlineButton(title: model.t(fresh ? StrKey.home : StrKey.back), height: 56, action: onDone)
                        .accessibilityIdentifier("results.done")
                }
                .padding(24)
            }
            if showFx {
                if r.result == RunResult.survived {
                    ConfettiView().allowsHitTesting(false)
                } else if r.result == RunResult.caught {
                    FlashView(color: c.danger).allowsHitTesting(false)
                }
            }
        }
        .onAppear {
            renderShareImage()
            if fresh && !UIAccessibility.isReduceMotionEnabled {
                showFx = true
            }
        }
    }

    private var resultColor: Color {
        let c = model.colors
        if record.result == RunResult.survived { return c.accent }
        if record.result == RunResult.caught { return c.danger }
        return c.warning
    }

    private var subKey: StrKey {
        if record.result == RunResult.survived { return StrKey.resultsurvivedsub }
        if record.result == RunResult.caught { return StrKey.resultcaughtsub }
        return StrKey.resultabortedsub
    }

    /// Kỷ lục (so với các lần chạy khác).
    @ViewBuilder
    private var records: some View {
        let others = model.runs.filter { $0.id != record.id }
        let bestDist = others.map { $0.distanceM }.max() ?? 0
        let bestTime = others.filter { $0.result == RunResult.survived }.map { $0.durationS }.max() ?? 0
        // Header ObjC: StrKey.newrecorddistance / StrKey.newrecordtime (K/N viết thường tên mục enum camelCase).
        if !others.isEmpty && record.distanceM > bestDist {
            Text(model.t(StrKey.newrecorddistance)).font(.headline).foregroundStyle(model.colors.accent)
        }
        if record.result == RunResult.survived && bestTime > 0 && record.durationS > bestTime {
            Text(model.t(StrKey.newrecordtime)).font(.headline).foregroundStyle(model.colors.accent)
        }
    }

    private var stats: some View {
        let r = record
        return VStack(spacing: 12) {
            HStack {
                StatView(label: model.t(StrKey.statdistance), value: Formatters.distance(r.distanceM))
                StatView(label: model.t(StrKey.stattime), value: Formatters.duration(r.durationS))
            }
            HStack {
                StatView(label: model.t(StrKey.statavg), value: Formatters.speed(r.avgSpeedMps))
                StatView(label: model.t(StrKey.statpace), value: Formatters.pace(r.avgSpeedMps))
            }
            if let s = r.stats {
                HStack {
                    StatView(label: model.t(StrKey.statzombies), value: String(s.zombiesSeen))
                    StatView(label: model.t(StrKey.statclosecalls), value: String(s.closeCalls))
                }
                StatView(label: model.t(StrKey.statmaxspeed), value: Formatters.speed(s.maxSpeedMps))
            }
        }
    }

    /// EXP + vật phẩm (bản ghi cũ không có: ẩn). Mock GPS: EXP chỉ để xem, không vào ví.
    @ViewBuilder
    private var expBlock: some View {
        let r = record
        if r.exp != nil || r.defeated != nil || r.itemsUsed != nil {
            let exp = r.exp?.intValue ?? 0
            let value = r.mock ? "+\(exp) (\(model.text(AppStr.expMockShort)))" : "+\(exp)"
            StatView(label: model.text(AppStr.resExp), value: value)
            if r.mock {
                Text(model.text(AppStr.expMock)).font(.caption).foregroundStyle(model.colors.warning)
            }
            HStack {
                StatView(label: model.text(AppStr.resDefeated), value: String(r.defeated?.intValue ?? 0))
                StatView(label: model.text(AppStr.resItems), value: String(r.itemsUsed?.intValue ?? 0))
            }
        }
    }

    private var shareText: String {
        let r = record
        let key: StrKey = r.result == RunResult.survived ? StrKey.sharesurvived
            : (r.result == RunResult.caught ? StrKey.sharecaught : StrKey.shareaborted)
        return model.t(StrKey.sharetext, [
            "result": model.t(key),
            "dist": Formatters.distance(r.distanceM),
            "time": Formatters.duration(r.durationS),
        ])
    }

    @ViewBuilder
    private var shareButton: some View {
        let label = "↗ " + model.t(StrKey.share)
        if let img = shareImage {
            ShareLink(item: img, message: Text(shareText),
                      preview: SharePreview(model.ios(.shareImageTitle), image: img)) {
                shareLabel(label)
            }
            .accessibilityIdentifier("results.share")
        } else {
            ShareLink(item: shareText) {
                shareLabel(label)
            }
            .accessibilityIdentifier("results.share")
        }
    }

    private func shareLabel(_ text: String) -> some View {
        Text(text)
            .font(.body.weight(.semibold))
            .frame(maxWidth: .infinity, minHeight: 56)
            .foregroundStyle(model.colors.text)
            .overlay(RoundedRectangle(cornerRadius: 28).stroke(model.colors.outline, lineWidth: 1))
    }

    /// Vẽ thẻ chia sẻ một lần (ImageRenderer trên main), không vẽ lại theo mỗi lần SwiftUI cập nhật.
    private func renderShareImage() {
        if shareImage != nil { return }
        let card = ShareCard(
            title: model.t(Labels.result(record.result)),
            appName: model.t(StrKey.appname),
            lines: [
                (model.t(StrKey.statdistance), Formatters.distance(record.distanceM)),
                (model.t(StrKey.stattime), Formatters.duration(record.durationS)),
                (model.t(StrKey.statpace), Formatters.pace(record.avgSpeedMps)),
            ],
            route: ShareCard.points(record.route),
            accent: model.colors.accent,
            bg: model.colors.bg,
            text: model.colors.text,
            muted: model.colors.muted
        )
        let renderer = ImageRenderer(content: card)
        renderer.scale = 2
        if let ui = renderer.uiImage {
            shareImage = Image(uiImage: ui)
        }
    }
}

/// Thẻ ảnh chia sẻ (1080×1080 / 2): tên app, kết quả, số liệu, hình lộ trình. Không dùng Environment (ImageRenderer).
struct ShareCard: View {
    let title: String
    let appName: String
    let lines: [(String, String)]
    let route: [CGPoint]
    let accent: Color
    let bg: Color
    let text: Color
    let muted: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text("🧟 " + appName).font(.system(size: 30, weight: .heavy)).foregroundStyle(accent)
            Text(title).font(.system(size: 44, weight: .heavy)).foregroundStyle(text)
            RouteShape(points: route)
                .stroke(accent, style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round))
                .frame(height: 200)
                .padding(.vertical, 8)
            HStack(alignment: .top, spacing: 18) {
                ForEach(0..<lines.count, id: \.self) { i in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(lines[i].0).font(.system(size: 18)).foregroundStyle(muted)
                        Text(lines[i].1).font(.system(size: 30, weight: .bold)).foregroundStyle(text)
                    }
                }
            }
        }
        .padding(36)
        .frame(width: 540, height: 540, alignment: .topLeading)
        .background(bg)
    }

    /// Lộ trình [lat, lng] (≤ 300 điểm) chuẩn hoá vào [0,1]², giữ tỉ lệ (kinh độ nhân cos vĩ độ).
    static func points(_ route: [[KotlinDouble]]?) -> [CGPoint] {
        guard let r = route, r.count >= 2 else { return [] }
        var pts: [(Double, Double)] = []
        for p in r where p.count >= 2 {
            pts.append((p[0].doubleValue, p[1].doubleValue))
        }
        guard let first = pts.first else { return [] }
        let k = cos(first.0 * Double.pi / 180)
        let xs = pts.map { $0.1 * k }
        let ys = pts.map { $0.0 }
        let minX = xs.min() ?? 0, maxX = xs.max() ?? 1
        let minY = ys.min() ?? 0, maxY = ys.max() ?? 1
        let span = max(maxX - minX, maxY - minY, 1e-9)
        var out: [CGPoint] = []
        for i in 0..<pts.count {
            let x = (xs[i] - minX) / span
            let y = 1 - (ys[i] - minY) / span
            out.append(CGPoint(x: x, y: y))
        }
        return out
    }
}

/// Đường lộ trình trong khung (điểm đã chuẩn hoá [0,1]).
struct RouteShape: Shape {
    let points: [CGPoint]

    func path(in rect: CGRect) -> Path {
        var p = Path()
        guard points.count >= 2 else { return p }
        let s = min(rect.width, rect.height)
        let ox = rect.minX + (rect.width - s) / 2
        let oy = rect.minY
        p.move(to: CGPoint(x: ox + points[0].x * s, y: oy + points[0].y * s))
        for q in points.dropFirst() {
            p.addLine(to: CGPoint(x: ox + q.x * s, y: oy + q.y * s))
        }
        return p
    }
}
