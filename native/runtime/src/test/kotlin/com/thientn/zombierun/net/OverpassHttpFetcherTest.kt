package com.thientn.zombierun.net

import com.thientn.zombierun.core.OverpassConfig
import com.thientn.zombierun.core.OverpassRequest
import com.thientn.zombierun.core.OverpassResponse
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** OverpassHttpFetcher với MockWebServer: cache đĩa, phản hồi lỗi/cắt cụt, backoff, cache cũ, rút ngắn thời gian chờ. */
class OverpassHttpFetcherTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var cacheDir: File
    private var nowMs = System.currentTimeMillis()
    private val logs = ArrayList<String>()

    private val day = 24L * 60 * 60 * 1000

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        cacheDir = File(tmp.root, "overpass")
    }

    @After
    fun tearDown() {
        try {
            server.shutdown()
        } catch (_: IOException) {
        }
    }

    private fun fetcher(timeoutMs: Long = 10_000) = OverpassHttpFetcher(
        cacheDir = cacheDir,
        config = OverpassConfig(timeoutMs = timeoutMs),
        now = { nowMs },
        onLog = { logs.add(it) },
    )

    private fun request(body: String = "data=%5Bout%3Ajson%5D%3Bway%2821%2C105%2C21.01%2C105.01%29%3Bout%3B") = OverpassRequest(
        url = server.url("/api/interpreter").toString(),
        method = "POST",
        body = body,
        headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"),
    )

    private fun ok(body: String) = MockResponse().setResponseCode(200).setBody(body)

    private fun fetch(f: OverpassHttpFetcher, r: OverpassRequest = request()): OverpassResponse = runBlocking { f.fetch(r) }

    private fun text(r: OverpassResponse): String = runBlocking { r.text() }

    private fun cacheFiles(): List<File> = cacheDir.listFiles()?.filter { it.name.endsWith(".json") }.orEmpty()

    /** Ghi một phản hồi trọn vẹn vào cache qua mạng rồi làm nó già [ageMs]. */
    private fun primeCache(f: OverpassHttpFetcher, ageMs: Long, body: String = GOOD): File {
        server.enqueue(ok(body))
        assertTrue(fetch(f).ok)
        val file = cacheFiles().single()
        assertTrue(file.setLastModified(nowMs - ageMs))
        return file
    }

    @Test
    fun postsRequestAndCachesCompleteResponse() {
        val f = fetcher()
        server.enqueue(ok(GOOD))
        val r = fetch(f)
        assertTrue(r.ok)
        assertEquals(200, r.status)
        assertEquals(GOOD, text(r))
        val rec = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST", rec.method)
        assertEquals("/api/interpreter", rec.path)
        assertEquals(request().body, rec.body.readUtf8())
        assertEquals("application/x-www-form-urlencoded", rec.getHeader("Content-Type"))
        assertEquals("application/json", rec.getHeader("Accept"))
        // Overpass chặn User-Agent mặc định của Android: luôn phải gửi tên riêng.
        assertEquals(OverpassHttpFetcher.USER_AGENT, rec.getHeader("User-Agent"))
        assertEquals(1, cacheFiles().size)
    }

    @Test
    fun freshCacheHitDoesNotTouchNetwork() {
        val f = fetcher()
        primeCache(f, ageMs = 6 * day)
        val r = fetch(f)
        assertTrue(r.ok)
        assertEquals(GOOD, text(r))
        assertEquals(1, server.requestCount)
        // Truy vấn khác (ô lưới khác) là khoá cache khác.
        server.enqueue(ok(GOOD2))
        assertEquals(GOOD2, text(fetch(f, request(body = "data=other"))))
        assertEquals(2, server.requestCount)
        // Cache mới còn hạn dù fetcher mới (tiến trình mới).
        assertEquals(GOOD, text(fetch(fetcher())))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun expiredCacheIsRefreshedFromNetwork() {
        val f = fetcher()
        primeCache(f, ageMs = 7 * day + 1)
        server.enqueue(ok(GOOD2))
        assertEquals(GOOD2, text(fetch(f)))
        assertEquals(2, server.requestCount)
        // Bản mới đã thay bản cũ trong cache.
        assertEquals(GOOD2, text(fetch(f)))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun okWithRuntimeRemarkIsReturnedButNotCached() {
        val f = fetcher()
        server.enqueue(ok(REMARK))
        val r = fetch(f)
        assertTrue(r.ok)
        assertEquals(REMARK, text(r))
        assertTrue(cacheFiles().isEmpty())
        server.enqueue(ok(GOOD))
        assertEquals(GOOD, text(fetch(f)))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun truncatedBodyIsNotCached() {
        val f = fetcher()
        val truncated = GOOD.dropLast(5)
        server.enqueue(ok(truncated))
        assertEquals(truncated, text(fetch(f)))
        assertTrue(cacheFiles().isEmpty())
    }

    @Test
    fun incompleteResponseFallsBackToStaleCache() {
        val f = fetcher()
        primeCache(f, ageMs = 10 * day)
        server.enqueue(ok(REMARK))
        val r = fetch(f)
        assertTrue(r.ok)
        assertEquals(GOOD, text(r))
        // Bản cũ vẫn còn (không bị phản hồi hỏng ghi đè).
        assertEquals(GOOD, cacheFiles().single().readText())
    }

    @Test
    fun http429BacksOffExponentially() {
        val f = fetcher()
        server.enqueue(MockResponse().setResponseCode(429))
        val r1 = fetch(f)
        assertFalse(r1.ok)
        assertEquals(429, r1.status)
        assertEquals(1, server.requestCount)
        // Đang chờ (1 s): trả ngay lỗi cũ, không gọi mạng.
        nowMs += 999
        val blocked = fetch(f)
        assertFalse(blocked.ok)
        assertEquals(429, blocked.status)
        assertEquals(1, server.requestCount)
        // Hết chờ: gọi lại; lỗi 503 thứ hai → chờ 2 s.
        nowMs += 1
        server.enqueue(MockResponse().setResponseCode(503))
        assertEquals(503, fetch(f).status)
        assertEquals(2, server.requestCount)
        nowMs += 1_999
        assertEquals(503, fetch(f).status)
        assertEquals(2, server.requestCount)
        nowMs += 1
        // Thành công: về lại 0; lỗi kế tiếp chỉ chờ 1 s.
        server.enqueue(ok(GOOD))
        assertTrue(fetch(f, request(body = "data=a")).ok)
        server.enqueue(MockResponse().setResponseCode(500))
        assertEquals(500, fetch(f, request(body = "data=b")).status)
        nowMs += 1_000
        server.enqueue(ok(GOOD))
        assertTrue(fetch(f, request(body = "data=b")).ok)
        assertEquals(5, server.requestCount)
    }

    @Test
    fun backoffIsCappedAtMax() {
        val f = OverpassHttpFetcher(cacheDir, OverpassConfig(timeoutMs = 10_000), maxBackoffMs = 4_000, now = { nowMs })
        repeat(5) {
            server.enqueue(MockResponse().setResponseCode(502))
            assertEquals(502, fetch(f).status)
            nowMs += 4_000 // luôn đủ: 1 s, 2 s, 4 s, 4 s (chặn trần)...
        }
        assertEquals(5, server.requestCount)
    }

    @Test
    fun retryAfterHeaderIsHonouredAndCapped() {
        val f = fetcher()
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "30"))
        assertEquals(429, fetch(f).status)
        nowMs += 29_999
        assertEquals(429, fetch(f).status)
        assertEquals(1, server.requestCount)
        nowMs += 1
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "3600"))
        assertEquals(429, fetch(f).status)
        assertEquals(2, server.requestCount)
        // Retry-After 1 giờ bị chặn ở MAX_BACKOFF_MS (60 s).
        nowMs += OverpassHttpFetcher.MAX_BACKOFF_MS
        server.enqueue(ok(GOOD))
        assertTrue(fetch(f).ok)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun otherHttpErrorsDoNotBackOff() {
        val f = fetcher()
        server.enqueue(MockResponse().setResponseCode(400))
        val r = fetch(f)
        assertFalse(r.ok)
        assertEquals(400, r.status)
        server.enqueue(ok(GOOD))
        assertTrue(fetch(f).ok)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun serverErrorUsesStaleCacheUpTo30Days() {
        val f = fetcher()
        val file = primeCache(f, ageMs = 29 * day)
        server.enqueue(MockResponse().setResponseCode(504))
        val r = fetch(f)
        assertTrue(r.ok)
        assertEquals(200, r.status)
        assertEquals(GOOD, text(r))
        // Trong lúc backoff: bản cũ, không gọi mạng.
        assertEquals(GOOD, text(fetch(f)))
        assertEquals(2, server.requestCount)
        // Quá 30 ngày: không dùng nữa.
        nowMs += 1_000
        assertTrue(file.setLastModified(nowMs - 30 * day - 1))
        server.enqueue(MockResponse().setResponseCode(500))
        val r2 = fetch(f)
        assertFalse(r2.ok)
        assertEquals(500, r2.status)
    }

    @Test
    fun networkErrorUsesStaleCacheOrThrows() {
        val f = fetcher()
        primeCache(f, ageMs = 8 * day)
        server.shutdown() // kết nối bị từ chối → IOException
        val r = fetch(f)
        assertTrue(r.ok)
        assertEquals(GOOD, text(r))
        try {
            fetch(f, request(body = "data=no-cache"))
            fail("không có cache thì lỗi mạng phải được ném ra")
        } catch (_: IOException) {
        }
    }

    @Test
    fun staleCacheShortensReadTimeout() {
        val f = fetcher(timeoutMs = 4_000)
        primeCache(f, ageMs = 8 * day)
        // Server trả header sau 3 s: có bản cũ thì read timeout = 2 s → bỏ cuộc, trả bản cũ.
        server.enqueue(ok(GOOD2).setHeadersDelay(3_000, TimeUnit.MILLISECONDS))
        val t0 = System.nanoTime()
        val r = fetch(f)
        val tookMs = (System.nanoTime() - t0) / 1_000_000
        assertEquals(GOOD, text(r))
        assertTrue("bỏ cuộc sớm ($tookMs ms)", tookMs < 2_900)
    }

    @Test
    fun withoutStaleCacheFullTimeoutApplies() {
        val f = fetcher(timeoutMs = 4_000)
        server.enqueue(ok(GOOD2).setHeadersDelay(3_000, TimeUnit.MILLISECONDS))
        assertEquals(GOOD2, text(fetch(f)))
    }

    @Test
    fun cacheWritePrunesEntriesOlderThanStaleWindow() {
        val f = fetcher()
        cacheDir.mkdirs()
        val ancient = File(cacheDir, "deadbeef.json").apply { writeText(GOOD) }
        assertTrue(ancient.setLastModified(nowMs - 31 * day))
        val oldTmp = File(cacheDir, "x.json.tmp").apply { writeText("{") }
        assertTrue(oldTmp.setLastModified(nowMs - 2 * 60 * 60 * 1000))
        val recent = File(cacheDir, "cafebabe.json").apply { writeText(GOOD) }
        assertTrue(recent.setLastModified(nowMs - 20 * day))
        server.enqueue(ok(GOOD))
        assertTrue(fetch(f).ok)
        assertFalse(ancient.exists())
        assertFalse(oldTmp.exists())
        assertTrue(recent.exists())
    }

    private companion object {
        const val GOOD = """{"version":0.6,"elements":[{"type":"node","id":1,"lat":21.0,"lon":105.0}]}"""
        const val GOOD2 = """{"version":0.6,"elements":[{"type":"node","id":2,"lat":21.1,"lon":105.1}]}"""
        const val REMARK = """{"version":0.6,"elements":[],"remark":"runtime error: Query timed out in \"query\" at line 1 after 26 seconds."}"""
    }
}
