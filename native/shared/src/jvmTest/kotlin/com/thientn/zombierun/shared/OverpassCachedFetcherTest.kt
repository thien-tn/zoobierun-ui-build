package com.thientn.zombierun.shared

import com.thientn.zombierun.core.OverpassRequest
import com.thientn.zombierun.core.OverpassResponse
import com.thientn.zombierun.core.RoadNetworkConfig
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OverpassCachedFetcherTest {
    private val req = OverpassRequest(
        url = RoadNetworkConfig.overpass.url,
        method = "POST",
        body = "data=%5Bout%3Ajson%5D%3B",
        headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"),
    )
    private val good = """{"version":0.6,"elements":[{"type":"node","id":1,"lat":21.0,"lon":105.8}]}"""
    private val good2 = """{"version":0.6,"elements":[]}"""

    private var now = 0L
    private val clocks = FakeClocks({ now })
    private val files = FakeFiles(clocks)
    private val http = FakeHttp()
    private val fetcher = OverpassCachedFetcher(files, http, clocks, FakeLogger())
    private val day = 24L * 60 * 60 * 1000

    private suspend fun body(r: OverpassResponse) = r.text()

    @Test
    fun cacheHitSkipsNetwork() = runTest {
        http.handler = { Triple(200, good, null) }
        val r1 = fetcher.fetch(req)
        assertTrue(r1.ok)
        assertEquals(good, body(r1))
        assertEquals(1, http.calls.size)
        assertEquals("application/json", http.calls[0].headers["Accept"])
        assertEquals("application/x-www-form-urlencoded", http.calls[0].headers["Content-Type"])
        assertEquals(req.body, http.calls[0].body)
        assertEquals(RoadNetworkConfig.overpass.timeoutMs, http.calls[0].timeoutMs)
        assertEquals(1, files.data.size)
        now += day
        val r2 = fetcher.fetch(req)
        assertEquals(good, body(r2))
        assertEquals(1, http.calls.size, "ô còn hạn: không gọi mạng")
        // Quá hạn 7 ngày: gọi lại.
        now += 7 * day
        http.handler = { Triple(200, good2, null) }
        assertEquals(good2, body(fetcher.fetch(req)))
        assertEquals(2, http.calls.size)
    }

    @Test
    fun staleOnErrorAndShortTimeout() = runTest {
        http.handler = { Triple(200, good, null) }
        fetcher.fetch(req)
        now += 10 * day // quá hạn, còn trong 30 ngày
        http.handler = { Triple(0, null, "offline") }
        val r = fetcher.fetch(req)
        assertTrue(r.ok)
        assertEquals(good, body(r))
        assertEquals(RoadNetworkConfig.overpass.timeoutMs / 2, http.calls.last().timeoutMs, "có bản cũ: rút ngắn chờ")
        // 5xx: bản cũ.
        http.handler = { Triple(503, null, null) }
        assertEquals(good, body(fetcher.fetch(req)))
        // Phản hồi không trọn vẹn: không ghi cache, trả bản cũ.
        now += 120_000 // hết backoff
        http.handler = { Triple(200, """{"remark":"runtime error: Query timed out","elements":[]}""", null) }
        assertEquals(good, body(fetcher.fetch(req)))
        // Quá 30 ngày: không còn bản cũ → lỗi mạng ném ra (core ghi "network").
        now += 31 * day
        http.handler = { Triple(0, null, "offline") }
        assertFailsWith<HttpNetworkException> { fetcher.fetch(req) }
    }

    @Test
    fun backoffDoublesAndResetsOnSuccess() = runTest {
        http.handler = { Triple(429, null, null) }
        val r1 = fetcher.fetch(req)
        assertFalse(r1.ok)
        assertEquals(429, r1.status)
        assertEquals(1, http.calls.size)
        // Trong 1 s: không gọi mạng, trả lỗi cũ.
        now += 500
        val r2 = fetcher.fetch(req)
        assertFalse(r2.ok)
        assertEquals(429, r2.status)
        assertEquals(1, http.calls.size)
        now += 600
        fetcher.fetch(req) // lần lỗi thứ 2 → chờ 2 s
        assertEquals(2, http.calls.size)
        now += 1_500
        fetcher.fetch(req)
        assertEquals(2, http.calls.size)
        now += 600
        http.handler = { Triple(200, good, null) }
        assertTrue(fetcher.fetch(req).ok)
        assertEquals(3, http.calls.size)
        // Thành công: hết backoff; ô khác lỗi 500 lại bắt đầu từ 1 s.
        val other = req.copy(body = "data=other")
        http.handler = { Triple(500, null, null) }
        assertEquals(500, fetcher.fetch(other).status)
        now += 1_001
        fetcher.fetch(other)
        assertEquals(5, http.calls.size)
    }

    @Test
    fun retryAfterExtendsBackoffUpToMax() = runTest {
        http.handler = { Triple(429, null, null) }
        http.retryAfterS = 10
        fetcher.fetch(req)
        assertEquals(1, http.calls.size)
        // Backoff mũ lần đầu chỉ 1 s, nhưng máy chủ bảo chờ 10 s.
        now += 9_000
        fetcher.fetch(req)
        assertEquals(1, http.calls.size, "còn trong Retry-After: không gọi mạng")
        now += 1_100
        http.retryAfterS = 3_600 // quá trần: chỉ chờ tới MAX_BACKOFF_MS
        fetcher.fetch(req)
        assertEquals(2, http.calls.size)
        now += OverpassCachedFetcher.MAX_BACKOFF_MS + 100
        fetcher.fetch(req)
        assertEquals(3, http.calls.size)
    }

    @Test
    fun timeoutCancelsHttpRequest() = runTest {
        http.handler = { null } // không bao giờ trả lời
        assertFailsWith<TimeoutCancellationException> { withTimeout(1_000) { fetcher.fetch(req) } }
        assertTrue(http.calls.single().cancelled)
        // Callback muộn sau khi huỷ: bỏ qua, không lỗi.
        http.calls.single().cb.onResult(200, good, null)
    }

    @Test
    fun prunesExpiredFiles() = runTest {
        http.handler = { Triple(200, good, null) }
        fetcher.fetch(req)
        now += 40 * day
        fetcher.fetch(req.copy(body = "data=new"))
        assertEquals(1, files.data.size, "ô quá 30 ngày bị xoá khi ghi ô mới")
    }

    @Test
    fun cacheNameIsSha256OfUrlNulBody() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256Hex("abc".encodeToByteArray()))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", sha256Hex(ByteArray(0)))
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            sha256Hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()),
        )
        val big = ByteArray(1_000_000) { 'a'.code.toByte() }
        assertEquals("cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0", sha256Hex(big))
        val name = OverpassCachedFetcher.cacheName(req)
        assertTrue(name.endsWith(".json") && name.length == 69)
        assertTrue(name != OverpassCachedFetcher.cacheName(req.copy(body = "data=x")))
    }
}
