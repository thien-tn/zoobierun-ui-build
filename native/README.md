# ZoobieRun native (Android trước, sau đó Wear OS, rồi iOS)

Kế hoạch: tài liệu "ZoobieRun: Kế hoạch chuyển sang app native" (giai đoạn A0 → A4, W1, I1).

## Cấu trúc

| Module | Nội dung |
| --- | --- |
| `core` | Lõi game Kotlin Multiplatform, port 1:1 từ `src/*.ts`. Không phụ thuộc Android. Hiện bật target JVM; iOS/watchOS thêm ở I1 |
| `androidApp` | App Android (Jetpack Compose, AGP 9): khung A2, xem mục bên dưới |
| `wearApp` | (W1) App Wear OS dùng chung `core` |

## Đáp án vàng (đối chiếu TS ↔ Kotlin)

Mỗi module port sang Kotlin phải cho kết quả giống bản TS. `scripts/export-golden.ts` (ở gốc repo) chạy code TS
với đầu vào có seed và ghi kết quả ra `core/src/jvmTest/resources/golden/*.json`; test Kotlin đọc lại và so sánh.

```bash
npx tsx scripts/export-golden.ts          # ở gốc repo, sau khi sửa code TS (dùng Node 24 như CI)
cd native && ./gradlew :core:jvmTest      # chạy test lõi
```

CI (`.github/workflows/android.yml`) báo lỗi nếu file JSON đã commit lệch với code TS hiện tại.

## androidApp (khung A2)

Nguyên tắc: GPS và mô phỏng chạy trong dịch vụ nền trước, tách khỏi UI; tắt màn hình thì không vẽ gì.

| File | Vai trò |
| --- | --- |
| `run/RunService.kt` | Foreground service `location\|health`, chỉ khởi động từ UI (Bắt đầu / Tiếp tục phiên dở dang; không cần quyền vị trí nền). Chọn chế độ GPS (`LocationPolicy`) theo `SessionView` + màn hình bật/tắt + Activity Recognition, gọi `RunRepository.tickIfNeeded()` mỗi giây (chỉ `session.tick` khi Mock GPS hoặc mẫu GPS trễ), bíp radar hẹn đúng nhịp Geiger chỉ khi RUNNING + bật bíp + zombie trong `approachM`, thông báo từ `SessionView` (thời gian còn lại đếm ngược bằng chronometer, quãng đường, zombie gần nhất; Tạm dừng/Tiếp tục/Kết thúc). Tự dừng khi phiên ENDED/IDLE (chờ đọc xong câu kết thúc tối đa 8 s). `START_STICKY`: bị giết giữa phiên thì Android ≤ 10 tự khôi phục (PAUSED), Android 11+ đăng thông báo "phiên bị gián đoạn" (chạm → thẻ Tiếp tục). `onTaskRemoved`: chạy tiếp. Không wake lock |
| `run/FusedLocationSource.kt` | `LocationSource` của core trên Fused Location, chế độ `LocationMode` đổi lúc chạy (xin lại chỉ khi đổi). Mẫu gom được sắp theo `elapsedRealtimeNanos`, bỏ trùng, đưa lần lượt với đồng hồ ghim theo mẫu (`SessionClock`); timestamp quy về giờ hệ thống; lỗi → `GpsErrorCode` (thiếu quyền → DENIED, mất vị trí → UNAVAILABLE, im lặng quá `timeoutMs` → TIMEOUT) |
| `run/RunRepository.kt` | Giữ core `SessionManager` (LoopMode.EVENT) và cộng tác viên: `ZombieEngine(graphProvider = roadNetwork::get_graph)` (rng seed theo giờ), `RoadNetwork`, `AudioCoach`, `I18n`, `Store`, `HandlerScheduler`; scope = main thread (đơn luồng như bản TS). GPS: `FusedLocationSource` là `locationSource` của tracker trong session, mỗi mẫu hợp lệ chạy một bước mô phỏng. Xuất `StateFlow<SessionView?>` (`session.get_view()` sau mỗi `onUpdate`), `SharedFlow<SessionEvent>`, đếm ngược, lịch sử (`store.list_runs()`), phiên dở dang (`store.resume_session()`), prefs |
| `run/LocationPolicy.kt` | Kế hoạch pin: `REALTIME` (HIGH 1 s, giao ngay: zombie ≤ 150 m, có `PendingSpawn`, ARMING, màn hình bật), `BATCHED` (HIGH 1 s, `maxUpdateDelay` 4 s: mọi zombie > 300 m, màn hình tắt, liên tục ≥ 10 s; dải 150-300 m giữ nguyên), `PAUSED_LOW` (BALANCED 5 s, tạm dừng tay), `STILL_LOW` (BALANCED 5 s, mẫu không vào core: tự tạm dừng + AR xác nhận đứng yên + màn hình tắt) |
| `run/SessionClock.kt` | Đồng hồ của core, ghim theo thời điểm mẫu khi đưa mẫu gom (mỗi mẫu = một bước ~1 s, không mất thời gian chơi do `maxDtS` = 2 s), đơn điệu |
| `run/ActivityTransitions.kt` | Activity Recognition Transition API (STILL vào/ra, WALKING/RUNNING vào) suốt phiên, chỉ để biết chắc đứng yên khi core đã tự tạm dừng → tắt GNSS. Không dùng để kích hoạt auto-pause (AR trễ 30-60 s, core 10 s). Thiếu quyền: giữ GNSS |
| `platform/BatteryOptimization.kt`, `ui/BatteryGuide.kt` | Nhận diện hãng (Xiaomi/Redmi/POCO, Samsung, Oppo/Realme/OnePlus, Vivo, Huawei/Honor), `isIgnoringBatteryOptimizations()`, mở trang cài đặt pin của hãng → danh sách tối ưu pin → trang thông tin app; composable hướng dẫn vi/ja/en. Không dùng `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` |
| `run/RunFeedback.kt` | Bíp radar (core `Radar.radar_tick` → `ToneGenerator`, tắt khi giọng đang đọc) và rung (core `vibration_pattern` → `Vibrator`), theo prefs `beep` / `vibrate`. Rung theo sự kiện như `on_session_event` của `map_ui.ts` |
| `net/OverpassHttpFetcher.kt` | `OverpassFetcher`: POST bằng HttpURLConnection trên `Dispatchers.IO` (URL/timeout từ `OverpassConfig`), cache đĩa `cacheDir/overpass` theo SHA-256(url+body) hạn 7 ngày, backoff mũ (1 s → 60 s, hoặc Retry-After) sau 429/5xx |
| `platform/SharedPrefsKV.kt`, `platform/HandlerScheduler.kt` | `KV` của core `Store` (prefs, phiên, lịch sử) trên SharedPreferences; `Scheduler` trên Handler main looper |
| `voice/VoicePlayer.kt` | Media3 ExoPlayer phát chuỗi clip, tự xin/trả audio focus `GAIN_TRANSIENT_MAY_DUCK` (navigation guidance/speech); là `ClipSink` (callback xong/lỗi đúng một lần) |
| `voice/ClipSpeechBackend.kt` | `SpeechBackend` của core `AudioCoach`: `parse_speech(text, index, lang)` → id clip → `VoicePlayer.play`. Không có gói / câu không có clip → bỏ qua câu đó (không dùng `TextToSpeech` của máy) |
| `voice/VoicePacks.kt` | Đọc `assets/voice/<lang>/<pack>/index.json` (trường `clips` = `ClipIndex`); task Gradle `bundleVoicePacks<Variant>` chép gói giọng mặc định mỗi ngôn ngữ từ `public/voice` |
| `ui/App.kt` | Điều hướng theo `SessionView.phase`: IDLE → Home (preset walk/jog/run/custom, độ khó, GPS thật / Mock GPS, thẻ "Tiếp tục phiên dở dang"), Lịch sử, Cài đặt (ngôn ngữ, tự tạm dừng, giọng, bíp, rung); ARMING → chờ GPS + đếm ngược 3 s → `begin_run()`; RUNNING/PAUSED → Run; ENDED → Kết quả (sống sót/bị bắt, quãng đường, thời gian, tốc độ, pace, zombie, kỷ lục) |
| `ui/RunScreen.kt`, `ui/MapStyle.kt`, `ui/Radar.kt` | MapLibre (nguồn theo prefs.mapSource: OpenFreeMap dark/liberty, CARTO dark-matter; 30 fps; nhãn đường theo ngôn ngữ app = coalesce(name:<lang>, name)): chấm người chạy = GeoJSON circle accent viền trắng + mũi tên hướng, camera ease theo mỗi mẫu GPS, zombie = GeoJSON source + circle layer màu theo loại, zombie sắp xuất hiện = vòng vàng, lộ trình = line layer. HUD (còn lại, quãng đường, tốc độ/pace, mức đe doạ, zombie gần nhất + mũi tên hướng), radar Compose Canvas (port `src/ui/radar.ts`). View chỉ được thu thập khi Activity STARTED (`collectAsStateWithLifecycle`): tắt màn hình thì không vẽ gì |
| `i18n/AppText.kt` | Chuỗi lấy từ core `I18n.t(StrKey)`; vài chuỗi riêng Android chưa có khoá ở đây |

### Thử trong nhà bằng Mock GPS

1. Home → chọn **Giả lập** (Simulation) thay cho **GPS thật**, chọn preset/độ khó rồi bấm **BẮT ĐẦU**. Vẫn cần cấp quyền vị trí
   (dịch vụ nền trước loại `location`), nhưng không cần tín hiệu GPS.
2. Mock GPS bắt đầu ở vị trí đã biết gần nhất của máy (không có thì Hà Nội, `SessionConfig.defaultCenter`); vì đã có mẫu
   ngay nên app tự đếm ngược 3 s rồi bắt đầu.
3. **Chạm bản đồ** để "chạy" tới điểm đó; chọn tốc độ giả lập ở thanh dưới (0 / 5.4 / 10.8 / 16.2 km/h). Mock GPS bước
   1 lần/giây theo `RunService` tick, đi qua cùng bộ lọc `smooth_position` như GPS thật.
4. Đường thật được tải từ Overpass quanh vị trí (cần mạng lần đầu, cache 7 ngày); không tải được thì zombie xuất hiện
   quanh người chạy (HUD báo "không có dữ liệu đường").
5. Thử tắt màn hình: thông báo vẫn cập nhật, giọng/bíp/rung vẫn chạy; mở lại thì bản đồ vẽ tiếp.
6. Thử khôi phục: trong lúc chạy, buộc dừng app (`adb shell am force-stop com.thientn.zombierun`), mở lại trong 60 phút →
   thẻ "Tiếp tục" ở Home (phiên được lưu mỗi 5 s).

Log: `adb logcat -s RunRepository RunService RunFeedback VoicePlayer`.

Đã có: onboarding lần đầu (`ui/Onboarding.kt`, xem lại ở Cài đặt), chọn gói giọng (chỉ gói đóng trong APK; gói khác "sắp có") và nguồn bản đồ trong Cài đặt, chia sẻ kết quả (ACTION_SEND).
Việc còn lại: tải gói giọng khác, tốc độ đọc, biểu đồ lịch sử.

## Build

- Cần JDK 17+ và Android SDK (compileSdk 37, targetSdk 36). Không có SDK: `./gradlew -PcoreOnly=true :core:jvmTest`.
- `./gradlew :androidApp:assembleDebug` → `androidApp/build/outputs/apk/debug/`.
- CI build APK debug + release và App Bundle (`zoobierun-aab-*`). Ký bản phát hành: xem `docs/release.md` (chưa có keystore thì tự ký bằng debug key).

## Quy ước port

- Giữ tên hàm snake_case như bản TS (hợp đồng ở `docs/01`), để dễ đối chiếu.
- Giữ thứ tự gọi hàm ngẫu nhiên và thứ tự duyệt node (dùng `LinkedHashMap`), nếu không kết quả mô phỏng sẽ lệch.
- Nhãn hiển thị (ví dụ hướng la bàn) không nằm trong `core`; `core` trả chỉ số/enum, i18n đổi ra chữ.
- Hiệu năng: truy vấn đường (`nearest_node`, `nearest_edge_point`, `query_intersections`, `shortest_path`) dùng chỉ mục
  lưới không gian + A* trạng thái số nguyên (`GraphIndex.kt`), dựng lười theo đồ thị và bỏ khi `build_graph` /
  `merge_graph` sửa đồ thị. Sửa `RoadGraph.nodes` / nút bằng tay thì gọi `invalidate_index()`. Kết quả phải giống hệt bản
  quét toàn bộ (`RefRoadQueries.kt` + `GraphIndexEquivalenceTest`). Số đo: `PerfBenchmarkTest` (in ra system-out trong
  `core/build/test-results/jvmTest/TEST-*PerfBenchmarkTest.xml`).
