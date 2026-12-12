# Ký hiệu mà test đang giả định (PM đối chiếu khi merge)

Test được viết song song với code Swift/Kotlin nên dựa trên các tên dưới đây. Nếu code thật khác, sửa **test** (hoặc
thêm alias mỏng trong code) cho khớp — đừng đổi hợp đồng Kotlin trong BRIEF.

## Swift — `native/ios/Shared` (Dev-iOS), dùng qua `@testable import ZombieRun` / `@testable import ZombieRunWatch`

| Ký hiệu | Giả định | Dùng ở |
|---|---|---|
| `FileKV` | `final class FileKV: NSObject, KV`, `init(url: URL)` — một file JSON `{key: value}`; `setItem`/`removeItem` ghi **đồng bộ, nguyên tử** (instance mới cùng URL đọc lại ngay); file hỏng → bắt đầu rỗng, không crash; không để lại file tên chứa `tmp` | `Unit/FileKVTests`, `WatchUnit/WatchInteropTests` |
| `CachesFileStore` | `final class CachesFileStore: NSObject, FileStore`, `init(directory: URL)` — tự tạo thư mục nếu thiếu; `list()` chỉ trả tên file (không đường dẫn); `modifiedMs` = -1 khi thiếu | `Unit/CachesFileStoreTests` |
| `ThemeColors.color(argb:)` | `static func color(argb: Int64) -> SwiftUI.Color` (ARGB như Kotlin `Long`, kênh sRGB) | `Unit/ThemeColorsTests` |
| `Formatters.distance(_:lang:)` | `static func distance(_ m: Double, lang: Lang) -> String` == `I18nKt.fmt_dist(d:)` | `Unit/FormattersTests` |
| `Formatters.duration(_:)` | `static func duration(_ s: Double) -> String` == `I18nKt.fmt_time(s:)` | `Unit/FormattersTests` |
| `Formatters.pace(_:)` | `static func pace(_ mps: Double) -> String` == `I18nKt.fmt_pace(mps:)` | `Unit/FormattersTests` |
| `Formatters.date(_:lang:)` | `static func date(_ ms: Int64, lang: Lang) -> String` — ngày giờ ngắn theo locale của ngôn ngữ app (vi/ja/en) | `Unit/FormattersTests` |

Module app iPhone tên `ZombieRun`, app đồng hồ `ZombieRunWatch` (= tên target). `Shared/` phải biên dịch được cho cả
iOS và watchOS (không dùng UIKit ngoài `#if os(iOS)`).

## Kotlin — `:shared` (Dev-Shared), qua `import ZombieCore`

| Ký hiệu | Giả định |
|---|---|
| `Cancellable` | interface Kotlin `fun cancel()` (Swift: `ZombieCore.Cancellable`, trùng tên Combine nên test luôn ghi rõ module) |
| `RuntimeProfile.companion.PHONE` / `.WATCH` | giống `runtime/RuntimeProfile.kt` (companion object có `PHONE`, `WATCH`) |
| `ThemePalettes.shared.ALL` | 7 bảng màu; `ThemePalette` có `id, accent, onAccent, bg, surface, surfaceRaised, outline, text, muted, warning, danger` (Long ARGB) |
| `LocationMode` | enum (có trong chữ ký `LocationEngine.applyMode(mode:)`) |
| `Platform(kv:clocks:logger:files:http:location:feedback:clips:resources:navLanguage:profile:debug:)` | đúng thứ tự BRIEF |
| `AppController` | đúng BRIEF; thêm: `startCountdown()` cần ~4 s (3-2-1-GO) để vào RUNNING; `finish()` khi RUNNING ghi 1 `RunRecord` (`result = ABORTED`) vào `runs`; `view` = nil hoặc phase IDLE khi rảnh; `loadDemo(name:)` trả `true` cho 12 tên demo iPhone, `false` cho tên lạ |
| `RunOutbox(kv:)` | `add(rec: RunRecord)` (trùng `id` không nhân đôi), `pending() -> [RunRecord]`, `ack(id: String)` (id lạ: bỏ qua); lưu trong KV nên instance mới thấy lại |
| `LinkCodec.shared.decode(json:)` | trả `nil` cho chuỗi rỗng / không phải JSON / thiếu `k` / `k` lạ; `rack` hợp lệ (`v = 1`) → khác nil |
| `WatchLinkLogic` | **chưa test** (hàm khởi tạo chưa chốt trong BRIEF) — thêm vào `WatchUnit/` khi Dev-Shared chốt chữ ký |

Core (đã có, ổn định): `MemoryKV()`, `LatLng(lat:lng:)`, `RunRecord(id:startedAt:endedAt:distanceM:durationS:avgSpeedMps:result:mock:game:stats:route:exp:itemsUsed:defeated:)`,
`SessionPhase`, `RunResult`, `SessionEventRunEnd`, `Lang`, `ItemKind`, `I18nKt.fmt_dist/fmt_time/fmt_pace`.

XCFramework phải có slice: ios-arm64, ios-arm64-simulator, watchos (arm64_32 **và** arm64 — Apple Watch Series 9+/Ultra 2
build mặc định gồm cả `arm64`; Kotlin target `watchosArm64` + `watchosDeviceArm64`), watchos-arm64-simulator.

## UI (Dev-iOS / Dev-Watch)

- Accessibility id đúng BRIEF; `home.mock` vào thẳng màn ARMING (mock GPS) có `arming.go` / `arming.cancel`;
  `run.end` khi đang chạy hiện xác nhận `end.confirm`; màn kết quả có `results.share` + `results.done`.
- `settings.theme.neon` và `settings.theme.mint` tồn tại; màn cài đặt cuộn được (`swipeUp`).
- Tham số launch đọc qua `UserDefaults` (dạng `-zr_demo run_items`), chỉ ở Debug. Đồng hồ nhận cùng tham số qua
  `xcrun simctl launch <udid> com.thientn.zombierun.watchkitapp -zr_demo <tên> -zr_skip_onboarding YES -zr_lang vi`.
- `App/Info.plist`, `App/ZombieRun.entitlements`, `Watch/Info.plist` (có `WKApplication = true`,
  `WKCompanionAppBundleIdentifier = com.thientn.zombierun`), `Watch/ZombieRunWatch.entitlements` do Dev cung cấp
  (project.yml đặt `GENERATE_INFOPLIST_FILE = NO`). Nếu có `Assets.xcassets` với AppIcon, thêm
  `ASSETCATALOG_COMPILER_APPICON_NAME: AppIcon` vào project.yml.

## Đã đối chiếu khi tích hợp (iPhone: `Shared/`, `App/`, `Tests/Unit`, `Tests/UI`)

Đối chiếu từng ký hiệu Kotlin với mã nguồn thật `native/shared/src/commonMain` + `native/core/src/commonMain`
(quy tắc xuất ObjC của Kotlin/Native). Kết quả:

- **Swift `Shared/` khớp giả định của test** nhờ vài alias mỏng: `FileKV(url:)` (url = THƯ MỤC, mỗi khoá một tệp;
  ghi nền trên hàng đợi dùng chung mọi instance, instance mới trượt bộ đệm thì chờ hàng đợi ⇒ đọc lại được ngay),
  `CachesFileStore(directory:)`, `ThemeColors.color(argb:)`, `Formatters.distance(_:lang:)`, `Formatters.date(_:lang:)`.
  Giả định cũ "FileKV = một file JSON, file hỏng → rỗng" KHÔNG đúng thiết kế thật: `Unit/FileKVTests` viết lại theo
  thiết kế thư mục (thêm test HybridKV định tuyến khoá lớn).
- `Formatters.pace` giờ giống hệt `fmt_pace` của core (kể cả "5:60 /km" khi giây làm tròn lên 60).
- `Platform(...)`, `AppController(platform:)`, `addListener(l:)` → `ZombieCore.Cancellable`, `loadDemo(name:)`,
  `RuntimeProfile.companion.PHONE` (= `SwiftHelpersKt.phoneProfile()`), `ThemePalettes.shared.ALL`
  (= `SwiftHelpersKt.themePalettes()`), `I18nKt.fmt_*`, `StoreConfig.shared.runsKey`: khớp Kotlin.
- Liên kết đồng hồ phía iPhone (`App/WatchBridge.swift`, `App/LinkJSON.swift` → enum `LinkPayload`) dùng API thật:
  `PhoneLinkLogic()`; `onState(state: controller.watchState(), nowWallMs:, nowMonoMs:)` → `PhoneLinkOut.st`
  (sendMessage, chỉ khi reachable) / `.ctx` (updateApplicationContext); `sessionEventMessage(e:controller:)` ("ev");
  `handleIncoming(json:controller:)` cho sendMessage (trả ack → replyHandler), userInfo (trả rack → transferUserInfo)
  và applicationContext ("wctx" → `link.watchSolo`); `currentContext()` khi WCSession kích hoạt lại. Từ điển WCSession
  luôn là `[LinkCodecKt.LINK_PAYLOAD_KEY ("j"): <json>]` ở cả hai chiều; không còn JSON tự dựng trong Swift.
- UI test: `home.mock` là nút biểu tượng bật/tắt (accessibilityValue "1"/"0"), KHÔNG vào thẳng ARMING: `startMockRun` bật toggle rồi bấm
  `home.start`; phiên mock tự đếm ngược khi có mẫu đầu tiên (không cần `arming.go`). Huỷ ARMING test bằng demo `arming`
  (đồng hồ giả, không tự đếm ngược).
- MapLibre 7.1: `allowsRotating/allowsTilting` không tồn tại → `isRotateEnabled/isPitchEnabled`.
- Helper Kotlin mới (cộng thêm, `SwiftHelpers.kt`): `SwiftHelpersKt.strKeyOf(name:)` — `ResultsView` tra
  `StrKey.newRecordDistance/newRecordTime` theo tên vì Kotlin/Native có thể đổi tên thành viên bắt đầu bằng `new`.
- Chưa có header ObjC thật của ZombieCore lúc đối chiếu: các tên trên suy từ quy tắc Kotlin/Native; CI macOS là phép
  thử cuối.
