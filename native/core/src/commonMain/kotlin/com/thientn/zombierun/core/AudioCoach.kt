// W3: hàng đợi giọng nói theo độ ưu tiên, có cooldown/dedupe/preempt. Port 1:1 từ src/audio_coach.ts
// (chỉ phần hàng đợi; backend speechSynthesis của trình duyệt thay bằng SpeechBackend do app cài, ví dụ ExoPlayer phát clip).
// Thời gian tường minh: đồng hồ `now` và `Scheduler` (thay setTimeout) được tiêm vào, để test chạy từng bước.
@file:Suppress("FunctionName", "FunctionNaming")

package com.thientn.zombierun.core

/** Một câu cần đọc. Coach gán onend/onerror; backend PHẢI gọi đúng một trong hai khi đọc xong/lỗi. */
class SpeechUtteranceLike(
    val text: String,
    var lang: String = "",
    var rate: Double = 0.0,
    var onend: (() -> Unit)? = null,
    var onerror: (() -> Unit)? = null,
)

/**
 * Hợp đồng giống SpeechBackend của TS. speak có thể ném lỗi (coach ghi alert_error rồi đọc câu kế).
 * Gọi onend/onerror sau cancel là an toàn: callback của câu đã hủy bị bỏ qua.
 */
interface SpeechBackend {
    fun speak(u: SpeechUtteranceLike)
    fun cancel()
    fun makeUtterance(text: String): SpeechUtteranceLike
}

fun interface Cancellable {
    fun cancel()
}

/** Thay setTimeout/clearTimeout. Android: Handler.postDelayed hoặc coroutine; test: ManualScheduler. */
fun interface Scheduler {
    fun schedule(delayMs: Long, action: () -> Unit): Cancellable
}

/**
 * Scheduler thủ công có đồng hồ riêng (như vi.useFakeTimers): advance_by/advance_to chạy các hẹn giờ đến hạn
 * theo thời điểm, cùng thời điểm thì theo thứ tự đăng ký. Dùng `now` của nó làm đồng hồ cho AudioCoach.
 */
class ManualScheduler(startMs: Long = 0) : Scheduler {
    var now: Long = startMs
        private set
    private var nextId = 1L
    private val timers = mutableListOf<Triple<Long, Long, () -> Unit>>() // (due, id, action)

    override fun schedule(delayMs: Long, action: () -> Unit): Cancellable {
        val id = nextId++
        timers.add(Triple(now + delayMs, id, action))
        return Cancellable { timers.removeAll { it.second == id } }
    }

    fun advance_to(targetMs: Long) {
        while (true) {
            val best = timers.filter { it.first <= targetMs }.minWithOrNull(compareBy({ it.first }, { it.second })) ?: break
            timers.remove(best)
            now = best.first
            best.third()
        }
        if (targetMs > now) now = targetMs
    }

    fun advance_by(ms: Long) = advance_to(now + ms)

    val pending: Int get() = timers.size
}

/** Sự kiện log của coach (onLog trong TS). Trường không dùng thì null. */
data class AlertLog(
    val ev: String,
    val priority: Int? = null,
    val key: String? = null,
    val reason: String? = null,
    val dropped: String? = null,
    val by: String? = null,
    val error: String? = null,
)

data class SpeakingInfo(val priority: Int, val message: String)

data class QueuedAlert(val priority: Int, val message: String, val key: String)

data class AudioState(val speaking: SpeakingInfo?, val queue: List<QueuedAlert>)

// Ước lượng thời lượng đọc: ~120 ms/ký tự (tiếng Việt ~ 8 ký tự/giây ở rate 1) cộng 2 s đệm khởi động.
const val WATCHDOG_MS_PER_CHAR = 120L
const val WATCHDOG_BASE_MS = 2000L
const val PREEMPT_MIN_PRIORITY = 3

/** Thay cho singleton module audio_coach.ts: mỗi phiên chạy dùng một instance. */
class AudioCoach(
    private val scheduler: Scheduler,
    private val config: AudioConfig = AUDIO_CONFIG,
) {
    private class Item(var priority: Int, var message: String, val key: String)

    private var backend: SpeechBackend? = null
    private var now: () -> Long = { 0L }
    private var log: (AlertLog) -> Unit = {}
    private var muted = false
    private var queue = mutableListOf<Item>()
    private var speaking: Item? = null
    private var token = 0 // vô hiệu hóa callback của utterance đã bị hủy
    private var watchdog: Cancellable? = null
    private var accepted = mutableMapOf<String, Long>()

    private fun emit(e: AlertLog) {
        try {
            log(e)
        } catch (_: Throwable) {
            // log lỗi không được làm hỏng hàng đợi
        }
    }

    private fun clear_watchdog() {
        watchdog?.cancel()
        watchdog = null
    }

    /** backend = null: mọi cảnh báo bị từ chối (no_backend), như khi trình duyệt không có speechSynthesis. */
    fun init_audio(backend: SpeechBackend?, now: () -> Long, onLog: (AlertLog) -> Unit = {}) {
        clear_watchdog()
        token++
        this.backend = backend
        this.now = now
        log = onLog
        muted = false
        queue = mutableListOf()
        speaking = null
        accepted = mutableMapOf()
    }

    private fun speak_item(item: Item) {
        val b = backend ?: return
        val my = ++token
        speaking = item
        val done = {
            if (my == token) {
                clear_watchdog()
                speaking = null
                pump()
            }
        }
        try {
            val u = b.makeUtterance(item.message)
            if (u.lang.isEmpty()) u.lang = config.lang
            if (u.rate == 0.0 || u.rate.isNaN()) u.rate = config.rate // backend có thể đặt tốc độ người dùng chọn
            u.onend = done
            u.onerror = done
            watchdog = scheduler.schedule(WATCHDOG_BASE_MS + WATCHDOG_MS_PER_CHAR * item.message.length) {
                emit(AlertLog("alert_watchdog", priority = item.priority, key = item.key))
                done()
            }
            emit(AlertLog("alert_spoken", priority = item.priority, key = item.key))
            b.speak(u)
        } catch (err: Throwable) {
            emit(AlertLog("alert_error", key = item.key, error = err.toString()))
            done()
        }
    }

    private fun pump() {
        if (speaking != null || muted || backend == null) return
        if (queue.isNotEmpty()) speak_item(queue.removeAt(0))
    }

    fun enqueue_alert(priority: Int, message: String, key: String = message): Boolean {
        val b = backend
        if (muted || b == null) {
            emit(AlertLog("alert_rejected", priority = priority, key = key, reason = if (muted) "muted" else "no_backend"))
            return false
        }
        val last = accepted[key]
        val cd = config.cooldownMs[priority]
        if (last != null && cd != null && now() - last < cd) {
            emit(AlertLog("alert_rejected", priority = priority, key = key, reason = "cooldown"))
            return false
        }

        val existing = queue.find { it.key == key }
        if (existing != null) {
            existing.message = message
            if (priority > existing.priority) {
                queue.remove(existing)
                existing.priority = priority
                insert(existing)
            }
            accepted[key] = now()
            emit(AlertLog("alert_deduped", priority = existing.priority, key = key))
            return true
        }

        val item = Item(priority, message, key)

        val cur = speaking
        if (cur != null && priority > cur.priority && priority >= PREEMPT_MIN_PRIORITY) {
            token++ // callback của utterance bị hủy không được tiến hàng đợi
            clear_watchdog()
            speaking = null
            try {
                b.cancel()
            } catch (_: Throwable) {
                // bỏ qua
            }
            emit(AlertLog("alert_preempted", dropped = cur.key, by = key))
            accepted[key] = now()
            speak_item(item)
            return true
        }

        if (queue.size >= config.maxQueue) {
            var idx = 0
            for (i in 1 until queue.size) if (queue[i].priority <= queue[idx].priority) idx = i
            // queue giữ thứ tự priority giảm dần, FIFO: phần tử cuối nhóm thấp nhất là mới nhất => cần cũ nhất
            val lowest = queue[idx].priority
            idx = queue.indexOfFirst { it.priority == lowest }
            if (priority < lowest) {
                emit(AlertLog("alert_rejected", priority = priority, key = key, reason = "queue_full"))
                return false
            }
            val drop = queue.removeAt(idx)
            emit(AlertLog("alert_dropped", priority = drop.priority, key = drop.key))
        }

        insert(item)
        accepted[key] = now()
        emit(AlertLog("alert_queued", priority = priority, key = key))
        pump()
        return true
    }

    private fun insert(item: Item) {
        var i = queue.size
        while (i > 0 && queue[i - 1].priority < item.priority) i--
        queue.add(i, item)
    }

    fun set_muted(m: Boolean) {
        muted = m
        if (m) flush_alerts()
    }

    fun flush_alerts() {
        val was = speaking
        token++
        clear_watchdog()
        queue = mutableListOf()
        speaking = null
        val b = backend
        if (was != null && b != null) {
            try {
                b.cancel()
            } catch (_: Throwable) {
                // bỏ qua
            }
        }
    }

    fun get_audio_state(): AudioState = AudioState(
        speaking = speaking?.let { SpeakingInfo(it.priority, it.message) },
        queue = queue.map { QueuedAlert(it.priority, it.message, it.key) },
    )

    /** Đang đọc? (để radar_tick tạm tắt bíp). */
    val is_speaking: Boolean get() = speaking != null
}
