// WCSession phía đồng hồ (đối xứng với WatchBridge của iPhone).
// - Nhận "st" (thứ tự seq), "ev" (rung + câu ngắn), "ctx" (đối chiếu bền lúc kích hoạt và mỗi lần nhận applicationContext:
//   gỡ phiên ghép đã cũ), "rack" (xoá bản ghi khỏi hộp thư đi) — tất cả qua WatchLinkLogic (Kotlin).
// - Watchdog: đang ghép mà 2 phút không có BẤT KỲ tin nào → kết thúc giao diện ghép tại chỗ. Hạn chót do Kotlin đặt lại
//   sau MỖI gói nhận được (watchdogDeadlineMs); Swift chỉ hẹn Task tới đúng lúc đó rồi gọi checkWatchdog.
// - Gửi "cmd" có replyHandler (chỉ rung OK khi điện thoại trả "ok"), "hr" (≤ 1 lần / 5 s, Kotlin giãn nhịp), "wctx"
//   (solo đang chạy + sid) qua updateApplicationContext, phiên solo đã xong qua transferUserInfo ("run"); khi kích hoạt
//   gửi lại các bản ghi còn chờ mà không có lần chuyển nào đang dở (outstandingUserInfoTransfers).
// Callback của WCSessionDelegate chạy trên hàng đợi nền: chỉ chép chuỗi rồi nhảy về main actor.
import Foundation
import Observation
import WatchConnectivity
import ZombieCore

@MainActor
@Observable
final class PhoneConnector {
    /** Điện thoại có thể nhận tin ngay (Bluetooth / Wi-Fi, app iPhone đánh thức được). */
    private(set) var reachable = false
    /** App ZombieRun có cài trên iPhone đã ghép đôi. */
    private(set) var companionInstalled = false
    private(set) var activated = false
    /** Phiên điện thoại đang hiển thị (ghép); nil = không có. */
    private(set) var phoneState: WatchView? = nil
    /** Sự kiện "ev" (đã rung): WatchSession hiện câu ngắn. */
    @ObservationIgnored var onEvent: ((String, String?) -> Void)? = nil
    /** phoneState vừa đổi (WatchSession bật / tắt workout ghép). */
    @ObservationIgnored var onPhoneStateChanged: (() -> Void)? = nil
    private let link: LinkAdapter
    private let haptics: Haptics
    private let proxy = SessionDelegateProxy()
    @ObservationIgnored private var watchdog: Task<Void, Never>? = nil
    @ObservationIgnored private var soloStatus: (solo: Bool, sid: String?) = (false, nil)

    /** = WatchLinkLogic.WATCHDOG_MS (2 phút); WatchSession dùng cho workout ghép chờ phiên điện thoại. */
    static let watchdogSeconds: UInt64 = 120

    init(link: LinkAdapter, haptics: Haptics) {
        self.link = link
        self.haptics = haptics
    }

    /** Gọi một lần lúc khởi động (applicationDidFinishLaunching): kích hoạt sớm để nhận tin cả khi app ở nền. */
    func activate() {
        guard WCSession.isSupported() else { return }
        proxy.owner = self
        let s = WCSession.default
        if s.delegate == nil { s.delegate = proxy }
        if s.activationState != .activated { s.activate() } else { didActivate() }
    }

    // ------------------------------------------------------------------ nhận (main actor)

    fileprivate func didActivate() {
        let s = WCSession.default
        activated = s.activationState == .activated
        refreshReach()
        // Đối chiếu trạng thái bền của điện thoại (phiên đã kết thúc khi đồng hồ không nghe thấy).
        _ = link.reconcile(contextJson: s.receivedApplicationContext[LinkKeys.json] as? String)
        refreshPhoneState()
        resendPendingRuns()
        pushStatus()
    }

    fileprivate func refreshReach() {
        let s = WCSession.default
        reachable = s.activationState == .activated && s.isReachable
        companionInstalled = s.isCompanionAppInstalled
    }

    /** sendMessage / userInfo / applicationContext của điện thoại (chuỗi dưới khoá "j"). */
    fileprivate func didReceive(_ json: String) {
        switch link.receive(json) {
        case .event(let kind, let msg):
            // Đang chạy solo trên đồng hồ (soloStatus đi cùng WatchSession.soloLive): bỏ rung / câu ngắn của điện thoại.
            if !soloStatus.solo {
                haptics.vibrate(kind: kind)
                onEvent?(kind, msg)
            }
        case .state, .runAck, .ignored:
            break
        }
        refreshPhoneState()
    }

    private func refreshPhoneState() {
        let next = link.phoneState
        if next != phoneState {
            phoneState = next
            onPhoneStateChanged?()
        }
        armWatchdog()
    }

    /** Hẹn lại watchdog theo hạn chót của Kotlin (đã đặt lại sau mỗi gói nhận được). */
    private func armWatchdog() {
        watchdog?.cancel()
        watchdog = nil
        guard let delay = link.watchdogDelayMs else { return }
        watchdog = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(delay + 50) * 1_000_000)
            if Task.isCancelled { return }
            self?.watchdogFired()
        }
    }

    /** App trở lại tiền cảnh: Task.sleep của watchdog có thể đã bị treo cùng app, nên kiểm tra hạn chót ngay. */
    func checkStale() {
        watchdogFired()
    }

    private func watchdogFired() {
        watchdog = nil
        _ = link.checkWatchdog()
        refreshPhoneState()
    }

    /** Người dùng đóng màn hình kết quả phiên ghép. */
    func dismissEnded() {
        link.dismiss()
        refreshPhoneState()
    }

    // ------------------------------------------------------------------ gửi

    /** Lệnh lên điện thoại; [done] trên main actor với kết quả trả lời ("ok" mới tính là thành công). */
    func send(_ command: WatchCommand, done: @escaping (CommandAck) -> Void) {
        let s = WCSession.default
        guard WCSession.isSupported(), s.activationState == .activated, s.isReachable else {
            done(.failed)
            return
        }
        let msg: [String: Any] = [LinkKeys.json: link.commandJson(command)]
        let link = self.link
        s.sendMessage(msg, replyHandler: { reply in
            // Hàng đợi nền: chép chuỗi trả lời rồi về main.
            let j = reply[LinkKeys.json] as? String
            Task { @MainActor in
                done(link.parseAck(j))
            }
        }, errorHandler: { _ in
            Task { @MainActor in done(.failed) }
        })
    }

    /** Nhịp tim (phiên ghép): Kotlin giãn còn tối đa 1 lần / 5 s; không có điện thoại thì bỏ. */
    func sendHeartRate(_ bpm: Int) {
        let s = WCSession.default
        guard WCSession.isSupported(), s.activationState == .activated, s.isReachable else { return }
        guard let j = link.heartRateJson(bpm) else { return }
        s.sendMessage([LinkKeys.json: j], replyHandler: nil, errorHandler: nil)
    }

    /** "wctx": đồng hồ đang chạy solo (điện thoại cảnh báo khi người dùng bấm Bắt đầu ở đó). */
    func publishStatus(solo: Bool, sid: String?) {
        soloStatus = (solo, sid)
        pushStatus()
    }

    private func pushStatus() {
        let s = WCSession.default
        guard WCSession.isSupported(), s.activationState == .activated else { return }
        let ctx: [String: Any] = [LinkKeys.json: link.statusJson(solo: soloStatus.solo, sid: soloStatus.sid)]
        try? s.updateApplicationContext(ctx)
    }

    /** Phiên solo vừa chốt: vào hộp thư đi bền rồi chuyển (transferUserInfo, hệ thống tự giao khi kết nối lại). */
    func queueRun(_ record: RunRecord) {
        link.enqueue(record)
        resendPendingRuns()
    }

    /** Mở app: xếp hàng lại các phiên solo gần đây chưa được điện thoại xác nhận (như RunSync của Wear OS). */
    func backfillRuns(_ history: [RunRecord]) {
        link.backfill(history)
        resendPendingRuns()
    }

    /** Gửi các bản ghi còn chờ "rack" mà không có lần chuyển nào đang dở. */
    func resendPendingRuns() {
        let s = WCSession.default
        guard WCSession.isSupported(), s.activationState == .activated else { return }
        var inFlight = Set<String>()
        for t in s.outstandingUserInfoTransfers {
            if let id = t.userInfo[LinkKeys.runId] as? String { inFlight.insert(id) }
        }
        for item in link.pendingRuns() where !inFlight.contains(item.id) {
            _ = s.transferUserInfo([LinkKeys.json: item.json, LinkKeys.runId: item.id])
        }
    }
}

/** WCSessionDelegate tách riêng (NSObject) để PhoneConnector giữ @Observable thuần Swift. */
private final class SessionDelegateProxy: NSObject, WCSessionDelegate {
    weak var owner: PhoneConnector?

    func session(_ session: WCSession, activationDidCompleteWith activationState: WCSessionActivationState,
                 error: Error?) {
        let o = owner
        onMain { o?.didActivate() }
    }

    func sessionReachabilityDidChange(_ session: WCSession) {
        let o = owner
        onMain { o?.refreshReach() }
    }

    func sessionCompanionAppInstalledDidChange(_ session: WCSession) {
        let o = owner
        onMain { o?.refreshReach() }
    }

    func session(_ session: WCSession, didReceiveMessage message: [String: Any]) {
        forward(message[LinkKeys.json] as? String)
    }

    func session(_ session: WCSession, didReceiveMessage message: [String: Any],
                 replyHandler: @escaping ([String: Any]) -> Void) {
        let j = message[LinkKeys.json] as? String
        replyHandler([:])
        forward(j)
    }

    func session(_ session: WCSession, didReceiveUserInfo userInfo: [String: Any] = [:]) {
        forward(userInfo[LinkKeys.json] as? String)
    }

    func session(_ session: WCSession, didReceiveApplicationContext applicationContext: [String: Any]) {
        forward(applicationContext[LinkKeys.json] as? String)
    }

    func session(_ session: WCSession, didFinish userInfoTransfer: WCSessionUserInfoTransfer, error: Error?) {
        // Lỗi: bản ghi vẫn ở hộp thư đi, lần kích hoạt / phiên kế tiếp gửi lại. Thành công: chờ "rack" mới xoá.
    }

    /// Về main theo đúng thứ tự nhận (hàng đợi FIFO, như WCProxy phía iPhone); Task { @MainActor } không đảm bảo thứ tự.
    private func onMain(_ work: @escaping @MainActor () -> Void) {
        DispatchQueue.main.async {
            MainActor.assumeIsolated {
                work()
            }
        }
    }

    private func forward(_ json: String?) {
        guard let j = json else { return }
        let o = owner
        onMain { o?.didReceive(j) }
    }
}
