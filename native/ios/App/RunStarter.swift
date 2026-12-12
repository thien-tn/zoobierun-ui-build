// Bắt đầu / tiếp tục phiên chạy với quyền vị trí: mồi (giải thích) trước hộp thoại hệ thống, chỉ xin "Khi dùng ứng
// dụng" (không xin Always). Bị từ chối: hộp thoại có nút mở Cài đặt. Mock GPS không cần quyền vị trí.
import CoreLocation
import Observation
import SwiftUI
import UIKit
import ZombieCore

/// Bọc CLLocationManager chỉ để xin / đọc quyền (engine GPS thật là CoreLocationEngine của Shared).
final class LocationPermission: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private var pending: ((Bool) -> Void)?

    override init() {
        super.init()
        manager.delegate = self
    }

    var status: CLAuthorizationStatus {
        return manager.authorizationStatus
    }

    var granted: Bool {
        let s = status
        return s == .authorizedWhenInUse || s == .authorizedAlways
    }

    var denied: Bool {
        let s = status
        return s == .denied || s == .restricted
    }

    /// Người dùng tắt "Vị trí chính xác": chỉ có vị trí gần đúng (như COARSE-only trên Android).
    var reducedAccuracy: Bool {
        return granted && manager.accuracyAuthorization == .reducedAccuracy
    }

    /// Vị trí gần nhất hệ thống còn nhớ (không bật GPS); nil nếu chưa có quyền / chưa có.
    var lastCoordinate: CLLocationCoordinate2D? {
        return granted ? manager.location?.coordinate : nil
    }

    /// Xin quyền When-In-Use; [done] gọi một lần trên main với kết quả.
    func request(_ done: @escaping (Bool) -> Void) {
        if granted {
            done(true)
            return
        }
        if denied {
            done(false)
            return
        }
        pending = done
        manager.requestWhenInUseAuthorization()
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let s = manager.authorizationStatus
        if s == .notDetermined { return }
        let cb = pending
        pending = nil
        cb?(s == .authorizedWhenInUse || s == .authorizedAlways)
    }
}

@MainActor
@Observable
final class RunStarter {
    /// Hiện màn hình mồi quyền vị trí.
    var showPriming = false
    /// Hiện hộp thoại "chưa có quyền" + nút mở Cài đặt.
    var showDenied = false
    private let permission = LocationPermission()
    @ObservationIgnored private var pendingAction: (() -> Void)? = nil

    var locationGranted: Bool {
        return permission.granted
    }

    /// Có quyền nhưng chỉ ở mức vị trí gần đúng: hiện cảnh báo AppStr.COARSE_ONLY (như Android).
    var coarseOnly: Bool {
        return permission.reducedAccuracy
    }

    /// Bắt đầu ván mới theo prefs (GPS thật hoặc giả lập).
    func start(_ model: AppModel) {
        let mock = model.prefs.mock
        withLocation(needed: !mock) {
            // Mock: bắt đầu tại vị trí gần nhất của máy nếu có (như RunService Android dùng lastLocation), không thì
            // vị trí mặc định của core. Cảnh demo / UI test không qua đây hoặc không có quyền nên không đổi.
            var mockStart: LatLng? = nil
            if mock, let p = self.permission.lastCoordinate {
                mockStart = LatLng(lat: p.latitude, lng: p.longitude)
            }
            model.controller.startSession(mock: mock, mockStart: mockStart)
            model.refresh()
        }
    }

    /// Tiếp tục phiên dở dang đã lưu.
    func resume(_ model: AppModel) {
        let mock = model.saved?.mock ?? false
        withLocation(needed: !mock) {
            // Thất bại: controller đã đặt notice (thẻ trên Home) với cùng câu này; không hiện thêm toast trùng.
            _ = model.controller.tryResume()
            model.refresh()
        }
    }

    /// Chạy [action] khi đã có quyền vị trí (hoặc không cần).
    func withLocation(needed: Bool, _ action: @escaping () -> Void) {
        if !needed || permission.granted {
            action()
            return
        }
        if permission.denied {
            showDenied = true
            return
        }
        pendingAction = action
        showPriming = true
    }

    /// Người dùng bấm "Tiếp tục" ở màn hình mồi: hiện hộp thoại hệ thống.
    func primingAccepted() {
        showPriming = false
        permission.request { [weak self] ok in
            MainActor.assumeIsolated {
                guard let self = self else { return }
                let act = self.pendingAction
                self.pendingAction = nil
                if ok {
                    act?()
                } else {
                    self.showDenied = true
                }
            }
        }
    }

    func primingCancelled() {
        showPriming = false
        pendingAction = nil
    }

    /// Chỉ xin quyền (onboarding), không bắt đầu gì.
    func requestOnly(_ done: @escaping (Bool) -> Void) {
        permission.request(done)
    }

    var permissionDenied: Bool {
        return permission.denied
    }

    static func openSettings() {
        if let url = URL(string: UIApplication.openSettingsURLString) {
            UIApplication.shared.open(url, options: [:], completionHandler: nil)
        }
    }
}

/// Màn hình mồi quyền vị trí + hộp thoại bị từ chối (gắn lên RootView).
struct PermissionOverlays: View {
    @Environment(AppModel.self) private var model
    @Environment(RunStarter.self) private var starter

    var body: some View {
        ZStack {
            if starter.showPriming {
                OverlayDialog(message: model.t(StrKey.ob4title), detail: model.ios(.permNote)) {
                    OutlineButton(title: model.t(StrKey.cancel), height: 52) { starter.primingCancelled() }
                    FilledButton(title: model.ios(.permContinue), height: 52) { starter.primingAccepted() }
                        .accessibilityIdentifier("permission.continue")
                }
            }
            if starter.showDenied {
                OverlayDialog(message: model.ios(.permDeniedTitle), detail: model.text(AppStr.locationNeeded)) {
                    OutlineButton(title: model.t(StrKey.close), height: 52) { starter.showDenied = false }
                    FilledButton(title: model.text(AppStr.obSettings), height: 52) {
                        starter.showDenied = false
                        RunStarter.openSettings()
                    }
                    .accessibilityIdentifier("permission.settings")
                }
            }
        }
    }
}
