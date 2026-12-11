// Cổng nền tảng (port) mà app Swift cài đặt (ios/Shared) và tiêm vào AppController qua [Platform].
// Mọi cổng dựa trên callback (không có hàm suspend để Swift cài đặt). Mọi hàm gọi và callback chạy trên main thread.
package com.thientn.zombierun.shared

import com.thientn.zombierun.core.Cancellable
import com.thientn.zombierun.core.KV

/** Đồng hồ của nền tảng. wallMs = Date()*1000 (epoch ms); monotonicMs = ProcessInfo.systemUptime*1000 (không nhảy). */
interface Clocks {
    fun wallMs(): Long
    fun monotonicMs(): Long
}

/** Ghi log chẩn đoán (os_log / print). */
interface Logger {
    fun log(tag: String, msg: String)
}

/**
 * Thư mục cache riêng (Caches/<sub>), ghi nguyên tử. [name] là tên file phẳng (không có "/").
 * [modifiedMs] trả giờ sửa cuối (epoch ms, cùng gốc với Clocks.wallMs), -1 nếu không có file.
 */
interface FileStore {
    fun read(name: String): String?
    fun write(name: String, text: String): Boolean
    fun modifiedMs(name: String): Long
    fun delete(name: String)
    fun list(): List<String>
}

/** Kết quả HTTP: status 0 + error khi lỗi mạng / hết giờ; body chỉ có với 2xx. */
interface HttpCallback {
    fun onResult(status: Int, body: String?, error: String?)

    /** Header Retry-After (giây) của phản hồi 429 / 5xx, nếu có; gọi TRƯỚC [onResult], cùng luồng. Không gọi = không có. */
    fun onRetryAfter(seconds: Long) {}
}

/** POST form-urlencoded (Overpass). Phải gọi cb đúng một lần, trên main thread. cancel() sau khi đã gọi cb: bỏ qua. */
interface HttpPort {
    fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long, cb: HttpCallback): Cancellable
}

/** Nơi LocationEngine giao mẫu GPS. Giá trị không biết: NaN (heading, speed). */
interface LocationSink {
    fun onFix(lat: Double, lng: Double, accuracy: Double, timestampMs: Long, headingDeg: Double, speedMps: Double)

    /** GpsErrorCode.code: 1 bị từ chối quyền, 2 không có vị trí, 3 hết giờ. */
    fun onError(code: Int)
}

/** Adapter CoreLocation. start/stop/applyMode gọi trên main. Xem bảng LocationMode → CLLocationManager trong brief. */
interface LocationEngine {
    fun start(sink: LocationSink)
    fun stop()
    fun applyMode(mode: LocationMode)
}

/**
 * Phản hồi xúc giác / âm thanh. Đã lọc theo prefs.vibrate / prefs.beep trước khi gọi.
 * vibrate(kind): warning | approach | danger | caught | survived (khoá của FEEDBACK_CONFIG.vibrate).
 * vibratePattern: mẫu phần thưởng [bật, tắt, bật...] ms. beep(kind): "count" | "go" | "radar"
 * (đồng hồ có thể đổi "radar" thành nhịp rung ngắn thay vì tiếng).
 */
interface FeedbackPort {
    fun vibrate(kind: String)
    fun vibratePattern(pattern: List<Long>)
    fun beep(kind: String)
}

/** Callback hoàn tất (true = phát hết; false = lỗi / bị dừng / bị thay). */
fun interface DoneCallback {
    fun done(ok: Boolean)
}

/**
 * Phát clip giọng thu sẵn (AVAudioPlayer, hàng đợi, duck nhạc khác). File: "voice/<lang>/<pack>/<clipId>.mp3" trong
 * bundle. Chuỗi mới thay chuỗi đang phát (gọi done(false) cho chuỗi cũ). done gọi đúng một lần cho mỗi lần play.
 * Không có giọng máy (AVSpeechSynthesizer): câu không ghép được từ clip thì bỏ qua.
 */
interface ClipPlayerPort {
    fun play(lang: String, pack: String, clipIds: List<String>, done: DoneCallback)

    fun stop()
}

/** Đọc file văn bản trong bundle theo đường dẫn tương đối, ví dụ "voice/packs.json", "voice/vi/ngoc-huyen/index.json". */
interface ResourcePort {
    fun readText(path: String): String?
}

/**
 * Mọi cổng nền tảng + thông số thiết bị cho [AppController].
 * @param navLanguage ngôn ngữ thiết bị (Locale.preferredLanguages.first), dùng khi chưa lưu prefs.
 * @param profile RuntimeProfile.companion.PHONE (iPhone) hoặc .WATCH (Apple Watch); xem phoneProfile()/watchProfile().
 * @param debug bản Debug: cho phép debugGrantExp và loadDemo.
 */
class Platform(
    val kv: KV,
    val clocks: Clocks,
    val logger: Logger,
    val files: FileStore,
    val http: HttpPort,
    val location: LocationEngine,
    val feedback: FeedbackPort,
    val clips: ClipPlayerPort,
    val resources: ResourcePort,
    val navLanguage: String,
    val profile: RuntimeProfile,
    val debug: Boolean,
)

/** Lắng nghe AppController (main thread). onStateChanged được gộp (nhiều thay đổi liền nhau → một lần gọi). */
interface AppListener {
    fun onStateChanged()
    fun onEvent(e: com.thientn.zombierun.core.SessionEvent)
}

/**
 * Kết quả nhập một phiên từ đồng hồ (AppController.importWatchRun).
 * IMPORTED = đã thêm vào lịch sử; DUPLICATE = đã có (hoặc cũ hơn cả lịch sử đầy, có chủ ý bỏ qua);
 * QUARANTINED = không giải mã được: giữ nguyên văn trong KV (không bao giờ xoá), bản app sau có thể nhập lại.
 */
enum class ImportStatus(val id: String) {
    IMPORTED("imported"),
    DUPLICATE("duplicate"),
    QUARANTINED("quarantined"),
}
