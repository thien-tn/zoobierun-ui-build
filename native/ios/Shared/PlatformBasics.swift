// Các adapter nhỏ cho port của :shared (Clocks, Logger, ResourcePort). Dùng chung iPhone + Apple Watch.
import Foundation
import os.log
import ZombieCore

/// Đồng hồ: giờ hệ thống (ms epoch) và đồng hồ đơn điệu (ms từ lúc khởi động máy, không nhảy khi đổi giờ).
final class AppClocks: NSObject, Clocks {
    func wallMs() -> Int64 {
        return Int64(Date().timeIntervalSince1970 * 1000.0)
    }

    func monotonicMs() -> Int64 {
        return Int64(ProcessInfo.processInfo.systemUptime * 1000.0)
    }
}

/// Ghi log qua os_log (xem bằng Console.app). Không dùng os.Logger để khỏi trùng tên với ZombieCore.Logger.
final class OSLogger: NSObject, ZombieCore.Logger {
    private let subsystem: String
    private var logs: [String: OSLog] = [:]
    private let lock = NSLock()

    init(subsystem: String) {
        self.subsystem = subsystem
        super.init()
    }

    func log(tag: String, msg: String) {
        lock.lock()
        let l: OSLog
        if let cached = logs[tag] {
            l = cached
        } else {
            l = OSLog(subsystem: subsystem, category: tag)
            logs[tag] = l
        }
        lock.unlock()
        os_log("%{public}@", log: l, type: .default, msg)
    }
}

/// Đọc tệp chữ trong bundle, đường dẫn tương đối, ví dụ "voice/packs.json", "voice/vi/ngoc-huyen/index.json".
/// Thư mục voice/ là folder reference (XcodeGen) nên nằm nguyên cấu trúc trong Bundle.main.resourceURL.
final class BundleResources: NSObject, ResourcePort {
    private let base: URL?

    init(bundle: Bundle) {
        self.base = bundle.resourceURL
        super.init()
    }

    func readText(path: String) -> String? {
        guard let base = base else { return nil }
        let clean = path.hasPrefix("/") ? String(path.dropFirst()) : path
        // Chặn đường dẫn thoát ra ngoài bundle.
        if clean.contains("..") { return nil }
        let url = base.appendingPathComponent(clean)
        return try? String(contentsOf: url, encoding: .utf8)
    }

    /// URL tệp trong bundle (cho ClipPlayer), nil nếu không có.
    func fileURL(_ path: String) -> URL? {
        guard let base = base else { return nil }
        let url = base.appendingPathComponent(path)
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }
}

/// Phiên bản app (CFBundleShortVersionString), dùng cho User-Agent và chẩn đoán.
enum AppInfo {
    static var version: String {
        let v = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String
        return v ?? "0"
    }

    static var build: String {
        let b = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String
        return b ?? "0"
    }

    /// Thư mục Application Support của app (tạo nếu chưa có).
    static func appSupportDir(_ sub: String) -> URL {
        let fm = FileManager.default
        let root = (try? fm.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true))
            ?? fm.temporaryDirectory
        let dir = root.appendingPathComponent(sub, isDirectory: true)
        if !fm.fileExists(atPath: dir.path) {
            try? fm.createDirectory(at: dir, withIntermediateDirectories: true, attributes: nil)
        }
        return dir
    }

    /// Thư mục Caches của app (hệ thống có thể xoá khi thiếu chỗ).
    static func cachesDir(_ sub: String) -> URL {
        let fm = FileManager.default
        let root = (try? fm.url(for: .cachesDirectory, in: .userDomainMask, appropriateFor: nil, create: true))
            ?? fm.temporaryDirectory
        let dir = root.appendingPathComponent(sub, isDirectory: true)
        if !fm.fileExists(atPath: dir.path) {
            try? fm.createDirectory(at: dir, withIntermediateDirectories: true, attributes: nil)
        }
        return dir
    }

    /// Tên tệp an toàn từ một khoá bất kỳ (percent-encode mọi ký tự ngoài chữ/số, đảo ngược được).
    static func fileName(forKey key: String) -> String {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-_")
        return key.addingPercentEncoding(withAllowedCharacters: allowed) ?? key
    }

    static func key(fromFileName name: String) -> String {
        return name.removingPercentEncoding ?? name
    }
}
