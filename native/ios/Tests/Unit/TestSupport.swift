// Cổng giả (fake port) cho AppController trong unit test: không mạng, không GPS thật, không âm thanh.
// File này được biên dịch vào cả ZombieRunTests (iOS) và ZombieRunWatchTests (watchOS): chỉ dùng Foundation/XCTest.
// Mọi lớp Swift cài interface Kotlin đều kế thừa NSObject (giao thức ObjC do Kotlin/Native xuất ra).
import Foundation
import XCTest
import ZombieCore

/// Chờ tới khi `cond` đúng, vẫn chạy run loop chính (Dispatchers.Main của Kotlin = main queue).
@MainActor
func waitUntil(timeout: TimeInterval, _ cond: () -> Bool) -> Bool {
    let deadline = Date().addingTimeInterval(timeout)
    while Date() < deadline {
        if cond() { return true }
        RunLoop.main.run(until: Date().addingTimeInterval(0.05))
    }
    return cond()
}

/// Thư mục tạm riêng cho mỗi test, tự xoá khi test xong.
func makeTempDir(_ test: XCTestCase, prefix: String) throws -> URL {
    let dir = FileManager.default.temporaryDirectory
        .appendingPathComponent("\(prefix)-\(UUID().uuidString)", isDirectory: true)
    try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    test.addTeardownBlock {
        _ = try? FileManager.default.removeItem(at: dir)
    }
    return dir
}

final class FakeCancellable: NSObject, ZombieCore.Cancellable {
    private(set) var cancelled = false
    func cancel() { cancelled = true }
}

final class FakeClocks: NSObject, Clocks {
    func wallMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
    func monotonicMs() -> Int64 { Int64(ProcessInfo.processInfo.systemUptime * 1000) }
}

final class FakeLogger: NSObject, ZombieCore.Logger {
    private let lock = NSLock()
    private var buf: [String] = []
    var lines: [String] { lock.withLock { buf } }
    func log(tag: String, msg: String) { lock.withLock { buf.append("\(tag): \(msg)") } }
}

/// FileStore trong bộ nhớ. Có khoá: cache dữ liệu đường được đọc / ghi ở luồng nền (AppController.roadParseContext)
/// trong khi lịch sử chạy đọc / ghi ở main; Dictionary của Swift không an toàn đa luồng.
final class MemoryFileStore: NSObject, FileStore {
    private let lock = NSLock()
    private var files: [String: (text: String, ms: Int64)] = [:]
    func read(name: String) -> String? { lock.withLock { files[name]?.text } }
    func write(name: String, text: String) -> Bool {
        lock.withLock { files[name] = (text, Int64(Date().timeIntervalSince1970 * 1000)) }
        return true
    }
    func modifiedMs(name: String) -> Int64 { lock.withLock { files[name]?.ms ?? -1 } }
    func delete(name: String) { lock.withLock { files[name] = nil } }
    func list() -> [String] { lock.withLock { Array(files.keys) } }
}

/// Overpass giả, không mạng thật. Mặc định tải được "vùng không có con đường nào" (app chỉ vào ván khi đã tải được
/// dữ liệu đường); offline = true: mọi yêu cầu lỗi mạng.
final class OfflineHttp: NSObject, HttpPort {
    private(set) var calls = 0
    var offline = false
    func post(url: String, body: String, headers: [String: String], timeoutMs: Int64,
              cb: HttpCallback) -> ZombieCore.Cancellable {
        calls += 1
        let down = offline
        DispatchQueue.main.async {
            if down {
                cb.onResult(status: 0, body: nil, error: "offline (unit test)")
            } else {
                cb.onResult(status: 200, body: "{\"elements\":[]}", error: nil)
            }
        }
        return FakeCancellable()
    }
}

final class FakeLocationEngine: NSObject, LocationEngine {
    private(set) var started = 0
    private(set) var stopped = 0
    private(set) var modes: [LocationMode] = []
    private(set) var sink: LocationSink?
    func start(sink: LocationSink) {
        started += 1
        self.sink = sink
    }
    func stop() {
        stopped += 1
        sink = nil
    }
    func applyMode(mode: LocationMode) { modes.append(mode) }
}

final class FakeFeedback: NSObject, FeedbackPort {
    private(set) var vibrations: [String] = []
    private(set) var beeps: [String] = []
    func vibrate(kind: String) { vibrations.append(kind) }
    func vibratePattern(pattern: [KotlinLong]) { vibrations.append("pattern:\(pattern.count)") }
    func beep(kind: String) { beeps.append(kind) }
}

/// Phát "xong" ngay (bất đồng bộ trên main) để hàng đợi giọng nói của core không bị kẹt.
final class InstantClips: NSObject, ClipPlayerPort {
    private(set) var played = 0
    func play(lang: String, pack: String, clipIds: [String], done: DoneCallback) {
        played += 1
        DispatchQueue.main.async { done.done(ok: true) }
    }
    func stop() {}
}

final class NoResources: NSObject, ResourcePort {
    func readText(path: String) -> String? { nil }
}

final class RecordingListener: NSObject, AppListener {
    private(set) var changes = 0
    private(set) var events: [SessionEvent] = []
    func onStateChanged() { changes += 1 }
    func onEvent(e: SessionEvent) { events.append(e) }
}

struct FakePorts {
    let kv = MemoryKV()
    let clocks = FakeClocks()
    let logger = FakeLogger()
    let files = MemoryFileStore()
    let http = OfflineHttp()
    let location = FakeLocationEngine()
    let feedback = FakeFeedback()
    let clips = InstantClips()
    let resources = NoResources()

    func platform(lang: String = "vi", profile: RuntimeProfile = RuntimeProfile.companion.PHONE) -> ZombieCore.Platform {
        ZombieCore.Platform(
            kv: kv, clocks: clocks, logger: logger, files: files, http: http,
            location: location, feedback: feedback, clips: clips, resources: resources,
            navLanguage: lang, profile: profile, debug: true
        )
    }
}
