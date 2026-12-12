// Điều phối của app đồng hồ (một đối tượng, main actor): nối AppController (solo), PhoneConnector (ghép),
// WorkoutManager (HealthKit) và ModeSelection; giao diện chỉ đọc trạng thái ở đây và gọi các hàm hành động.
// - Solo: AppModel (ios/Shared) dựng AppController với watchProfile() + CoreLocationEngine (PlatformFactory) và tự bật
//   MotionStillDetector theo pha; workout .solo, nhịp tim → controller.setHeartRate, phiên xong → hộp thư đi → điện thoại.
// - Ghép: KHÔNG bật CoreLocation (controller không có phiên); hiện WatchState từ điện thoại, workout .paired để chạy nền
//   + đo nhịp tim gửi lên điện thoại, lệnh qua "cmd".
// Một nguồn hiển thị: WatchView — phiên solo ưu tiên, không thì phiên điện thoại (giống Wear OS).
import SwiftUI
import WatchKit
import HealthKit
import ZombieCore

/** Thẻ toàn màn hình phủ màn hình chờ (chế độ Ghép). */
enum StartPrompt: Equatable {
    /** Đã bấm Bắt đầu ở chế độ Ghép: chờ người dùng bấm Bắt đầu trên iPhone (tự đóng sau 3 phút). */
    case waitPhone
    /** Chọn Ghép mà không thấy điện thoại: hỏi chạy độc lập lần này. */
    case noPhone
}

struct WatchToast: Equatable {
    let id: Int
    let text: String
}

@MainActor
@Observable
final class WatchSession {
    static let shared = WatchSession()

    let platform: ZombieCore.Platform
    let controller: AppController
    /** View model gốc (ios/Shared): sở hữu controller; đọc thuộc tính của nó để SwiftUI vẽ lại khi controller đổi. */
    let model: AppModel
    let workout = WorkoutManager()
    let modes = ModeSelection()
    let connector: PhoneConnector

    var prompt: StartPrompt? = nil
    var toast: WatchToast? = nil
    /** Bản debug: WatchState giả của phiên ghép (demo watch_paired_run). */
    var demoPhone: WatchView? = nil
    /** Bản debug: màn hình mở sẵn ("modes"). */
    var demoScreen: String? = nil
    @ObservationIgnored private var booted = false
    @ObservationIgnored private var screenOn = true
    @ObservationIgnored private(set) var soloLive = false
    @ObservationIgnored private var lastThreat = "none"
    @ObservationIgnored private var countdownAsked = false
    /** Phiên solo hiện tại đã vào ARMING/RUNNING/PAUSED (IDLE trước đó chưa phải là "huỷ"). */
    @ObservationIgnored private var soloSeenActive = false
    @ObservationIgnored private var promptTask: Task<Void, Never>? = nil
    @ObservationIgnored private var toastTask: Task<Void, Never>? = nil
    @ObservationIgnored private var pairedGuard: Task<Void, Never>? = nil
    @ObservationIgnored private var toastSeq = 0

    private init() {
        #if DEBUG
        let debug = true
        #else
        let debug = false
        #endif
        // AppModel(profile:debug:) (ios/Shared) dựng Platform qua PlatformFactory + AppController + listener.
        let m = AppModel(profile: SwiftHelpersKt.watchProfile(), debug: debug)
        model = m
        controller = m.controller
        let p = m.parts.platform
        platform = p
        // Haptics riêng cho "ev" của điện thoại (FeedbackPort của controller do PlatformFactory tạo).
        connector = PhoneConnector(link: LinkAdapter(kv: p.kv, clocks: p.clocks), haptics: Haptics())
    }

    /** Gọi sớm nhất có thể (applicationDidFinishLaunching / onAppear); gọi lại không sao. */
    func boot() {
        if booted { return }
        booted = true
        // Hook trạng thái của AppModel: gọi trên main cả khi app ở nền (khác với phần đăng lại cho UI).
        model.stateHooks.append { [weak self] in self?.soloChanged() }
        connector.onEvent = { [weak self] _, msg in self?.showToast(msg) }
        // Phiên solo: hiện câu ngắn của sự kiện (cảnh báo, tăng tốc, kết quả) như WatchRepository.onEvent của Wear OS.
        model.eventHooks.append { [weak self] e in
            guard let self = self, self.soloLive else { return }
            self.showToast(self.controller.watchEvent(e: e)?.msg)
        }
        connector.onPhoneStateChanged = { [weak self] in self?.phoneStateChanged() }
        workout.onHeartRate = { [weak self] bpm in self?.heartRate(bpm) }
        connector.activate()
        connector.backfillRuns(controller.runs)
        #if DEBUG
        DemoLaunch.apply(self)
        #endif
    }

    // ------------------------------------------------------------------ trạng thái cho giao diện

    /** Phiên solo trên đồng hồ (null = không có). Đọc model.view / countdown để SwiftUI theo dõi thay đổi. */
    var soloState: WatchView? {
        _ = model.view
        _ = model.countdown
        guard let s = controller.watchState(), s.ph != "idle" else { return nil }
        return WatchView(s)
    }

    var phoneState: WatchView? { demoPhone ?? connector.phoneState }

    /** Màn hình hiện phiên nào: solo ưu tiên, không thì phiên điện thoại. */
    var shown: WatchView? { soloState ?? phoneState }

    var isSolo: Bool { soloState != nil }

    var langId: String {
        _ = model.prefs
        return controller.prefs.lang.id
    }

    /** Chuỗi theo ngôn ngữ của phiên đang hiện, không thì theo prefs của đồng hồ. */
    var text: WatchText { WatchText.of(shown?.lang ?? langId) }

    /** Nhịp tim đo trên đồng hồ (workout của cả hai chế độ). */
    var heartRateBpm: Int? { workout.heartRate }

    /** Kết quả phiên solo vừa xong (WatchState không có trường kết quả). */
    var soloResult: RunResult? { controller.view?.result?.result }

    // ------------------------------------------------------------------ bắt đầu

    /** Nút Bắt đầu: theo chế độ và điện thoại có ở gần không (core plan_watch_start). */
    func startPressed() {
        let plan = modes.plan(connector)
        if ModeSelection.isPlan(plan, "SOLO") {
            startSolo(resume: false)
        } else if ModeSelection.isPlan(plan, "PAIRED") {
            waitForPhone()
        } else {
            prompt = .noPhone
        }
    }

    /**
     * Chạy độc lập (nút Bắt đầu / Tiếp tục phiên). Bị từ chối quyền Sức khoẻ thì KHÔNG chạy: không có workout, watchOS
     * treo app khi hạ cổ tay nên GPS và zombie dừng giữa chừng. Báo lý do và cách bật lại quyền.
     */
    func startSolo(resume: Bool) {
        if soloLive || phoneState?.isActive == true { return }
        workout.ensureWorkoutAllowed { [weak self] ok in
            guard let self = self else { return }
            if ok {
                self.beginSolo(resume: resume)
            } else {
                self.clearPrompt()
                WKInterfaceDevice.current().play(.failure)
                self.showToast(self.text.healthDenied)
            }
        }
    }

    private func beginSolo(resume: Bool) {
        if soloLive || phoneState?.isActive == true { return }
        clearPrompt()
        soloLive = true
        soloSeenActive = false
        countdownAsked = false
        lastThreat = "none"
        workout.start(.solo)
        // Quên phiên ghép cũ (màn hình kết quả còn treo / gói muộn của nó) khi chạy solo (WatchLinkLogic.dismiss).
        // Sau workout.start(.solo): phoneStateChanged không tắt nhầm workout vừa nhận (mode đã là .solo).
        connector.dismissEnded()
        if resume {
            if !controller.tryResume() {
                soloLive = false
                workout.end()
                return
            }
        } else {
            controller.startSession(mock: false, mockStart: nil)
        }
        connector.publishStatus(solo: true, sid: UUID().uuidString)
        soloChanged()
    }

    /**
     * Ghép: không bật GPS nào trên đồng hồ. Chờ người dùng bấm Bắt đầu trên iPhone; iPhone mở workout trên đồng hồ
     * (startWatchApp → handle(workoutConfiguration)) và gửi "st" → thẻ chờ tự đóng.
     */
    private func waitForPhone() {
        prompt = .waitPhone
        promptTask?.cancel()
        promptTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 180 * 1_000_000_000)
            if Task.isCancelled { return }
            if self?.prompt == .waitPhone { self?.prompt = nil }
        }
    }

    func promptAction(primary: Bool) {
        let p = prompt
        clearPrompt()
        if p == .noPhone && primary { startSolo(resume: false) }
    }

    /** Thẻ khuyên dùng Ghép: Dùng Ghép (đổi chế độ) hoặc Để sau (không khuyên lại tới khi app bị dọn). */
    func answerSuggest(usePaired: Bool) {
        modes.suggestDismissed = true
        if usePaired { modes.set(WatchRunMode.paired) }
    }

    private func clearPrompt() {
        promptTask?.cancel()
        promptTask = nil
        prompt = nil
    }

    // ------------------------------------------------------------------ lệnh trong phiên

    /** Solo → thẳng vào controller; ghép → "cmd" lên điện thoại (rung OK chỉ khi điện thoại trả "ok"). */
    func command(_ c: WatchCommand) {
        if isSolo {
            if let kind = c.item {
                useItemSolo(kind)
            } else if c == WatchCommand.pause {
                controller.pause()
            } else if c == WatchCommand.resume {
                controller.resume()
            } else {
                controller.finish() // END; đang ARMING: chỉ huỷ
            }
            return
        }
        if demoPhone != nil {
            WKInterfaceDevice.current().play(.click)
            return
        }
        let t = text
        connector.send(c) { [weak self] ack in
            switch ack {
            case .ok:
                WKInterfaceDevice.current().play(.success)
            case .rejected(let msg):
                WKInterfaceDevice.current().play(.failure)
                self?.showToast(msg ?? t.rejected)
            case .failed:
                WKInterfaceDevice.current().play(.failure)
                self?.showToast(t.needPhone)
            }
        }
    }

    private func useItemSolo(_ kind: ItemKind) {
        let r = controller.useItem(kind: kind)
        model.refresh()
        if r != ItemResult.ok, let err = controller.itemError(r: r, k: kind) {
            WKInterfaceDevice.current().play(.failure)
            showToast(err)
        } else {
            WKInterfaceDevice.current().play(.success)
        }
    }

    /** Đóng màn hình kết quả. */
    func dismissResult() {
        if isSolo {
            controller.resetToIdle()
        } else if demoPhone != nil {
            demoPhone = nil
        } else {
            connector.dismissEnded()
        }
    }

    // ------------------------------------------------------------------ màn hình / vòng đời

    /**
     * Cổ tay hạ (isLuminanceReduced / scenePhase .inactive) → controller.setScreenOn(false) (LocationPolicy gom mẫu).
     * Chỉ .background mới tắt đăng lại UI của AppModel (lưu phiên + flush KV); always-on vẫn cần số liệu mới.
     */
    func updateScreen(phase: ScenePhase, reduced: Bool) {
        model.setForeground(phase != .background)
        let on = phase == .active && !reduced
        // Không thoát sớm theo giá trị cũ: setForeground vừa có thể đặt controller "màn hình bật" (vd. .background →
        // .inactive khi cổ tay hạ), nên luôn đặt lại; controller tự bỏ qua lần gọi trùng.
        screenOn = on
        controller.setScreenOn(on: on)
        if phase == .active { connector.checkStale() }
    }

    func showToast(_ msg: String?) {
        guard let m = msg, !m.isEmpty else { return }
        toastSeq += 1
        let id = toastSeq
        toast = WatchToast(id: id, text: m)
        toastTask?.cancel()
        toastTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            if Task.isCancelled { return }
            if self?.toast?.id == id { self?.toast = nil }
        }
    }

    // ------------------------------------------------------------------ workout: khôi phục / iPhone mở app

    /** watchOS mở lại app giữa workout: nhận lại workout; có phiên solo dở → khôi phục, không thì coi là ghép. */
    func recoverWorkout() {
        boot()
        workout.recover { [weak self] ok in
            guard ok, let self = self else { return }
            // Chế độ lưu lúc bắt đầu workout đáng tin hơn phoneState (lúc khởi động lại WCSession chưa kích hoạt nên
            // phoneState luôn nil). Bản cài cũ chưa lưu chế độ → giữ cách đoán cũ.
            let wasSolo = WorkoutManager.lastMode.map { $0 == .solo } ?? (self.connector.phoneState == nil)
            if self.controller.saved != nil && wasSolo {
                // Workout đã được nhận lại (đã có quyền): không cần hỏi quyền lần nữa.
                self.beginSolo(resume: true)
            } else {
                self.workout.start(.paired)
                self.guardPairedWorkout()
            }
        }
    }

    /** iPhone gọi startWatchApp(toHandle:) khi bắt đầu phiên: mở workout ghép (chạy nền + nhịp tim). */
    func handleWorkoutConfiguration(_ cfg: HKWorkoutConfiguration) {
        boot()
        if soloLive { return }
        clearPrompt()
        workout.start(.paired, configuration: cfg)
        guardPairedWorkout()
    }

    /** Workout ghép mà 2 phút không có phiên điện thoại nào → tắt (không để workout treo hao pin). */
    private func guardPairedWorkout() {
        pairedGuard?.cancel()
        pairedGuard = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: PhoneConnector.watchdogSeconds * 1_000_000_000)
            if Task.isCancelled { return }
            guard let self = self else { return }
            if self.workout.mode == .paired && self.connector.phoneState?.isActive != true { self.workout.end() }
        }
    }

    // ------------------------------------------------------------------ phản ứng thay đổi

    private func phoneStateChanged() {
        guard let s = connector.phoneState, s.isActive else {
            if workout.mode == .paired { workout.end() }
            return
        }
        if prompt == .waitPhone { clearPrompt() }
        if soloLive { return }
        if !workout.isRunning || workout.mode != .paired { workout.start(.paired) }
        if s.ph == "paused" { workout.pause() } else if s.ph == "running" { workout.resume() }
    }

    private func heartRate(_ bpm: Int) {
        if soloLive {
            controller.setHeartRate(bpm: Int32(clamping: bpm))
        } else if connector.phoneState?.isActive == true {
            connector.sendHeartRate(bpm)
        }
    }

    /** AppModel.stateHooks (main thread, mỗi lần controller đổi): theo pha của phiên solo. */
    fileprivate func soloChanged() {
        guard soloLive else { return }
        let s = controller.watchState().map { WatchView($0) }
        let ph = s?.ph ?? "idle"
        if ph == "arming" || ph == "running" || ph == "paused" { soloSeenActive = true }
        switch ph {
        case "arming":
            // GPS thật: có mẫu hợp lệ thì tự đếm ngược 3-2-1 (gọi một lần mỗi phiên).
            if !countdownAsked, let v = controller.view, !v.mock, v.fix != nil {
                countdownAsked = true
                controller.startCountdown()
            }
        case "running":
            workout.resume()
        case "paused":
            workout.pause()
        case "ended":
            // Chỉ kết quả của chính phiên này; không lấy runs.first (có thể là phiên cũ đã gửi, gửi lại vô ích).
            finishSolo(record: controller.view?.result)
            return
        default:
            // IDLE sau khi đã chạy = huỷ lúc chờ GPS; IDLE trước khi view kịp đổi thì bỏ qua.
            if soloSeenActive { finishSolo(record: nil) }
            return
        }
        if let th = s?.th, th != lastThreat {
            if WatchSession.rank(th) > WatchSession.rank(lastThreat), ph == "running" {
                showToast(WatchText.of(s?.lang).threatMessage(th))
            }
            lastThreat = th
        }
    }

    private func finishSolo(record: RunRecord?) {
        soloLive = false
        workout.end()
        if let r = record { connector.queueRun(r) }
        connector.publishStatus(solo: false, sid: nil)
    }

    private static func rank(_ th: String) -> Int {
        switch th {
        case "warning": return 1
        case "approach": return 2
        case "danger", "caught": return 3
        default: return 0
        }
    }
}
