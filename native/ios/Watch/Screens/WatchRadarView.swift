// Radar tròn (SwiftUI Canvas): vòng mức nguy hiểm ở mép, vòng 50/100/250 m (tỉ lệ căn bậc hai), chấm zombie theo loại
// (gần nhất to hơn, viền trắng), lên trên = phía trước khi `hd`, không thì Bắc (vạch + chữ N). Đóng băng: chấm nhuốm
// xanh băng. Không có hoạt ảnh / TimelineView: chỉ vẽ lại khi WatchView đổi (≤ 1 Hz từ controller / điện thoại).
import SwiftUI

/** Bán kính radar trên đồng hồ (m), như WATCH_RADAR_RANGE_M của core. */
private let radarRangeM: Double = 250
private let ringDistancesM: [Int] = [50, 100, 250]

/** 50 m ở ~45 % bán kính, 100 m ở ~63 %, 250 m ở mép (tuyến tính thì vùng nguy hiểm quá nhỏ). */
private func radarScale(_ d: Int) -> Double {
    let c = min(max(Double(d), 0), radarRangeM)
    return (c / radarRangeM).squareRoot()
}

struct WatchRadarView: View {
    let threat: String
    let blips: [WatchBlipView]
    let headingUp: Bool
    let frozen: Bool
    let palette: WatchPalette

    var body: some View {
        let ringColor = palette.threat(threat)
        let pal = palette
        let zs = blips
        let up = headingUp
        let fz = frozen
        Canvas { ctx, size in
            let c = CGPoint(x: size.width / 2, y: size.height / 2)
            let outer = min(size.width, size.height) / 2
            let ringW: CGFloat = 5
            ctx.stroke(circle(c, outer - ringW / 2), with: .color(ringColor), lineWidth: ringW)
            let r = outer - ringW - 3
            ctx.fill(circle(c, r), with: .color(WatchPalette.radarDisc))
            for m in ringDistancesM {
                ctx.stroke(circle(c, r * CGFloat(radarScale(m))), with: .color(pal.outline.opacity(0.6)), lineWidth: 1)
            }
            if up {
                // Tam giác nhỏ ở đỉnh: "phía trước".
                var tri = Path()
                let top = c.y - r + 2
                tri.move(to: CGPoint(x: c.x, y: top))
                tri.addLine(to: CGPoint(x: c.x - 5, y: top + 7))
                tri.addLine(to: CGPoint(x: c.x + 5, y: top + 7))
                tri.closeSubpath()
                ctx.fill(tri, with: .color(pal.accent))
            } else {
                var tick = Path()
                tick.move(to: CGPoint(x: c.x, y: c.y - r))
                tick.addLine(to: CGPoint(x: c.x, y: c.y - r + 5))
                ctx.stroke(tick, with: .color(pal.muted), lineWidth: 2)
                ctx.draw(Text("N").font(.system(size: 10, weight: .bold)).foregroundColor(pal.muted),
                         at: CGPoint(x: c.x, y: c.y - r + 13))
            }
            // Gần nhất trước trong danh sách → vẽ ngược để chấm gần nhất nằm trên cùng.
            for i in stride(from: zs.count - 1, through: 0, by: -1) {
                let z = zs[i]
                let rr = r * CGFloat(radarScale(z.d))
                let a = Double(z.b) * Double.pi / 180
                let p = CGPoint(x: c.x + rr * CGFloat(sin(a)), y: c.y - rr * CGFloat(cos(a)))
                let color = fz ? WatchPalette.icy.opacity(0.85) : WatchPalette.kind(z.k)
                if i == 0 {
                    ctx.fill(circle(p, 6), with: .color(color))
                    ctx.stroke(circle(p, 6), with: .color(fz ? WatchPalette.icy : Color.white), lineWidth: 1.5)
                } else {
                    ctx.fill(circle(p, 3.5), with: .color(color))
                    if fz { ctx.stroke(circle(p, 4.5), with: .color(WatchPalette.icy), lineWidth: 1) }
                }
            }
            // Người chạy ở tâm.
            ctx.fill(circle(c, 3), with: .color(pal.accent))
        }
        .accessibilityHidden(true)
    }
}

private func circle(_ c: CGPoint, _ r: CGFloat) -> Path {
    Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: r * 2, height: r * 2))
}
