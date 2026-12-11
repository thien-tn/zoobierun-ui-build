// Radar tròn (port src/ui/radar.ts): người chạy ở tâm, hướng chạy luôn hướng lên; zombie theo hướng tương đối +
// khoảng cách, thang căn bậc hai (vùng gần chiếm nhiều diện tích). Zombie sắp xuất hiện: tam giác vàng nhấp nháy.
// Chỉ nhấp nháy (TimelineView ~15 fps) khi có zombie sắp xuất hiện / đang áp sát; còn lại vẽ tĩnh, chỉ vẽ lại khi
// SessionView đổi (~1 Hz).
import SwiftUI
import ZombieCore

struct RadarView: View {
    let view: SessionView
    let size: CGFloat

    var body: some View {
        let th = view.threat.id
        let alert = !view.pending.isEmpty || th == "approach" || th == "danger"
        TimelineView(.animation(minimumInterval: 1.0 / 15.0, paused: !alert)) { tl in
            let blink: Double = alert ? RadarDrawing.blinkValue(tl.date) : 1.0
            Canvas { ctx, sz in
                RadarDrawing.draw(ctx: ctx, size: sz, view: view, blink: blink)
            }
        }
        .frame(width: size, height: size)
    }
}

/// Vẽ radar (không phụ thuộc actor: gọi trong renderer của Canvas).
enum RadarDrawing {
    /// ZombieEngineConfig.zombie của core: approachM, dangerM, spawnMaxM.
    static let approachM: Double = 100
    static let dangerM: Double = 40
    static let maxM: Double = 400

    /// 0,45 → 1 → 0,45 mỗi 0,6 s.
    static func blinkValue(_ d: Date) -> Double {
        let t = d.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 0.6) / 0.6
        let tri = t < 0.5 ? t * 2 : (1 - t) * 2
        return 0.45 + 0.55 * tri
    }

    static func draw(ctx: GraphicsContext, size: CGSize, view v: SessionView, blink: Double) {
        let c = CGPoint(x: size.width / 2, y: size.height / 2)
        let r0 = min(size.width, size.height) / 2 - 6
        func rOf(_ d: Double) -> CGFloat {
            return r0 * CGFloat(sqrt(min(1.0, max(0.0, d) / maxM)))
        }
        func circle(_ r: CGFloat) -> Path {
            return Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: 2 * r, height: 2 * r))
        }
        // nền
        ctx.fill(circle(r0 + 4), with: .color(Color(argb: 0xD108_0E0A)))
        // vùng nguy hiểm
        let danger = v.threat.id == "danger"
        ctx.fill(circle(rOf(dangerM)), with: .color(Color(.sRGB, red: 1, green: 60 / 255, blue: 60 / 255, opacity: danger ? 0.28 : 0.12)))
        // vòng khoảng cách
        let ring = Color(.sRGB, red: 124 / 255, green: 252 / 255, blue: 106 / 255, opacity: 0.25)
        for d in [approachM, 200.0, maxM] {
            ctx.stroke(circle(rOf(d)), with: .color(ring), lineWidth: 1)
        }
        if r0 > 60 {
            let label = Color(.sRGB, red: 200 / 255, green: 1, blue: 200 / 255, opacity: 0.55)
            ctx.draw(Text("\(Int(approachM))").font(.system(size: 9)).foregroundColor(label),
                     at: CGPoint(x: c.x, y: c.y - rOf(approachM) + 8))
            ctx.draw(Text("\(Int(maxM)) m").font(.system(size: 9)).foregroundColor(label),
                     at: CGPoint(x: c.x, y: c.y - rOf(maxM) + 8))
        }

        if let fix = v.fix {
            let heading = fix.headingDeg?.doubleValue ?? 0
            func pos(_ lat: Double, _ lng: Double, _ d: Double) -> CGPoint {
                let rel = (GeoMath.bearing(fix.lat, fix.lng, lat, lng) - heading) * Double.pi / 180
                let r = rOf(d)
                return CGPoint(x: c.x + r * CGFloat(sin(rel)), y: c.y - r * CGFloat(cos(rel)))
            }
            // sắp xuất hiện
            let warn = Color(.sRGB, red: 1, green: 200 / 255, blue: 0, opacity: blink)
            for p in v.pending {
                let d = GeoMath.distance(fix.lat, fix.lng, p.pos.lat, p.pos.lng)
                let q = pos(p.pos.lat, p.pos.lng, d)
                let s: CGFloat = 6
                var tri = Path()
                tri.move(to: CGPoint(x: q.x, y: q.y - s))
                tri.addLine(to: CGPoint(x: q.x + s, y: q.y + s * 0.8))
                tri.addLine(to: CGPoint(x: q.x - s, y: q.y + s * 0.8))
                tri.closeSubpath()
                ctx.stroke(tri, with: .color(warn), lineWidth: 2)
            }
            // zombie
            let nearestId = v.nearest?.id
            for z in v.zombies {
                let d = GeoMath.distance(fix.lat, fix.lng, z.pos.lat, z.pos.lng)
                let q = pos(z.pos.lat, z.pos.lng, d)
                let alpha: Double = d > maxM ? 0.5 : 1.0
                let col = ThemeColors.kindColor(z.kind).opacity(alpha)
                let rad: CGFloat = z.kind == ZombieKind.tank ? 6 : 4.5
                ctx.fill(Path(ellipseIn: CGRect(x: q.x - rad, y: q.y - rad, width: 2 * rad, height: 2 * rad)), with: .color(col))
                if z.id == nearestId {
                    let rr = CGFloat(8 + 3 * blink)
                    ctx.stroke(Path(ellipseIn: CGRect(x: q.x - rr, y: q.y - rr, width: 2 * rr, height: 2 * rr)),
                               with: .color(col), lineWidth: 1.5)
                }
            }
        }
        // người chạy: mũi tên hướng lên
        var me = Path()
        me.move(to: CGPoint(x: c.x, y: c.y - 8))
        me.addLine(to: CGPoint(x: c.x + 6, y: c.y + 6))
        me.addLine(to: CGPoint(x: c.x, y: c.y + 3))
        me.addLine(to: CGPoint(x: c.x - 6, y: c.y + 6))
        me.closeSubpath()
        ctx.fill(me, with: .color(ThemeColors.track))
    }
}
