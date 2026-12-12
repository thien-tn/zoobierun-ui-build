// LocationEngine trên CoreLocation (iPhone + Apple Watch). :shared quyết định chế độ (LocationPolicy) và chỉ gọi
// applyMode khi chế độ đổi; ở đây chỉ dịch chế độ sang thông số CLLocationManager (bảng pin trong BRIEF_IOS.md).
//
// | Chế độ     | desiredAccuracy        | distanceFilter |
// | REALTIME   | Best                   | None           |
// | BATCHED    | NearestTenMeters       | 10 m           |
// | PAUSED_LOW | HundredMeters          | 50 m           |
// | PROBE      | NearestTenMeters, bật/tắt mỗi 15 s bằng timer |
// | STILL_LOW  | ThreeKilometers        | 500 m          |
//
// iPhone: allowsBackgroundLocationUpdates chỉ bật trong lúc phiên chạy (start → stop), giữ CLBackgroundActivitySession
// (iOS 17) để GPS sống khi tắt màn hình. Đồng hồ: HKWorkoutSession của app đồng hồ giữ app chạy nền; vẫn phải bật
// allowsBackgroundLocationUpdates (Watch/Info.plist có UIBackgroundModes: location) thì mới nhận mẫu khi hạ cổ tay.
import CoreLocation
import Foundation
import ZombieCore
#if os(iOS)
import UIKit
#endif

final class CoreLocationEngine: NSObject, LocationEngine, CLLocationManagerDelegate {
    private let manager: CLLocationManager
    private var sink: LocationSink?
    private var mode: LocationMode = LocationMode.realtime
    private var started = false
    /// PROBE: đang trong cửa sổ dò (GPS bật) hay đang nghỉ.
    private var probing = false
    private var probeTimer: Timer?
    private var probeStopTimer: Timer?
    #if os(iOS)
    private var backgroundSession: CLBackgroundActivitySession?
    #endif

    /// Chu kỳ dò của PROBE (khớp LocationMode.PROBE.intervalMs = 15 s) và thời gian tối đa mỗi lần dò.
    private let probeIntervalS: TimeInterval = 15
    private let probeWindowS: TimeInterval = 8

    override init() {
        manager = CLLocationManager()
        super.init()
        manager.delegate = self
        manager.activityType = .fitness
        #if os(iOS)
        manager.pausesLocationUpdatesAutomatically = false
        manager.showsBackgroundLocationIndicator = true
        #endif
    }

    // MARK: - LocationEngine

    func start(sink: LocationSink) {
        self.sink = sink
        if started { return }
        started = true
        let status = manager.authorizationStatus
        if status == .denied || status == .restricted {
            sink.onError(code: 1)
            return
        }
        if status == .notDetermined {
            // UI đã xin quyền trước (mồi + hộp thoại); đây chỉ là lưới an toàn.
            manager.requestWhenInUseAuthorization()
        }
        enableBackground()
        configure(for: mode)
    }

    /// Chạy nền khi khoá màn hình / hạ cổ tay. Gọi lại được: quyền được cấp muộn (đổi trong Cài đặt giữa phiên)
    /// cũng phải bật nền, không chỉ configure().
    // CONTRACT: Info.plist của cả hai app phải có UIBackgroundModes: location (thiếu thì dòng dưới làm app crash).
    private func enableBackground() {
        manager.allowsBackgroundLocationUpdates = true
        #if os(iOS)
        if backgroundSession == nil {
            backgroundSession = CLBackgroundActivitySession()
        }
        #endif
    }

    func stop() {
        started = false
        sink = nil
        cancelProbe()
        manager.stopUpdatingLocation()
        #if os(iOS)
        // Trước khi bỏ quyền chạy nền của GPS: xin thêm ít giây để câu kết quả, ghi KV, tắt Live Activity kịp xong.
        holdEndGrace()
        #endif
        manager.allowsBackgroundLocationUpdates = false
        #if os(iOS)
        backgroundSession?.invalidate()
        backgroundSession = nil
        #endif
    }

    #if os(iOS)
    /// stop() thường chạy trên main; nếu không thì nhảy về main (UIApplication chỉ dùng trên main).
    private func holdEndGrace() {
        if Thread.isMainThread {
            MainActor.assumeIsolated { EndGrace.hold(seconds: 8) }
        } else {
            DispatchQueue.main.async {
                MainActor.assumeIsolated { EndGrace.hold(seconds: 8) }
            }
        }
    }
    #endif

    func applyMode(mode: LocationMode) {
        if mode == self.mode && started { return }
        self.mode = mode
        if started {
            configure(for: mode)
        }
    }

    // MARK: - Cấu hình

    private func configure(for m: LocationMode) {
        cancelProbe()
        if m == LocationMode.realtime {
            manager.desiredAccuracy = kCLLocationAccuracyBest
            manager.distanceFilter = kCLDistanceFilterNone
        } else if m == LocationMode.batched {
            // Không lọc theo quãng đường: đứng yên vẫn phải có mẫu (tốc độ ≈ 0) để auto-pause chạy và GPS không
            // bị báo "yếu" sau 15 s (Android BATCHED vẫn giao mẫu 1 s, chỉ gom lại). distanceFilter không tắt GNSS.
            manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
            manager.distanceFilter = kCLDistanceFilterNone
        } else if m == LocationMode.pausedLow {
            manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
            manager.distanceFilter = kCLDistanceFilterNone
        } else if m == LocationMode.probe {
            manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
            manager.distanceFilter = kCLDistanceFilterNone
            startProbeCycle()
            return
        } else if m == LocationMode.stillLow {
            // Android STILL_LOW = BALANCED_POWER 5 s. Mẫu ở đây không vào core, chỉ để AppController.hintMoving nhận ra
            // người dùng đã đi tiếp (cần sai số ≤ 25 m): 3 km / lọc 500 m thì gần như không bao giờ có mẫu như vậy.
            manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
            manager.distanceFilter = kCLDistanceFilterNone
        } else {
            manager.desiredAccuracy = kCLLocationAccuracyBest
            manager.distanceFilter = kCLDistanceFilterNone
        }
        manager.startUpdatingLocation()
    }

    /// PROBE: bật GPS tới khi có một mẫu tốt (hoặc hết cửa sổ dò) rồi tắt, lặp lại mỗi probeIntervalS.
    private func startProbeCycle() {
        beginProbe()
        let t = Timer(timeInterval: probeIntervalS, repeats: true) { [weak self] _ in
            self?.beginProbe()
        }
        t.tolerance = 2
        RunLoop.main.add(t, forMode: .common)
        probeTimer = t
    }

    private func beginProbe() {
        guard started else { return }
        probing = true
        manager.startUpdatingLocation()
        probeStopTimer?.invalidate()
        let s = Timer(timeInterval: probeWindowS, repeats: false) { [weak self] _ in
            self?.endProbe()
        }
        RunLoop.main.add(s, forMode: .common)
        probeStopTimer = s
    }

    private func endProbe() {
        probing = false
        probeStopTimer?.invalidate()
        probeStopTimer = nil
        if mode == LocationMode.probe {
            manager.stopUpdatingLocation()
        }
    }

    private func cancelProbe() {
        probeTimer?.invalidate()
        probeTimer = nil
        probeStopTimer?.invalidate()
        probeStopTimer = nil
        probing = false
    }

    // MARK: - CLLocationManagerDelegate

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard started, let sink = sink else { return }
        for loc in locations {
            if loc.horizontalAccuracy < 0 { continue }
            let heading: Double = loc.course >= 0 ? loc.course : Double.nan
            let speed: Double = loc.speed >= 0 ? loc.speed : Double.nan
            let ts = Int64(loc.timestamp.timeIntervalSince1970 * 1000.0)
            sink.onFix(
                lat: loc.coordinate.latitude,
                lng: loc.coordinate.longitude,
                accuracy: loc.horizontalAccuracy,
                timestampMs: ts,
                headingDeg: heading,
                speedMps: speed
            )
        }
        // PROBE: đủ một mẫu tốt thì tắt GPS sớm.
        if mode == LocationMode.probe && probing {
            if let last = locations.last, last.horizontalAccuracy >= 0 && last.horizontalAccuracy <= 30 {
                endProbe()
            }
        }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        guard started, let sink = sink else { return }
        let ns = error as NSError
        if ns.domain == kCLErrorDomain {
            if ns.code == CLError.Code.denied.rawValue {
                sink.onError(code: 1)
                return
            }
            // locationUnknown: tạm thời, CoreLocation tự thử lại.
            if ns.code == CLError.Code.locationUnknown.rawValue {
                return
            }
        }
        sink.onError(code: 2)
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        guard started, let sink = sink else { return }
        let status = manager.authorizationStatus
        if status == .denied || status == .restricted {
            sink.onError(code: 1)
        } else if status == .authorizedWhenInUse || status == .authorizedAlways {
            enableBackground()
            configure(for: mode)
        }
    }
}

#if os(iOS)
/// Quãng gia hạn chạy nền sau khi phiên dừng (màn hình khoá): một background task ngắn, tự kết thúc sau [seconds]
/// giây hoặc khi hệ thống báo hết hạn. Mã task đặt về .invalid trước khi end để không kết thúc hai lần.
@MainActor
private enum EndGrace {
    static var task: UIBackgroundTaskIdentifier = .invalid

    static func hold(seconds: Double) {
        finish()
        let id = UIApplication.shared.beginBackgroundTask(withName: "zr.runEnd") {
            MainActor.assumeIsolated { EndGrace.finish() }
        }
        task = id
        if id == .invalid { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            MainActor.assumeIsolated {
                if EndGrace.task == id { EndGrace.finish() }
            }
        }
    }

    static func finish() {
        let id = task
        if id == .invalid { return }
        task = .invalid
        UIApplication.shared.endBackgroundTask(id)
    }
}
#endif
