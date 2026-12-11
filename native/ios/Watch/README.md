# ZombieRun — Apple Watch (watchOS 10+)

App đồng hồ SwiftUI, tương đương app Wear OS (`native/wearApp`). Game logic ở Kotlin (`ZombieCore`), adapter nền tảng
dùng chung với iPhone ở `../Shared/`. API dùng chung đã đối chiếu: xem `SharedAssumptions.md`.

## Hai chế độ
- **Độc lập (solo)**: `AppController` với `SwiftHelpersKt.watchProfile()` + CoreLocation + CoreMotion (đứng yên → GPS thấp)
  chạy ngay trên đồng hồ. Phiên xong vào hộp thư đi bền (`RunOutbox`) và gửi lên iPhone bằng `transferUserInfo`; chỉ xoá
  khi iPhone trả "rack".
- **Ghép (paired)**: iPhone chạy game; đồng hồ chỉ hiện `WatchState` ("st"), rung theo "ev", gửi lệnh "cmd" (chỉ rung
  OK khi iPhone trả `ok`) và nhịp tim "hr" (≤ 1 lần / 5 s). **Không bật GPS đồng hồ** (tiết kiệm pin nhất).
  Trạng thái bền "ctx" (applicationContext) được đối chiếu mỗi lần kích hoạt; 2 phút không có tin nào → tự kết thúc.
- **Tự động**: ghép khi iPhone với tới được (`WCSession.isReachable`), không thì độc lập. Đang chọn Độc lập mà iPhone ở
  gần → thẻ "dùng Ghép để tiết kiệm pin" (bỏ qua được). Logic ở core: `plan_watch_start`, `should_suggest_paired`.

Cả hai chế độ chạy trong `HKWorkoutSession` (.running, .outdoor) để chạy nền + đo nhịp tim. Lưu bài tập vào Apple Health
theo cài đặt "Lưu vào Apple Health" (mặc định bật). Từ chối quyền Sức khoẻ → không chạy độc lập được (báo cách bật lại quyền); ghép vẫn hiện radar.

## File
| File | Vai trò |
|---|---|
| `ZombieRunWatchApp.swift` | `@main`, delegate: khôi phục workout, nhận workout do iPhone mở (`startWatchApp`) |
| `WatchSession.swift` (+ `+Settings`) | Điều phối: solo / ghép, lệnh, toast, màn hình bật/tắt |
| `WorkoutManager.swift` | HealthKit workout + nhịp tim + lưu / bỏ |
| `PhoneConnector.swift`, `LinkAdapter.swift` | WCSession; mọi lời gọi `WatchLinkLogic` / `RunOutbox` nằm trong LinkAdapter |
| `ModeSelection.swift` | Chế độ AUTO / SOLO / PAIRED (UserDefaults) + PhoneReach |
| `WatchView.swift`, `WatchText.swift`, `WatchTheme.swift` | WatchState dạng Swift, chuỗi vi/ja/en, màu 7 bảng |
| `Screens/` | Chờ, chế độ, cài đặt, lịch sử, chờ GPS, đếm ngược, radar (Canvas), vật phẩm, điều khiển, kết quả |
| `DemoLaunch.swift` | Chỉ DEBUG: `-zr_demo watch_home|watch_modes|watch_solo_run|watch_paired_run|watch_danger|watch_results|watch_suggest_paired` |

## Pin
- Màn hình chờ không chạy gì (GPS, cảm biến, timer đều tắt).
- Cổ tay hạ (`isLuminanceReduced`) / app không active → `controller.setScreenOn(false)` (LocationPolicy gom mẫu) và
  giao diện always-on chỉ chữ, không vẽ radar. Radar chỉ vẽ lại khi trạng thái đổi (≤ 1 Hz), không TimelineView.
- Chế độ ghép không bật CoreLocation; nhịp tim lấy từ workout builder (không cảm biến thứ hai).

## Thử
Simulator: chạy scheme đồng hồ với `-zr_demo watch_paired_run -zr_lang vi`. Máy thật: cặp iPhone + Watch, bấm Bắt đầu
trên iPhone → workout mở trên đồng hồ, radar hiện.
