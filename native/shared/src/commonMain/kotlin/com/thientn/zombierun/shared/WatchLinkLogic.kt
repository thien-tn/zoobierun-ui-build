package com.thientn.zombierun.shared

import com.thientn.zombierun.core.KV
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.SessionEnd
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.WatchCommand
import com.thientn.zombierun.core.WatchEvent
import com.thientn.zombierun.core.WatchState
import com.thientn.zombierun.core.encode_run_record
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Kết quả áp dụng một gói trên đồng hồ ([WatchLinkLogic.onMessage]). */
enum class WatchLinkResult {
    /** Bỏ qua (cũ / trùng / phiên đã thôi / không liên quan). */
    IGNORED,

    /** Có trạng thái mới (đọc [WatchLinkLogic.state] / [WatchLinkLogic.phase]). */
    STATE,

    /** Có sự kiện một lần (đọc [WatchLinkLogic.lastEvent]): rung + câu ngắn. */
    EVENT,

    /** Phiên ghép vừa kết thúc (đọc [WatchLinkLogic.end]): hiện kết quả, dừng HKWorkoutSession. */
    ENDED,

    /** Điện thoại xác nhận một phiên solo (RunOutbox đã cập nhật). */
    RUN_ACK,
}

/**
 * Phía Apple Watch của Apple link (thuần, có test). Swift (WatchConnectivity adapter) gọi [onMessage] cho MỌI gói nhận
 * được (didReceiveMessage, didReceiveApplicationContext, didReceiveUserInfo) và [reconcile] mỗi lần WCSession kích hoạt
 * (với receivedApplicationContext). Chống bài học 1 của bản Wear OS (mất tin ENDED → thông báo treo mãi):
 * - thứ tự: theo (sid, seq); gói cũ hơn gói đã áp dụng bị bỏ; gói của phiên đã thôi (sid cũ) bị bỏ;
 * - ctx bền ("ctx", updateApplicationContext) luôn được đối chiếu khi kích hoạt lại;
 * - watchdog: đang ghép mà quá [watchdogMs] không nhận gói nào thì tự kết thúc UI ghép ([checkWatchdog]); hạn chót đặt
 *   lại ở MỖI gói nhận được (kể cả gói trùng / cũ), không chỉ khi trạng thái đổi.
 * Gọi trên main thread. Thời gian là Clocks.monotonicMs().
 */
class WatchLinkLogic(private val outbox: RunOutbox?, val watchdogMs: Long) {
    /** Swift: `WatchLinkLogic(outbox:)` với watchdog mặc định 2 phút. */
    constructor(outbox: RunOutbox?) : this(outbox, WATCHDOG_MS)

    var sid: String? = null
        private set
    var lastSeq: Long = -1
        private set

    /** WatchState mới nhất đã áp dụng (null = chưa có). */
    var state: WatchState? = null
        private set

    /** Pha mới nhất của phiên ghép (SessionPhase.id); null = chưa có. */
    var phase: String? = null
        private set

    /** Kết quả cuối (khi [phase] ended/idle sau một phiên đang chạy). */
    var end: SessionEnd? = null
        private set

    var lastEvent: WatchEvent? = null
        private set

    var lastRunAck: LinkMsg.RunAck? = null
        private set

    /** UI ghép đang hiện (phiên trên điện thoại đang ARMING/RUNNING/PAUSED). */
    var pairedActive: Boolean = false
        private set

    /** UI ghép đã tự kết thúc do watchdog (không nghe thấy điện thoại). */
    var timedOut: Boolean = false
        private set

    /** Hạn chót watchdog (monotonic ms); -1 = không chạy. Swift hẹn Timer tới đúng lúc này rồi gọi [checkWatchdog]. */
    var watchdogDeadlineMs: Long = -1
        private set

    private var sawActive = false
    private val retired = ArrayList<String>()
    private var lastHrMono = Long.MIN_VALUE
    private var lastHrBpm = 0

    /** Áp dụng một gói từ điện thoại. Mọi gói (kể cả không giải mã được / cũ) đều đặt lại watchdog khi đang ghép. */
    fun onMessage(json: String, nowMonoMs: Long): WatchLinkResult {
        if (pairedActive) watchdogDeadlineMs = nowMonoMs + watchdogMs
        return when (val m = LinkCodec.decode(json) ?: return WatchLinkResult.IGNORED) {
            is LinkMsg.State -> apply(m.sid, m.seq, m.state.ph, m.state, null, nowMonoMs)
            is LinkMsg.Context -> apply(m.sid, m.seq, m.phase, m.end?.s, m.end, nowMonoMs)
            is LinkMsg.Event -> {
                if (m.sid != sid || !pairedActive) {
                    WatchLinkResult.IGNORED
                } else {
                    lastEvent = m.event
                    WatchLinkResult.EVENT
                }
            }
            is LinkMsg.RunAck -> {
                lastRunAck = m
                outbox?.ack(m.id, m.status)
                WatchLinkResult.RUN_ACK
            }
            else -> WatchLinkResult.IGNORED
        }
    }

    /**
     * WCSession vừa kích hoạt (mở app / kết nối lại): đối chiếu với ctx bền mới nhất ([contextJson] = chuỗi trong
     * receivedApplicationContext, null nếu không có). Đang ghép mà điện thoại đã kết thúc → ENDED.
     */
    fun reconcile(contextJson: String?, nowMonoMs: Long): WatchLinkResult {
        if (contextJson == null) return WatchLinkResult.IGNORED
        return onMessage(contextJson, nowMonoMs)
    }

    /** true nếu watchdog vừa hết hạn: UI ghép kết thúc tại chỗ ([timedOut] = true, [pairedActive] = false). */
    fun checkWatchdog(nowMonoMs: Long): Boolean {
        if (!pairedActive || watchdogDeadlineMs < 0 || nowMonoMs < watchdogDeadlineMs) return false
        pairedActive = false
        timedOut = true
        watchdogDeadlineMs = -1
        return true
    }

    /** Người dùng rời màn hình kết quả / bắt đầu phiên solo: quên phiên ghép hiện tại (gói muộn của nó bị bỏ). */
    fun dismiss() {
        sid?.let { retire(it) }
        sid = null
        lastSeq = -1
        state = null
        phase = null
        end = null
        pairedActive = false
        timedOut = false
        sawActive = false
        watchdogDeadlineMs = -1
    }

    private fun apply(
        msgSid: String,
        seq: Long,
        ph: String,
        s: WatchState?,
        endMsg: SessionEnd?,
        nowMonoMs: Long,
    ): WatchLinkResult {
        if (msgSid in retired) return WatchLinkResult.IGNORED
        if (msgSid != sid) {
            sid?.let { retire(it) }
            sid = msgSid
            lastSeq = -1
            state = null
            phase = null
            end = null
            sawActive = false
            timedOut = false
        }
        if (seq <= lastSeq) return WatchLinkResult.IGNORED
        lastSeq = seq
        val active = ph == SessionPhase.ARMING.id || ph == SessionPhase.RUNNING.id || ph == SessionPhase.PAUSED.id
        if (active) {
            sawActive = true
            pairedActive = true
            timedOut = false
            watchdogDeadlineMs = nowMonoMs + watchdogMs
            phase = ph
            if (s != null) state = s
            return WatchLinkResult.STATE
        }
        // ENDED / IDLE: phiên ghép kết thúc (một lần ENDED; gói kết thúc trùng / IDLE sau đó chỉ là STATE).
        phase = ph
        pairedActive = false
        watchdogDeadlineMs = -1
        if (!sawActive) return WatchLinkResult.IGNORED // phiên chưa từng thấy chạy (ctx cũ lúc mở app): không bật UI
        val alreadyEnded = end != null
        if (s != null && (s.ph == SessionPhase.ENDED.id || state == null)) state = s
        if (endMsg != null && end?.s?.ph != SessionPhase.ENDED.id) end = endMsg
        if (end == null && s != null) end = SessionEnd(t = 0, s = s)
        return if (!alreadyEnded) WatchLinkResult.ENDED else WatchLinkResult.STATE
    }

    private fun retire(id: String) {
        if (id in retired) return
        retired.add(id)
        while (retired.size > MAX_RETIRED) retired.removeAt(0)
    }

    /** Gói "cmd" cho [cmd] (sendMessage; chỉ rung "OK" khi [isAckOk] của trả lời là true). */
    fun commandMessage(cmd: WatchCommand): String = LinkCodec.encode(LinkMsg.Command(cmd.id))

    /** Trả lời của điện thoại cho lệnh có phải "ok" không. */
    fun isAckOk(replyJson: String?): Boolean {
        val m = replyJson?.let { LinkCodec.decode(it) } as? LinkMsg.CommandAck ?: return false
        return m.result == LinkMsg.ACK_OK
    }

    /** Câu ngắn trong trả lời bị từ chối (vd. "Chưa đủ EXP"); null nếu không có. */
    fun ackMessage(replyJson: String?): String? = (replyJson?.let { LinkCodec.decode(it) } as? LinkMsg.CommandAck)?.msg

    /**
     * Gói "hr" như HeartRateThrottle của Wear OS: tối đa mỗi [HR_MIN_GAP_MS] và chỉ khi lệch ≥ [HR_MIN_DELTA_BPM] so với
     * lần gửi trước. Nhịp tim đứng yên vẫn gửi lại sau [HR_KEEPALIVE_MS] để điện thoại (bỏ giá trị sau 15 s) không ẩn
     * nhịp tim đang ổn định. null = chưa gửi.
     */
    fun heartRateMessage(bpm: Int, nowMonoMs: Long): String? {
        if (bpm <= 0) return null
        if (lastHrMono != Long.MIN_VALUE) {
            val gap = nowMonoMs - lastHrMono
            if (gap < HR_MIN_GAP_MS) return null
            if (kotlin.math.abs(bpm - lastHrBpm) < HR_MIN_DELTA_BPM && gap < HR_KEEPALIVE_MS) return null
        }
        lastHrMono = nowMonoMs
        lastHrBpm = bpm
        return LinkCodec.encode(LinkMsg.HeartRate(bpm))
    }

    /** Gói "wctx" (updateApplicationContext): đồng hồ đang / thôi chạy solo. */
    fun soloContextMessage(solo: Boolean, soloSid: String?): String = LinkCodec.encode(LinkMsg.WatchContext(solo, soloSid))

    companion object {
        /** Không nhận gói nào quá 2 phút khi đang ghép → kết thúc UI ghép. */
        const val WATCHDOG_MS = 120_000L
        const val HR_MIN_GAP_MS = 5_000L
        const val HR_MIN_DELTA_BPM = 2
        const val HR_KEEPALIVE_MS = 10_000L
        private const val MAX_RETIRED = 16
    }
}

/**
 * Hộp thư đi bền trên đồng hồ: mỗi phiên solo đã xong nằm đây (KV, sống qua khởi động lại) cho tới khi điện thoại gửi
 * "rack". Gửi bằng transferUserInfo (bền); khi kích hoạt lại thì gửi lại các gói chưa có trong
 * WCSession.outstandingUserInfoTransfers. Rack "quarantined" (điện thoại không đọc được): chuyển sang danh sách [kept]
 * (đồng hồ giữ một bản, không gửi lại). Gọi trên main thread.
 */
class RunOutbox(private val kv: KV) {
    private class Entry(val id: String, val recordJson: String, val at: Long)

    /** Thêm một phiên (bỏ qua nếu đã có cùng id). */
    fun add(rec: RunRecord, nowWallMs: Long) {
        addJson(rec.id, encode_run_record(rec).decodeToString(), nowWallMs)
    }

    /** Thêm RunRecord JSON có sẵn. */
    fun addJson(id: String, recordJson: String, nowWallMs: Long) {
        val list = read(KEY)
        if (list.any { it.id == id }) return
        list.add(Entry(id, recordJson, nowWallMs))
        while (list.size > MAX_PENDING) list.removeAt(0) // chỉ khi vượt trần (không xảy ra trong thực tế)
        write(KEY, list)
    }

    /** Id các phiên chờ xác nhận (cũ nhất trước). */
    fun pendingIds(): List<String> = read(KEY).map { it.id }

    val size: Int get() = read(KEY).size

    /** Gói "run" của phiên [id]; null nếu không còn chờ. */
    fun message(id: String): String? = read(KEY).firstOrNull { it.id == id }?.let { LinkCodec.encode(LinkMsg.Run(it.recordJson)) }

    /** Gói "run" của mọi phiên đang chờ (cũ nhất trước). */
    fun messages(): List<String> = read(KEY).map { LinkCodec.encode(LinkMsg.Run(it.recordJson)) }

    /**
     * Điện thoại đã xử lý phiên [id] ([status] = ImportStatus.id). Xoá khỏi hộp thư; "quarantined" → giữ bản trong [kept].
     * true nếu có xoá.
     */
    fun ack(id: String, status: String): Boolean {
        val list = read(KEY)
        val e = list.firstOrNull { it.id == id } ?: return false
        if (status == ImportStatus.QUARANTINED.id) {
            val kept = read(KEPT_KEY)
            if (kept.none { it.id == id }) kept.add(e)
            while (kept.size > MAX_KEPT) kept.removeAt(0)
            write(KEPT_KEY, kept)
        }
        list.remove(e)
        write(KEY, list)
        markAcked(id)
        return true
    }

    /**
     * Gửi bù như RunSync của Wear OS: đưa vào hộp thư các phiên trong [BACKFILL_MAX] phiên gần nhất của [history] (mới
     * nhất trước) mà điện thoại chưa xác nhận và chưa nằm trong hộp thư (vd. app bị tắt giữa lúc lưu lịch sử và lúc xếp
     * hàng gửi). Phiên điện thoại đã có sẽ được trả "duplicate" và ghi nhận, không gửi lại lần sau. Trả số phiên thêm.
     */
    fun backfill(history: List<RunRecord>, nowWallMs: Long): Int {
        val acked = ackedIds()
        val pending = pendingIds().toSet()
        var n = 0
        // Cũ nhất trước để thứ tự hộp thư giống thứ tự chạy.
        for (r in history.take(BACKFILL_MAX).reversed()) {
            if (r.id in acked || r.id in pending) continue
            add(r, nowWallMs)
            n++
        }
        return n
    }

    private fun ackedIds(): Set<String> = try {
        (kv.getItem(ACKED_KEY)?.let { Json.parseToJsonElement(it) } as? JsonArray)
            ?.mapNotNullTo(LinkedHashSet()) { (it as? JsonPrimitive)?.content } ?: emptySet()
    } catch (e: Exception) {
        emptySet()
    }

    private fun markAcked(id: String) {
        val ids = ArrayList(ackedIds())
        if (id in ids) return
        ids.add(id)
        while (ids.size > ACKED_KEEP) ids.removeAt(0)
        try {
            kv.setItem(ACKED_KEY, JsonArray(ids.map { JsonPrimitive(it) }).toString())
        } catch (e: Exception) {
            // KV đầy: lần sau phiên này có thể được gửi lại, điện thoại trả "duplicate"
        }
    }

    /** RunRecord JSON của các phiên điện thoại đã cách ly (đồng hồ giữ bản để không mất). */
    fun kept(): List<String> = read(KEPT_KEY).map { it.recordJson }

    private fun read(key: String): MutableList<Entry> = try {
        val raw = kv.getItem(key)
        if (raw == null) {
            ArrayList()
        } else {
            (Json.parseToJsonElement(raw) as? JsonArray)?.mapNotNullTo(ArrayList()) { el ->
                val o = el as? JsonObject ?: return@mapNotNullTo null
                val id = (o["id"] as? JsonPrimitive)?.content ?: return@mapNotNullTo null
                val rec = (o["rec"] as? JsonPrimitive)?.content ?: return@mapNotNullTo null
                Entry(id, rec, (o["at"] as? JsonPrimitive)?.longOrNull ?: 0L)
            } ?: ArrayList()
        }
    } catch (e: Exception) {
        ArrayList()
    }

    private fun write(key: String, list: List<Entry>) {
        val arr = JsonArray(
            list.map {
                JsonObject(
                    mapOf<String, JsonElement>(
                        "id" to JsonPrimitive(it.id),
                        "rec" to JsonPrimitive(it.recordJson),
                        "at" to JsonPrimitive(it.at),
                    ),
                )
            },
        )
        try {
            kv.setItem(key, arr.toString())
        } catch (e: Exception) {
            // KV đầy: giữ nguyên bản cũ (lần sau thử lại)
        }
    }

    companion object {
        const val KEY = "zr.watch.outbox.v1"
        const val KEPT_KEY = "zr.watch.outbox.kept.v1"
        const val MAX_PENDING = 200
        const val MAX_KEPT = 20
        const val ACKED_KEY = "zr.watch.outbox.acked.v1"
        const val ACKED_KEEP = 100
        const val BACKFILL_MAX = 20
    }
}
