// Trạng thái dùng chung trong tiến trình app đồng hồ: trạng thái mới nhất từ điện thoại (companion), trạng thái phiên
// độc lập trên đồng hồ (solo, do SoloRunService dựng từ RunRepository.view), sự kiện cuối, nhịp tim, dịch vụ có đang
// chạy không, UI có đang hiển thị không. Không lưu đĩa: mất tiến trình thì chờ STATE kế tiếp (phiên solo do core lưu).
package com.thientn.zombierun.wear

import android.os.SystemClock
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionEnd
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.WatchEvent
import com.thientn.zombierun.core.WatchState
import com.thientn.zombierun.core.should_apply_session_end
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thẻ toàn màn hình phủ màn hình chờ (chế độ Ghép):
 * WAIT_PHONE_* = đã bấm Bắt đầu ở chế độ Ghép, chờ người dùng bấm Bắt đầu trên điện thoại (đang mở / đã mở / tự mở);
 * NO_PHONE = chọn Ghép mà không thấy điện thoại → hỏi chạy độc lập lần này;
 * SUGGEST_PAIRED = đang chọn Độc lập mà điện thoại ở gần → khuyên dùng Ghép để tiết kiệm pin đồng hồ.
 */
enum class StartPrompt { WAIT_PHONE_OPENING, WAIT_PHONE_OPENED, WAIT_PHONE_MANUAL, NO_PHONE, SUGGEST_PAIRED }

/** Sự kiện kèm số thứ tự để UI phân biệt hai sự kiện giống nhau liên tiếp. */
data class WatchEventEntry(val seq: Long, val event: WatchEvent, val atElapsedMs: Long)

object WatchRepository {
    private val _state = MutableStateFlow<WatchState?>(null)

    /** Trạng thái mới nhất từ điện thoại; null = chưa có phiên nào kể từ khi tiến trình khởi động. */
    val state: StateFlow<WatchState?> = _state.asStateFlow()

    private val _lastEvent = MutableStateFlow<WatchEventEntry?>(null)
    val lastEvent: StateFlow<WatchEventEntry?> = _lastEvent.asStateFlow()

    private val _heartRate = MutableStateFlow<Int?>(null)

    /** Nhịp tim (bpm) đo trên đồng hồ khi WatchRunService chạy; null = chưa đo / không có quyền / tháo khỏi tay. */
    val heartRate: StateFlow<Int?> = _heartRate.asStateFlow()

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    private val _uiVisible = MutableStateFlow(false)

    /** MainActivity đang STARTED (theo dõi được: SoloRunService chọn chế độ GPS theo nó). */
    val uiVisibleFlow: StateFlow<Boolean> = _uiVisible.asStateFlow()

    /** MainActivity đang STARTED (được phép bật dịch vụ nền trước từ đây). */
    var uiVisible: Boolean
        get() = _uiVisible.value
        set(v) {
            _uiVisible.value = v
        }

    private val _prompt = MutableStateFlow<StartPrompt?>(null)

    /** Thẻ đang phủ màn hình chờ (chỉ hiện khi không có phiên nào đang diễn ra). */
    val prompt: StateFlow<StartPrompt?> = _prompt.asStateFlow()

    fun setPrompt(p: StartPrompt?) {
        _prompt.value = p
    }

    // --- Phiên độc lập trên đồng hồ ---
    private val _solo = MutableStateFlow<WatchState?>(null)

    /**
     * Phiên chạy trên chính đồng hồ (watch_state_from_view của RunRepository.view), null = không có. Giữ trạng thái
     * ENDED tới khi người dùng đóng màn hình kết quả.
     */
    val solo: StateFlow<WatchState?> = _solo.asStateFlow()

    /** Kết quả phiên solo vừa xong (WatchState không có trường kết quả). */
    @Volatile
    var soloResult: RunResult? = null
        private set

    private val _soloServiceRunning = MutableStateFlow(false)
    val soloServiceRunning: StateFlow<Boolean> = _soloServiceRunning.asStateFlow()

    fun setSolo(s: WatchState?, result: RunResult? = null) {
        soloResult = result
        _solo.value = s
    }

    fun setSoloServiceRunning(running: Boolean) {
        _soloServiceRunning.value = running
        if (!running && !_serviceRunning.value) _heartRate.value = null
    }

    /** Có phiên solo đang diễn ra (ARMING / RUNNING / PAUSED). */
    fun soloLive(): Boolean = isActivePhase(_solo.value?.ph)

    /** Nút điện thoại vừa gửi STATE: gửi lệnh / nhịp tim thẳng tới đó, khỏi tra CapabilityClient. */
    @Volatile
    var phoneNodeId: String? = null

    /** SystemClock.elapsedRealtime() lúc nhận STATE cuối (0 = chưa nhận). */
    @Volatile
    var lastStateAtMs: Long = 0L
        private set

    private var eventSeq = 0L

    /** Trạng thái kết thúc (ENDED / IDLE) cuối cùng đã áp dụng: bỏ qua DataItem /zr/session trùng. */
    private var lastEnded: WatchState? = null

    /** Giờ hệ thống lúc phiên điện thoại đang hiện chuyển sang ARMING/RUNNING/PAUSED (0 = chưa có). */
    private var activeSinceWallMs = 0L

    @Synchronized
    fun onState(s: WatchState, fromNode: String?) {
        if (fromNode != null) phoneNodeId = fromNode
        lastStateAtMs = SystemClock.elapsedRealtime()
        if (isActivePhase(s.ph) && !isActivePhase(_state.value?.ph)) activeSinceWallMs = System.currentTimeMillis()
        if (!isActivePhase(s.ph)) lastEnded = s
        _state.value = s
        // Điện thoại đã bắt đầu phiên (chế độ Ghép): bỏ thẻ "Bấm Bắt đầu trên điện thoại".
        if (isActivePhase(s.ph)) _prompt.value = null
    }

    /**
     * DataItem kết thúc phiên từ điện thoại (bền, tới cả khi tin STATE ENDED bị mất): áp dụng như một STATE nếu
     * should_apply_session_end cho phép. true = đã áp dụng (gọi tiếp RunController.onState để gỡ thông báo / hiện kết quả).
     */
    @Synchronized
    fun applySessionEnd(end: SessionEnd): Boolean {
        if (!should_apply_session_end(_state.value, activeSinceWallMs, lastEnded, end)) return false
        onState(end.s, null)
        return true
    }

    @Synchronized
    fun onEvent(e: WatchEvent) {
        eventSeq += 1
        _lastEvent.value = WatchEventEntry(eventSeq, e, SystemClock.elapsedRealtime())
    }

    fun setHeartRate(bpm: Int?) {
        _heartRate.value = bpm
    }

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
        if (!running && !_soloServiceRunning.value) _heartRate.value = null
    }

    /** Người dùng đóng màn hình kết quả: quay về màn hình chờ. */
    fun clearFinished() {
        _state.value?.let { s ->
            if (s.ph == SessionPhase.ENDED.id || s.ph == SessionPhase.IDLE.id) _state.value = null
        }
        _solo.value?.let { s ->
            if (s.ph == SessionPhase.ENDED.id || s.ph == SessionPhase.IDLE.id) setSolo(null)
        }
    }

    /** Chỉ cho test: quên trạng thái kết thúc đã áp dụng. */
    @Synchronized
    internal fun resetSessionEndForTest() {
        lastEnded = null
        activeSinceWallMs = 0L
    }

    /** Bỏ trạng thái phiên điện thoại (bản debug: DemoStates chuyển sang phiên solo). */
    fun clearPhoneState() {
        _state.value = null
    }

    /**
     * Trạng thái phiên điện thoại đang chạy mà không có STATE mới trong [maxAgeMs] (mất kết nối, điện thoại bị giết):
     * bỏ đi để màn hình chờ (bắt đầu phiên độc lập) hiện lại. Kết quả (ENDED) thì giữ tới khi người dùng đóng.
     */
    fun dropStalePhoneState(maxAgeMs: Long = PHONE_STATE_STALE_MS) {
        val s = _state.value ?: return
        if (!isActivePhase(s.ph)) return
        if (SystemClock.elapsedRealtime() - lastStateAtMs >= maxAgeMs) _state.value = null
    }
}

/** Điện thoại gửi STATE ít nhất mỗi 10 s khi có phiên: 2 phút không có gì = mất kết nối. */
const val PHONE_STATE_STALE_MS = 120_000L

/** ARMING / RUNNING / PAUSED: phiên đang diễn ra (trên điện thoại hoặc trên đồng hồ). */
fun isActivePhase(ph: String?): Boolean =
    ph == SessionPhase.RUNNING.id || ph == SessionPhase.PAUSED.id || ph == SessionPhase.ARMING.id
