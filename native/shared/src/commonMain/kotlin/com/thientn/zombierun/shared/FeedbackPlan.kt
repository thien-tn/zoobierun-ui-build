// Tên file khác core/Feedback.kt để lớp tiện ích Objective-C không trùng tên (FeedbackPlanKt, không phải FeedbackKt_).
// Kế hoạch phản hồi (rung / bíp) cho một sự kiện phiên, port từ native/runtime RunFeedback.kt. Phần phát thật nằm ở
// FeedbackPort (Swift: UIImpactFeedbackGenerator / CoreHaptics / WKInterfaceDevice.play, AudioServices).
package com.thientn.zombierun.shared

import com.thientn.zombierun.core.AlertLevel
import com.thientn.zombierun.core.FEEDBACK_CONFIG
import com.thientn.zombierun.core.I18n
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.Prefs
import com.thientn.zombierun.core.Radar
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionEvent
import com.thientn.zombierun.core.SimEvent
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.core.WatchEvent
import com.thientn.zombierun.core.beep_interval_ms
import kotlin.math.ceil

/**
 * Mẫu rung (khoá của FEEDBACK_CONFIG.vibrate: warning | approach | danger | caught | survived) cho một sự kiện phiên
 * (on_session_event của map_ui.ts); null = không rung. Dùng chung cho rung trên điện thoại và WatchEvent gửi đồng hồ.
 */
fun vibrationKind(e: SessionEvent): String? = when (e) {
    is SessionEvent.Sim -> when (val s = e.event) {
        is SimEvent.IntersectionWarning -> "warning"
        is SimEvent.ZombieNear -> if (s.level == AlertLevel.DANGER) "danger" else "approach"
        is SimEvent.SpeedUp -> "danger"
        else -> null
    }
    is SessionEvent.RunEnd -> when (e.result) {
        RunResult.SURVIVED -> "survived"
        RunResult.CAUGHT -> "caught"
        RunResult.ABORTED -> "warning"
    }
    is SessionEvent.LocationLost -> "warning" // mất quyền vị trí: đã tự tạm dừng, cần người dùng xử lý
    else -> null
}

/**
 * Rung cho sự kiện phần thưởng, dạng [bật, tắt, bật...] ms; null = không rung. Ngắn để không lẫn với cảnh báo zombie:
 * exp_gained một nhịp 18 ms; item_used: FREEZE hai nhịp nhẹ, DECOY ba nhịp nhanh, SMITE một nhịp gọn, BOMB nổ dài.
 */
fun rewardVibration(e: SessionEvent): List<Long>? = when (e) {
    is SessionEvent.ExpGained -> listOf(18L)
    is SessionEvent.ItemUsed -> when (e.kind) {
        ItemKind.FREEZE -> listOf(40L, 60L, 40L)
        ItemKind.DECOY -> listOf(25L, 45L, 25L, 45L, 25L)
        ItemKind.SMITE -> listOf(90L)
        ItemKind.BOMB -> listOf(60L, 50L, 320L)
    }
    else -> null
}

/**
 * WatchEvent gửi đồng hồ cho một sự kiện phiên (như WearBridge của Android): t = [vibrationKind], msg = câu ngắn đã dịch
 * theo [i18n]. null = sự kiện không cần báo đồng hồ.
 */
fun watchEventFor(e: SessionEvent, i18n: I18n): WatchEvent? {
    val kind = vibrationKind(e) ?: return null
    val msg = when (e) {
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
    return WatchEvent(t = kind, msg = msg)
}

/**
 * Lớp phát phản hồi của AppController: lọc theo prefs.vibrate / prefs.beep rồi gọi [FeedbackPort]; nhịp radar Geiger
 * (core Radar). Gọi trên main thread.
 */
internal class FeedbackPlanner(
    private val port: FeedbackPort,
    private val profile: RuntimeProfile,
    private val prefs: () -> Prefs,
) {
    private val radar = Radar()

    /** false = không phát gì (đang dựng cảnh demo). */
    var enabled = true

    fun onEvent(e: SessionEvent) {
        val kind = vibrationKind(e)
        if (kind != null) vibrate(kind) else rewardVibration(e)?.let { vibratePattern(it) }
    }

    fun vibrate(kind: String) {
        if (!enabled || !prefs().vibrate) return
        port.vibrate(kind)
    }

    fun vibratePattern(pattern: List<Long>) {
        if (!enabled || !prefs().vibrate || pattern.isEmpty()) return
        port.vibratePattern(pattern)
    }

    /** Bíp đếm ngược ("count" mỗi số, "go" khi "Chạy!"). */
    fun countdownBeep(go: Boolean) {
        // Đồng hồ không bíp (Wear OS: feedback.sounds = false), chỉ rung mỗi số đếm.
        if (!enabled || !prefs().beep || profile.isWatch) return
        port.beep(if (go) "go" else "count")
    }

    /** Radar có đầu ra không (bíp trên điện thoại / nhịp rung trên đồng hồ, theo prefs)? false → khỏi hẹn vòng lặp radar. */
    fun radarWanted(): Boolean = enabled && (if (profile.radarHaptic) prefs().vibrate else prefs().beep)

    /** Bíp radar khi tới lúc theo nhịp Geiger của core. suppress = giọng đang đọc. */
    fun radarTick(nowMs: Long, nearestM: Double?, suppress: Boolean) {
        radar.radar_tick(nowMs, nearestM, suppress) ?: return
        if (!enabled) return
        if (profile.radarHaptic) {
            if (prefs().vibrate) port.vibratePattern(RuntimeProfile.RADAR_HAPTIC)
        } else if (prefs().beep) {
            port.beep("radar")
        }
    }

    /**
     * Chờ bao lâu tới lần gọi [radarTick] sau: đúng tới tiếng bíp kế tiếp (tối đa beepFarMs); khi giọng đang đọc thì
     * hỏi lại mỗi [RADAR_SPEAKING_POLL_MS]. Người gọi hẹn lại mỗi khi khoảng cách đổi (mỗi SessionView).
     */
    fun nextRadarDelayMs(nowMs: Long, nearestM: Double?, suppressed: Boolean): Long {
        val iv = beep_interval_ms(nearestM) ?: return FEEDBACK_CONFIG.beepFarMs.toLong()
        if (suppressed) return RADAR_SPEAKING_POLL_MS
        val due = radar.lastBeepAt + ceil(iv).toLong() - nowMs
        return due.coerceIn(RADAR_MIN_DUE_MS, FEEDBACK_CONFIG.beepFarMs.toLong())
    }

    private companion object {
        const val RADAR_MIN_DUE_MS = 20L
        const val RADAR_SPEAKING_POLL_MS = 250L
    }
}
