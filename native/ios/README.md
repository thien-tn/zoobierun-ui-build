# ZombieRun cho iPhone + Apple Watch

App SwiftUI (iOS 17+, watchOS 10+) dùng chung logic game Kotlin (`native/core` + `native/shared`) qua framework tĩnh
`ZombieCore.xcframework`. Project Xcode **được sinh** từ `project.yml` bằng [XcodeGen](https://github.com/yonaskolb/XcodeGen)
— không sửa / commit `ZombieRun.xcodeproj`, sửa `project.yml` rồi chạy lại `xcodegen`.

## Cấu trúc

```
native/
  core/                Kotlin Multiplatform: logic game (SessionManager, ZombieEngine, Store, I18n...)
  shared/              Kotlin Multiplatform: AppController, LocationPolicy, Overpass cache, liên kết đồng hồ...
                       → build/XCFrameworks/release/ZombieCore.xcframework   (import ZombieCore trong Swift)
  ios/
    project.yml        đặc tả XcodeGen (targets, scheme, gói MapLibre 7.1.0)
    App/               app iPhone (SwiftUI + MapLibre)
    Watch/             app Apple Watch (một target, watchOS 10+)
    Shared/            adapter Swift dùng chung 2 app (FileKV, CachesFileStore, GPS, âm thanh, rung, màu, định dạng...)
    Tests/Unit/        XCTest iPhone (adapter + liên thông Kotlin)
    Tests/UI/          XCUITest iPhone (luồng chính + chụp màn hình demo)
    Tests/WatchUnit/   XCTest watchOS (RunOutbox, LinkCodec, AppController hồ sơ đồng hồ)
    Tests/ASSUMPTIONS.md  tên Swift/Kotlin mà test giả định
    scripts/           build_kotlin.sh, pick_sim.sh, export_screens.sh
public/voice/          clip giọng AI → chép vào bundle cả 2 app thành thư mục `voice/`
```

| Target | Loại | Bundle id |
|---|---|---|
| `ZombieRun` | app iOS, nhúng app đồng hồ (Embed Watch Content) | `com.thientn.zombierun` |
| `ZombieRunWatch` | app watchOS (một target) | `com.thientn.zombierun.watchkitapp` |
| `ZombieRunTests` / `ZombieRunUITests` | unit / UI test iOS | |
| `ZombieRunWatchTests` | unit test watchOS | |

Scheme: `ZombieRun` (test ZombieRunTests + ZombieRunUITests), `ZombieRunWatch` (test ZombieRunWatchTests).

## Build trên máy Mac (cho chủ app)

1. Cài **Xcode 26** (App Store), mở một lần để cài thêm thành phần + simulator iOS và watchOS.
2. Cài **JDK 17** và XcodeGen: `brew install --cask temurin@17` (hoặc JDK 17 bất kỳ), `brew install xcodegen`.
3. Build framework Kotlin (lần đầu tải Kotlin/Native ~1 GB vào `~/.konan`, mất 10–20 phút):
   ```sh
   native/ios/scripts/build_kotlin.sh          # Release (project.yml dùng bản này cho cả Debug)
   ```
   Chạy lại mỗi khi sửa `native/core` hoặc `native/shared`.
4. Sinh project và mở:
   ```sh
   cd native/ios && xcodegen && open ZombieRun.xcodeproj
   ```
5. Ký app: Xcode → target `ZombieRun` và `ZombieRunWatch` → *Signing & Capabilities* → chọn Team (hoặc điền
   `DEVELOPMENT_TEAM` trong `project.yml` để khỏi chọn lại mỗi lần sinh project). Bundle id ở bảng trên phải được
   tạo trong tài khoản Apple Developer (Xcode tự tạo khi bật *Automatically manage signing*).
6. Chạy scheme `ZombieRun` trên iPhone (app đồng hồ tự cài lên Apple Watch đã ghép đôi) hoặc scheme `ZombieRunWatch`
   để chạy thẳng trên đồng hồ.

Test trên máy:
```sh
cd native/ios
xcodebuild test -scheme ZombieRun -destination 'platform=iOS Simulator,name=iPhone 17' CODE_SIGNING_ALLOWED=NO
xcodebuild test -scheme ZombieRunWatch -destination "id=$(scripts/pick_sim.sh watch)" CODE_SIGNING_ALLOWED=NO
```

Tham số launch (chỉ bản Debug; Xcode → Edit Scheme → Run → Arguments): `-zr_demo <tên>` (trạng thái demo:
`home`, `arming`, `countdown`, `run_start`, `run_zombies`, `run_items`, `run_freeze`, `run_compact`, `run_expanded`,
`end_confirm`, `results`, `history`; đồng hồ: `watch_home`, `watch_modes`, `watch_solo_run`, `watch_paired_run`,
`watch_danger`, `watch_results`, `watch_suggest_paired`), `-zr_skip_onboarding YES`, `-zr_lang vi|ja|en`, `-zr_theme <id>`.

## CI (`.github/workflows/ios.yml`)

Chạy khi push đổi `native/core`, `native/shared`, `native/ios`, `public/voice` hoặc chính workflow; hoặc chạy tay
(*Actions → iOS + watchOS → Run workflow*).

1. `shared-jvm` (Ubuntu, rẻ): `:core:jvmTest :shared:jvmTest`. Hỏng ở đây thì không tốn phút macOS.
2. `apple` (`macos-26`, tính phí gấp 10 lần): build XCFramework (cache `~/.konan`) → `xcodegen` → test iPhone
   (unit + UI, bỏ ScreenshotTests) → test đồng hồ → build máy thật không ký (`generic/platform=iOS`).
3. Ảnh chụp màn hình: chạy tay với `screens = true` hoặc commit message có `[screens]`. Ảnh iPhone lấy từ
   `ScreenshotTests` (`xcresulttool export attachments`), ảnh đồng hồ chụp bằng `simctl io screenshot`. Mỗi ảnh được
   in base64 vào log giữa `=====PNG-BEGIN <tên>=====` và `=====PNG-END=====` (lấy qua API log) và upload artifact
   `ios-screens`. Khi test hỏng, artifact `ios-xcresult` chứa kết quả chi tiết (mở bằng Xcode).

CI không ký app (`CODE_SIGNING_ALLOWED=NO`), nên không cần secret nào.

## Phát hành TestFlight (chưa tự động — chủ app cần chuẩn bị)

Chưa có workflow phát hành. Khi muốn đưa lên TestFlight, chủ app cần:

1. **Apple Developer Program** (99 USD/năm) và **Team ID** (developer.apple.com → Membership).
2. Trên App Store Connect: tạo app với bundle id `com.thientn.zombierun` (app đồng hồ đi kèm trong cùng bản build),
   điền thông tin bắt buộc (chính sách quyền riêng tư: vị trí, sức khoẻ/nhịp tim, chuyển động).
3. Identifiers: `com.thientn.zombierun`, `com.thientn.zombierun.watchkitapp` với capability HealthKit (đồng hồ),
   Background Modes (location, audio) theo entitlements trong `App/` và `Watch/`.
4. Ký trên CI (sau này) — thêm vào *Settings → Secrets and variables → Actions*:
   - `APPLE_TEAM_ID`
   - Chứng chỉ **Apple Distribution** dạng `.p12` (base64) + mật khẩu: `IOS_DIST_CERT_P12`, `IOS_DIST_CERT_PASSWORD`
   - Provisioning profile App Store cho 2 bundle id (base64): `IOS_PROFILE_APP`, `IOS_PROFILE_WATCH`
     (hoặc dùng automatic signing với khóa API bên dưới)
   - Khóa **App Store Connect API** (Users and Access → Integrations → Keys, quyền App Manager):
     `ASC_KEY_ID`, `ASC_ISSUER_ID`, `ASC_KEY_P8` (base64) — dùng để `xcodebuild -exportArchive` / `altool` upload
     mà không cần tài khoản + 2FA.
5. Quy trình phát hành dự kiến: tăng `MARKETING_VERSION` / `CURRENT_PROJECT_VERSION` trong `project.yml` →
   `build_kotlin.sh` → `xcodegen` → `xcodebuild archive -scheme ZombieRun -configuration Release` →
   `xcodebuild -exportArchive` (method `app-store-connect`) → upload → TestFlight.
   Trước khi có CI phát hành, có thể làm tay trong Xcode: *Product → Archive → Distribute App → TestFlight*.
