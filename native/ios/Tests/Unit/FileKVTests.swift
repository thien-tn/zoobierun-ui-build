// FileKV (Shared/): KV của core, mỗi khoá một tệp UTF-8 trong một thư mục, ghi nguyên tử trên hàng đợi nền (có bộ
// đệm RAM). Instance mới cùng thư mục phải đọc lại được ngay giá trị vừa ghi (chờ hàng đợi ghi khi trượt bộ đệm).
import XCTest
import ZombieCore
@testable import ZombieRun

final class FileKVTests: XCTestCase {
    @MainActor
    func testRoundTripAcrossInstances() throws {
        let dir = try makeTempDir(self, prefix: "zr-kv")
        let url = dir.appendingPathComponent("kv", isDirectory: true)
        let kv = FileKV(url: url)
        XCTAssertNil(kv.getItem(k: "missing"))
        kv.setItem(k: "a", v: "1")
        kv.setItem(k: "vi", v: "Chạy đi 🧟 — ゾンビ")
        kv.setItem(k: "json", v: "{\"x\":[1,2,3],\"q\":\"\\\"\"}")
        kv.setItem(k: "zr.runs.v1", v: "[]")
        kv.setItem(k: "gone", v: "x")
        kv.removeItem(k: "gone")
        kv.setItem(k: "a", v: "2")
        // Đọc lại từ bộ đệm của chính instance.
        XCTAssertEqual(kv.getItem(k: "a"), "2")
        XCTAssertNil(kv.getItem(k: "gone"))

        let again = FileKV(url: url)
        XCTAssertEqual(again.getItem(k: "a"), "2")
        XCTAssertEqual(again.getItem(k: "vi"), "Chạy đi 🧟 — ゾンビ")
        XCTAssertEqual(again.getItem(k: "json"), "{\"x\":[1,2,3],\"q\":\"\\\"\"}")
        XCTAssertEqual(again.getItem(k: "zr.runs.v1"), "[]")
        XCTAssertNil(again.getItem(k: "gone"))
    }

    @MainActor
    func testAtomicWriteLeavesNoTempFiles() throws {
        let dir = try makeTempDir(self, prefix: "zr-kv")
        let url = dir.appendingPathComponent("kv", isDirectory: true)
        let kv = FileKV(url: url)
        for i in 0..<50 {
            kv.setItem(k: "k\(i % 5)", v: String(repeating: "x", count: i * 10))
        }
        kv.flush()
        let names = try FileManager.default.contentsOfDirectory(atPath: url.path)
        XCTAssertEqual(names.count, 5, "\(names)")
        XCTAssertFalse(names.contains { $0.lowercased().contains("tmp") }, "còn file tạm: \(names)")
        XCTAssertEqual(FileKV(url: url).getItem(k: "k4"), String(repeating: "x", count: 49 * 10))
    }

    /// HybridKV: khoá lớn (lịch sử, phiên dở) vào FileKV, khoá nhỏ vào UserDefaults; đọc lại đúng nơi.
    @MainActor
    func testHybridRoutesLargeKeys() throws {
        let dir = try makeTempDir(self, prefix: "zr-kv")
        let suite = "zr.test.\(UUID().uuidString)"
        let small = UserDefaultsKV(suiteName: suite)
        let large = FileKV(url: dir.appendingPathComponent("kv", isDirectory: true))
        let kv = HybridKV(small: small, large: large)
        kv.setItem(k: StoreConfig.shared.runsKey, v: "[1]")
        kv.setItem(k: "zr.prefs.v1", v: "{}")
        XCTAssertEqual(large.getItem(k: StoreConfig.shared.runsKey), "[1]")
        XCTAssertNil(small.getItem(k: StoreConfig.shared.runsKey))
        XCTAssertEqual(small.getItem(k: "zr.prefs.v1"), "{}")
        XCTAssertEqual(kv.getItem(k: StoreConfig.shared.runsKey), "[1]")
        UserDefaults.standard.removePersistentDomain(forName: suite)
    }
}
