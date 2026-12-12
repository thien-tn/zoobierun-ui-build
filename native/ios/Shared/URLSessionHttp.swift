// HttpPort trên URLSession (POST form-urlencoded tới Overpass). Bộ đệm đĩa do :shared tự quản (FileStore), nên
// URLSession không giữ cache / cookie. Callback luôn được gọi đúng một lần, trên main thread.
import Foundation
import ZombieCore

/// Một yêu cầu đang chạy; cancel() huỷ task (callback vẫn được gọi một lần với lỗi "cancelled").
// CONTRACT: :shared khai báo `interface Cancellable { fun cancel() }` (dùng cho HttpPort.post và addListener).
final class HttpTask: NSObject, ZombieCore.Cancellable {
    fileprivate var task: URLSessionDataTask?

    func cancel() {
        task?.cancel()
    }
}

final class URLSessionHttp: NSObject, HttpPort {
    private let session: URLSession
    private let userAgent: String

    override init() {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.urlCache = nil
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        cfg.httpCookieStorage = nil
        cfg.httpShouldSetCookies = false
        cfg.waitsForConnectivity = false
        cfg.httpMaximumConnectionsPerHost = 2
        // Overpass có thể chậm; hạn từng yêu cầu đặt theo timeoutMs ở request.
        cfg.timeoutIntervalForResource = 120
        self.session = URLSession(configuration: cfg)
        #if os(watchOS)
        self.userAgent = "ZombieRun-watchOS/" + AppInfo.version
        #else
        self.userAgent = "ZombieRun-iOS/" + AppInfo.version
        #endif
        super.init()
    }

    func post(url: String, body: String, headers: [String: String], timeoutMs: Int64, cb: HttpCallback) -> ZombieCore.Cancellable {
        let handle = HttpTask()
        guard let u = URL(string: url) else {
            DispatchQueue.main.async {
                cb.onResult(status: 0, body: nil, error: "bad url")
            }
            return handle
        }
        var req = URLRequest(url: u)
        req.httpMethod = "POST"
        req.httpBody = body.data(using: .utf8)
        req.timeoutInterval = max(1.0, Double(timeoutMs) / 1000.0)
        req.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("application/x-www-form-urlencoded; charset=UTF-8", forHTTPHeaderField: "Content-Type")
        for (k, v) in headers {
            req.setValue(v, forHTTPHeaderField: k)
        }
        let task = session.dataTask(with: req) { data, response, error in
            let status: Int32
            if let http = response as? HTTPURLResponse {
                status = Int32(http.statusCode)
            } else {
                status = 0
            }
            var text: String? = nil
            if let d = data, error == nil {
                text = String(data: d, encoding: .utf8)
            }
            var err: String? = nil
            if let e = error {
                let ns = e as NSError
                if ns.domain == NSURLErrorDomain && ns.code == NSURLErrorTimedOut {
                    err = "timeout"
                } else if ns.domain == NSURLErrorDomain && ns.code == NSURLErrorCancelled {
                    err = "cancelled"
                } else {
                    err = ns.localizedDescription
                }
            }
            let finalStatus: Int32 = (error != nil) ? 0 : status
            // Retry-After dạng số giây (Overpass 429 / 5xx); dạng ngày tháng thì bỏ qua như bản Android.
            let retryAfter: Int64 = (response as? HTTPURLResponse)?
                .value(forHTTPHeaderField: "Retry-After")
                .flatMap { Int64($0.trimmingCharacters(in: .whitespaces)) } ?? 0
            DispatchQueue.main.async {
                if retryAfter > 0 {
                    cb.onRetryAfter(seconds: retryAfter)
                }
                cb.onResult(status: finalStatus, body: text, error: err)
            }
        }
        handle.task = task
        task.resume()
        return handle
    }
}

#if DEBUG
/// Chỉ cho test UI (-zr_roads stub): Overpass giả trả ngay "vùng không có con đường nào", để luồng test không phụ
/// thuộc máy chủ Overpass công cộng (app không cho vào ván khi chưa tải được dữ liệu đường).
final class StubRoadsHttp: NSObject, HttpPort {
    func post(url: String, body: String, headers: [String: String], timeoutMs: Int64, cb: HttpCallback) -> ZombieCore.Cancellable {
        DispatchQueue.main.async {
            cb.onResult(status: 200, body: "{\"elements\":[]}", error: nil)
        }
        return HttpTask()
    }
}
#endif
