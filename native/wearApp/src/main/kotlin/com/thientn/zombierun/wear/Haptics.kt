// Rung theo WatchEvent: mẫu lấy từ core FEEDBACK_CONFIG.vibrate (giống app điện thoại / PWA).
package com.thientn.zombierun.wear

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.thientn.zombierun.core.vibration_pattern

object Haptics {
    /**
     * Rung mẫu [kind] (warning/approach/danger/caught/survived); kind lạ thì bỏ qua (như vibrate() của TS).
     * Mẫu kiểu Vibration API của web (bật, tắt, bật...) nên thêm 0 ms "tắt" ở đầu cho createWaveform.
     *
     * Usage ALARM: tin nhắn có thể tới khi app đang ở nền (không có dịch vụ nền trước), và Android bỏ qua rung từ
     * tiến trình nền trừ vài usage (alarm, ringtone, notification...). Đây là cảnh báo nguy hiểm trong phiên chạy người
     * dùng tự bật, nên ALARM hợp lý hơn NOTIFICATION (không bị tắt theo cài đặt rung thông báo).
     */
    fun vibrate(context: Context, kind: String) {
        val timings = waveformTimings(kind) ?: return
        play(context, VibrationEffect.createWaveform(timings, -1))
    }

    /**
     * Nhịp "Geiger" của radar trên đồng hồ (thay tiếng bíp): một cú chạm rất ngắn, mạnh hơn khi nguy hiểm.
     * Hiệu ứng có sẵn (API 29+) để motor tự tối ưu; máy không hỗ trợ thì hệ thống tự thay bằng rung ngắn tương đương.
     */
    fun tick(context: Context, strong: Boolean) {
        val effect = VibrationEffect.createPredefined(
            if (strong) VibrationEffect.EFFECT_HEAVY_CLICK else VibrationEffect.EFFECT_TICK,
        )
        play(context, effect)
    }

    private fun play(context: Context, effect: VibrationEffect) {
        val vibrator = vibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(
                    effect,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
            }
        } catch (_: RuntimeException) {
            // Một số máy ném lỗi khi dịch vụ rung bận / bị hạn chế: bỏ qua, không làm sập app.
        }
    }

    private fun vibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
}

/**
 * Mẫu rung [kind] của core (kiểu Vibration API web: bật, tắt, bật...) → timings cho createWaveform (thêm 0 ms "tắt"
 * ở đầu, số âm thành 0). null = kind lạ / mẫu rỗng (không rung).
 */
internal fun waveformTimings(kind: String): LongArray? {
    val pattern = vibration_pattern(kind) ?: return null
    if (pattern.isEmpty()) return null
    val timings = LongArray(pattern.size + 1)
    for (i in pattern.indices) timings[i + 1] = pattern[i].coerceAtLeast(0L)
    return timings
}
