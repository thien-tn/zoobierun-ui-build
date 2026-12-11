package com.thientn.zombierun.shared

import com.thientn.zombierun.core.Cancellable
import com.thientn.zombierun.core.MemoryKV
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlin.coroutines.EmptyCoroutineContext

/** Đồng hồ giả: monotonic = giờ ảo của TestScope (để delay của controller khớp), wall = gốc cố định + giờ ảo + lệch. */
class FakeClocks(private val virtual: () -> Long, private val wallBase: Long = 1_790_000_000_000L) : Clocks {
    var wallOffset = 0L
    var monoOffset = 0L
    override fun wallMs(): Long = wallBase + virtual() + wallOffset
    override fun monotonicMs(): Long = 1_000_000L + virtual() + monoOffset
}

class FakeLogger : Logger {
    val lines = ArrayList<String>()
    override fun log(tag: String, msg: String) {
        lines.add("$tag: $msg")
    }
}

/** FileStore trong bộ nhớ, giờ sửa theo [clocks]. */
class FakeFiles(private val clocks: Clocks) : FileStore {
    val data = LinkedHashMap<String, String>()
    val mtime = HashMap<String, Long>()
    var failWrites = false
    var reads = 0

    override fun read(name: String): String? {
        reads++
        return data[name]
    }

    override fun write(name: String, text: String): Boolean {
        if (failWrites) return false
        data[name] = text
        mtime[name] = clocks.wallMs()
        return true
    }

    override fun modifiedMs(name: String): Long = if (data.containsKey(name)) mtime[name] ?: -1 else -1

    override fun delete(name: String) {
        data.remove(name)
        mtime.remove(name)
    }

    override fun list(): List<String> = data.keys.toList()
}

/** HttpPort giả: [handler] trả (status, body, error) ngay, hoặc null để giữ callback lại ([pending]). */
class FakeHttp : HttpPort {
    class Call(val url: String, val body: String, val headers: Map<String, String>, val timeoutMs: Long, val cb: HttpCallback) {
        var cancelled = false
    }

    val calls = ArrayList<Call>()
    var handler: (Call) -> Triple<Int, String?, String?>? = { Triple(200, """{"elements":[]}""", null) }

    /** > 0: báo header Retry-After (giây) trước mỗi kết quả. */
    var retryAfterS = 0L

    override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long, cb: HttpCallback): Cancellable {
        val c = Call(url, body, headers, timeoutMs, cb)
        calls.add(c)
        handler(c)?.let { (st, b, e) ->
            if (retryAfterS > 0) cb.onRetryAfter(retryAfterS)
            cb.onResult(st, b, e)
        }
        return Cancellable { c.cancelled = true }
    }
}

class FakeLocation : LocationEngine {
    var sink: LocationSink? = null
    var starts = 0
    var stops = 0
    val modes = ArrayList<LocationMode>()

    override fun start(sink: LocationSink) {
        this.sink = sink
        starts++
    }

    override fun stop() {
        sink = null
        stops++
    }

    override fun applyMode(mode: LocationMode) {
        modes.add(mode)
    }
}

class FakeFeedback : FeedbackPort {
    val log = ArrayList<String>()
    override fun vibrate(kind: String) {
        log.add("vibrate:$kind")
    }

    override fun vibratePattern(pattern: List<Long>) {
        log.add("pattern:$pattern")
    }

    override fun beep(kind: String) {
        log.add("beep:$kind")
    }
}

class FakeClips : ClipPlayerPort {
    val played = ArrayList<String>()
    override fun play(lang: String, pack: String, clipIds: List<String>, done: DoneCallback) {
        played.add("$lang/$pack:${clipIds.joinToString(",")}")
        done.done(true)
    }

    override fun stop() = Unit
}

class FakeResources(val files: Map<String, String> = emptyMap()) : ResourcePort {
    override fun readText(path: String): String? = files[path]
}

/** Bộ cổng giả + controller chạy trên dispatcher của [scope] (giờ ảo). */
@OptIn(ExperimentalCoroutinesApi::class)
class Harness(
    val scope: TestScope,
    val profile: RuntimeProfile = RuntimeProfile.PHONE,
    val kv: MemoryKV = MemoryKV(),
    debug: Boolean = true,
) {
    val clocks = FakeClocks({ scope.testScheduler.currentTime })
    val logger = FakeLogger()
    val files = FakeFiles(clocks)
    val http = FakeHttp()
    val location = FakeLocation()
    val feedback = FakeFeedback()
    val clips = FakeClips()
    val resources = FakeResources()
    val platform = Platform(kv, clocks, logger, files, http, location, feedback, clips, resources, "vi-VN", profile, debug)
    /** Scope của controller là backgroundScope của runTest: vòng tick 1 Hz bị huỷ khi test xong (không chờ). */
    val controller = AppController(platform, scope.backgroundScope.coroutineContext, EmptyCoroutineContext)

    /** Mẫu GPS thật qua LocationSink (giờ = wall hiện tại). */
    fun fix(lat: Double, lng: Double, acc: Double = 5.0, speed: Double = Double.NaN) {
        location.sink?.onFix(lat, lng, acc, clocks.wallMs(), Double.NaN, speed)
    }
}
