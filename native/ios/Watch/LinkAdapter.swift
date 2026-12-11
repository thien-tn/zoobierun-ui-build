// Lớp mỏng bọc WatchLinkLogic + RunOutbox (Kotlin :shared, LinkCodec.kt / WatchLinkLogic.kt) cho PhoneConnector.
// MỌI lời gọi Kotlin của giao thức đồng hồ ↔ điện thoại nằm ở file này (xem SharedAssumptions.md, mục "Link").
//
// Vận chuyển qua WatchConnectivity (khớp WatchBridge của iPhone): mỗi envelope JSON (k, v, …) là CHUỖI đặt dưới khoá
// LINK_PAYLOAD_KEY = "j" của dictionary (sendMessage / updateApplicationContext / transferUserInfo). transferUserInfo
// "run" thêm khoá "id" (RunRecord.id, điện thoại bỏ qua) để đồng hồ biết bản ghi nào còn đang chuyển
// (outstandingUserInfoTransfers). Trả lời lệnh "cmd": ["j": "{\"k\":\"ack\",\"v\":1,\"r\":\"ok\"}"].
import Foundation
import ZombieCore

/** Khoá dictionary chung với app điện thoại. */
enum LinkKeys {
    /** LINK_PAYLOAD_KEY = "j" của Kotlin (LinkCodec.kt), giống LinkPayload.key của app iPhone. */
    static let json: String = LinkCodecKt.LINK_PAYLOAD_KEY
    static let runId = "id"
}

/** Kết quả một lệnh gửi lên điện thoại. */
enum CommandAck: Equatable {
    case ok
    /** Điện thoại trả "rejected" / "unsupported" (kèm câu ngắn đã dịch nếu có, vd. "Chưa đủ EXP"). */
    case rejected(String?)
    /** Không gửi được / không có trả lời hợp lệ. */
    case failed
}

/** Tin đã áp dụng mà PhoneConnector cần phản ứng. */
enum LinkIncoming {
    /** Trạng thái phiên điện thoại đổi (kể cả vừa kết thúc): đọc lại phoneState. */
    case state
    /** "ev": rung theo [kind] + câu ngắn. */
    case event(kind: String, msg: String?)
    /** "rack": RunOutbox đã cập nhật. */
    case runAck
    case ignored
}

@MainActor
final class LinkAdapter {
    private let logic: WatchLinkLogic
    private let outbox: RunOutbox
    private let clocks: Clocks

    init(kv: KV, clocks: Clocks) {
        self.clocks = clocks
        let box = RunOutbox(kv: kv)
        outbox = box
        // WatchLinkLogic(outbox:) — watchdog mặc định 2 phút (WATCHDOG_MS). "rack" tự gọi outbox.ack bên trong.
        logic = WatchLinkLogic(outbox: box)
    }

    private var now: Int64 { clocks.monotonicMs() }

    // ------------------------------------------------------------------ nhận

    /** Mọi gói điện thoại → đồng hồ (sendMessage / userInfo / applicationContext). Đặt lại watchdog bên trong Kotlin. */
    func receive(_ json: String) -> LinkIncoming {
        map(logic.onMessage(json: json, nowMonoMs: now))
    }

    /** WCSession vừa kích hoạt: đối chiếu với "ctx" bền mới nhất (receivedApplicationContext["j"], có thể nil). */
    func reconcile(contextJson: String?) -> LinkIncoming {
        map(logic.reconcile(contextJson: contextJson, nowMonoMs: now))
    }

    private func map(_ r: WatchLinkResult) -> LinkIncoming {
        // Enum Kotlin là lớp ObjC: so bằng == (không switch đầy đủ được).
        if r == WatchLinkResult.state || r == WatchLinkResult.ended { return .state }
        if r == WatchLinkResult.event {
            guard let e = logic.lastEvent else { return .ignored }
            return .event(kind: e.t, msg: e.msg)
        }
        if r == WatchLinkResult.runAck { return .runAck }
        return .ignored
    }

    /**
     * Phiên điện thoại đang hiển thị (nil = không có): đang ghép → WatchState mới nhất; vừa kết thúc → trạng thái cuối
     * (ENDED, màn hình kết quả); huỷ lúc chờ GPS (IDLE) / watchdog hết hạn / đã đóng → nil.
     */
    var phoneState: WatchView? {
        if logic.timedOut { return nil }
        if logic.pairedActive {
            guard let s = logic.state else { return nil }
            return WatchView(s)
        }
        if let e = logic.end, e.s.ph == "ended" {
            // Gói "st" ENDED có đủ số liệu hơn SessionEnd tự dựng; cả hai đều là trạng thái cuối.
            if let s = logic.state, s.ph == "ended" { return WatchView(s) }
            return WatchView(e.s)
        }
        return nil
    }

    /** Hạn chót watchdog (monotonic ms); nil = không chạy. */
    var watchdogDelayMs: Int64? {
        let d = logic.watchdogDeadlineMs
        if d < 0 || !logic.pairedActive { return nil }
        return max(0, d - now)
    }

    /** true nếu watchdog vừa hết hạn (UI ghép kết thúc tại chỗ). */
    func checkWatchdog() -> Bool {
        logic.checkWatchdog(nowMonoMs: now)
    }

    /** Người dùng đóng màn hình kết quả của phiên ghép: quên phiên này (gói muộn của nó bị bỏ). */
    func dismiss() {
        logic.dismiss()
    }

    // ------------------------------------------------------------------ gửi

    func commandJson(_ c: WatchCommand) -> String {
        logic.commandMessage(cmd: c)
    }

    /** Gói "hr"; nil khi chưa đủ 5 s từ lần gửi trước (Kotlin tự giãn nhịp). */
    func heartRateJson(_ bpm: Int) -> String? {
        logic.heartRateMessage(bpm: Int32(clamping: bpm), nowMonoMs: now)
    }

    func statusJson(solo: Bool, sid: String?) -> String {
        logic.soloContextMessage(solo: solo, soloSid: sid)
    }

    /** Trả lời của sendMessage "cmd" ({"k":"ack","v":1,"r":"ok|unsupported|rejected","msg"?}). */
    func parseAck(_ replyJson: String?) -> CommandAck {
        guard let j = replyJson else { return .failed }
        if logic.isAckOk(replyJson: j) { return .ok }
        // Không đụng tên lớp con lồng nhau (LinkMsg.CommandAck: tên Swift phụ thuộc cách Kotlin/Native xuất): đọc "k".
        guard LinkCodec.shared.decode(json: j)?.kind == "ack" else { return .failed }
        return .rejected(logic.ackMessage(replyJson: j))
    }

    // ------------------------------------------------------------------ hộp thư đi (phiên solo đã xong)

    /** Thêm bản ghi vừa chốt vào hộp thư đi bền (KV); bỏ qua nếu đã có cùng id. */
    func enqueue(_ record: RunRecord) {
        outbox.add(rec: record, nowWallMs: clocks.wallMs())
    }

    /** Gửi bù như Wear OS: các phiên gần đây trong lịch sử mà điện thoại chưa xác nhận vào lại hộp thư đi. */
    func backfill(_ history: [RunRecord]) {
        _ = outbox.backfill(history: history, nowWallMs: clocks.wallMs())
    }

    /** Các bản ghi chưa được điện thoại xác nhận: (id, envelope "run" JSON), cũ nhất trước. */
    func pendingRuns() -> [(id: String, json: String)] {
        var out: [(id: String, json: String)] = []
        for id in outbox.pendingIds() {
            if let j = outbox.message(id: id) { out.append((id: id, json: j)) }
        }
        return out
    }
}
