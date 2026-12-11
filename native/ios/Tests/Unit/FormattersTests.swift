// Formatters (Shared/): định dạng hiển thị. Quãng đường / thời gian / pace phải giống hệt core (fmt_* trong I18n.kt,
// app Android dùng thẳng các hàm này) cho cả 3 ngôn ngữ; ngày giờ theo locale của ngôn ngữ app.
import XCTest
import ZombieCore
@testable import ZombieRun

final class FormattersTests: XCTestCase {
    private let langs: [Lang] = [Lang.vi, Lang.ja, Lang.en]

    @MainActor
    func testDistanceMatchesCore() {
        for lang in langs {
            for m in [0.0, 4.4, 850.0, 999.4, 1000.0, 1234.0, 42195.0] {
                XCTAssertEqual(Formatters.distance(m, lang: lang), I18nKt.fmt_dist(d: m), "\(lang.id) \(m)")
            }
            XCTAssertEqual(Formatters.distance(1234, lang: lang), "1.23 km")
            XCTAssertEqual(Formatters.distance(850, lang: lang), "850 m")
        }
    }

    @MainActor
    func testDurationMatchesCore() {
        XCTAssertEqual(Formatters.duration(0), "00:00")
        XCTAssertEqual(Formatters.duration(65), "01:05")
        XCTAssertEqual(Formatters.duration(3725), "1:02:05")
        for s in [0.0, 9.6, 59.0, 600.0, 3599.0, 3600.0, 36000.0] {
            XCTAssertEqual(Formatters.duration(s), I18nKt.fmt_time(s: s), "\(s)")
        }
    }

    @MainActor
    func testPaceMatchesCore() {
        XCTAssertEqual(Formatters.pace(0), "--")
        for mps in [0.1, 0.3, 1.0, 2.78, 3.5, 6.0] {
            XCTAssertEqual(Formatters.pace(mps), I18nKt.fmt_pace(mps: mps), "\(mps)")
        }
    }

    /// Ngày giờ ngắn theo ngôn ngữ app (không theo locale máy): VI / JA / EN khác nhau, không rỗng.
    @MainActor
    func testDatePerLanguage() {
        let ms: Int64 = 1_796_900_000_000 // 12/2026
        let vi = Formatters.date(ms, lang: Lang.vi)
        let ja = Formatters.date(ms, lang: Lang.ja)
        let en = Formatters.date(ms, lang: Lang.en)
        XCTAssertFalse(vi.isEmpty)
        XCTAssertFalse(ja.isEmpty)
        XCTAssertFalse(en.isEmpty)
        XCTAssertNotEqual(ja, en)
        XCTAssertNotEqual(vi, en)
        XCTAssertTrue(ja.contains("2026") || ja.contains("26"), ja)
    }
}
