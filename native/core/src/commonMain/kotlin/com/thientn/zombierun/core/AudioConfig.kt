// Hằng số giọng đọc, port từ CONFIG.audio và ALERT trong src/config.ts. Giữ nguyên giá trị như bản PWA.
package com.thientn.zombierun.core

/** Độ ưu tiên cảnh báo (AlertPriority 0..4 trong src/types.ts), giống ALERT trong src/config.ts. */
object Alert {
    const val INFO = 0
    const val INTERSECTION = 1
    const val APPROACH = 2
    const val DANGER = 3
    const val CAUGHT = 4
}

data class AudioConfig(
    /** DERIVE-06: fallback en-US nếu thiết bị không có giọng Việt. */
    val lang: String = "vi-VN",
    val fallbackLang: String = "en-US",
    val rate: Double = 1.05,
    val maxQueue: Int = 6,
    /** Cooldown tối thiểu giữa 2 lần đọc cùng key, theo độ ưu tiên. */
    val cooldownMs: Map<Int, Long> = linkedMapOf(0 to 15_000L, 1 to 8_000L, 2 to 8_000L, 3 to 4_000L, 4 to 0L),
)

/** CONFIG.audio (để riêng file này cho tới khi gộp vào Config). */
val AUDIO_CONFIG = AudioConfig()
