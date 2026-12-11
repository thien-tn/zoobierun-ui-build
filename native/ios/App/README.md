# App iPhone

App SwiftUI (iOS 17+, Swift 5) dùng logic game Kotlin qua framework `ZombieCore` (`:core` + `:shared`).
Tệp dùng chung với Apple Watch nằm ở `../Shared/` (biên dịch cho cả iOS và watchOS).

## Cấu trúc

- `Shared/` — adapter cho các port của `:shared`: `HybridKV` (UserDefaults cho khoá nhỏ, `FileKV` — mỗi khoá một
  tệp trong Application Support, ghi nguyên tử — cho lịch sử / phiên dở / hàng đợi đồng hồ), `CachesFileStore`
  (cache Overpass), `URLSessionHttp`, `CoreLocationEngine` (bảng pin LocationMode → CLLocationManager),
  `MotionStillDetector`, `Haptics` (CoreHaptics / WKInterfaceDevice + bíp sin), `ClipPlayer` (AVAudioPlayer +
  ducking, không dùng giọng máy), `BundleResources`, `AppClocks`, `OSLogger`, `PlatformFactory`, `AppModel`
  (`@Observable`, gộp cập nhật, không đăng lại UI khi app ở nền), `ThemeColors`, `Formatters`.
- `App/` — `ZombieRunApp` (vòng đời, MetricKit → `Application Support/diagnostics/*.json`), `RootView` (điều hướng
  theo pha phiên), các màn hình (Onboarding, Home, Settings, History, Results + chia sẻ ảnh, Arming/Countdown,
  RunScreen + HUD thu gọn/mở rộng + vật phẩm + radar + hiệu ứng), `RunMapView` (MapLibre: GeoJSON + layer riêng, 30 fps,
  không dùng chấm vị trí của MapLibre), `RunStarter` (mồi quyền vị trí When-In-Use, hộp thoại mở Cài đặt),
  `WatchBridge` (WatchConnectivity: st/ev/ctx/cmd/hr/run/rack/wctx, `startWatchApp` khi bắt đầu chạy).
- `Info.plist`, `ZombieRun.entitlements` (HealthKit), `Resources/<vi|ja|en>.lproj/InfoPlist.strings`.

## Pin

- GPS: chỉ bật trong phiên; `allowsBackgroundLocationUpdates` + `CLBackgroundActivitySession` chỉ trong lúc chạy;
  chế độ GPS do `:shared` (LocationPolicy) quyết định, đứng yên (CoreMotion) → STILL_LOW.
- UI: app ở nền thì không cập nhật SwiftUI; bản đồ 30 fps, mỗi nguồn GeoJSON chỉ cập nhật khi dữ liệu đổi, lộ trình
  vẽ tăng dần; radar chỉ nhấp nháy khi có nguy hiểm.
- Âm thanh: phiên `AVAudioSession` chỉ bật khi phát, tắt (notifyOthersOnDeactivation) sau 1,2 s rảnh.

## Tham số debug (chỉ bản Debug)

`-zr_demo <tên>` (home, arming, countdown, run_start, run_zombies, run_items, run_freeze, run_compact, run_expanded,
end_confirm, results, history), `-zr_skip_onboarding YES`, `-zr_lang <vi|ja|en>`, `-zr_theme <id>`.

## Accessibility id

`home.start`, `home.mock`, `home.settings`, `home.history`, `onboarding.next`, `onboarding.skip`, `arming.go`,
`arming.cancel`, `run.pause`, `run.resume`, `run.end`, `run.hud.toggle`, `run.item.<freeze|decoy|smite|bomb>`
(chỉ hiện khi HUD mở rộng), `end.confirm`, `results.done`, `results.share`, `settings.theme.<id>`,
`settings.lang.<vi|ja|en>`, `history.list`. Thêm: `end.cancel`, `results.again`, `history.clear`,
`permission.continue`, `permission.settings`, `onboarding.allow`, `settings.watch`, `run.mock.speed`.

## Cần project.yml (QA)

- iPhone target: `ios/Shared/**` + `ios/App/**`, Info.plist `App/Info.plist`, entitlements `App/ZombieRun.entitlements`,
  thư mục `../../public/voice` dạng folder reference tên `voice`, SPM MapLibre `exactVersion: 7.1.0`,
  framework `ZombieCore` (static XCFramework), `TARGETED_DEVICE_FAMILY = 1`.
- Không cần storyboard (Info.plist có `UILaunchScreen`).
