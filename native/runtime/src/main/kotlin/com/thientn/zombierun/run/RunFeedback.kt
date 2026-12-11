package com.thientn.zombierun.run

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.thientn.zombierun.core.FEEDBACK_CONFIG
import com.thientn.zombierun.core.Prefs
import com.thientn.zombierun.core.AlertLevel
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.Radar
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionEvent
import com.thientn.zombierun.core.SimEvent
import com.thientn.zombierun.core.beep_interval_ms
import com.thientn.zombierun.core.vibration_pattern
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
 * Rung cho sự kiện phần thưởng (không có trong FEEDBACK_CONFIG.vibrate của core), dạng Vibration API của web
 * [bật, tắt, bật...] ms; null = không rung. Ngắn để không lẫn với cảnh báo zombie (warning/approach/danger):
 * - exp_gained: một nhịp "tick" 18 ms (mỗi 100 m, đủ nhận ra mà không gây chú ý).
 * - item_used: mỗi vật phẩm một kiểu: FREEZE hai nhịp nhẹ, DECOY ba nhịp nhanh, SMITE một nhịp gọn, BOMB nổ dài.
 */
fun rewardVibration(e: SessionEvent): LongArray? = when (e) {
    is SessionEvent.ExpGained -> longArrayOf(18)
    is SessionEvent.ItemUsed -> when (e.kind) {
        ItemKind.FREEZE -> longArrayOf(40, 60, 40)
        ItemKind.DECOY -> longArrayOf(25, 45, 25, 45, 25)
        ItemKind.SMITE -> longArrayOf(90)
        ItemKind.BOMB -> longArrayOf(60, 50, 320)
    }
    else -> null
}

/**
 * Phần phát của src/feedback.ts: bíp radar (core Radar.radar_tick → ToneGenerator) và rung (core vibration_pattern →
 * Vibrator). Tôn trọng prefs.beep / prefs.vibrate. Gọi trên main thread. ToneGenerator dùng STREAM_MUSIC để trộn với
 * nhạc đang nghe.
 */
class RunFeedback(context: Context, private val prefs: () -> Prefs) {
    private val radar = Radar()
    private var tone: ToneGenerator? = null
    private var toneFailed = false

    /**
     * false = không phát tiếng bíp nào (radar, đếm ngược); rung vẫn chạy. Điện thoại giữ true. Đồng hồ (wearApp) đặt
     * false: bíp Geiger thành nhịp rung ngắn do app đồng hồ tự hẹn (pin + yên tĩnh).
     */
    @Volatile
    var sounds: Boolean = true

    private val vibrator: Vibrator? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            context.getSystemService(Vibrator::class.java)
        }
    } catch (e: RuntimeException) {
        null
    }

    /**
     * Gọi khi có zombie trong tầm approachM, lần sau sau [nextRadarDelayMs]. suppress = giọng đang đọc.
     * Bíp khi tới lúc theo nhịp Geiger của core.
     */
    fun radarTick(nowMs: Long, nearestM: Double?, suppress: Boolean) {
        val hz = radar.radar_tick(nowMs, nearestM, suppress) ?: return
        if (!prefs().beep) return
        beep(danger = hz == FEEDBACK_CONFIG.beepFreqHz.danger, durMs = FEEDBACK_CONFIG.beepDurMs.toInt())
    }

    /**
     * Chờ bao lâu tới lần gọi [radarTick] sau: tới đúng lúc bíp kế tiếp theo nhịp Geiger (350-2000 ms), nhưng không quá
     * [RADAR_MAX_WAIT_MS] để bắt kịp khoảng cách mới (cập nhật ~1 Hz), và không dưới [RADAR_MIN_WAIT_MS] (khi giọng
     * đang đọc thì bíp bị hoãn: hỏi lại mỗi 100 ms như vòng 10 Hz cũ). Thay cho vòng 10 Hz cố định: ~2-3 lần thức/s.
     * Dùng khi người gọi KHÔNG hẹn lại theo khoảng cách mới (vòng radar của đồng hồ); xem overload có suppressed.
     */
    fun nextRadarDelayMs(nowMs: Long, nearestM: Double?): Long {
        val iv = beep_interval_ms(nearestM) ?: return RADAR_MAX_WAIT_MS
        val due = radar.lastBeepAt + iv.toLong() - nowMs
        return due.coerceIn(RADAR_MIN_WAIT_MS, RADAR_MAX_WAIT_MS)
    }

    /**
     * Như trên nhưng cho người gọi tự hẹn lại [radarTick] mỗi khi khoảng cách đổi (RunService hẹn lại theo SessionView):
     * không cần thức giữa hai tiếng bíp để "bắt kịp" khoảng cách, nên chờ đúng tới tiếng bíp kế tiếp (tối đa beepFarMs).
     * [suppressed] = giọng đang đọc (bíp bị hoãn): hỏi lại mỗi [RADAR_SPEAKING_POLL_MS] thay vì 100 ms.
     * Pin: ở rìa approachM (bíp 2 s) ~0,5 lần thức/s thay vì ~2; khi đang đọc 4 lần/s thay vì 10.
     */
    fun nextRadarDelayMs(nowMs: Long, nearestM: Double?, suppressed: Boolean): Long {
        val iv = beep_interval_ms(nearestM) ?: return FEEDBACK_CONFIG.beepFarMs.toLong()
        if (suppressed) return RADAR_SPEAKING_POLL_MS
        // ceil: radar_tick so sánh với iv (Double); thức sớm vài phần ms sẽ không bíp và tốn thêm một lần thức.
        val due = radar.lastBeepAt + ceil(iv).toLong() - nowMs
        return due.coerceIn(RADAR_MIN_DUE_MS, FEEDBACK_CONFIG.beepFarMs.toLong())
    }

    /** Bíp đếm ngược (như map_ui.ts: 140 ms mỗi số, 300 ms tiếng cao khi "Chạy!"). */
    fun countdownBeep(go: Boolean) {
        if (!prefs().beep) return
        beep(danger = go, durMs = if (go) 300 else 140)
    }

    private fun beep(danger: Boolean, durMs: Int) {
        if (!sounds) return
        val t = toneGenerator() ?: return
        try {
            t.startTone(if (danger) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP, durMs)
        } catch (e: RuntimeException) {
            Log.w(TAG, "startTone thất bại", e)
        }
    }

    private fun toneGenerator(): ToneGenerator? {
        tone?.let { return it }
        if (toneFailed) return null
        return try {
            ToneGenerator(AudioManager.STREAM_MUSIC, TONE_VOLUME).also { tone = it }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Không tạo được ToneGenerator", e)
            toneFailed = true
            null
        }
    }

    /** kind: warning | approach | danger | caught | survived (CONFIG.feedback.vibrate). */
    fun vibrate(kind: String) {
        if (!prefs().vibrate) return
        val v = vibrator ?: return
        val pattern = vibration_pattern(kind) ?: return
        vibrateWith(v, pattern)
    }

    /** Rung theo mẫu kiểu web [bật, tắt, bật...] ms (vd. [rewardVibration]); theo prefs.vibrate. */
    fun vibratePattern(pattern: LongArray) {
        if (!prefs().vibrate || pattern.isEmpty()) return
        val v = vibrator ?: return
        vibrateWith(v, pattern.toList())
    }

    private fun vibrateWith(v: Vibrator, pattern: List<Long>) {
        if (!v.hasVibrator()) return
        // Vibration API của web: [bật, tắt, bật...]; Android: [chờ, bật, tắt, bật...].
        val timings = LongArray(pattern.size + 1)
        for (i in pattern.indices) timings[i + 1] = pattern[i]
        try {
            v.vibrate(VibrationEffect.createWaveform(timings, -1))
        } catch (e: RuntimeException) {
            Log.w(TAG, "vibrate thất bại", e)
        }
    }

    fun release() {
        tone?.release()
        tone = null
        toneFailed = false
    }

    private companion object {
        const val TAG = "RunFeedback"
        const val TONE_VOLUME = 70 // 0..100
        const val RADAR_MIN_WAIT_MS = 100L
        const val RADAR_MAX_WAIT_MS = 500L
        const val RADAR_MIN_DUE_MS = 20L
        const val RADAR_SPEAKING_POLL_MS = 250L
    }
}
