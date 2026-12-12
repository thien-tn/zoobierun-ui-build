// View model gốc: sở hữu AppController (Kotlin), nhận AppListener và đăng lại trạng thái thành thuộc tính Swift
// (@Observable) cho SwiftUI. Tiết kiệm pin:
// - gộp nhiều lần onStateChanged trong cùng một vòng runloop thành một lần cập nhật UI;
// - khi app ở nền (màn hình tắt / app khác) KHÔNG đăng lại gì (SwiftUI không vẽ lại); chỉ đánh dấu "bẩn" và cập
//   nhật một lần khi quay lại; báo AppController.setScreenOn để :shared hạ GPS / bỏ việc chỉ phục vụ UI;
// - các hook không phải UI (liên kết đồng hồ, cảm biến đứng yên) vẫn chạy ở nền.
import Foundation
import Observation
import ZombieCore

/// Sự kiện hiệu ứng một lần cho màn hình chạy (seq tăng dần để .onChange bắt được cả hai lần liền cùng loại).
struct FxEvent: Equatable {
    enum Kind: Equatable { case exp, freeze, decoy, smite, bomb, caught, survived }
    let seq: Int
    let kind: Kind
    let label: String?
}

@MainActor
@Observable
final class AppModel {
    let controller: AppController
    let parts: PlatformParts
    @ObservationIgnored private var listener: ControllerListener? = nil
    @ObservationIgnored private var subscription: ZombieCore.Cancellable? = nil
    @ObservationIgnored private var motion: MotionStillDetector? = nil
    @ObservationIgnored private(set) var foreground = true
    @ObservationIgnored private var dirty = false
    @ObservationIgnored private var refreshScheduled = false
    @ObservationIgnored private var fxSeq = 0
    /// Pha hiện tại cho logic (không quan sát): cập nhật cả khi app ở nền.
    @ObservationIgnored private(set) var currentPhase: SessionPhase = SessionPhase.idle
    /// Hook trạng thái / sự kiện cho phần không phải UI (WatchBridge). Gọi trên main, cả khi app ở nền.
    @ObservationIgnored var stateHooks: [@MainActor () -> Void] = []
    @ObservationIgnored var eventHooks: [@MainActor (SessionEvent) -> Void] = []

    private(set) var phase: SessionPhase = SessionPhase.idle
    private(set) var view: SessionView? = nil
    private(set) var countdown: Int? = nil
    private(set) var runs: [RunRecord] = []
    private(set) var saved: SessionSnapshot? = nil
    private(set) var notice: String? = nil
    private(set) var heartRate: Int? = nil
    private(set) var wallet: Int = 0
    private(set) var palette: ThemePalette
    private(set) var colors: ThemeColors
    private(set) var prefs: Prefs
    private(set) var fx: FxEvent? = nil
    /// Câu báo ngắn của UI (lỗi vật phẩm, không khôi phục được...), tự ẩn sau vài giây.
    private(set) var toast: String? = nil
    @ObservationIgnored private var toastWork: DispatchWorkItem? = nil
    /// Tên demo (-zr_demo, bản debug) để màn hình đặt trạng thái UI riêng (HUD mở rộng, hộp xác nhận kết thúc...).
    var demoName: String? = nil
    let debug: Bool

    init(profile: RuntimeProfile, debug: Bool) {
        self.debug = debug
        let parts = PlatformFactory.makeParts(profile: profile, debug: debug)
        self.parts = parts
        let c = AppController(platform: parts.platform)
        self.controller = c
        self.prefs = c.prefs
        self.palette = c.palette
        self.colors = ThemeColors(palette: c.palette)
        let l = ControllerListener()
        l.model = self
        self.listener = l
        self.subscription = c.addListener(l: l)
        self.motion = MotionStillDetector(onChange: { [weak self] still in
            self?.controller.setDeviceStill(still: still)
        })
        refresh()
        syncNonUI()
    }

    // MARK: - Nhận từ controller

    fileprivate func controllerChanged() {
        syncNonUI()
        for h in stateHooks { h() }
        if !foreground {
            dirty = true
            return
        }
        if refreshScheduled { return }
        refreshScheduled = true
        DispatchQueue.main.async { [weak self] in
            MainActor.assumeIsolated {
                guard let self = self else { return }
                self.refreshScheduled = false
                self.refresh()
            }
        }
    }

    fileprivate func controllerEvent(_ e: SessionEvent) {
        for h in eventHooks { h(e) }
        guard foreground else { return }
        if e is SessionEvent.ExpGained {
            emitFx(.exp, nil)
        } else if let u = e as? SessionEvent.ItemUsed {
            let n = u.affected.count
            let label = itemDoneText(u.kind, affected: n)
            if u.kind == ItemKind.freeze {
                emitFx(.freeze, label)
            } else if u.kind == ItemKind.decoy {
                emitFx(.decoy, label)
            } else if u.kind == ItemKind.smite {
                emitFx(.smite, label)
            } else {
                emitFx(.bomb, label)
            }
        } else if let r = e as? SessionEvent.RunEnd {
            if r.result == RunResult.caught {
                emitFx(.caught, nil)
            } else if r.result == RunResult.survived {
                emitFx(.survived, nil)
            }
        }
    }

    private func emitFx(_ k: FxEvent.Kind, _ label: String?) {
        fxSeq += 1
        fx = FxEvent(seq: fxSeq, kind: k, label: label)
    }

    /// Phần không phải UI: pha hiện tại, cảm biến đứng yên, tốc độ đọc.
    private func syncNonUI() {
        let ph = controller.view?.phase ?? SessionPhase.idle
        if ph != currentPhase {
            currentPhase = ph
            let active = ph == SessionPhase.arming || ph == SessionPhase.running || ph == SessionPhase.paused
            motion?.setActive(active)
            // Phiên vừa kết thúc / tạm dừng (có thể đang khoá màn hình, app sắp bị treo): đẩy KV xuống đĩa ở vòng
            // runloop kế, sau khi core ghi xong bản ghi / phiên dở dang.
            if ph == SessionPhase.ended || ph == SessionPhase.paused {
                let kv = parts.kv
                DispatchQueue.main.async {
                    kv.flush()
                }
            }
        }
    }

    /// Đọc lại toàn bộ trạng thái; chỉ gán thuộc tính khi giá trị đổi (gán là SwiftUI vẽ lại phần phụ thuộc).
    func refresh() {
        dirty = false
        let v = controller.view
        view = v
        let ph = v?.phase ?? SessionPhase.idle
        if ph != phase { phase = ph }
        let cd = controller.countdown?.intValue
        if cd != countdown { countdown = cd }
        let r = controller.runs
        if !AppModel.sameRuns(r, runs) { runs = r }
        let s = controller.saved
        if s?.id != saved?.id || s?.savedAt != saved?.savedAt { saved = s }
        let n = controller.notice
        if n != notice { notice = n }
        let hr = controller.heartRate?.intValue
        if hr != heartRate { heartRate = hr }
        let w = Int(controller.wallet)
        if w != wallet { wallet = w }
        let p = controller.palette
        if p.id != palette.id {
            palette = p
            colors = ThemeColors(palette: p)
        }
        let pr = controller.prefs
        if !pr.isEqual(prefs) { prefs = pr }
    }

    private static func sameRuns(_ a: [RunRecord], _ b: [RunRecord]) -> Bool {
        if a.count != b.count { return false }
        if a.isEmpty { return true }
        return a[0].id == b[0].id && a[a.count - 1].id == b[b.count - 1].id
    }

    // MARK: - Vòng đời app

    /// scenePhase: active = true khi app ở trước và màn hình bật. Vào nền: lưu phiên + đẩy KV xuống đĩa.
    func setForeground(_ fg: Bool) {
        if fg == foreground { return }
        foreground = fg
        controller.setScreenOn(on: fg)
        if fg {
            if dirty { refresh() }
        } else {
            controller.persistNow()
            parts.kv.flush()
        }
    }

    func terminate() {
        controller.persistNow()
        controller.onTerminate()
        parts.kv.flush()
    }

    // MARK: - Chuỗi (đọc prefs.lang để SwiftUI vẽ lại khi đổi ngôn ngữ)

    var langId: String { return prefs.lang.id }

    func t(_ k: StrKey) -> String {
        _ = prefs.lang
        return controller.t(key: k)
    }

    func t(_ k: StrKey, _ args: [String: String]) -> String {
        return Formatters.fill(t(k), args)
    }

    func text(_ k: AppStr) -> String {
        _ = prefs.lang
        return controller.text(key: k)
    }

    func text(_ k: AppStr, _ args: [String: String]) -> String {
        return Formatters.fill(text(k), args)
    }

    func itemDoneText(_ k: ItemKind, affected: Int) -> String {
        _ = prefs.lang
        return controller.itemDone(k: k, affected: Int32(affected))
    }

    func dirText(_ d: RelDir) -> String {
        if d == RelDir.front { return t(StrKey.dirfront) }
        if d == RelDir.right { return t(StrKey.dirright) }
        if d == RelDir.back { return t(StrKey.dirback) }
        return t(StrKey.dirleft)
    }

    /// "{n} zombie · 4.5 km/h · 5 phút" (gameSummary).
    func summary(_ v: PresetValues) -> String {
        return t(StrKey.gamesummary, [
            "horde": String(v.hordeSize),
            "speed": Formatters.jsNumber(v.zombieSpeedKmh),
            "min": String(v.durationMin),
        ])
    }

    // MARK: - Hành động

    /// Hiện câu báo ngắn [msg] trong [seconds] giây.
    func flash(_ msg: String, seconds: Double = 3.5) {
        toast = msg
        toastWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            MainActor.assumeIsolated {
                self?.toast = nil
            }
        }
        toastWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds, execute: work)
    }

    func updatePrefs(_ edit: (inout PrefsDraft) -> Void) {
        var d = PrefsDraft(controller.prefs)
        edit(&d)
        controller.updatePrefs(p: d.build())
        refresh()
    }

    func setLanguage(_ l: Lang) {
        controller.setLanguage(lang: l)
        refresh()
    }

    func setTheme(_ id: String) {
        controller.setTheme(id: id)
        refresh()
    }

    func useItem(_ k: ItemKind) -> String? {
        let r = controller.useItem(kind: k)
        refresh()
        if r == ItemResult.ok { return nil }
        return controller.itemError(r: r, k: k)
    }
}

/// Cầu nối AppListener (giao thức Kotlin, cần NSObject) → AppModel trên main actor.
final class ControllerListener: NSObject, AppListener {
    weak var model: AppModel?

    func onStateChanged() {
        if Thread.isMainThread {
            MainActor.assumeIsolated { self.model?.controllerChanged() }
        } else {
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self.model?.controllerChanged() }
            }
        }
    }

    func onEvent(e: SessionEvent) {
        if Thread.isMainThread {
            MainActor.assumeIsolated { self.model?.controllerEvent(e) }
        } else {
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self.model?.controllerEvent(e) }
            }
        }
    }
}
