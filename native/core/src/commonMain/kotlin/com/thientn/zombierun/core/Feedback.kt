// Phần thuần của src/feedback.ts: hằng số bíp radar/rung và nhịp bíp theo khoảng cách zombie.
// Phát âm thanh/rung thật do app Android làm (SoundPool/AudioTrack, Vibrator), không nằm trong core.
@file:Suppress("FunctionName", "FunctionNaming")

package com.thientn.zombierun.core

import kotlin.math.max
import kotlin.math.min

data class BeepFreqHz(val approach: Int = 660, val danger: Int = 880)

data class FeedbackConfig(
    /** Bíp radar: khoảng cách giữa 2 tiếng bíp giảm dần khi zombie gần (Geiger). Ở ngưỡng approachM. */
    val beepFarMs: Double = 2_000.0,
    /** Ở catchRadiusM. */
    val beepNearMs: Double = 350.0,
    val beepFreqHz: BeepFreqHz = BeepFreqHz(),
    val beepDurMs: Long = 90,
    val beepGain: Double = 0.15,
    /** Mẫu rung (ms bật/tắt xen kẽ như Vibration API), theo thứ tự trong config.ts. */
    val vibrate: Map<String, List<Long>> = linkedMapOf(
        "warning" to listOf(120L),
        "approach" to listOf(200L, 120L, 200L),
        "danger" to listOf(400L, 120L, 400L, 120L, 400L),
        "caught" to listOf(1_000L),
        "survived" to listOf(150L, 80L, 150L, 80L, 400L),
    ),
    // CONFIG.zombie.catchRadiusM/approachM/dangerM mà feedback.ts dùng: lấy từ ZombieEngineConfig (một nguồn duy nhất).
    val catchRadiusM: Double = ZombieEngineConfig.zombie.catchRadiusM,
    val approachM: Double = ZombieEngineConfig.zombie.approachM,
    val dangerM: Double = ZombieEngineConfig.zombie.dangerM,
)

/** CONFIG.feedback. */
val FEEDBACK_CONFIG = FeedbackConfig()

/** Khoảng giữa hai tiếng bíp theo khoảng cách zombie gần nhất; null = không bíp. */
fun beep_interval_ms(distanceM: Double?, f: FeedbackConfig = FEEDBACK_CONFIG): Double? {
    if (distanceM == null || distanceM > f.approachM) return null
    val k = max(0.0, min(1.0, (distanceM - f.catchRadiusM) / (f.approachM - f.catchRadiusM)))
    return f.beepNearMs + k * (f.beepFarMs - f.beepNearMs)
}

/** Tên mẫu rung có trong config? (vibrate(kind) của TS bỏ qua kind lạ). */
fun vibration_pattern(kind: String, f: FeedbackConfig = FEEDBACK_CONFIG): List<Long>? = f.vibrate[kind]

/**
 * Trạng thái radar_tick của feedback.ts (lastBeepAt). Gọi đều đặn mỗi tick;
 * trả tần số (Hz) cần bíp ngay, hoặc null nếu chưa tới lúc / không bíp.
 * suppress = true khi giọng đọc đang nói để không lấn tiếng.
 */
class Radar(private val f: FeedbackConfig = FEEDBACK_CONFIG) {
    var lastBeepAt: Long = 0
        private set

    fun radar_tick(nowMs: Long, distanceM: Double?, suppress: Boolean): Int? {
        val iv = beep_interval_ms(distanceM, f) ?: return null
        if (suppress) return null
        if (nowMs - lastBeepAt < iv) return null
        lastBeepAt = nowMs
        return if (distanceM!! <= f.dangerM) f.beepFreqHz.danger else f.beepFreqHz.approach
    }
}
