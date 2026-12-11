// Kiểu dữ liệu cho tùy chọn người dùng và thông số ván chơi, port từ src/types.ts.
package com.thientn.zombierun.core

enum class Lang(val id: String) {
    VI("vi"), JA("ja"), EN("en");

    companion object {
        fun from_id(id: String?): Lang? = entries.firstOrNull { it.id == id }
    }
}

/** Hướng zombie có thể xuất hiện: easy = chỉ phía sau, normal = sau + hai bên, hard = mọi phía. */
enum class Difficulty(val id: String) {
    EASY("easy"), NORMAL("normal"), HARD("hard");

    companion object {
        fun from_id(id: String?): Difficulty? = entries.firstOrNull { it.id == id }
    }
}

enum class PresetId(val id: String) {
    WALK("walk"), JOG("jog"), RUN("run"), CUSTOM("custom");

    companion object {
        fun from_id(id: String?): PresetId? = entries.firstOrNull { it.id == id }
    }
}

/** Số zombie, tốc độ, thời gian của một preset (hoặc phần "custom" trong Prefs). */
data class PresetValues(val hordeSize: Int, val zombieSpeedKmh: Double, val durationMin: Int)

/** Thông số một ván chơi (chọn ở màn hình chính, lưu kèm snapshot để resume). difficulty null ở dữ liệu cũ → 'hard'. */
data class GameSettings(
    val preset: PresetId,
    val difficulty: Difficulty?,
    val hordeSize: Int,
    val zombieSpeedKmh: Double,
    val durationMin: Int,
    val autoPause: Boolean,
)

/** Tùy chọn người dùng, lưu bền. */
data class Prefs(
    val version: Int = 1,
    val lang: Lang,
    val onboarded: Boolean,
    val preset: PresetId,
    val custom: PresetValues,
    val mock: Boolean,
    val voice: Boolean,
    val voiceURI: String?,
    val voiceRate: Double,
    val beep: Boolean,
    val vibrate: Boolean,
    val autoPause: Boolean,
    val largeText: Boolean,
    val difficulty: Difficulty,
    val mapSource: String, // 'auto' | id trong MAP_SOURCES | 'custom'
    val mapCustomUrl: String,
    val voicePacks: Map<Lang, String>, // id gói giọng AI đã chọn theo ngôn ngữ
)

data class IntRange3(val min: Int, val max: Int, val step: Int)
data class DoubleRange3(val min: Double, val max: Double, val step: Double)

/** Các khối CONFIG mà prefs cần (src/config.ts: presets, limits, run.durationOptionsMin, audio.rate). */
object PrefsConfig {
    val presets: Map<PresetId, PresetValues> = linkedMapOf(
        PresetId.WALK to PresetValues(hordeSize = 8, zombieSpeedKmh = 3.5, durationMin = 10),
        PresetId.JOG to PresetValues(hordeSize = 15, zombieSpeedKmh = 4.5, durationMin = 5),
        PresetId.RUN to PresetValues(hordeSize = 25, zombieSpeedKmh = 7.0, durationMin = 20),
    )
    val limitsHordeSize = IntRange3(min = 1, max = 40, step = 1)
    val limitsZombieSpeedKmh = DoubleRange3(min = 2.0, max = 12.0, step = 0.5)
    val durationOptionsMin: List<Int> = listOf(5, 10, 20, 30)
    /** CONFIG.audio.rate */
    const val audioRate: Double = 1.05
}
