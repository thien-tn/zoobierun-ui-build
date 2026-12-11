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
            VStack(spacing: 0) {
                ScrollView {
                    VStack(spacing: 12) {
                        hero
                        records
                        statGrid
                        if r.mock && hasExp {
                            Text(model.text(AppStr.expMock))
                                .font(ZFont.ui(13))
                                .foregroundStyle(c.warning)
                                .multilineTextAlignment(.center)
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.horizontal, ZShape.side)
                    .padding(.top, 16)
                    .padding(.bottom, 12)
                }
                .scrollIndicators(.hidden)
                buttons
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
        return ResultStyle.color(record.result, model.colors)
    }

    private var subKey: StrKey {
        if record.result == RunResult.survived { return StrKey.resultsurvivedsub }
        if record.result == RunResult.caught { return StrKey.resultcaughtsub }
        return StrKey.resultabortedsub
    }

    /// Đầu màn: vòng tròn biểu tượng kết quả, tiêu đề lớn màu kết quả, câu phụ, viên "giả lập".
    private var hero: some View {
        let c = model.colors
        let color = resultColor
        return VStack(spacing: 10) {
            Image(systemName: ResultStyle.symbol(record.result))
                .font(.system(size: 40, weight: .heavy))
                .foregroundStyle(color)
                .frame(width: 104, height: 104)
                .background(color.opacity(0.16), in: Circle())
                .overlay(Circle().stroke(color, lineWidth: 2))
                .accessibilityHidden(true)
            Text(model.t(Labels.result(record.result)))
                .font(ZFont.ui(34, .heavy))
                .foregroundStyle(color)
                .multilineTextAlignment(.center)
                .lineLimit(2)
                .minimumScaleFactor(0.6)
                .accessibilityAddTraits(.isHeader)
            Text(model.t(subKey))
                .font(ZFont.ui(16))
                .foregroundStyle(c.muted)
                .multilineTextAlignment(.center)
            if record.mock {
                Text(model.t(StrKey.mocktag))
                    .font(ZFont.ui(13, .bold))
                    .foregroundStyle(c.onAccent)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 5)
                    .background(c.warning, in: Capsule())
            }
        }
        .frame(maxWidth: .infinity)
    }

    /// Kỷ lục (so với các lần chạy khác).
    @ViewBuilder
    private var records: some View {
        let others = model.runs.filter { $0.id != record.id }
        let bestDist = others.map { $0.distanceM }.max() ?? 0
        let bestTime = others.filter { $0.result == RunResult.survived }.map { $0.durationS }.max() ?? 0
        // Header ObjC: StrKey.newrecorddistance / StrKey.newrecordtime (K/N viết thường tên mục enum camelCase).
        if !others.isEmpty && record.distanceM > bestDist {
            recordLine(model.t(StrKey.newrecorddistance))
        }
        if record.result == RunResult.survived && bestTime > 0 && record.durationS > bestTime {
            recordLine(model.t(StrKey.newrecordtime))
        }
    }

    private func recordLine(_ text: String) -> some View {
        let c = model.colors
        return HStack(spacing: 6) {
            Image(systemName: "trophy.fill").font(.system(size: 14, weight: .bold)).accessibilityHidden(true)
            Text(text).font(ZFont.ui(15, .bold))
        }
        .foregroundStyle(c.accent)
        .padding(.horizontal, 14)
        .padding(.vertical, 6)
        .background(c.surface, in: Capsule())
        .overlay(Capsule().stroke(c.accent, lineWidth: 1))
    }

    /// Bản ghi có EXP / vật phẩm (bản ghi cũ không có: ẩn các ô đó).
    private var hasExp: Bool {
        let r = record
        return r.exp != nil || r.defeated != nil || r.itemsUsed != nil
    }

    /// Mọi số liệu của phiên theo thứ tự hiện: (nhãn, giá trị).
    private var statItems: [(String, String)] {
        let r = record
        var out: [(String, String)] = [
            (model.t(StrKey.statdistance), Formatters.distance(r.distanceM)),
            (model.t(StrKey.stattime), Formatters.duration(r.durationS)),
            (model.t(StrKey.statavg), Formatters.speed(r.avgSpeedMps)),
            (model.t(StrKey.statpace), Formatters.pace(r.avgSpeedMps)),
        ]
        if let s = r.stats {
            out.append((model.t(StrKey.statzombies), String(s.zombiesSeen)))
            out.append((model.t(StrKey.statclosecalls), String(s.closeCalls)))
            out.append((model.t(StrKey.statmaxspeed), Formatters.speed(s.maxSpeedMps)))
        }
        if hasExp {
            // Mock GPS: EXP chỉ để xem, không vào ví.
            let exp = r.exp?.intValue ?? 0
            let value = r.mock ? "+\(exp) (\(model.text(AppStr.expMockShort)))" : "+\(exp)"
            out.append((model.text(AppStr.resExp), value))
            out.append((model.text(AppStr.resDefeated), String(r.defeated?.intValue ?? 0)))
            out.append((model.text(AppStr.resItems), String(r.itemsUsed?.intValue ?? 0)))
        }
        return out
    }

    /// Lưới 3 cột các ô số liệu.
    private var statGrid: some View {
        let items = statItems
        let cols = [
            GridItem(.flexible(), spacing: 8, alignment: .top),
            GridItem(.flexible(), spacing: 8, alignment: .top),
            GridItem(.flexible(), spacing: 8, alignment: .top),
        ]
        // Ô lẻ ở hàng cuối (1 hoặc 2 ô) trải hết chiều ngang thay vì để trống cột.
        let full = items.count - items.count % 3
        return VStack(spacing: 8) {
            LazyVGrid(columns: cols, spacing: 8) {
                ForEach(0..<full, id: \.self) { i in
                    StatTile(label: items[i].0, value: items[i].1)
                }
            }
            if full < items.count {
                HStack(spacing: 8) {
                    ForEach(full..<items.count, id: \.self) { i in
                        StatTile(label: items[i].0, value: items[i].1)
                    }
                }
            }
        }
    }

    /// Hàng nút cố định ở đáy: Chia sẻ, Chạy lại (chỉ khi vừa kết thúc), Trang chính / Quay lại.
    private var buttons: some View {
        VStack(spacing: 10) {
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
        .padding(.horizontal, ZShape.side)
        .padding(.vertical, 10)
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
        let label = model.t(StrKey.share)
        if let img = shareImage {
            ShareLink(item: img, message: Text(shareText),
                      preview: SharePreview(model.ios(.shareImageTitle), image: img)) {
                shareLabel(label)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("results.share")
        } else {
            ShareLink(item: shareText) {
                shareLabel(label)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("results.share")
        }
    }

    private func shareLabel(_ text: String) -> some View {
        let c = model.colors
        let shape = RoundedRectangle(cornerRadius: ZShape.button, style: .continuous)
        return HStack(spacing: 8) {
            Image(systemName: "square.and.arrow.up").font(.system(size: 16, weight: .bold)).accessibilityHidden(true)
            Text(text).font(ZFont.ui(17, .bold)).lineLimit(1).minimumScaleFactor(0.7)
        }
        .frame(maxWidth: .infinity, minHeight: 56)
        .foregroundStyle(c.text)
        .background(c.surface, in: shape)
        .overlay(shape.stroke(c.outline, lineWidth: 1))
        .contentShape(shape)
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
            Text("🧟 " + appName).font(Font.custom("BeVietnamPro-ExtraBold", fixedSize: 30)).foregroundStyle(accent)
            Text(title).font(Font.custom("BeVietnamPro-ExtraBold", fixedSize: 44)).lineLimit(2).minimumScaleFactor(0.6).foregroundStyle(text)
            RouteShape(points: route)
                .stroke(accent, style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round))
                .frame(height: 200)
                .padding(.vertical, 8)
            HStack(alignment: .top, spacing: 18) {
                ForEach(0..<lines.count, id: \.self) { i in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(lines[i].0).font(Font.custom("BeVietnamPro-Regular", fixedSize: 18)).foregroundStyle(muted)
                        Text(lines[i].1).font(Font.custom("BeVietnamPro-Bold", fixedSize: 30)).foregroundStyle(text)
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
