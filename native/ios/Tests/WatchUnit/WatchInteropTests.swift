// Unit test trên watchOS simulator: liên thông Kotlin/Native (ZombieCore) trong app đồng hồ.
// - RunOutbox: lần chạy solo chờ phone "rack" mới xoá, còn nguyên sau khi app khởi động lại (cùng KV).
// - LinkCodec: gói tin hỏng / lạ → nil, không crash.
// - LinkAdapter (Watch/) + WatchLinkLogic: "st" → phiên ghép hiện, "ctx" ENDED → kết quả, gói cũ bị bỏ, "rack" xoá
//   khỏi hộp thư đi, trả lời "cmd" đọc đúng ok / rejected / failed.
// - AppController với hồ sơ watchProfile(): phiên mock start → đếm ngược → kết thúc ghi 1 lần chạy.
// Gói JSON viết tay (không dựng lớp con LinkMsg.* từ Swift) để đúng định dạng điện thoại gửi qua khoá "j".
import XCTest
import ZombieCore
@testable import ZombieRunWatch

final class WatchInteropTests: XCTestCase {
    private func record(_ id: String) -> RunRecord {
        RunRecord(
            id: id, startedAt: 1_796_900_000_000, endedAt: 1_796_900_600_000,
            distanceM: 1234, durationS: 600, avgSpeedMps: 2.05, result: RunResult.survived, mock: false,
            game: nil, stats: nil, route: nil, exp: nil, itemsUsed: nil, defeated: nil
        )
    }

    private static func st(_ sid: String, _ seq: Int, ph: String, rem: Int = 100) -> String {
        "{\"k\":\"st\",\"v\":1,\"sid\":\"\(sid)\",\"seq\":\(seq),\"s\":{\"ph\":\"\(ph)\",\"el\":10,\"rem\":\(rem),"
            + "\"dist\":50,\"th\":\"none\",\"lang\":\"en\"}}"
    }

    private static func ctxEnded(_ sid: String, _ seq: Int) -> String {
        "{\"k\":\"ctx\",\"v\":1,\"sid\":\"\(sid)\",\"seq\":\(seq),\"ph\":\"ended\",\"end\":{\"t\":5,"
            + "\"s\":{\"ph\":\"ended\",\"el\":600,\"rem\":0,\"dist\":1500,\"th\":\"none\",\"lang\":\"en\"}}}"
    }

    @MainActor
    func testRunOutboxKeepsRunsUntilAck() {
        let kv = MemoryKV()
        let box = RunOutbox(kv: kv)
        XCTAssertEqual(box.pendingIds().count, 0)
        box.add(rec: record("run-a"), nowWallMs: 1)
        box.add(rec: record("run-b"), nowWallMs: 2)
        box.add(rec: record("run-a"), nowWallMs: 3) // trùng id: không nhân đôi
        XCTAssertEqual(box.pendingIds(), ["run-a", "run-b"])
        XCTAssertEqual(box.messages().count, 2)
        XCTAssertEqual(LinkCodec.shared.decode(json: box.message(id: "run-a") ?? "")?.kind, "run")

        // "Khởi động lại" app: outbox mới trên cùng KV vẫn còn đủ.
        let reopened = RunOutbox(kv: kv)
        XCTAssertEqual(reopened.pendingIds(), ["run-a", "run-b"])

        XCTAssertTrue(reopened.ack(id: "run-a", status: "imported"))
        XCTAssertEqual(reopened.pendingIds(), ["run-b"])
        XCTAssertFalse(reopened.ack(id: "khong-co", status: "imported")) // ack lạ: bỏ qua
        XCTAssertEqual(RunOutbox(kv: kv).pendingIds(), ["run-b"])
    }

    @MainActor
    func testLinkCodecRejectsGarbage() {
        XCTAssertNil(LinkCodec.shared.decode(json: ""))
        XCTAssertNil(LinkCodec.shared.decode(json: "not json"))
        XCTAssertNil(LinkCodec.shared.decode(json: "{}"))
        XCTAssertNil(LinkCodec.shared.decode(json: "{\"k\":\"???\",\"v\":1}"))
        XCTAssertNil(LinkCodec.shared.decode(json: "{\"k\":\"rack\",\"v\":99,\"id\":\"run-a\",\"st\":\"imported\"}"))
        XCTAssertEqual(LinkCodec.shared.decode(json: "{\"k\":\"rack\",\"v\":1,\"id\":\"run-a\",\"st\":\"imported\"}")?.kind,
                       "rack")
    }

    @MainActor
    func testLinkAdapterPairedSessionLifecycle() {
        let link = LinkAdapter(kv: MemoryKV(), clocks: FakeClocks())
        XCTAssertNil(link.phoneState)
        XCTAssertNil(link.watchdogDelayMs)

        // Phiên đang chạy → hiện + watchdog chạy.
        _ = link.receive(Self.st("s1", 1, ph: "running", rem: 300))
        XCTAssertEqual(link.phoneState?.ph, "running")
        XCTAssertEqual(link.phoneState?.rem, 300)
        XCTAssertNotNil(link.watchdogDelayMs)

        // Gói cũ (seq nhỏ hơn) bị bỏ.
        _ = link.receive(Self.st("s1", 0, ph: "paused"))
        XCTAssertEqual(link.phoneState?.ph, "running")

        // "ctx" ENDED (đường bền) → màn hình kết quả, watchdog tắt.
        _ = link.receive(Self.ctxEnded("s1", 2))
        XCTAssertEqual(link.phoneState?.ph, "ended")
        XCTAssertNil(link.watchdogDelayMs)

        // Đóng kết quả → không còn phiên; gói muộn của phiên đó không mở lại.
        link.dismiss()
        XCTAssertNil(link.phoneState)
        _ = link.receive(Self.st("s1", 3, ph: "running"))
        XCTAssertNil(link.phoneState)

        // "ctx" cũ của phiên chưa từng thấy chạy (mở app sau khi điện thoại đã xong) → không bật UI.
        let fresh = LinkAdapter(kv: MemoryKV(), clocks: FakeClocks())
        _ = fresh.reconcile(contextJson: Self.ctxEnded("old", 9))
        XCTAssertNil(fresh.phoneState)
        _ = fresh.reconcile(contextJson: nil)
        XCTAssertNil(fresh.phoneState)
    }

    @MainActor
    func testLinkAdapterEventAckAndRunAck() {
        let kv = MemoryKV()
        let link = LinkAdapter(kv: kv, clocks: FakeClocks())
        _ = link.receive(Self.st("s1", 1, ph: "running"))
        switch link.receive("{\"k\":\"ev\",\"v\":1,\"sid\":\"s1\",\"e\":{\"t\":\"danger\",\"msg\":\"Run!\"}}") {
        case .event(let kind, let msg):
            XCTAssertEqual(kind, "danger")
            XCTAssertEqual(msg, "Run!")
        default:
            XCTFail("thiếu sự kiện")
        }

        // Lệnh: chỉ "ok" mới là thành công.
        XCTAssertEqual(link.parseAck("{\"k\":\"ack\",\"v\":1,\"r\":\"ok\"}"), .ok)
        XCTAssertEqual(link.parseAck("{\"k\":\"ack\",\"v\":1,\"r\":\"rejected\",\"msg\":\"No EXP\"}"), .rejected("No EXP"))
        XCTAssertEqual(link.parseAck("{\"k\":\"ack\",\"v\":1,\"r\":\"unsupported\"}"), .rejected(nil))
        XCTAssertEqual(link.parseAck(nil), .failed)
        XCTAssertEqual(link.parseAck("{}"), .failed)
        XCTAssertEqual(LinkCodec.shared.decode(json: link.commandJson(WatchCommand.pause))?.kind, "cmd")
        XCTAssertNotNil(link.heartRateJson(120))
        XCTAssertNil(link.heartRateJson(121)) // < 5 s sau lần trước: Kotlin giãn nhịp

        // Hộp thư đi: "rack" (kể cả quarantined) xoá khỏi danh sách chờ.
        link.enqueue(record("run-a"))
        link.enqueue(record("run-b"))
        XCTAssertEqual(link.pendingRuns().map { $0.id }, ["run-a", "run-b"])
        _ = link.receive("{\"k\":\"rack\",\"v\":1,\"id\":\"run-a\",\"st\":\"quarantined\"}")
        XCTAssertEqual(link.pendingRuns().map { $0.id }, ["run-b"])
        XCTAssertEqual(RunOutbox(kv: kv).kept().count, 1)
    }

    @MainActor
    func testWatchProfileMockRun() {
        let ports = FakePorts()
        let profile = SwiftHelpersKt.watchProfile()
        XCTAssertTrue(profile.radarHaptic)
        let ctl = AppController(platform: ports.platform(lang: "vi", profile: profile))
        defer { ctl.onTerminate() }
        ctl.startSession(mock: true, mockStart: LatLng(lat: 35.6812, lng: 139.7671))
        XCTAssertTrue(waitUntil(timeout: 3) { ctl.view?.phase == SessionPhase.arming })
        ctl.startCountdown()
        XCTAssertTrue(waitUntil(timeout: 10) { ctl.view?.phase == SessionPhase.running })
        XCTAssertEqual(ctl.watchState()?.ph, "running")
        ctl.finish()
        XCTAssertTrue(waitUntil(timeout: 3) { ctl.runs.count == 1 })
    }
}
