// HKWorkoutSession (.running, .outdoor) + HKLiveWorkoutBuilder cho CẢ HAI chế độ:
// - giữ app chạy nền trong suốt phiên (watchOS chỉ cho app có workout chạy nền), không cần cảm biến riêng;
// - nhịp tim từ builder (không mở HKAnchoredObjectQuery / cảm biến thứ hai);
// - solo: nhịp tim → AppController.setHeartRate; ghép: PhoneConnector gửi "hr" (≤ 1 lần / 5 s);
// - kết thúc: lưu vào Apple Health nếu bật "Lưu vào Apple Health" (mặc định BẬT), không thì bỏ builder.
// Quyền: chia sẻ workout + đọc nhịp tim. Bị từ chối (authDenied): KHÔNG cho chạy độc lập (không có workout thì watchOS
// treo app khi hạ cổ tay, GPS và game dừng: xem ensureWorkoutAllowed); chế độ ghép vẫn hiện radar khi màn hình bật.
// Delegate HealthKit chạy trên hàng đợi riêng: chép giá trị rồi nhảy về main actor.
import Foundation
import HealthKit
import Observation

@MainActor
@Observable
final class WorkoutManager {
    enum Mode { case solo, paired }

    /** Chế độ của workout đang chạy (null = không có workout). */
    private(set) var mode: Mode? = nil
    /** Nhịp tim gần nhất (bpm) trong workout hiện tại. */
    private(set) var heartRate: Int? = nil
    /** Không có quyền HealthKit / không tạo được workout: không chạy độc lập được; ghép thì không nền, không nhịp tim. */
    private(set) var authDenied = false

    @ObservationIgnored var onHeartRate: ((Int) -> Void)? = nil
    private let store = HKHealthStore()
    @ObservationIgnored private var session: HKWorkoutSession? = nil
    @ObservationIgnored private var builder: HKLiveWorkoutBuilder? = nil
    private let proxy = WorkoutDelegateProxy()
    @ObservationIgnored private var authAsked = false

    nonisolated static let saveKey = "zr.watch.saveHealth"

    /** Cài đặt "Lưu vào Apple Health" (mặc định bật). */
    nonisolated static var saveToHealth: Bool {
        get { UserDefaults.standard.object(forKey: saveKey) as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: saveKey) }
    }

    var isRunning: Bool { session != nil }

    nonisolated static let modeKey = "zr.watch.workoutMode"

    /** Chế độ của workout gần nhất còn chạy (lưu bền để khôi phục đúng sau khi watchOS mở lại app); nil = không rõ. */
    nonisolated static var lastMode: Mode? {
        switch UserDefaults.standard.string(forKey: modeKey) {
        case "solo": return .solo
        case "paired": return .paired
        default: return nil
        }
    }

    private static func storeMode(_ m: Mode?) {
        if let m = m {
            UserDefaults.standard.set(m == .solo ? "solo" : "paired", forKey: modeKey)
        } else {
            UserDefaults.standard.removeObject(forKey: modeKey)
        }
    }

    init() {
        proxy.owner = self
    }

    // ------------------------------------------------------------------ quyền

    /** Hỏi quyền (một lần mỗi lần chạy app; hệ thống chỉ hiện hộp thoại lần đầu). */
    func requestAuthorization(_ done: @escaping () -> Void) {
        guard HKHealthStore.isHealthDataAvailable() else {
            authDenied = true
            done()
            return
        }
        let share: Set<HKSampleType> = [HKObjectType.workoutType()]
        var read: Set<HKObjectType> = [HKObjectType.workoutType()]
        if let hr = HKObjectType.quantityType(forIdentifier: .heartRate) { read.insert(hr) }
        store.requestAuthorization(toShare: share, read: read) { _, _ in
            Task { @MainActor in
                self.authAsked = true
                done()
            }
        }
    }

    #if DEBUG
    /** Chỉ để chụp màn hình (DemoLaunch watch_health_denied): hiện thẻ thiếu quyền Sức khoẻ trên màn hình chờ. */
    func demoSetDenied() { authDenied = true }
    #endif

    /**
     * Chạy độc lập cần workout để giữ GPS và game chạy khi hạ cổ tay. Hỏi quyền nếu chưa hỏi, rồi trả true chỉ khi
     * được phép ghi workout. Bị từ chối → authDenied = true (màn hình chính hiện hướng dẫn bật lại quyền).
     */
    func ensureWorkoutAllowed(_ done: @escaping (Bool) -> Void) {
        let check: () -> Void = { [weak self] in
            guard let self = self else { return }
            let ok = HKHealthStore.isHealthDataAvailable()
                && self.store.authorizationStatus(for: HKObjectType.workoutType()) == .sharingAuthorized
            self.authDenied = !ok
            done(ok)
        }
        if authAsked { check() } else { requestAuthorization(check) }
    }

    // ------------------------------------------------------------------ vòng đời

    /** Bắt đầu workout cho [m]; đã có workout thì chỉ đổi chế độ (vd. workout khôi phục / do iPhone mở). */
    func start(_ m: Mode, configuration: HKWorkoutConfiguration? = nil) {
        mode = m
        WorkoutManager.storeMode(m)
        if session != nil { return }
        if !authAsked {
            requestAuthorization { [weak self] in self?.begin(m, configuration: configuration) }
            return
        }
        begin(m, configuration: configuration)
    }

    private func begin(_ m: Mode, configuration: HKWorkoutConfiguration?) {
        // Trong lúc chờ quyền, phiên có thể đã bị huỷ (mode = nil) hoặc đã có workout.
        guard mode == m, session == nil else { return }
        if store.authorizationStatus(for: HKObjectType.workoutType()) == .sharingDenied {
            authDenied = true
            return
        }
        let cfg = configuration ?? WorkoutManager.runConfiguration()
        do {
            let s = try HKWorkoutSession(healthStore: store, configuration: cfg)
            let b = s.associatedWorkoutBuilder()
            b.dataSource = HKLiveWorkoutDataSource(healthStore: store, workoutConfiguration: cfg)
            attach(s, b)
            let now = Date()
            s.startActivity(with: now)
            b.beginCollection(withStart: now) { _, _ in }
            authDenied = false
        } catch {
            authDenied = true
            session = nil
            builder = nil
        }
    }

    static func runConfiguration() -> HKWorkoutConfiguration {
        let cfg = HKWorkoutConfiguration()
        cfg.activityType = .running
        cfg.locationType = .outdoor
        return cfg
    }

    private func attach(_ s: HKWorkoutSession, _ b: HKLiveWorkoutBuilder) {
        s.delegate = proxy
        b.delegate = proxy
        session = s
        builder = b
    }

    func pause() {
        if let s = session, s.state == .running { s.pause() }
    }

    func resume() {
        if let s = session, s.state == .paused { s.resume() }
    }

    /** Kết thúc workout; builder được chốt (lưu / bỏ theo cài đặt) khi phiên báo .ended. */
    func end() {
        mode = nil
        WorkoutManager.storeMode(nil)
        heartRate = nil
        guard let s = session else { return }
        // Bỏ tham chiếu ngay để một phiên mới (bấm Bắt đầu lại) tạo workout mới.
        session = nil
        builder = nil
        let started = s.state == .running || s.state == .paused
        s.end()
        // Chưa từng chạy thì có thể không có callback .ended: chốt luôn.
        if !started { finish(s.associatedWorkoutBuilder(), date: Date()) }
    }

    /** watchOS khởi động lại app giữa workout (crash / hệ thống giết): nhận lại phiên đang chạy. */
    func recover(_ done: @escaping (Bool) -> Void) {
        store.recoverActiveWorkoutSession { s, _ in
            Task { @MainActor in
                guard let s = s else {
                    done(false)
                    return
                }
                self.adopt(s)
                done(true)
            }
        }
    }

    private func adopt(_ s: HKWorkoutSession) {
        if session != nil { return }
        let b = s.associatedWorkoutBuilder()
        b.dataSource = HKLiveWorkoutDataSource(healthStore: store, workoutConfiguration: s.workoutConfiguration)
        attach(s, b)
        if mode == nil { mode = .paired }
        authAsked = true
    }

    // ------------------------------------------------------------------ từ delegate (main actor)

    fileprivate func stateChanged(_ ws: HKWorkoutSession, to: HKWorkoutSessionState, date: Date) {
        guard to == .ended else { return }
        ended(ws, date: date)
    }

    fileprivate func ended(_ ws: HKWorkoutSession, date: Date) {
        if ws === session {
            session = nil
            builder = nil
            mode = nil
            WorkoutManager.storeMode(nil)
            heartRate = nil
        }
        finish(ws.associatedWorkoutBuilder(), date: date)
    }

    fileprivate func heartRateCollected(_ bpm: Int) {
        guard session != nil, bpm > 0 else { return }
        heartRate = bpm
        onHeartRate?(bpm)
    }

    /** Chốt builder: lưu workout vào Health nếu được bật, không thì bỏ. */
    private func finish(_ builder: HKLiveWorkoutBuilder, date: Date) {
        let save = WorkoutManager.saveToHealth
        builder.endCollection(withEnd: date) { _, _ in
            if save {
                builder.finishWorkout { _, _ in }
            } else {
                builder.discardWorkout()
            }
        }
    }
}

/** Delegate HealthKit (NSObject, không cô lập actor). */
private final class WorkoutDelegateProxy: NSObject, HKWorkoutSessionDelegate, HKLiveWorkoutBuilderDelegate {
    weak var owner: WorkoutManager?

    func workoutSession(_ workoutSession: HKWorkoutSession, didChangeTo toState: HKWorkoutSessionState,
                        from fromState: HKWorkoutSessionState, date: Date) {
        let o = owner
        Task { @MainActor in o?.stateChanged(workoutSession, to: toState, date: date) }
    }

    func workoutSession(_ workoutSession: HKWorkoutSession, didFailWithError error: Error) {
        let o = owner
        Task { @MainActor in o?.ended(workoutSession, date: Date()) }
    }

    func workoutBuilderDidCollectEvent(_ workoutBuilder: HKLiveWorkoutBuilder) {}

    func workoutBuilder(_ workoutBuilder: HKLiveWorkoutBuilder, didCollectDataOf collectedTypes: Set<HKSampleType>) {
        guard let hrType = HKObjectType.quantityType(forIdentifier: .heartRate), collectedTypes.contains(hrType),
              let q = workoutBuilder.statistics(for: hrType)?.mostRecentQuantity() else { return }
        let bpm = Int(q.doubleValue(for: HKUnit.count().unitDivided(by: HKUnit.minute())).rounded())
        let o = owner
        Task { @MainActor in o?.heartRateCollected(bpm) }
    }
}
