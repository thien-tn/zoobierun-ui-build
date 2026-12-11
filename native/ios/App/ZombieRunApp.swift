// Điểm vào app iPhone. Dựng AppModel (AppController Kotlin + adapter Swift), cầu nối Apple Watch, bộ ghi chẩn đoán
// MetricKit; theo dõi vòng đời (vào nền: lưu phiên, ngừng cập nhật UI; bị tắt: chốt phiên).
import SwiftUI
import UIKit
import ZombieCore

@main
@MainActor
struct ZombieRunApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @State private var model: AppModel
    @State private var starter: RunStarter
    @State private var watch: WatchBridge
    @State private var liveActivity: RunActivityController

    init() {
        #if DEBUG
        let debug = true
        #else
        let debug = false
        #endif
        let m = AppModel(profile: SwiftHelpersKt.phoneProfile(), debug: debug)
        _model = State(initialValue: m)
        _starter = State(initialValue: RunStarter())
        _watch = State(initialValue: WatchBridge(model: m))
        // Thẻ Live Activity (màn hình khoá / Dynamic Island) theo trạng thái phiên.
        _liveActivity = State(initialValue: RunActivityController(model: m))
        AppDelegate.model = m
        // Mất quyền vị trí khi app ở nền (đang khoá máy): báo bằng thông báo cục bộ, như thông báo của RunService Android.
        m.eventHooks.append { [weak m] e in
            guard let m = m, e is SessionEvent.LocationLost, !m.foreground else { return }
            RunNotifications.postLocationLost(title: m.t(StrKey.appname), body: m.text(AppStr.locationLost))
        }
        DiagnosticsSubscriber.shared.start()
        #if DEBUG
        LaunchArguments.apply(m)
        #endif
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .environment(starter)
                .environment(watch)
                .preferredColorScheme(.dark)
        }
    }
}

/// Bắt sự kiện app sắp bị tắt (vuốt tắt khi đang ở trước): chốt phiên + đẩy dữ liệu xuống đĩa.
final class AppDelegate: NSObject, UIApplicationDelegate {
    static var model: AppModel?

    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        return true
    }

    func applicationWillTerminate(_ application: UIApplication) {
        AppDelegate.model?.terminate()
    }
}

#if DEBUG
/// Tham số dòng lệnh cho test UI / ảnh chụp (chỉ bản debug): -zr_demo <tên>, -zr_skip_onboarding YES,
/// -zr_lang <vi|ja|en>, -zr_theme <id>. Tham số "-khoá giá trị" nằm trong miền đối số của UserDefaults.standard.
@MainActor
enum LaunchArguments {
    static func apply(_ m: AppModel) {
        let d = UserDefaults.standard
        let lang = d.string(forKey: "zr_lang").flatMap { GameSetup.lang(from: $0) }
        let theme = d.string(forKey: "zr_theme")
        if let l = lang { m.setLanguage(l) }
        if let t = theme { m.setTheme(t) }
        if d.bool(forKey: "zr_skip_onboarding") {
            m.updatePrefs { $0.onboarded = true }
        }
        // -zr_onboarding YES: hiện lại hướng dẫn (chụp màn hình), kể cả khi máy ảo đã qua onboarding.
        if d.bool(forKey: "zr_onboarding") {
            m.updatePrefs { $0.onboarded = false }
        }
        if let demo = d.string(forKey: "zr_demo"), !demo.isEmpty {
            m.demoName = demo
            if !m.controller.loadDemo(name: demo) {
                NSLog("zr_demo: không có demo %@", demo)
            }
            // Demo có thể đặt lại prefs: áp lại ngôn ngữ / màu đã chọn bằng tham số.
            if let l = lang { m.setLanguage(l) }
            if let t = theme { m.setTheme(t) }
            m.refresh()
        }
    }
}
#endif
