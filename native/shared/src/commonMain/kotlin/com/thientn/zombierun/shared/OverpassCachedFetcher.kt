package com.thientn.zombierun.shared

import com.thientn.zombierun.core.OverpassConfig
import com.thientn.zombierun.core.OverpassFetcher
import com.thientn.zombierun.core.OverpassRequest
import com.thientn.zombierun.core.OverpassResponse
import com.thientn.zombierun.core.RoadNetworkConfig
import com.thientn.zombierun.core.overpass_body_cacheable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume

/** Lỗi mạng từ HttpPort (status 0): core ghi "network" (hoặc dùng bản cache cũ). */
class HttpNetworkException(message: String) : Exception(message)

/**
 * OverpassFetcher của app Apple: port logic của native/runtime OverpassHttpFetcher lên các cổng [HttpPort] + [FileStore]
 * (URLSession + thư mục Caches do Swift cài đặt).
 *
 * - Hết giờ: core bọc fetch trong withTimeout(OverpassConfig.timeoutMs); khi bị huỷ, lệnh HTTP đang chạy bị
 *   Cancellable.cancel() (suspendCancellableCoroutine). Cũng truyền timeoutMs cho URLRequest.
 * - Cache: phản hồi 200 trọn vẹn (overpass_body_cacheable) lưu theo SHA-256 của url + body (= một ô lưới), hạn [ttlMs]
 *   (7 ngày). Ô đã có trong cache không gọi mạng.
 * - Cache cũ: bản quá hạn nhưng chưa quá [staleMaxMs] (30 ngày) dùng khi không gọi được mạng (lỗi mạng, 429/5xx, đang
 *   backoff, phản hồi không trọn vẹn). Khi có bản cũ, thời gian chờ HTTP rút còn một nửa để kịp trả bản cũ trước khi core huỷ.
 * - Backoff: sau 429/5xx, các lần gọi tiếp theo trả ngay lỗi (không gọi mạng) cho tới khi hết thời gian chờ; thời gian
 *   chờ gấp đôi mỗi lần lỗi liên tiếp (1 s → [maxBackoffMs]), hoặc theo header Retry-After nếu dài hơn (vẫn
 *   không quá [maxBackoffMs], như bản Android). Thành công thì về 0.
 *
 * Gọi trên main thread (RoadNetwork đơn luồng); đọc / ghi / dọn FileStore (ô tới vài MB) chạy trên [ioContext] để
 * không chặn main (như bản Android dùng Dispatchers.IO). FileStore phải gọi được từ luồng nền.
 */
class OverpassCachedFetcher(
    private val files: FileStore,
    private val http: HttpPort,
    private val clocks: Clocks,
    private val logger: Logger?,
    private val config: OverpassConfig,
    private val ttlMs: Long,
    private val maxBackoffMs: Long,
    private val staleMaxMs: Long,
    /** Nơi chạy I/O của FileStore. App: Dispatchers.Default (AppController truyền vào); mặc định / test: luồng gọi. */
    private val ioContext: CoroutineContext = EmptyCoroutineContext,
) : OverpassFetcher {
    /** Thông số mặc định (Swift: OverpassCachedFetcher(files:http:clocks:logger:)). */
    constructor(files: FileStore, http: HttpPort, clocks: Clocks, logger: Logger?) :
        this(files, http, clocks, logger, RoadNetworkConfig.overpass, CACHE_TTL_MS, MAX_BACKOFF_MS, STALE_MAX_MS)

    /** Backoff theo TỪNG máy chủ (url): máy này quá tải không được chặn lần thử ngay sau đó sang máy dự phòng. */
    private class Backoff(var failures: Int = 0, var blockedUntil: Long = 0L, var lastErrorStatus: Int = 0)

    private val backoffs = HashMap<String, Backoff>()

    private fun log(msg: String) {
        logger?.log(TAG, msg)
    }

    override suspend fun fetch(request: OverpassRequest): OverpassResponse {
        val name = cacheName(request)
        val now = clocks.wallMs()
        val mod = withContext(ioContext) { files.modifiedMs(name) }
        val age: Long? = if (mod >= 0) now - mod else null
        if (age != null && age < ttlMs) {
            val cached = withContext(ioContext) { files.read(name) }
            if (cached != null) return OverpassResponse(ok = true, status = 200) { cached }
        }
        // Bản quá hạn (≤ staleMaxMs): chỉ ĐỌC khi thật sự cần dùng.
        val hasStale = age != null && age < staleMaxMs
        val stale: suspend () -> String? = { if (hasStale) withContext(ioContext) { files.read(name) } else null }

        val bo = backoffs.getOrPut(request.url) { Backoff() }
        if (clocks.wallMs() < bo.blockedUntil) {
            log("overpass backoff: bỏ qua đến ${bo.blockedUntil - clocks.wallMs()} ms nữa")
            stale()?.let { return staleResponse(it) }
            return OverpassResponse(ok = false, status = bo.lastErrorStatus) { "" }
        }

        val timeout = if (hasStale) config.timeoutMs / 2 else config.timeoutMs
        val result = post(request, timeout)
        if (result.status == 0) {
            stale()?.let { return staleResponse(it) }
            throw HttpNetworkException(result.error ?: "network")
        }
        if (result.status == 429 || result.status >= 500) {
            bo.failures++
            bo.lastErrorStatus = result.status
            val exp = (INITIAL_BACKOFF_MS shl (bo.failures - 1).coerceAtMost(16)).coerceAtMost(maxBackoffMs)
            val wait = maxOf(exp, result.retryAfterS.coerceAtLeast(0) * 1000).coerceAtMost(maxBackoffMs)
            bo.blockedUntil = clocks.wallMs() + wait
            log("overpass HTTP ${result.status}: chờ $wait ms")
            stale()?.let { return staleResponse(it) }
            return OverpassResponse(ok = false, status = result.status) { "" }
        }
        val body = result.body
        if (result.status !in 200..299 || body == null) {
            stale()?.let { return staleResponse(it) }
            return OverpassResponse(ok = false, status = result.status) { "" }
        }
        bo.failures = 0
        bo.blockedUntil = 0
        if (overpass_body_cacheable(body)) {
            writeCache(name, body)
        } else {
            log("overpass: phản hồi không trọn vẹn (remark / cắt cụt), không ghi cache")
            stale()?.let { return staleResponse(it) }
        }
        return OverpassResponse(ok = true, status = result.status) { body }
    }

    private fun staleResponse(text: String): OverpassResponse {
        log("overpass: dùng bản cache cũ (không lấy được bản mới)")
        return OverpassResponse(ok = true, status = 200) { text }
    }

    private class HttpResult(val status: Int, val body: String?, val error: String?, val retryAfterS: Long)

    /** Gọi HttpPort; huỷ coroutine (withTimeout của core) → Cancellable.cancel() của lệnh HTTP. */
    private suspend fun post(request: OverpassRequest, timeoutMs: Long): HttpResult =
        suspendCancellableCoroutine { cont ->
            val headers = LinkedHashMap<String, String>()
            headers["Accept"] = "application/json"
            headers.putAll(request.headers)
            val handle = http.post(
                request.url,
                request.body,
                headers,
                timeoutMs,
                object : HttpCallback {
                    private var retryAfterS = 0L

                    override fun onRetryAfter(seconds: Long) {
                        retryAfterS = seconds
                    }

                    override fun onResult(status: Int, body: String?, error: String?) {
                        if (cont.isActive) cont.resume(HttpResult(status, body, error, retryAfterS))
                    }
                },
            )
            cont.invokeOnCancellation { handle.cancel() }
        }

    private suspend fun writeCache(name: String, body: String) = withContext(ioContext) {
        if (files.write(name, body)) pruneExpired() // cache chỉ là tối ưu: lỗi ghi bỏ qua
    }

    /** Xoá file quá hạn dùng dự phòng để cache không phình mãi. */
    private fun pruneExpired() {
        val t = clocks.wallMs()
        val keep = maxOf(ttlMs, staleMaxMs)
        for (f in files.list()) {
            if (!f.endsWith(".json")) continue
            val m = files.modifiedMs(f)
            if (m >= 0 && t - m >= keep) files.delete(f)
        }
    }

    companion object {
        private const val TAG = "Overpass"
        const val CACHE_TTL_MS: Long = 7L * 24 * 60 * 60 * 1000
        const val INITIAL_BACKOFF_MS: Long = 1_000
        const val MAX_BACKOFF_MS: Long = 60_000
        const val STALE_MAX_MS: Long = 30L * 24 * 60 * 60 * 1000

        /** Tên file cache của một yêu cầu: SHA-256(url, 0, body) dạng hex + ".json" (như bản Android). */
        fun cacheName(request: OverpassRequest): String {
            val u = request.url.encodeToByteArray()
            val b = request.body.encodeToByteArray()
            val all = ByteArray(u.size + 1 + b.size)
            u.copyInto(all, 0)
            all[u.size] = 0
            b.copyInto(all, u.size + 1)
            return sha256Hex(all) + ".json"
        }
    }
}

/** SHA-256 thuần Kotlin (FIPS 180-4), không phụ thuộc java.security: tên file cache. */
internal fun sha256Hex(msg: ByteArray): String {
    val k = SHA_K
    val h = SHA_H0.copyOf()
    val bitLen = msg.size.toLong() * 8
    val padLen = ((msg.size + 9 + 63) / 64) * 64
    val data = ByteArray(padLen)
    msg.copyInto(data, 0)
    data[msg.size] = 0x80.toByte()
    for (i in 0 until 8) data[padLen - 1 - i] = (bitLen ushr (8 * i)).toByte()
    val w = IntArray(64)
    var off = 0
    while (off < padLen) {
        for (i in 0 until 16) {
            val j = off + i * 4
            w[i] = ((data[j].toInt() and 0xff) shl 24) or ((data[j + 1].toInt() and 0xff) shl 16) or
                ((data[j + 2].toInt() and 0xff) shl 8) or (data[j + 3].toInt() and 0xff)
        }
        for (i in 16 until 64) {
            val s0 = w[i - 15].rotateRight(7) xor w[i - 15].rotateRight(18) xor (w[i - 15] ushr 3)
            val s1 = w[i - 2].rotateRight(17) xor w[i - 2].rotateRight(19) xor (w[i - 2] ushr 10)
            w[i] = w[i - 16] + s0 + w[i - 7] + s1
        }
        var a = h[0]
        var b = h[1]
        var c = h[2]
        var d = h[3]
        var e = h[4]
        var f = h[5]
        var g = h[6]
        var hh = h[7]
        for (i in 0 until 64) {
            val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
            val ch = (e and f) xor (e.inv() and g)
            val t1 = hh + s1 + ch + k[i] + w[i]
            val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
            val maj = (a and b) xor (a and c) xor (b and c)
            val t2 = s0 + maj
            hh = g
            g = f
            f = e
            e = d + t1
            d = c
            c = b
            b = a
            a = t1 + t2
        }
        h[0] += a
        h[1] += b
        h[2] += c
        h[3] += d
        h[4] += e
        h[5] += f
        h[6] += g
        h[7] += hh
        off += 64
    }
    val sb = StringBuilder(64)
    for (x in h) {
        for (sh in intArrayOf(28, 24, 20, 16, 12, 8, 4, 0)) sb.append(HEX[(x ushr sh) and 0xf])
    }
    return sb.toString()
}

private const val HEX = "0123456789abcdef"

private val SHA_K: IntArray = longArrayOf(
    0x428a2f98L, 0x71374491L, 0xb5c0fbcfL, 0xe9b5dba5L, 0x3956c25bL, 0x59f111f1L,
    0x923f82a4L, 0xab1c5ed5L, 0xd807aa98L, 0x12835b01L, 0x243185beL, 0x550c7dc3L,
    0x72be5d74L, 0x80deb1feL, 0x9bdc06a7L, 0xc19bf174L, 0xe49b69c1L, 0xefbe4786L,
    0x0fc19dc6L, 0x240ca1ccL, 0x2de92c6fL, 0x4a7484aaL, 0x5cb0a9dcL, 0x76f988daL,
    0x983e5152L, 0xa831c66dL, 0xb00327c8L, 0xbf597fc7L, 0xc6e00bf3L, 0xd5a79147L,
    0x06ca6351L, 0x14292967L, 0x27b70a85L, 0x2e1b2138L, 0x4d2c6dfcL, 0x53380d13L,
    0x650a7354L, 0x766a0abbL, 0x81c2c92eL, 0x92722c85L, 0xa2bfe8a1L, 0xa81a664bL,
    0xc24b8b70L, 0xc76c51a3L, 0xd192e819L, 0xd6990624L, 0xf40e3585L, 0x106aa070L,
    0x19a4c116L, 0x1e376c08L, 0x2748774cL, 0x34b0bcb5L, 0x391c0cb3L, 0x4ed8aa4aL,
    0x5b9cca4fL, 0x682e6ff3L, 0x748f82eeL, 0x78a5636fL, 0x84c87814L, 0x8cc70208L,
    0x90befffaL, 0xa4506cebL, 0xbef9a3f7L, 0xc67178f2L,
).let { a -> IntArray(a.size) { a[it].toInt() } }

private val SHA_H0: IntArray = longArrayOf(
    0x6a09e667L, 0xbb67ae85L, 0x3c6ef372L, 0xa54ff53aL, 0x510e527fL, 0x9b05688cL,
    0x1f83d9abL, 0x5be0cd19L,
).let { a -> IntArray(a.size) { a[it].toInt() } }
