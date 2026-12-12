// Cầu nối Apple Watch phía iPhone (WatchConnectivity). Điện thoại chạy game; đồng hồ hiện radar / rung / nhịp tim.
// Gói tin (APPLE_LINK_VERSION, xem BRIEF_IOS.md):
//  phone→watch: "st" (sendMessage, :shared tự giãn nhịp), "ev" (sendMessage, best effort),
//               "ctx" (updateApplicationContext mỗi lần đổi pha: bền, latest-wins, giao lại khi kết nối lại),
//               "rack" (transferUserInfo: xác nhận đã nhận bản ghi chạy solo của đồng hồ).
//  watch→phone: "cmd" (sendMessage + reply {"k":"ack","r":"ok|unsupported|rejected"}), "hr" (sendMessage),
//               "run" (transferUserInfo, bền), "wctx" (applicationContext: đồng hồ đang chạy solo?).
// Điện thoại KHÔNG bao giờ bỏ bản ghi không giải mã được: importWatchRun cách ly bản thô và trả QUARANTINED, vẫn ack.
import Foundation
import HealthKit
import Observation
import WatchConnectivity
import ZombieCore

@MainActor
@Observable
final class WatchBridge {
    /// Đồng hồ báo đang chạy một phiên solo (wctx.solo): Home cảnh báo để tránh hai phiên song song.
    private(set) var watchSoloActive = false
    /// Cài đặt "Apple Watch đi kèm": mở app đồng hồ (HKHealthStore.startWatchApp) khi bắt đầu chạy. Mặc định bật.
    private(set) var companionEnabled: Bool

    @ObservationIgnored private weak var model: AppModel? = nil
    private let proxy = WCProxy()
    /// Logic thuần của :shared: sid/seq, điều tiết "st", "ctx" mỗi lần đổi pha, lệnh / nhịp tim / phiên solo từ đồng hồ.
    private let link = PhoneLinkLogic()
    private let clocks = AppClocks()
    @ObservationIgnored private var lastPhase: SessionPhase = SessionPhase.idle
    private let health = HKHealthStore()
    private static let companionKey = "zr.ios.watchCompanion"

    init(model: AppModel) {
        self.model = model
        let stored = UserDefaults.standard.object(forKey: WatchBridge.companionKey) as? Bool
        self.companionEnabled = stored ?? true
        proxy.bridge = self
        model.stateHooks.append { [weak self] in
            self?.onState()
        }
        model.eventHooks.append { [weak self] e in
            self?.onEvent(e)
        }
        if WCSession.isSupported() {
            let s = WCSession.default
            s.delegate = proxy
            s.activate()
        }
        // Như Android WearRunImportService.rescan lúc mở app: bản ghi đồng hồ bị cách ly (bản app cũ không đọc được)
        // được thử nhập lại sau khi cập nhật app. Nhập được thì controller tự báo đổi lịch sử.
        _ = model.controller.retryQuarantined()
    }

    func setCompanionEnabled(_ on: Bool) {
        companionEnabled = on
        UserDefaults.standard.set(on, forKey: WatchBridge.companionKey)
    }

    // MARK: - Trạng thái phiên → đồng hồ

    private var session: WCSession? {
        guard WCSession.isSupported() else { return nil }
        let s = WCSession.default
        guard s.activationState == .activated, s.isPaired, s.isWatchAppInstalled else { return nil }
        return s
    }

    /// Gọi sau MỖI onStateChanged (cả khi đồng hồ không kết nối) để PhoneLinkLogic theo dõi đúng pha / sid / seq.
    private func onState() {
        guard let model = model else { return }
        let ctl = model.controller
        let phase = ctl.view?.phase ?? SessionPhase.idle
        if phase != lastPhase {
            let wasIdle = lastPhase == SessionPhase.idle || lastPhase == SessionPhase.ended
            lastPhase = phase
            // ARMING: phiên mới; PAUSED / RUNNING ngay từ idle: khôi phục phiên dở dang (không qua ARMING).
            if wasIdle && (phase == SessionPhase.arming || phase == SessionPhase.paused || phase == SessionPhase.running) {
                startWatchAppIfWanted()
            }
        }
        let out = link.onState(state: ctl.watchState(), nowWallMs: clocks.wallMs(), nowMonoMs: clocks.monotonicMs())
        // "ctx": bền, latest-wins (updateApplicationContext), có cả khi đồng hồ chưa kết nối.
        if let ctx = out.ctx {
            pushContext(ctx)
        }
        // "st": realtime, chỉ khi đồng hồ đang kết nối (bỏ lỡ không sao: gói sau thay thế).
        if let st = out.st, let s = session, s.isReachable {
            s.sendMessage(LinkPayload.wrap(st), replyHandler: nil, errorHandler: nil)
        }
    }

    private func onEvent(_ e: SessionEvent) {
        guard let model = model, let s = session, s.isReachable,
              let json = link.sessionEventMessage(e: e, controller: model.controller) else { return }
        s.sendMessage(LinkPayload.wrap(json), replyHandler: nil, errorHandler: nil)
    }

    private func pushContext(_ json: String) {
        guard let s = session else { return }
        do {
            try s.updateApplicationContext(LinkPayload.wrap(json))
        } catch {
            NSLog("WatchBridge: updateApplicationContext lỗi: %@", String(describing: error))
        }
    }

    /// Mở app đồng hồ (workout chạy ngoài trời) khi bắt đầu chạy, nếu người dùng bật và đồng hồ có cài app.
    private func startWatchAppIfWanted() {
        guard companionEnabled, HKHealthStore.isHealthDataAvailable(), session != nil else { return }
        let cfg = HKWorkoutConfiguration()
        cfg.activityType = .running
        cfg.locationType = .outdoor
        health.startWatchApp(with: cfg) { @Sendable (ok: Bool, error: Error?) in
            if !ok {
                NSLog("WatchBridge: startWatchApp lỗi: %@", String(describing: error))
            }
        }
    }

    // MARK: - Đồng hồ → điện thoại (gọi từ WCProxy trên main)

    fileprivate func activated() {
        // Đọc trạng thái đồng hồ còn lưu (wctx) và đăng lại ctx gần nhất (đồng hồ đối chiếu khi kích hoạt).
        if WCSession.isSupported() {
            applyWatchContext(WCSession.default.receivedApplicationContext)
        }
        if let ctx = link.currentContext() {
            pushContext(ctx)
        }
    }

    fileprivate func reachabilityChanged() {
        onState()
    }

    /// Gói sendMessage từ đồng hồ ("cmd" → ack qua replyHandler; "hr"). Đồng hồ chỉ rung "OK" khi ack.r == "ok".
    fileprivate func handleMessage(_ msg: [String: Any], reply: (([String: Any]) -> Void)?) {
        guard let model = model, let json = LinkPayload.unwrap(msg) else {
            reply?([:])
            return
        }
        let out = link.handleIncoming(json: json, controller: model.controller)
        model.refresh()
        syncWatchSolo()
        if let r = out {
            reply?(LinkPayload.wrap(r))
        } else {
            reply?([:])
        }
    }

    /// Phiên solo của đồng hồ (transferUserInfo, bền). Không giải mã được: :shared cách ly bản thô, vẫn trả "rack".
    fileprivate func handleUserInfo(_ info: [String: Any]) {
        guard let model = model, let json = LinkPayload.unwrap(info) else { return }
        let out = link.handleIncoming(json: json, controller: model.controller)
        model.refresh()
        syncWatchSolo()
        if let rack = out, WCSession.isSupported(), WCSession.default.activationState == .activated {
            WCSession.default.transferUserInfo(LinkPayload.wrap(rack))
        }
    }

    /// "wctx" (applicationContext của đồng hồ): đồng hồ có đang chạy solo không.
    fileprivate func applyWatchContext(_ ctx: [String: Any]) {
        guard let model = model, let json = LinkPayload.unwrap(ctx) else { return }
        _ = link.handleIncoming(json: json, controller: model.controller)
        syncWatchSolo()
    }

    private func syncWatchSolo() {
        let solo = link.watchSolo
        if solo != watchSoloActive { watchSoloActive = solo }
    }
}

/// WCSessionDelegate (gọi trên hàng đợi nền) → chuyển về main cho WatchBridge.
final class WCProxy: NSObject, WCSessionDelegate {
    weak var bridge: WatchBridge?

    private func onMain(_ work: @escaping @MainActor (WatchBridge) -> Void) {
        DispatchQueue.main.async {
            MainActor.assumeIsolated {
                guard let b = self.bridge else { return }
                work(b)
            }
        }
    }

    func session(_ session: WCSession, activationDidCompleteWith activationState: WCSessionActivationState, error: Error?) {
        if activationState == .activated {
            onMain { $0.activated() }
        }
    }

    func sessionDidBecomeInactive(_ session: WCSession) {}

    func sessionDidDeactivate(_ session: WCSession) {
        // Đổi sang đồng hồ khác: kích hoạt lại phiên cho đồng hồ mới.
        WCSession.default.activate()
    }

    func sessionReachabilityDidChange(_ session: WCSession) {
        onMain { $0.reachabilityChanged() }
    }

    func sessionWatchStateDidChange(_ session: WCSession) {
        onMain { $0.activated() }
    }

    func session(_ session: WCSession, didReceiveMessage message: [String: Any]) {
        onMain { $0.handleMessage(message, reply: nil) }
    }

    func session(_ session: WCSession, didReceiveMessage message: [String: Any],
                 replyHandler: @escaping ([String: Any]) -> Void) {
        onMain { $0.handleMessage(message, reply: replyHandler) }
    }

    func session(_ session: WCSession, didReceiveUserInfo userInfo: [String: Any] = [:]) {
        onMain { $0.handleUserInfo(userInfo) }
    }

    func session(_ session: WCSession, didReceiveApplicationContext applicationContext: [String: Any]) {
        onMain { $0.applyWatchContext(applicationContext) }
    }
}
