package com.thientn.zombierun.wear

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.thientn.zombierun.core.AlertLevel
import com.thientn.zombierun.core.ItemResult
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionEnd
import com.thientn.zombierun.core.SessionEvent
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.SessionView
import com.thientn.zombierun.core.SimEvent
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.core.ThreatLevel
import com.thientn.zombierun.core.WatchCommand
import com.thientn.zombierun.core.WatchEvent
import com.thientn.zombierun.core.WatchState
import com.thientn.zombierun.core.WearPaths
import com.thientn.zombierun.core.encode_session_end
import com.thientn.zombierun.core.encode_watch_event
import com.thientn.zombierun.core.encode_watch_state
import com.thientn.zombierun.core.item_result_text
import com.thientn.zombierun.core.should_send_watch_state
import com.thientn.zombierun.core.watch_state_from_view
import com.thientn.zombierun.run.RunRepository
import com.thientn.zombierun.run.vibrationKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Cầu nối điện thoại -> đồng hồ Wear OS (Data Layer MessageClient). Chỉ sống trong một phiên chạy: RunService gọi
 * [start] khi phiên bắt đầu / khôi phục và [stop] khi phiên xong hoặc dịch vụ bị huỷ. Không có WearableListenerService
 * thường trực, không polling:
 * - tìm đồng hồ một lần khi [start] (CapabilityClient.getCapability, FILTER_REACHABLE) rồi nghe thay đổi (addListener),
 * - [onView] (mỗi SessionView) gửi WatchState tới từng đồng hồ chỉ khi should_send_watch_state cho phép; không có đồng hồ
 *   nào thì không dựng WatchState,
 * - sự kiện phiên (RunRepository.events) có mẫu rung -> WatchEvent,
 * - nhận CMD (pause/resume/end/use:<vật phẩm> -> [onCommand], cùng đường với nút thông báo; dùng vật phẩm thất bại thì
 *   trả WatchEvent "warning" kèm lý do) và HR (RunRepository.setHeartRate).
 * Máy không có Wear API / Play Services: mọi lỗi được bắt và ghi log, cầu nối tự tắt, không crash.
 * Mọi hàm và callback chạy trên main thread (listener của Wearable mặc định gọi trên main looper).
 */
class WearBridge(
    context: Context,
    private val scope: CoroutineScope,
    /** Trả ItemResult khi lệnh là dùng vật phẩm (thất bại → WatchEvent "warning" kèm lý do), null với lệnh khác. */
    private val onCommand: (WatchCommand) -> ItemResult?,
) {
    private val app = context.applicationContext
    private var messageClient: MessageClient? = null
    private var capabilityClient: CapabilityClient? = null
    private var started = false

    /** Id các đồng hồ đang kết nối có cài app (capability zombierun_watch). */
    private var nodes: Set<String> = emptySet()
    private var lastState: WatchState? = null
    private var lastSentMs = 0L
    private var discoverJob: Job? = null

    /** Phiên này đã thấy đồng hồ (có thể đang mất kết nối) / đã ghi DataItem kết thúc phiên. */
    private var hadWatch = false
    private var endPublished = false
    private var sawActive = false
    private var eventsJob: Job? = null

    /** Xoá số nhịp tim khi đồng hồ ngừng gửi quá [HR_TTL_MS] (mất kết nối, tháo đồng hồ): không hiện số cũ mãi. */
    private var hrExpireJob: Job? = null

    private val messageListener = MessageClient.OnMessageReceivedListener { ev -> onMessage(ev) }
    private val capabilityListener = CapabilityClient.OnCapabilityChangedListener { info -> onNodes(info) }

    fun start() {
        if (started) return
        started = true
        lastState = null
        lastSentMs = 0L
        hadWatch = false
        endPublished = false
        sawActive = false
        val mc: MessageClient
        val cc: CapabilityClient
        try {
            mc = Wearable.getMessageClient(app)
            cc = Wearable.getCapabilityClient(app)
            mc.addListener(messageListener).addOnFailureListener { e -> unavailable("MessageClient.addListener", e) }
            cc.addListener(capabilityListener, WearPaths.CAPABILITY_WATCH)
                .addOnFailureListener { e -> unavailable("CapabilityClient.addListener", e) }
        } catch (e: RuntimeException) {
            unavailable("Wearable clients", e)
            return
        }
        messageClient = mc
        capabilityClient = cc
        discoverJob = scope.launch {
            try {
                val info = cc.getCapability(WearPaths.CAPABILITY_WATCH, CapabilityClient.FILTER_REACHABLE).await()
                onNodes(info)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // ApiException(API_UNAVAILABLE) khi máy không có Wear OS app / Play Services.
                unavailable("getCapability", e)
            }
        }
        eventsJob = scope.launch {
            RunRepository.events.collect { e -> onEvent(e) }
        }
    }

    fun stop() {
        if (!started) return
        started = false
        discoverJob?.cancel()
        discoverJob = null
        eventsJob?.cancel()
        eventsJob = null
        hrExpireJob?.cancel()
        hrExpireJob = null
        val mc = messageClient
        val cc = capabilityClient
        messageClient = null
        capabilityClient = null
        nodes = emptySet()
        lastState = null
        try {
            mc?.removeListener(messageListener)
            cc?.removeListener(capabilityListener, WearPaths.CAPABILITY_WATCH)
        } catch (e: RuntimeException) {
            Log.w(TAG, "removeListener", e)
        }
        RunRepository.setHeartRate(null)
    }

    /** Mỗi SessionView của phiên (gồm cả ENDED / IDLE cuối cùng để đồng hồ hiện kết quả và tự dừng). */
    fun onView(v: SessionView) {
        // Kết thúc phiên: ghi thêm DataItem bền /zr/session (kể cả khi đồng hồ đang mất kết nối) để đồng hồ chắc chắn
        // gỡ thông báo "đang chạy" và hiện kết quả khi tin STATE ENDED bên dưới bị mất.
        // IDLE sau một pha đang diễn ra = phiên bị huỷ (chờ GPS bị huỷ): cũng là kết thúc với đồng hồ.
        if (v.phase == SessionPhase.ARMING || v.phase == SessionPhase.RUNNING || v.phase == SessionPhase.PAUSED) sawActive = true
        val over = v.phase == SessionPhase.ENDED || (v.phase == SessionPhase.IDLE && sawActive)
        if (started && hadWatch && !endPublished && over) publishEnd(v)
        // Không có đồng hồ (đa số máy): không dựng WatchState (haversine + sắp xếp mọi zombie mỗi SessionView). Đồng hồ
        // kết nối sau sẽ nhận trạng thái dựng từ view hiện tại (onNodes).
        if (!started || messageClient == null || nodes.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        if (tooSoon(v, now)) return
        val next = watch_state_from_view(v, RunRepository.prefs.value.lang)
        if (!should_send_watch_state(lastState, next, lastSentMs, now)) return
        lastState = next
        lastSentMs = now
        val bytes = encode_watch_state(next)
        for (id in nodes) send(id, WearPaths.STATE, bytes)
    }

    private fun publishEnd(v: SessionView) {
        endPublished = true
        val s = watch_state_from_view(v, RunRepository.prefs.value.lang)
        val bytes = encode_session_end(SessionEnd(t = System.currentTimeMillis(), s = s))
        try {
            val req = PutDataRequest.create(WearPaths.SESSION).setData(bytes).setUrgent()
            // Không chờ: Play Services giữ và đồng bộ DataItem kể cả khi RunService dừng ngay sau đó.
            Wearable.getDataClient(app).putDataItem(req).addOnFailureListener { e -> Log.d(TAG, "putDataItem session thất bại", e) }
        } catch (e: RuntimeException) {
            Log.w(TAG, "putDataItem session", e)
        }
    }

    /**
     * Lọc rẻ trước khi dựng WatchState: pha và mức nguy hiểm không đổi và chưa hết khoảng tối thiểu của
     * should_send_watch_state (core WearProtocol: 10 s tạm dừng, 1 s APPROACH/DANGER, 3 s còn lại; trạng thái y hệt thì
     * 10 s, luôn ≥ các mức này) → chắc chắn không gửi. Phải khớp với core: nếu core rút ngắn khoảng gửi thì sửa ở đây.
     */
    private fun tooSoon(v: SessionView, now: Long): Boolean {
        val prev = lastState ?: return false
        if (prev.ph != v.phase.id || prev.th != v.threat.id) return false
        // Vật phẩm dùng được đổi / vừa được EXP: should_send_watch_state gửi ngay.
        if ((prev.rx ?: 0) != v.rewards.runExp) return false
        if (prev.us.size != v.rewards.usable.size || prev.us.any { id -> v.rewards.usable.none { it.id == id } }) return false
        val minGap = when {
            v.phase == SessionPhase.PAUSED -> 10_000L
            v.threat == ThreatLevel.APPROACH || v.threat == ThreatLevel.DANGER -> 1_000L
            else -> 3_000L
        }
        return now - lastSentMs < minGap
    }

    private fun onEvent(e: SessionEvent) {
        if (nodes.isEmpty()) return
        val kind = vibrationKind(e) ?: return
        val bytes = encode_watch_event(WatchEvent(t = kind, msg = eventMessage(e)))
        for (id in nodes) send(id, WearPaths.EVENT, bytes)
    }

    /** Câu ngắn đã dịch (core I18n theo prefs.lang) cho sự kiện, hoặc null nếu không có chuỗi phù hợp. */
    private fun eventMessage(e: SessionEvent): String? {
        val i18n = RunRepository.i18n
        return when (e) {
            is SessionEvent.Sim -> when (val s = e.event) {
                is SimEvent.IntersectionWarning -> i18n.t(StrKey.threatWarning, mapOf("n" to 1))
                is SimEvent.ZombieNear -> i18n.t(if (s.level == AlertLevel.DANGER) StrKey.threatDanger else StrKey.threatApproach)
                is SimEvent.SpeedUp -> i18n.t(StrKey.threatDanger)
                else -> null
            }
            is SessionEvent.RunEnd -> i18n.t(
                when (e.result) {
                    RunResult.SURVIVED -> StrKey.resultSurvived
                    RunResult.CAUGHT -> StrKey.resultCaught
                    RunResult.ABORTED -> StrKey.resultAborted
                },
            )
            else -> null
        }
    }

    private fun onNodes(info: CapabilityInfo) {
        if (!started) return
        // Chỉ đồng hồ nối trực tiếp (Bluetooth): nút chỉ tới được qua cloud / Wi-Fi không nhận STATE / EVENT.
        val fresh = info.nodes.filter { it.isNearby }.map { it.id }.toSet()
        val added = fresh - nodes
        nodes = fresh
        if (fresh.isNotEmpty()) hadWatch = true
        Log.d(TAG, "Đồng hồ: ${fresh.size}")
        // Đồng hồ mới kết nối giữa phiên: gửi ngay trạng thái hiện tại thay vì chờ lần gửi kế tiếp.
        if (added.isEmpty()) return
        val v = RunRepository.view.value ?: return
        val s = watch_state_from_view(v, RunRepository.prefs.value.lang)
        lastState = s
        lastSentMs = SystemClock.elapsedRealtime()
        val bytes = encode_watch_state(s)
        for (id in added) send(id, WearPaths.STATE, bytes)
    }

    private fun onMessage(ev: MessageEvent) {
        if (!started) return
        when (ev.path) {
            WearPaths.CMD -> {
                val cmd = WatchCommand.from_id(ev.data.decodeToString().trim()) ?: return
                Log.i(TAG, "Lệnh từ đồng hồ: ${cmd.id}")
                val r = onCommand(cmd) ?: return
                val msg = item_result_text(r, RunRepository.prefs.value.lang) ?: return
                // Chỉ trả lời đồng hồ đã gửi lệnh; câu ngắn hiện ở đáy màn hình đồng hồ, rung "warning".
                send(ev.sourceNodeId, WearPaths.EVENT, encode_watch_event(WatchEvent(t = "warning", msg = msg)))
            }
            WearPaths.HR -> {
                val bpm = ev.data.decodeToString().trim().toIntOrNull() ?: return
                if (bpm !in HR_MIN..HR_MAX) return
                RunRepository.setHeartRate(bpm)
                hrExpireJob?.cancel()
                hrExpireJob = scope.launch {
                    delay(HR_TTL_MS)
                    RunRepository.setHeartRate(null)
                }
            }
        }
    }

    private fun send(nodeId: String, path: String, data: ByteArray) {
        val mc = messageClient ?: return
        try {
            // Không chờ kết quả: tin đã gửi vẫn đi tiếp kể cả khi stop() ngay sau đó (trạng thái ENDED cuối cùng).
            mc.sendMessage(nodeId, path, data).addOnFailureListener { e -> Log.d(TAG, "sendMessage $path thất bại", e) }
        } catch (e: RuntimeException) {
            Log.w(TAG, "sendMessage $path", e)
        }
    }

    /** Wear API không dùng được trên máy này: ghi log một lần và tắt cầu nối cho phiên này. */
    private fun unavailable(where: String, e: Exception) {
        Log.i(TAG, "Wearable API không khả dụng ($where): ${e.message}")
        stop()
    }

    private companion object {
        const val TAG = "WearBridge"
        const val HR_MIN = 25
        const val HR_MAX = 250

        /** Đồng hồ gửi lại ít nhất mỗi 10 s (HeartRateThrottle.keepAliveMs): quá 25 s (lỡ hai lần) coi như mất nhịp tim. */
        const val HR_TTL_MS = 25_000L
    }
}
