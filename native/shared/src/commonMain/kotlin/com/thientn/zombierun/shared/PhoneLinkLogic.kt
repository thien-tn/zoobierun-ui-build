package com.thientn.zombierun.shared

import com.thientn.zombierun.core.ItemResult
import com.thientn.zombierun.core.SessionEnd
import com.thientn.zombierun.core.SessionEvent
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.ThreatLevel
import com.thientn.zombierun.core.WatchCommand
import com.thientn.zombierun.core.WatchEvent
import com.thientn.zombierun.core.WatchState
import com.thientn.zombierun.core.item_result_text
import com.thientn.zombierun.core.should_send_watch_state

/** Gói cần gửi sau một lần [PhoneLinkLogic.onState]: [st] qua sendMessage, [ctx] qua updateApplicationContext. */
class PhoneLinkOut(val st: String?, val ctx: String?)

/**
 * Phía iPhone của Apple link (thuần, có test). Swift (WatchConnectivity adapter) gọi:
 * - [onState] sau mỗi AppListener.onStateChanged với controller.watchState(): trả gói "st" (đã điều tiết bởi
 *   should_send_watch_state) và "ctx" (mỗi lần đổi pha, bền: updateApplicationContext, giao lại khi kết nối lại).
 * - [eventMessage] cho AppListener.onEvent (sendMessage best effort).
 * - [handleIncoming] cho mọi gói từ đồng hồ (sendMessage / userInfo / applicationContext): trả gói trả lời (ack của lệnh
 *   → replyHandler; rack của phiên → transferUserInfo) hoặc null.
 * - [currentContext] khi WCSession kích hoạt lại: đăng lại ctx mới nhất.
 *
 * sid = id phiên phía điện thoại (mới cho mỗi phiên); seq tăng dần, dùng chung cho "st" và "ctx" để đồng hồ sắp thứ tự
 * giữa hai kênh. Gọi trên main thread.
 */
class PhoneLinkLogic {
    /** Id phiên hiện tại / gần nhất; null nếu chưa có phiên nào. */
    var sid: String? = null
        private set

    /** seq cuối cùng đã cấp. */
    var seq: Long = 0
        private set

    /** Đồng hồ báo đang chạy solo (wctx): điện thoại nên cảnh báo trước khi bắt đầu phiên ghép. */
    var watchSolo: Boolean = false
        private set

    /** sid phiên solo của đồng hồ (nếu có). */
    var watchSoloSid: String? = null
        private set

    private var active = false
    private var sessionCounter = 0
    private var lastPhase: String? = null
    private var lastEnd: SessionEnd? = null
    private var lastSent: WatchState? = null
    private var lastSentMono = 0L
    private var lastCtx: String? = null

    /**
     * Trạng thái mới của điện thoại. [state] = AppController.watchState() (null = IDLE). [nowWallMs] = Clocks.wallMs()
     * (SessionEnd.t), [nowMonoMs] = Clocks.monotonicMs() (điều tiết).
     */
    fun onState(state: WatchState?, nowWallMs: Long, nowMonoMs: Long): PhoneLinkOut {
        val ph = state?.ph ?: SessionPhase.IDLE.id
        val isActive = ph == SessionPhase.ARMING.id || ph == SessionPhase.RUNNING.id || ph == SessionPhase.PAUSED.id
        if (isActive && !active) {
            // Phiên mới: sid mới, quên trạng thái đã gửi của phiên trước.
            active = true
            sessionCounter++
            sid = "p" + nowWallMs.toString(36) + "-" + sessionCounter
            lastEnd = null
            lastSent = null
            lastPhase = null
        }
        val id = sid ?: return PhoneLinkOut(null, null) // chưa từng có phiên: không gửi gì
        var ctx: String? = null
        if (ph != lastPhase && (isActive || lastPhase != null)) {
            val end: SessionEnd? = when {
                ph == SessionPhase.ENDED.id && state != null -> SessionEnd(t = nowWallMs, s = state).also { lastEnd = it }
                ph == SessionPhase.IDLE.id -> lastEnd ?: SessionEnd(t = nowWallMs, s = idleState(state)).also { lastEnd = it }
                else -> null
            }
            lastPhase = ph
            ctx = LinkCodec.encode(LinkMsg.Context(id, ++seq, ph, end))
            lastCtx = ctx
            if (!isActive) active = false
        }
        var st: String? = null
        if (state != null && should_send_watch_state(lastSent, state, lastSentMono, nowMonoMs)) {
            lastSent = state
            lastSentMono = nowMonoMs
            st = LinkCodec.encode(LinkMsg.State(id, ++seq, state))
        }
        return PhoneLinkOut(st, ctx)
    }

    /** Gói "ctx" mới nhất (đăng lại khi WCSession kích hoạt); null nếu chưa có. */
    fun currentContext(): String? = lastCtx

    /** Gói "ev" cho một WatchEvent của phiên hiện tại; null khi không có phiên. */
    fun eventMessage(e: WatchEvent): String? {
        val id = sid ?: return null
        if (!active) return null
        return LinkCodec.encode(LinkMsg.Event(id, e))
    }

    /** Như [eventMessage] nhưng từ SessionEvent (controller.watchEvent); null nếu sự kiện không cần báo đồng hồ. */
    fun sessionEventMessage(e: SessionEvent, controller: AppController): String? {
        val we = controller.watchEvent(e) ?: return null
        return eventMessage(we)
    }

    /**
     * Xử lý một gói từ đồng hồ. Trả gói trả lời:
     * - "cmd" → "ack" (ok / unsupported / rejected) cho replyHandler của sendMessage;
     * - "run" (kể cả gói không giải mã được) → AppController.importWatchRun rồi "rack" (transferUserInfo);
     * - "hr" → setHeartRate (25..250 bpm), "wctx" → [watchSolo]; trả null.
     */
    fun handleIncoming(json: String, controller: AppController): String? {
        val m = LinkCodec.decode(json)
        if (m == null) {
            // Không giải mã được: nếu trông như gói phiên chạy thì KHÔNG bỏ (cách ly + rack quarantined).
            if (LinkCodec.kindOf(json) == LinkMsg.KIND_RUN || LinkCodec.runIdOf(json) != null) return importRun(json, controller)
            return null
        }
        return when (m) {
            is LinkMsg.Command -> LinkCodec.encode(command(m.command, controller))
            is LinkMsg.HeartRate -> {
                if (m.bpm in HR_MIN..HR_MAX) controller.setHeartRate(m.bpm)
                null
            }
            is LinkMsg.Run -> importRun(json, controller)
            is LinkMsg.WatchContext -> {
                watchSolo = m.solo
                watchSoloSid = if (m.solo) m.sid else null
                null
            }
            else -> null
        }
    }

    private fun importRun(json: String, controller: AppController): String {
        val st = controller.importWatchRun(json)
        val id = LinkCodec.runIdOf(json) ?: ""
        return LinkCodec.encode(LinkMsg.RunAck(id, st.id))
    }

    /** Thực hiện lệnh đồng hồ trên controller. */
    fun command(id: String, controller: AppController): LinkMsg.CommandAck {
        val cmd = WatchCommand.from_id(id) ?: return LinkMsg.CommandAck(LinkMsg.ACK_UNSUPPORTED, null)
        val phase = controller.view?.phase ?: SessionPhase.IDLE
        val ok = when (cmd) {
            WatchCommand.PAUSE -> (phase == SessionPhase.RUNNING).also { if (it) controller.pause() }
            WatchCommand.RESUME -> (phase == SessionPhase.PAUSED).also { if (it) controller.resume() }
            WatchCommand.END -> (phase == SessionPhase.ARMING || phase == SessionPhase.RUNNING || phase == SessionPhase.PAUSED)
                .also { if (it) controller.finish() }
            else -> {
                val kind = cmd.item ?: return LinkMsg.CommandAck(LinkMsg.ACK_UNSUPPORTED, null)
                val r = controller.useItem(kind)
                if (r != ItemResult.OK) {
                    return LinkMsg.CommandAck(LinkMsg.ACK_REJECTED, item_result_text(r, controller.prefs.lang))
                }
                true
            }
        }
        return LinkMsg.CommandAck(if (ok) LinkMsg.ACK_OK else LinkMsg.ACK_REJECTED, null)
    }

    private fun idleState(prev: WatchState?): WatchState = WatchState(
        ph = SessionPhase.IDLE.id,
        el = prev?.el ?: 0,
        rem = 0,
        dist = prev?.dist ?: 0,
        th = ThreatLevel.NONE.id,
        lang = prev?.lang ?: lastSent?.lang ?: "vi",
    )

    companion object {
        const val HR_MIN = 25
        const val HR_MAX = 250
    }
}
