// Định dạng số liệu chạy (giống fmt_time / fmt_dist / fmt_kmh / fmt_pace của core, đơn vị mét) và ngày giờ theo
// ngôn ngữ app. Viết lại bằng Swift để UI không gọi sang Kotlin mỗi khung hình. Kèm vài phép tính địa lý cho radar.
import Foundation
import ZombieCore

enum Formatters {
    /// "m:ss" hoặc "h:mm:ss" (fmt_time).
    static func duration(_ seconds: Double) -> String {
        let t = max(0, Int((seconds.isFinite ? seconds : 0).rounded()))
        let h = t / 3600
        let m = (t % 3600) / 60
        let s = t % 60
        if h > 0 {
            return String(format: "%d:%02d:%02d", h, m, s)
        }
        return String(format: "%02d:%02d", m, s)
    }

    /// "850 m" hoặc "1.23 km" (fmt_dist; dấu chấm thập phân như core để khớp câu chia sẻ).
    static func distance(_ meters: Double) -> String {
        let d = meters.isFinite ? meters : 0
        if d >= 1000 {
            return String(format: "%.2f km", d / 1000.0)
        }
        return "\(Int(d.rounded())) m"
    }

    /// "8.6 km/h" (fmt_kmh).
    static func speed(_ mps: Double) -> String {
        let v = mps.isFinite ? mps : 0
        return String(format: "%.1f km/h", v * 3.6)
    }

    /// "5:42 /km"; "--" khi gần như đứng yên (fmt_pace).
    static func pace(_ mps: Double) -> String {
        if !mps.isFinite || mps < 0.3 { return "--" }
        let secPerKm = 1000.0 / mps
        if secPerKm > 3600 { return "--" }
        // Giống hệt core (kể cả "5:60 /km" khi giây làm tròn lên 60) để iPhone, đồng hồ và Android hiện như nhau.
        let m = Int(floor(secPerKm / 60))
        let s = Int((secPerKm.truncatingRemainder(dividingBy: 60)).rounded())
        return String(format: "%d:%02d /km", m, s)
    }

    /// Như distance(_:); quãng đường không phụ thuộc ngôn ngữ (giống fmt_dist của core).
    static func distance(_ meters: Double, lang: Lang) -> String {
        return distance(meters)
    }

    /// Ngày giờ ngắn theo ngôn ngữ app.
    static func date(_ epochMs: Int64, lang: Lang) -> String {
        return dateTime(epochMs, lang: lang.id)
    }

    /// Ngày giờ ngắn theo ngôn ngữ app (vi-VN / ja-JP / en-US).
    static func dateTime(_ epochMs: Int64, lang: String) -> String {
        let f = dateFormatter(lang)
        return f.string(from: Date(timeIntervalSince1970: Double(epochMs) / 1000.0))
    }

    private static var formatters: [String: DateFormatter] = [:]

    private static func dateFormatter(_ lang: String) -> DateFormatter {
        if let f = formatters[lang] { return f }
        let f = DateFormatter()
        f.locale = Locale(identifier: langTag(lang))
        f.dateStyle = .short
        f.timeStyle = .short
        formatters[lang] = f
        return f
    }

    static func langTag(_ lang: String) -> String {
        switch lang {
        case "vi": return "vi-VN"
        case "ja": return "ja-JP"
        default: return "en-US"
        }
    }

    /// Thay "{khoá}" trong chuỗi i18n bằng giá trị.
    static func fill(_ template: String, _ args: [String: String]) -> String {
        var out = template
        for (k, v) in args {
            out = out.replacingOccurrences(of: "{\(k)}", with: v)
        }
        return out
    }

    /// Số như String(x) của JS cho tham số i18n: 4.5 → "4.5", 7.0 → "7".
    static func jsNumber(_ x: Double) -> String {
        if x.isFinite && x == x.rounded() && abs(x) < 1e15 {
            return String(Int64(x))
        }
        return String(x)
    }
}

/// Phép tính địa lý nhỏ (radar, bản đồ): khoảng cách haversine và phương vị.
enum GeoMath {
    static let earthRadiusM: Double = 6_371_008.8

    static func distance(_ aLat: Double, _ aLng: Double, _ bLat: Double, _ bLng: Double) -> Double {
        let p1 = aLat * Double.pi / 180
        let p2 = bLat * Double.pi / 180
        let dp = (bLat - aLat) * Double.pi / 180
        let dl = (bLng - aLng) * Double.pi / 180
        let h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * earthRadiusM * atan2(sqrt(h), sqrt(max(0, 1 - h)))
    }

    /// Phương vị từ a tới b, độ (0 = Bắc, theo chiều kim đồng hồ).
    static func bearing(_ aLat: Double, _ aLng: Double, _ bLat: Double, _ bLng: Double) -> Double {
        let p1 = aLat * Double.pi / 180
        let p2 = bLat * Double.pi / 180
        let dl = (bLng - aLng) * Double.pi / 180
        let y = sin(dl) * cos(p2)
        let x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        let deg = atan2(y, x) * 180 / Double.pi
        return (deg + 360).truncatingRemainder(dividingBy: 360)
    }
}
