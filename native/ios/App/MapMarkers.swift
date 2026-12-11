// Ảnh biểu tượng trên bản đồ (vẽ MỘT lần bằng UIGraphicsImageRenderer rồi style.setImage; MapLibre giữ trên GPU,
// cập nhật vị trí chỉ đổi GeoJSON) và các hàm dựng chuỗi GeoJSON cho nguồn của app.
// Zombie giống `.zmk` của PWA: 🧟 trong hình tròn tối, viền theo loại + quầng sáng; biến thể đóng băng / bị mồi nhử.
import UIKit
import ZombieCore

enum MapMarkers {
    static let imgWalker = "zr-z-walker"
    static let imgRunner = "zr-z-runner"
    static let imgTank = "zr-z-tank"
    static let imgFrozen = "zr-z-frozen"
    static let imgDecoy = "zr-z-decoy"
    static let imgArrow = "zr-me-arrow-img"

    /// Đường kính hình tròn ở icon-size 1 (tank, 44 pt); walker/runner thu nhỏ còn 36 pt.
    static let circlePt: CGFloat = 44
    static let glowPt: CGFloat = 8
    static let smallScale: Double = 36.0 / 44.0

    static func uiColor(argb: Int64) -> UIColor {
        let v = UInt64(bitPattern: argb) & 0xFFFF_FFFF
        return UIColor(red: CGFloat((v >> 16) & 0xFF) / 255, green: CGFloat((v >> 8) & 0xFF) / 255,
                       blue: CGFloat(v & 0xFF) / 255, alpha: CGFloat((v >> 24) & 0xFF) / 255)
    }

    static func uiColor(rgb: UInt32) -> UIColor {
        return uiColor(argb: Int64(0xFF00_0000) | Int64(rgb))
    }

    static func imageFor(_ kind: ZombieKind, frozen: Bool, decoy: Bool) -> String {
        if frozen { return imgFrozen }
        if decoy { return imgDecoy }
        if kind == ZombieKind.runner { return imgRunner }
        if kind == ZombieKind.tank { return imgTank }
        return imgWalker
    }

    static func baseScale(_ kind: ZombieKind) -> Double {
        return kind == ZombieKind.tank ? 1.0 : smallScale
    }

    /// 5 ảnh zombie theo tên (accent của walker = neon gốc, giống mọi bảng màu như bản Android).
    static func zombieImages() -> [String: UIImage] {
        return [
            imgWalker: zombie(ring: uiColor(rgb: 0xBCFF36), ice: false, faded: false),
            imgRunner: zombie(ring: uiColor(rgb: 0xFF6068), ice: false, faded: false),
            imgTank: zombie(ring: uiColor(rgb: 0xC084FC), ice: false, faded: false),
            imgFrozen: zombie(ring: uiColor(rgb: 0x7DD3FC), ice: true, faded: false),
            imgDecoy: zombie(ring: uiColor(rgb: 0x8A949C), ice: false, faded: true),
        ]
    }

    private static func zombie(ring: UIColor, ice: Bool, faded: Bool) -> UIImage {
        let side = circlePt + 2 * glowPt
        let r = circlePt / 2
        let c = CGPoint(x: side / 2, y: side / 2)
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: side, height: side))
        return renderer.image { rc in
            let g = rc.cgContext
            // Nền tối + quầng sáng màu viền.
            g.saveGState()
            if !faded {
                g.setShadow(offset: .zero, blur: glowPt * 0.9, color: ring.withAlphaComponent(0.6).cgColor)
            }
            g.setFillColor(uiColor(argb: 0xE008_0B0E).cgColor)
            g.fillEllipse(in: CGRect(x: c.x - r + 1, y: c.y - r + 1, width: 2 * r - 2, height: 2 * r - 2))
            g.restoreGState()
            // Emoji 🧟; mờ đi khi bị mồi nhử.
            let font = UIFont.systemFont(ofSize: 26)
            let emoji = NSAttributedString(string: "🧟", attributes: [.font: font])
            let es = emoji.size()
            g.saveGState()
            if faded { g.setAlpha(0.55) }
            emoji.draw(at: CGPoint(x: c.x - es.width / 2, y: c.y - es.height / 2))
            g.restoreGState()
            if ice {
                g.setFillColor(uiColor(argb: 0x557D_D3FC).cgColor)
                g.fillEllipse(in: CGRect(x: c.x - r + 2, y: c.y - r + 2, width: 2 * r - 4, height: 2 * r - 4))
                drawCentered("❄", size: 13, color: ring, at: CGPoint(x: c.x + r * 0.62, y: c.y - r * 0.42))
            }
            g.setStrokeColor(ring.withAlphaComponent(faded ? 0.67 : 1).cgColor)
            g.setLineWidth(2.4)
            g.strokeEllipse(in: CGRect(x: c.x - r + 1.2, y: c.y - r + 1.2, width: 2 * r - 2.4, height: 2 * r - 2.4))
            if faded {
                // "?": zombie đang đuổi theo mồi nhử, không phải bạn.
                drawCentered("?", size: 14, color: uiColor(rgb: 0xF5F8FA), at: CGPoint(x: c.x + r * 0.62, y: c.y - r * 0.38), bold: true)
            }
        }
    }

    /// Điểm sắp xuất hiện: vòng vàng 44 pt, nền vàng 15 %, số giây đếm ngược ở giữa (vẽ vào ảnh để không phụ thuộc
    /// glyph của style; style dự phòng offline không có glyph).
    static func pending(_ n: Int) -> UIImage {
        let side: CGFloat = 48
        let r: CGFloat = 22
        let c = CGPoint(x: side / 2, y: side / 2)
        let warn = uiColor(rgb: 0xFFC45B)
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: side, height: side))
        return renderer.image { rc in
            let g = rc.cgContext
            let rect = CGRect(x: c.x - r + 1.5, y: c.y - r + 1.5, width: 2 * r - 3, height: 2 * r - 3)
            g.setFillColor(warn.withAlphaComponent(0.15).cgColor)
            g.fillEllipse(in: rect)
            g.setStrokeColor(warn.cgColor)
            g.setLineWidth(3)
            g.strokeEllipse(in: rect)
            drawCentered(String(n), size: 17, color: warn, at: c, bold: true)
        }
    }

    /// Mũi tên hướng chạy: ảnh vuông 56 pt, đỉnh tam giác ở mép trên, xoay quanh tâm bằng icon-rotate.
    static func arrow(accentARGB: Int64) -> UIImage {
        let side: CGFloat = 56
        let cx = side / 2
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: side, height: side))
        return renderer.image { rc in
            let g = rc.cgContext
            g.move(to: CGPoint(x: cx, y: 1))
            g.addLine(to: CGPoint(x: cx + 8, y: 15))
            g.addLine(to: CGPoint(x: cx, y: 12))
            g.addLine(to: CGPoint(x: cx - 8, y: 15))
            g.closePath()
            g.setFillColor(uiColor(argb: accentARGB).cgColor)
            g.setStrokeColor(uiColor(rgb: 0x080B0E).cgColor)
            g.setLineWidth(1.5)
            g.setLineJoin(.round)
            g.drawPath(using: .fillStroke)
        }
    }

    private static func drawCentered(_ s: String, size: CGFloat, color: UIColor, at p: CGPoint, bold: Bool = false) {
        let font = bold ? UIFont.boldSystemFont(ofSize: size) : UIFont.systemFont(ofSize: size)
        let a = NSAttributedString(string: s, attributes: [.font: font, .foregroundColor: color])
        let sz = a.size()
        a.draw(at: CGPoint(x: p.x - sz.width / 2, y: p.y - sz.height / 2))
    }
}

/// Dựng chuỗi GeoJSON (StringBuilder thủ công: rẻ hơn JSONSerialization cho vài chục điểm mỗi giây).
enum MapGeoJSON {
    static let empty = "{\"type\":\"FeatureCollection\",\"features\":[]}"

    /// Điểm người chạy; "h" (độ, từ Bắc theo chiều kim đồng hồ) chỉ có khi biết hướng.
    static func me(lat: Double, lng: Double, heading: Double?) -> String {
        var s = "{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":["
        s += "\(lng),\(lat)]},\"properties\":{"
        if let h = heading, h.isFinite {
            s += "\"h\":\(h)"
        }
        s += "}}]}"
        return s
    }

    /// Zombie: img, s (icon-size gồm hệ số "bật ra"), op (mờ khi bị mồi nhử), k (zombie gần nhất vẽ trên cùng),
    /// hr (bán kính vòng trắng, chỉ zombie gần nhất).
    static func zombies(_ v: SessionView, frozen: Bool, popScale: (String) -> Double) -> String {
        var s = "{\"type\":\"FeatureCollection\",\"features\":["
        let decoys = v.rewards.decoyIds
        let nearestId = v.nearest?.id
        var first = true
        for z in v.zombies {
            let nearest = z.id == nearestId
            let decoy = decoys.contains(z.id)
            let scale = MapMarkers.baseScale(z.kind) * popScale(z.id)
            if !first { s += "," }
            first = false
            s += "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[\(z.pos.lng),\(z.pos.lat)]},"
            s += "\"properties\":{\"img\":\"\(MapMarkers.imageFor(z.kind, frozen: frozen, decoy: decoy))\""
            s += ",\"s\":\(scale),\"op\":\(decoy ? 0.7 : 1.0),\"k\":\(nearest ? 1 : 0)"
            if nearest {
                s += ",\"hr\":\(z.kind == ZombieKind.tank ? 25 : 21)"
            }
            s += "}}"
        }
        s += "]}"
        return s
    }

    /// Điểm sắp xuất hiện; img = ảnh vòng cảnh báo với số giây còn lại (làm tròn lên).
    static func pending(_ v: SessionView, image: (Int) -> String) -> String {
        if v.pending.isEmpty { return empty }
        var s = "{\"type\":\"FeatureCollection\",\"features\":["
        var first = true
        for p in v.pending {
            let left = max(0, Int(ceil(p.spawnAtS - v.elapsedS)))
            if !first { s += "," }
            first = false
            s += "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[\(p.pos.lng),\(p.pos.lat)]},"
            s += "\"properties\":{\"img\":\"\(image(left))\"}}"
        }
        s += "]}"
        return s
    }

    /// LineString của track[from, to); dưới 2 điểm → rỗng.
    static func track(_ t: [TrackPoint], from: Int, to: Int) -> String {
        if to - from < 2 { return empty }
        var s = "{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":["
        s.reserveCapacity(s.count + (to - from) * 40)
        for i in from..<to {
            let p = t[i]
            if i > from { s += "," }
            s += "[\(p.lng),\(p.lat)]"
        }
        s += "]}}]}"
        return s
    }
}

/// Style dự phòng + hàm nội suy cho bản đồ.
enum MapStyleFallback {
    static let json = "{\"version\":8,\"name\":\"zr-offline\",\"sources\":{},\"layers\":[{\"id\":\"zr-bg\",\"type\":\"background\",\"paint\":{\"background-color\":\"#080B0E\"}}]}"

    /// Style cục bộ (mất mạng, chưa có cache): chỉ nền tối, để vẫn vẽ người chạy / zombie.
    static func url() -> URL? {
        let url = AppInfo.cachesDir("map").appendingPathComponent("offline-style.json")
        if !FileManager.default.fileExists(atPath: url.path) {
            try? json.data(using: .utf8)?.write(to: url, options: [.atomic])
        }
        return url
    }

    /// easeOutBack: vượt nhẹ quá 1 rồi về 1 (cảm giác "bật").
    static func easeOutBack(_ t: Double) -> Double {
        let c1 = 1.70158
        let c3 = c1 + 1
        let u = t - 1
        return 1 + c3 * u * u * u + c1 * u * u
    }
}
