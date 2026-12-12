package com.thientn.zombierun.net

import com.thientn.zombierun.core.OverpassConfig
import com.thientn.zombierun.core.OverpassFetcher
import com.thientn.zombierun.core.OverpassRequest
import com.thientn.zombierun.core.OverpassResponse
import com.thientn.zombierun.core.RoadNetworkConfig
import com.thientn.zombierun.core.overpass_body_cacheable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * OverpassFetcher của app: POST tới Overpass bằng HttpURLConnection trên Dispatchers.IO (giống fetch trong
 * src/road_network.ts: cùng URL, method, body form-urlencoded, header từ OverpassRequest do core tạo).
 *
 * - Hết giờ: core bọc fetch trong withTimeout(OverpassConfig.timeoutMs); ở đây đặt thêm connect/read timeout cùng
 *   giá trị và dùng runInterruptible để luồng IO bị ngắt khi coroutine bị huỷ.
 * - Cache đĩa: phản hồi 200 lưu vào [cacheDir] theo SHA-256 của url + body (= truy vấn của một ô lưới), hạn [ttlMs]
 *   (mặc định 7 ngày). Ô đã có trong cache không gọi mạng; chạy lại cùng khu vực vẫn có đường khi offline.
 *   Chỉ cache phản hồi trọn vẹn (overpass_body_cacheable: có "elements", không có "remark" lỗi runtime / bị cắt cụt).
 * - Cache cũ: bản quá hạn nhưng chưa quá [staleMaxMs] (30 ngày) vẫn được giữ và dùng khi không gọi được mạng (lỗi mạng,
 *   hết giờ kết nối, 429/5xx, đang backoff): đường cũ vài tuần tốt hơn không có đường. Khi có bản cũ, thời gian chờ
 *   kết nối / đọc được rút ngắn để kịp trả bản cũ trước khi core huỷ (withTimeout).
 * - Backoff: sau 429/5xx, các lần gọi tiếp theo trả ngay phản hồi lỗi (không gọi mạng) cho tới khi hết thời gian chờ;
 *   thời gian chờ tăng gấp đôi mỗi lần lỗi liên tiếp (1 s → [maxBackoffMs]), hoặc theo Retry-After nếu có.
 *   Gặp phản hồi thành công thì về lại 0. Không thử lại bên trong một lần fetch vì core đã giới hạn thời gian.
 *
 * Không phụ thuộc Android (chạy được trên JVM). Gọi từ một luồng (RoadNetwork không an toàn đa luồng);
 * trạng thái backoff được đồng bộ phòng khi có nhiều ô tải song song.
 */
class OverpassHttpFetcher(
    private val cacheDir: File,
    private val config: OverpassConfig = RoadNetworkConfig.overpass,
    private val ttlMs: Long = CACHE_TTL_MS,
    private val maxBackoffMs: Long = MAX_BACKOFF_MS,
    private val staleMaxMs: Long = STALE_MAX_MS,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val onLog: (String) -> Unit = {},
) : OverpassFetcher {
    private val lock = Any()

    /** Backoff theo TỪNG máy chủ (url): máy này quá tải không được chặn lần thử ngay sau đó sang máy dự phòng. */
    private class Backoff(var failures: Int = 0, var blockedUntil: Long = 0L, var lastErrorStatus: Int = 0)

    private val backoffs = HashMap<String, Backoff>()

    override suspend fun fetch(request: OverpassRequest): OverpassResponse {
        val file = cacheFile(request)
        // Một lần stat để biết cache còn hạn (đọc ngay) / còn bản cũ dùng dự phòng (chỉ đọc khi cần).
        var age: Long? = null
        val cached = withContext(Dispatchers.IO) {
            age = cacheAgeMs(file)
            if ((age ?: Long.MAX_VALUE) < ttlMs) readCache(file, ttlMs) else null
        }
        if (cached != null) return OverpassResponse(ok = true, status = 200) { cached }
        // Bản quá hạn (≤ staleMaxMs): chỉ ĐỌC khi thật sự cần dùng (không lấy được bản mới). Trước đây bản cũ (có thể vài
        // MB) được đọc thành String trước mỗi lần gọi mạng, kể cả khi mạng trả về bình thường.
        val hasStale = (age ?: Long.MAX_VALUE) < staleMaxMs
        val stale: suspend () -> String? = { if (hasStale) withContext(Dispatchers.IO) { readCache(file, staleMaxMs) } else null }

        val bo = synchronized(lock) { backoffs.getOrPut(request.url) { Backoff() } }
        val blockedStatus = synchronized(lock) {
            if (now() < bo.blockedUntil) {
                onLog("overpass backoff: bỏ qua đến ${bo.blockedUntil - now()} ms nữa")
                bo.lastErrorStatus
            } else {
                null
            }
        }
        if (blockedStatus != null) {
            stale()?.let { return staleResponse(it) }
            return OverpassResponse(ok = false, status = blockedStatus) { "" }
        }

        val result = try {
            runInterruptible(Dispatchers.IO) { post(request, shortTimeouts = hasStale) }
        } catch (e: IOException) {
            stale()?.let { return staleResponse(it) }
            throw e
        }
        if (result.status == 429 || result.status >= 500) {
            synchronized(lock) {
                bo.failures++
                bo.lastErrorStatus = result.status
                val exp = (INITIAL_BACKOFF_MS shl (bo.failures - 1).coerceAtMost(16)).coerceAtMost(maxBackoffMs)
                val wait = maxOf(exp, (result.retryAfterS ?: 0L) * 1000).coerceAtMost(maxBackoffMs)
                bo.blockedUntil = now() + wait
                onLog("overpass HTTP ${result.status}: chờ $wait ms")
            }
            stale()?.let { return staleResponse(it) }
            return OverpassResponse(ok = false, status = result.status) { "" }
        }
        if (result.status !in 200..299 || result.body == null) {
            stale()?.let { return staleResponse(it) }
            return OverpassResponse(ok = false, status = result.status) { "" }
        }
        synchronized(lock) {
            bo.failures = 0
            bo.blockedUntil = 0
        }
        val body = result.body
        if (overpass_body_cacheable(body)) {
            withContext(Dispatchers.IO) { writeCache(file, body) }
        } else {
            onLog("overpass: phản hồi không trọn vẹn (remark / cắt cụt), không ghi cache")
            stale()?.let { return staleResponse(it) }
        }
        return OverpassResponse(ok = true, status = result.status) { body }
    }

    private fun staleResponse(text: String): OverpassResponse {
        onLog("overpass: dùng bản cache cũ (không lấy được bản mới)")
        return OverpassResponse(ok = true, status = 200) { text }
    }

    private class HttpResult(val status: Int, val body: String?, val retryAfterS: Long?)

    /** Gọi trên luồng IO. Ném IOException khi lỗi mạng (core ghi "network"). */
    private fun post(request: OverpassRequest, shortTimeouts: Boolean): HttpResult {
        val timeout = config.timeoutMs.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
        val conn = URL(request.url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = request.method
            // Có bản cache cũ: bỏ cuộc sớm (trước withTimeout của core) để còn kịp trả bản cũ.
            // Kết nối: tối đa CONNECT_TIMEOUT_MS (máy chủ chết thì bỏ sớm để còn thử máy dự phòng); đọc: theo hạn của core.
            conn.connectTimeout = minOf(timeout, if (shortTimeouts) SHORT_CONNECT_TIMEOUT_MS else CONNECT_TIMEOUT_MS)
            conn.readTimeout = if (shortTimeouts) timeout / 2 else timeout
            conn.useCaches = false
            conn.setRequestProperty("Accept", "application/json")
            // BẮT BUỘC: với User-Agent mặc định của Android ("Dalvik/..."), overpass-api.de trả HTTP 200 +
            // {"error": "...permanently banned..."} và overpass.private.coffee trả 429 (đo 2026-12-12).
            conn.setRequestProperty("User-Agent", USER_AGENT)
            for ((k, v) in request.headers) conn.setRequestProperty(k, v)
            if (request.method.equals("POST", ignoreCase = true)) {
                val bytes = request.body.toByteArray(Charsets.UTF_8)
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val status = conn.responseCode
            val retryAfter = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
            if (status !in 200..299) {
                // Đọc bỏ phần thân lỗi để kết nối có thể dùng lại.
                try {
                    conn.errorStream?.use { it.readBytes() }
                } catch (_: IOException) {
                }
                return HttpResult(status, null, retryAfter)
            }
            val text = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            return HttpResult(status, text, retryAfter)
        } finally {
            conn.disconnect()
        }
    }

    private fun cacheFile(request: OverpassRequest): File {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(request.url.toByteArray(Charsets.UTF_8))
        md.update(0)
        md.update(request.body.toByteArray(Charsets.UTF_8))
        val hex = md.digest().joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
        return File(cacheDir, "$hex.json")
    }

    /** Tuổi của file cache (ms), null nếu không có. Một lần stat, không đọc nội dung. */
    private fun cacheAgeMs(file: File): Long? {
        val m = file.lastModified() // 0 nếu không tồn tại / lỗi IO
        return if (m > 0L) now() - m else null
    }

    private fun readCache(file: File, maxAgeMs: Long): String? = try {
        if (file.isFile && now() - file.lastModified() < maxAgeMs) file.readText(Charsets.UTF_8) else null
    } catch (_: IOException) {
        null
    }

    private fun writeCache(file: File, body: String) {
        try {
            cacheDir.mkdirs()
            val tmp = File(cacheDir, file.name + ".tmp")
            tmp.writeText(body, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
            pruneExpired()
        } catch (_: IOException) {
            // Cache chỉ là tối ưu: lỗi ghi (hết dung lượng...) bỏ qua.
        }
    }

    /** Xoá file quá hạn dùng dự phòng (và file .tmp bỏ dở) để cache không phình mãi. */
    private fun pruneExpired() {
        val t = now()
        val keep = maxOf(ttlMs, staleMaxMs)
        cacheDir.listFiles()?.forEach { f ->
            val age = t - f.lastModified()
            if (age >= keep || (f.name.endsWith(".tmp") && age >= TMP_MAX_AGE_MS)) f.delete()
        }
    }

    companion object {
        const val CACHE_TTL_MS: Long = 7L * 24 * 60 * 60 * 1000
        const val INITIAL_BACKOFF_MS: Long = 1_000
        const val MAX_BACKOFF_MS: Long = 60_000
        const val STALE_MAX_MS: Long = 30L * 24 * 60 * 60 * 1000
        const val SHORT_CONNECT_TIMEOUT_MS: Int = 5_000
        const val CONNECT_TIMEOUT_MS: Int = 10_000
        const val USER_AGENT: String = "ZombieRun-Android/2"
        private const val TMP_MAX_AGE_MS: Long = 60 * 60 * 1000
    }
}
