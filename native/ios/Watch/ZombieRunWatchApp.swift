// Điểm vào app Apple Watch.
// - WKApplicationDelegate: kích hoạt WCSession sớm (nhận tin cả khi app được đánh thức ở nền), khôi phục workout đang
//   chạy sau khi app bị hệ thống khởi động lại (handleActiveWorkoutRecovery), và nhận workout do iPhone mở bằng
//   HKHealthStore.startWatchApp(toHandle:) (handle(_ workoutConfiguration:)) → workout chế độ ghép.
// - Một WindowGroup duy nhất: WatchRootView chọn màn hình theo WatchSession.
import SwiftUI
import WatchKit
import HealthKit
import ZombieCore

@main
struct ZombieRunWatchApp: App {
    @WKApplicationDelegateAdaptor(WatchAppDelegate.self) private var delegate

    var body: some Scene {
        WindowGroup {
            WatchRootView(session: WatchSession.shared)
        }
    }
}

final class WatchAppDelegate: NSObject, WKApplicationDelegate {
    func applicationDidFinishLaunching() {
        MainActor.assumeIsolated {
            WatchSession.shared.boot()
        }
    }

    func handleActiveWorkoutRecovery() {
        MainActor.assumeIsolated {
            WatchSession.shared.recoverWorkout()
        }
    }

    func handle(_ workoutConfiguration: HKWorkoutConfiguration) {
        MainActor.assumeIsolated {
            WatchSession.shared.handleWorkoutConfiguration(workoutConfiguration)
        }
    }

    func applicationWillResignActive() {
        MainActor.assumeIsolated {
            WatchSession.shared.controller.persistNow()
        }
    }
}
