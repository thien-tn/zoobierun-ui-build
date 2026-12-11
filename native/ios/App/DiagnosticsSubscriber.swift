// Ghi chẩn đoán MetricKit (lý do app bị thoát, crash, treo, tốn pin...) ra tệp JSON trong
// Application Support/diagnostics. Không dùng SDK bên thứ ba; tệp chỉ nằm trên máy (đọc khi người dùng gửi log).
import Foundation
import MetricKit

final class DiagnosticsSubscriber: NSObject, MXMetricManagerSubscriber {
    static let shared = DiagnosticsSubscriber()
    private var started = false
    /// Giữ tối đa chừng này tệp (xoá tệp cũ nhất).
    private let maxFiles = 30

    func start() {
        if started { return }
        started = true
        MXMetricManager.shared.add(self)
    }

    // Báo cáo số liệu hằng ngày: gồm applicationExitMetrics (số lần thoát theo lý do: bộ nhớ, watchdog, CPU...).
    func didReceive(_ payloads: [MXMetricPayload]) {
        for p in payloads {
            write(p.jsonRepresentation(), kind: "metric")
        }
    }

    // Chẩn đoán: crash, treo, ghi đĩa quá mức, CPU quá mức.
    func didReceive(_ payloads: [MXDiagnosticPayload]) {
        for p in payloads {
            write(p.jsonRepresentation(), kind: "diag")
        }
    }

    private func write(_ data: Data, kind: String) {
        let dir = DiagnosticsSubscriber.directory()
        let stamp = Int64(Date().timeIntervalSince1970 * 1000)
        let url = dir.appendingPathComponent("\(kind)-\(stamp)-\(UUID().uuidString.prefix(6)).json")
        do {
            try data.write(to: url, options: [.atomic])
        } catch {
            NSLog("Diagnostics: không ghi được %@", url.lastPathComponent)
        }
        prune(dir)
    }

    private func prune(_ dir: URL) {
        let fm = FileManager.default
        guard let names = try? fm.contentsOfDirectory(atPath: dir.path) else { return }
        let files = names.filter { $0.hasSuffix(".json") }.sorted { a, b in
            DiagnosticsSubscriber.stamp(a) < DiagnosticsSubscriber.stamp(b)
        }
        if files.count <= maxFiles { return }
        for name in files.prefix(files.count - maxFiles) {
            try? fm.removeItem(at: dir.appendingPathComponent(name))
        }
    }

    private static func stamp(_ name: String) -> Int64 {
        let parts = name.split(separator: "-")
        if parts.count >= 2, let v = Int64(parts[1]) { return v }
        return 0
    }

    /// Thư mục Application Support/diagnostics.
    static func directory() -> URL {
        return AppInfo.appSupportDir("diagnostics")
    }
}
