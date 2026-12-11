// Lưu khoá-giá trị (port KV của core Store). Khoá nhỏ (prefs, ví EXP...) ở UserDefaults; khoá lớn (lịch sử chạy,
// phiên dở dang, hàng đợi / cách ly bản ghi đồng hồ) ở FileKV: mỗi khoá một tệp trong Application Support, ghi nguyên tử.
// UserDefaults không dành cho dữ liệu cỡ MB: cả plist được nạp vào RAM lúc mở app và ghi lại cả khối mỗi lần đổi.
import Foundation
import ZombieCore

/// KV trên UserDefaults (bộ "zr.kv" riêng để không lẫn với khoá của hệ thống / tham số dòng lệnh).
final class UserDefaultsKV: NSObject, KV {
    private let defaults: UserDefaults

    init(suiteName: String?) {
        self.defaults = (suiteName.flatMap { UserDefaults(suiteName: $0) }) ?? UserDefaults.standard
        super.init()
    }

    func getItem(k: String) -> String? {
        return defaults.string(forKey: k)
    }

    func setItem(k: String, v: String) {
        defaults.set(v, forKey: k)
    }

    func removeItem(k: String) {
        defaults.removeObject(forKey: k)
    }
}

/// KV trên tệp: mỗi khoá là một tệp UTF-8 trong Application Support/<folder>. Đọc có bộ đệm RAM; ghi chạy nền trên
/// hàng đợi nối tiếp (ghi nguyên tử: tệp tạm rồi đổi tên), đọc lại ngay sau khi ghi vẫn đúng nhờ bộ đệm.
/// Gọi [flush] trước khi app vào nền / bị tắt để chắc chắn dữ liệu đã xuống đĩa.
final class FileKV: NSObject, KV {
    private let dir: URL
    /// Hàng đợi ghi dùng chung mọi instance: instance mới đọc trượt bộ đệm thì chờ các lần ghi đang xếp hàng trước
    /// (instance mới cùng thư mục luôn thấy giá trị vừa ghi).
    private static let queue = DispatchQueue(label: "zr.filekv", qos: .utility)
    private var queue: DispatchQueue { return FileKV.queue }
    private let lock = NSLock()
    /// Bộ đệm: giá trị đã đọc / ghi. NSNull = đã biết là không có.
    private var cache: [String: Any] = [:]

    /// Thư mục Application Support/<folder>.
    init(folder: String) {
        self.dir = AppInfo.appSupportDir(folder)
        super.init()
    }

    /// Thư mục bất kỳ (test): [url] là thư mục chứa mỗi khoá một tệp; tự tạo nếu chưa có.
    init(url: URL) {
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true, attributes: nil)
        self.dir = url
        super.init()
    }

    private func url(_ k: String) -> URL {
        return dir.appendingPathComponent(AppInfo.fileName(forKey: k) + ".txt")
    }

    func getItem(k: String) -> String? {
        lock.lock()
        if let hit = cache[k] {
            lock.unlock()
            return hit as? String
        }
        lock.unlock()
        // Trượt bộ đệm (hiếm: lần đọc đầu mỗi khoá): chờ lần ghi đang xếp hàng (có thể của instance khác) xuống đĩa.
        queue.sync {}
        let text = try? String(contentsOf: url(k), encoding: .utf8)
        lock.lock()
        // Có thể đã có lần ghi xen vào giữa lúc đọc: giá trị trong bộ đệm mới hơn.
        if cache[k] == nil {
            cache[k] = text ?? NSNull()
        }
        let out = cache[k] as? String
        lock.unlock()
        return out
    }

    func setItem(k: String, v: String) {
        lock.lock()
        cache[k] = v
        lock.unlock()
        let target = url(k)
        queue.async {
            guard let data = v.data(using: .utf8) else { return }
            do {
                try data.write(to: target, options: [.atomic])
            } catch {
                NSLog("FileKV: không ghi được %@: %@", k, String(describing: error))
            }
        }
    }

    func removeItem(k: String) {
        lock.lock()
        cache[k] = NSNull()
        lock.unlock()
        let target = url(k)
        queue.async {
            try? FileManager.default.removeItem(at: target)
        }
    }

    /// Chờ mọi lần ghi đang xếp hàng xong (gọi trên main khi app vào nền; thường chỉ vài ms).
    func flush() {
        queue.sync {}
    }
}

/// KV định tuyến: khoá lớn sang FileKV, còn lại UserDefaults.
final class HybridKV: NSObject, KV {
    let small: UserDefaultsKV
    let large: FileKV

    init(small: UserDefaultsKV, large: FileKV) {
        self.small = small
        self.large = large
        super.init()
    }

    /// Khoá có thể lớn: lịch sử (zr.runs.v1), phiên dở dang (zr.session.v1, track tới 5000 điểm), và các danh sách
    /// của liên kết đồng hồ (hàng đợi bản ghi, cách ly). So theo chuỗi con để khoá mới của :shared cũng vào đúng chỗ.
    // CONTRACT: khoá hàng đợi / cách ly của :shared có chứa "outbox", "quarantine" hoặc "runs" (nếu không thì vẫn
    // lưu đúng trong UserDefaults, chỉ kém hiệu quả).
    private func isLarge(_ k: String) -> Bool {
        if k == StoreConfig.shared.runsKey || k == StoreConfig.shared.sessionKey { return true }
        let lower = k.lowercased()
        return lower.contains("runs") || lower.contains("session") || lower.contains("outbox") || lower.contains("quarantine")
    }

    func getItem(k: String) -> String? {
        return isLarge(k) ? large.getItem(k: k) : small.getItem(k: k)
    }

    func setItem(k: String, v: String) {
        if isLarge(k) {
            large.setItem(k: k, v: v)
        } else {
            small.setItem(k: k, v: v)
        }
    }

    func removeItem(k: String) {
        if isLarge(k) {
            large.removeItem(k: k)
        } else {
            small.removeItem(k: k)
        }
    }

    func flush() {
        large.flush()
    }
}

/// FileStore cho bộ đệm Overpass: Caches/<folder>, ghi nguyên tử. Hệ thống có thể xoá thư mục này khi thiếu chỗ;
/// :shared coi tệp mất như cache miss.
final class CachesFileStore: NSObject, FileStore {
    private let dir: URL

    init(folder: String) {
        self.dir = AppInfo.cachesDir(folder)
        super.init()
    }

    /// Thư mục bất kỳ (test); tự tạo nếu chưa có.
    init(directory: URL) {
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.dir = directory
        super.init()
    }

    private func url(_ name: String) -> URL {
        return dir.appendingPathComponent(AppInfo.fileName(forKey: name))
    }

    func read(name: String) -> String? {
        return try? String(contentsOf: url(name), encoding: .utf8)
    }

    func write(name: String, text: String) -> Bool {
        guard let data = text.data(using: .utf8) else { return false }
        do {
            try data.write(to: url(name), options: [.atomic])
            return true
        } catch {
            return false
        }
    }

    func modifiedMs(name: String) -> Int64 {
        let attrs = try? FileManager.default.attributesOfItem(atPath: url(name).path)
        guard let date = attrs?[FileAttributeKey.modificationDate] as? Date else { return -1 }
        return Int64(date.timeIntervalSince1970 * 1000.0)
    }

    func delete(name: String) {
        try? FileManager.default.removeItem(at: url(name))
    }

    func list() -> [String] {
        let names = (try? FileManager.default.contentsOfDirectory(atPath: dir.path)) ?? []
        return names.filter { !$0.hasPrefix(".") }.map { AppInfo.key(fromFileName: $0) }
    }
}
