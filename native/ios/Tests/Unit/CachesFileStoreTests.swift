// CachesFileStore (Shared/): FileStore của shared (cache Overpass) trong một thư mục con của Caches. Tên tệp trên đĩa
// được percent-encode; list() trả lại tên gốc.
import XCTest
import ZombieCore
@testable import ZombieRun

final class CachesFileStoreTests: XCTestCase {
    @MainActor
    func testWriteReadListDelete() throws {
        let dir = try makeTempDir(self, prefix: "zr-fs")
        let store = CachesFileStore(directory: dir)
        XCTAssertNil(store.read(name: "tile_1.json"))
        XCTAssertEqual(store.modifiedMs(name: "tile_1.json"), -1)
        XCTAssertEqual(store.list(), [])

        let before = Int64(Date().timeIntervalSince1970 * 1000) - 5_000
        XCTAssertTrue(store.write(name: "tile_1.json", text: "{\"elements\":[]}"))
        XCTAssertTrue(store.write(name: "tile_2.json", text: "Đường phố"))
        XCTAssertEqual(store.read(name: "tile_1.json"), "{\"elements\":[]}")
        XCTAssertEqual(store.read(name: "tile_2.json"), "Đường phố")
        let ms = store.modifiedMs(name: "tile_1.json")
        XCTAssertGreaterThan(ms, before)
        XCTAssertLessThan(ms, Int64(Date().timeIntervalSince1970 * 1000) + 5_000)
        XCTAssertEqual(Set(store.list()), ["tile_1.json", "tile_2.json"])

        // Ghi đè: nội dung mới, không sinh file thừa.
        XCTAssertTrue(store.write(name: "tile_1.json", text: "v2"))
        XCTAssertEqual(store.read(name: "tile_1.json"), "v2")
        XCTAssertEqual(Set(store.list()), ["tile_1.json", "tile_2.json"])

        store.delete(name: "tile_1.json")
        XCTAssertNil(store.read(name: "tile_1.json"))
        XCTAssertEqual(store.modifiedMs(name: "tile_1.json"), -1)
        XCTAssertEqual(store.list(), ["tile_2.json"])
        store.delete(name: "khong-co.json") // xoá file không tồn tại: không ném, không crash
    }

    @MainActor
    func testCreatesMissingDirectory() throws {
        let base = try makeTempDir(self, prefix: "zr-fs")
        let dir = base.appendingPathComponent("overpass", isDirectory: true)
        let store = CachesFileStore(directory: dir)
        XCTAssertTrue(store.write(name: "a.json", text: "1"))
        XCTAssertEqual(store.read(name: "a.json"), "1")
    }
}
