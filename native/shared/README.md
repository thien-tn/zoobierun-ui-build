# native/shared — lớp app dùng chung cho iPhone + Apple Watch (KMP)

Module Kotlin Multiplatform nằm giữa `:core` (logic game, không đổi) và app Swift (`native/ios`). Đây là bản port
**không phụ thuộc Android** của `native/runtime`, gói thành XCFramework tĩnh **`ZombieCore`** (export cả `:core` và
`:shared`, bundle id `com.thientn.zombierun.core`).

## Có gì ở đây (`com.thientn.zombierun.shared`, commonMain)

| File | Nội dung |
|---|---|
| `Ports.kt` | Cổng Swift cài đặt: `Clocks`, `Logger`, `FileStore`, `HttpPort`, `LocationEngine`/`LocationSink`, `FeedbackPort`, `ClipPlayerPort`, `ResourcePort`; `Platform`; `AppListener`; `ImportStatus` |
| `AppController.kt`, `WatchRunImporter.kt` | Bộ điều phối duy nhất (port `RunRepository`): phiên, đếm ngược, tick 1 Hz (chỉ khi ARMING/RUNNING/PAUSED), giới hạn chờ, chính sách GPS, radar, ví EXP, lịch sử, nhập phiên từ đồng hồ (cách ly bản hỏng) |
| `LocationPolicy.kt`, `RuntimeProfile.kt` | Chế độ GPS tiết kiệm pin + hồ sơ `PHONE` / `WATCH` (đồng hồ: chờ GPS 3 phút, tự tạm dừng 10 phút, PROBE, radar bằng rung) |
| `OverpassCachedFetcher.kt` | Tải Overpass qua `HttpPort`, cache `FileStore` 7 ngày (SHA-256), dùng bản cũ ≤ 30 ngày khi lỗi, backoff 429/5xx |
| `Voice.kt` | Đọc gói giọng `voice/<lang>/<pack>/index.json` + `ClipSpeech` (SpeechBackend của core) |
| `FeedbackPlan.kt` | `vibrationKind`, `rewardVibration`, `watchEventFor` (Swift: `FeedbackPlanKt.…`), radar Geiger |
| `AppText.kt`, `ThemePalette.kt` | Chuỗi riêng của app (VI/JA/EN) + 7 bảng màu (chép từ runtime, giữ đồng bộ) |
| `LinkCodec.kt`, `PhoneLinkLogic.kt`, `WatchLinkLogic.kt` | Giao thức WatchConnectivity (envelope `k`+`v`), thứ tự seq, watchdog 2 phút, `RunOutbox` bền tới khi có `rack` |
| `DemoScenarios.kt` | Cảnh demo tất định cho ảnh chụp / UI test (`-zr_demo <name>`, chỉ bản debug) |
| `SwiftHelpers.kt` | Tiện ích cho Swift (`latLng`, `itemKinds`, `prefsWith…`, `argbRed`…, `fmtTime`…) |

Test JVM (`src/jvmTest`) chạy trên Linux: `./gradlew -PcoreOnly=true :core:jvmTest :shared:jvmTest --max-workers=2`.

## Swift dùng thế nào

```swift
import ZombieCore

let platform = Platform(kv: kv, clocks: clocks, logger: logger, files: files, http: http,
                        location: locationEngine, feedback: feedback, clips: clips, resources: resources,
                        navLanguage: Locale.preferredLanguages.first ?? "vi",
                        profile: SwiftHelpersKt.phoneProfile(),   // đồng hồ: SwiftHelpersKt.watchProfile()
                        debug: isDebugBuild)
let controller = AppController(platform: platform)            // một instance, MỌI lời gọi trên main thread
let sub = controller.addListener(l: myListener)               // onStateChanged() đã gộp; onEvent(e:)
controller.startSession(mock: true, mockStart: SwiftHelpersKt.latLng(lat: 21.0285, lng: 105.8542))
if controller.view?.phase == SessionPhase.running { ... }
let r = controller.useItem(kind: ItemKind.freeze)              // ItemResult.ok / .notEnoughExp ...
controller.updatePrefs(p: SwiftHelpersKt.prefsWithVoice(p: controller.prefs, voice: false))
_ = controller.loadDemo(name: "run_zombies")                   // chỉ bản debug
```

Quy tắc interop: tham số mặc định không có trong Swift (truyền đủ); `Int?` → `KotlinInt?` (`.int32Value`); object →
`LinkCodec.shared`, `DemoScenarios.shared`; hàm cấp file → `SwiftHelpersKt.x(...)`; lớp con sealed → `LinkMsgState`,
`SessionEventRunEnd` (dùng `as?`). Tên trùng với framework Apple: dùng `ZombieCore.Logger` (trùng `os.Logger`),
`ZombieCore.Cancellable` (trùng Combine).

WatchConnectivity: chuỗi envelope nằm trong từ điển dưới khoá `LINK_PAYLOAD_KEY` (`"j"`).
- iPhone: `PhoneLinkLogic.onState(state: controller.watchState(), nowWallMs:, nowMonoMs:)` → `out.st` (sendMessage),
  `out.ctx` (updateApplicationContext); `handleIncoming(json:controller:)` → trả lời (ack cho replyHandler, rack cho
  transferUserInfo).
- Đồng hồ: `WatchLinkLogic(outbox:)`; `onMessage(json:nowMonoMs:)` cho mọi gói, `reconcile(contextJson:nowMonoMs:)` khi
  WCSession kích hoạt, `checkWatchdog(nowMonoMs:)` ở hạn `watchdogDeadlineMs`; phiên solo xong → `RunOutbox.add` rồi gửi
  `outbox.messages()` bằng transferUserInfo cho tới khi có `rack`.

Bảng `LocationMode` → `CLLocationManager`: xem `BRIEF_IOS` / `native/docs/ios`. Sau `LocationEngine.start` controller gọi
ngay `applyMode` với chế độ hiện tại, sau đó chỉ gọi khi chế độ đổi.

## Build XCFramework (cần máy Mac)

```sh
cd native
./gradlew -PcoreOnly=true -Papple=true :shared:assembleZombieCoreXCFramework
# → shared/build/XCFrameworks/{debug,release}/ZombieCore.xcframework
```

Target Apple chỉ bật khi có `-Papple=true` (iosArm64, iosSimulatorArm64, watchosArm64, watchosDeviceArm64,
watchosSimulatorArm64), nên build Android / Linux không đổi. Có thể kiểm tra biên dịch Kotlin/Native (klib) trên
Linux: thêm `-Pkotlin.native.enableKlibsCrossCompilation=true` và chạy `:shared:compileKotlinIosArm64`.
