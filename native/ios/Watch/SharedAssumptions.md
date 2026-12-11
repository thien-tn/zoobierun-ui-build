# Watch/ — API dùng chung đã đối chiếu (sau khi ghép nhánh)

Trạng thái 12/2026: mọi ký hiệu ngoài `Watch/` đã được đối chiếu với mã nguồn thật (`native/shared`, `native/core`,
`native/ios/Shared`) — **chưa** đối chiếu với header ObjC sinh ra (`ZombieCore.h`) vì CI macOS chưa có kết quả. Chỗ
nào còn rủi ro đánh dấu ⚠.

## 1. Swift — `native/ios/Shared`

| Ký hiệu thật | Dùng ở (Watch/) |
|---|---|
| `AppModel(profile: RuntimeProfile, debug: Bool)` — sở hữu `AppController` (`model.controller`), `PlatformParts` (`model.parts.platform`), `MotionStillDetector` (tự bật/tắt theo pha) | WatchSession.swift |
| `AppModel.view/countdown/runs/saved/wallet/palette/prefs` (chỉ đọc để SwiftUI theo dõi), `stateHooks` (gọi cả khi ở nền), `refresh()`, `setForeground(_:)`, `setTheme(_:)`, `setLanguage(_:)` | WatchSession*.swift, DemoLaunch.swift |
| `Haptics()` : `FeedbackPort` → `vibrate(kind:)` cho "ev" của điện thoại | WatchSession.swift, PhoneConnector.swift |
| `Color(argb: Int64)` (ThemeColors.swift) | WatchTheme.swift |
| `Formatters.distance(_ meters: Double)`, `Formatters.duration(_ seconds: Double)` | WatchText.swift (`Fmt`); pace (giây/km của WatchState) định dạng tại chỗ cùng kiểu `"m:ss /km"` |

Đồng hồ không tự tạo `MotionStillDetector` / `PlatformFactory` nữa: AppModel làm. Tên file Swift của Watch/ đều khác tên
trong Shared/ (tiền tố `Watch…`) để tránh "filename used twice".

## 2. Kotlin `:shared` / `:core` (framework `ZombieCore`)

- Hồ sơ: `SwiftHelpersKt.watchProfile()` (= `RuntimeProfile.WATCH`, `radarHaptic = true` → radar gọi
  `feedback.vibratePattern([15])`).
- `AppController`: `watchState()`, `startSession(mock:mockStart:)`, `tryResume()`, `startCountdown()`, `pause()`,
  `resume()`, `finish()` (ARMING: chỉ huỷ), `resetToIdle()`, `useItem(kind:)` → `ItemResult`, `itemError(r:k:)`,
  `setHeartRate(bpm: Int32)`, `setScreenOn(on:)`, `persistNow()`, `gpsMessage()`, `loadDemo(name:)` (có sẵn mọi tên
  `watch_*`), `view?.result` (`RunRecord?`), `countdown` (`KotlinInt?`), `wallet` (`Int32`), `palette`, `prefs`, `saved`.
- Cài đặt: `SwiftHelpersKt.themePalettes()`, `SwiftHelpersKt.langOf(id:)`, `SwiftHelpersKt.prefsWithVoice(p:voice:)`
  (thay cho `Prefs.doCopy` 17 tham số).
- Core: `WatchState` (+ `WatchBlip`), `WatchCommand` (`.pause/.resume/.end/.useFreeze/.useDecoy/.useSmite/.useBomb`,
  `.item`), `ItemKind` (`.id`, `.cost`), `WatchRunMode` (`.auto/.solo/.paired`, `.id`, `next()`,
  `companion.from_id(id:)`), `PhoneReach` (tra bằng `values()` + `name`), `WatchStartPlan` (so theo `name`),
  `WearProtocolKt.plan_watch_start(mode:reach:)`, `WearProtocolKt.should_suggest_paired(mode:reach:dismissed:)`,
  `RunRecord`, `RunResult`, `SessionView.fix/rawAccuracy/mock/result`, `MemoryKV` (test).

### Link (chỉ trong `LinkAdapter.swift`)
```
WatchLinkLogic(outbox: RunOutbox?)                         // watchdog mặc định 2 phút
  onMessage(json:nowMonoMs:) -> WatchLinkResult            // .ignored/.state/.event/.ended/.runAck (so bằng ==)
  reconcile(contextJson: String?, nowMonoMs:) -> WatchLinkResult
  checkWatchdog(nowMonoMs:) -> Bool; watchdogDeadlineMs: Int64 (-1 = tắt)
  state: WatchState?, end: SessionEnd?, lastEvent: WatchEvent?, pairedActive, timedOut, dismiss()
  commandMessage(cmd:), isAckOk(replyJson:), ackMessage(replyJson:), heartRateMessage(bpm:nowMonoMs:) -> String?
  soloContextMessage(solo:soloSid:)
RunOutbox(kv:)  add(rec:nowWallMs:), pendingIds(), message(id:), messages(), ack(id:status:) (logic tự gọi), kept()
LinkCodec.shared.decode(json:) -> LinkMsg? (.kind);  LinkCodecKt.LINK_PAYLOAD_KEY = "j"
```
Watch/ cố ý **không** gọi tên lớp con lồng nhau (`LinkMsg.CommandAck`…): ⚠ Kotlin/Native có thể xuất chúng với
`swift_name("LinkMsg.CommandAck")` thay vì `LinkMsgCommandAck`; đọc `.kind` của lớp cha là đủ.

Hiển thị phiên ghép (`LinkAdapter.phoneState`): `timedOut` → nil; `pairedActive` → `state`; đã kết thúc với
`end.s.ph == "ended"` → màn hình kết quả; IDLE (huỷ lúc chờ GPS) / đã `dismiss()` → nil. Watchdog: Kotlin đặt lại hạn
chót ở MỌI gói nhận được; Swift hẹn Task tới `watchdogDeadlineMs` sau mỗi gói rồi gọi `checkWatchdog`.

### Vận chuyển WCSession (khớp `App/WatchBridge.swift` + `App/LinkJSON.swift` `LinkPayload`)
- Mọi envelope là chuỗi JSON dưới khoá **`"j"`**: điện thoại → đồng hồ `sendMessage(["j": st|ev])` (không reply),
  `updateApplicationContext(["j": ctx])`, `transferUserInfo(["j": rack])`; đồng hồ → điện thoại
  `sendMessage(["j": cmd], replyHandler:)`, `sendMessage(["j": hr])`, `updateApplicationContext(["j": wctx])`,
  `transferUserInfo(["j": run, "id": RunRecord.id])` (khoá `"id"` chỉ để đồng hồ đọc `outstandingUserInfoTransfers`;
  điện thoại bỏ qua).
- Trả lời "cmd": `replyHandler(["j": "{\"k\":\"ack\",\"v\":1,\"r\":\"ok|unsupported|rejected\",\"msg\"?}"])`; điện thoại
  trả `[:]` khi không hiểu gói → đồng hồ coi là lỗi (`.failed`). Chỉ `r == "ok"` mới rung thành công.
- Đồng hồ trả `[:]` cho mọi sendMessage có replyHandler từ điện thoại.
- iPhone mở workout trên đồng hồ bằng `HKHealthStore.startWatchApp(with:)` (.running / .outdoor) →
  `WKApplicationDelegate.handle(_ workoutConfiguration:)` → workout chế độ ghép; tự tắt nếu 2 phút không có phiên.

## 3. project.yml (target ZombieRunWatch / ZombieRunWatchTests)
watchOS 10.0, `com.thientn.zombierun.watchkitapp`, sources `Watch/` (bỏ `*.md`) + `Shared/` + thư mục `build/voice`,
Info.plist `Watch/Info.plist` (WKApplication, WKCompanionAppBundleIdentifier, WKRunsIndependentlyOfCompanionApp,
WKBackgroundModes = [workout-processing], NSHealthShare/Update, NSLocationWhenInUse, NSMotion), entitlements HealthKit,
framework tĩnh `ZombieCore` (slice watchosArm64 / watchosDeviceArm64 / watchosSimulatorArm64). Test watchOS dùng
`Tests/WatchUnit` + `Tests/Unit/TestSupport.swift` (FakePorts, FakeClocks, waitUntil).

## 4. Còn chưa chắc (⚠, kiểm trên CI)
- Tên Swift thật của Kotlin trong header sinh ra (đặc biệt lớp lồng nhau, enum `WatchLinkResult.runAck`).
- watchOS: `Haptics.vibratePattern` (Shared) đang phát `.success` cho MỌI mẫu, kể cả tick radar `[15]` → nên đổi sang
  `.click` cho mẫu một nhịp ngắn (việc của Shared/).
- watchOS: CoreLocationEngine không bật `allowsBackgroundLocationUpdates` trên đồng hồ; dựa vào HKWorkoutSession để
  app chạy nền (đúng theo tài liệu Apple cho app workout, cần thử trên máy thật).
