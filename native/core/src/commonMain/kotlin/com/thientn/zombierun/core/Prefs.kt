// Tùy chọn người dùng: mặc định, kiểm tra dữ liệu đã lưu, quy đổi sang GameSettings. Port từ src/prefs.ts.
// Khác TS: không đọc localStorage/navigator; read_prefs nhận dữ liệu JSON đã giải mã (Map/List/String/Number/Boolean/null),
// navLanguage thay cho navigator.language.
package com.thientn.zombierun.core

import kotlin.math.max
import kotlin.math.min

val DIFFICULTIES: List<Difficulty> = listOf(Difficulty.EASY, Difficulty.NORMAL, Difficulty.HARD)

/** navLanguage = ngôn ngữ thiết bị (navigator.language); null như khi không có navigator → 'vi'. */
fun default_prefs(lang: Lang? = null, navLanguage: String? = null): Prefs {
    val nl = (navLanguage ?: "vi").lowercase()
    val guess = if (nl.startsWith("vi")) Lang.VI else if (nl.startsWith("ja")) Lang.JA else Lang.EN
    return Prefs(
        version = 1,
        lang = lang ?: guess,
        onboarded = false,
        preset = PresetId.JOG,
        custom = PrefsConfig.presets.getValue(PresetId.JOG),
        mock = false,
        voice = true,
        voiceURI = null,
        voiceRate = PrefsConfig.audioRate,
        beep = true,
        vibrate = true,
        autoPause = false,
        largeText = false,
        difficulty = Difficulty.NORMAL,
        mapSource = "auto",
        mapCustomUrl = "",
        voicePacks = emptyMap(),
    )
}

private fun clamp(v: Double, lo: Double, hi: Double) = min(hi, max(lo, v))
private fun num(v: Any?, d: Double): Double = if (v is Number && v.toDouble().isFinite()) v.toDouble() else d
private fun bool(v: Any?, d: Boolean): Boolean = if (v is Boolean) v else d
/** obj[k] của JS cho dữ liệu JSON đã giải mã (mảng và giá trị khác: không có trường). */
private fun field(obj: Any?, k: String): Any? = if (obj is Map<*, *>) obj[k] else null

/**
 * Kiểm tra prefs đã lưu (raw = kết quả JSON.parse, null nếu chưa lưu/hỏng), trường hỏng thì dùng mặc định.
 * Như load_prefs của TS: chỉ object (Map) hoặc mảng (List) được nhận; giá trị khác coi như chưa lưu.
 */
fun read_prefs(raw: Any?, navLanguage: String? = null): Prefs {
    val d = default_prefs(navLanguage = navLanguage)
    if (raw !is Map<*, *> && raw !is List<*>) return d
    val rc = field(raw, "custom")
    val c = if (rc is Map<*, *> || rc is List<*>) rc else null
    val dur = num(field(c, "durationMin"), -1.0)
    val lang = field(raw, "lang")
    val url = field(raw, "mapCustomUrl")
    val map = field(raw, "mapSource")
    val uri = field(raw, "voiceURI")
    return Prefs(
        version = 1,
        lang = if (lang is String) Lang.from_id(lang) ?: d.lang else d.lang,
        onboarded = bool(field(raw, "onboarded"), false),
        preset = (field(raw, "preset") as? String)?.let { PresetId.from_id(it) } ?: d.preset,
        custom = PresetValues(
            hordeSize = clamp(
                js_round(num(field(c, "hordeSize"), d.custom.hordeSize.toDouble())),
                PrefsConfig.limitsHordeSize.min.toDouble(),
                PrefsConfig.limitsHordeSize.max.toDouble(),
            ).toInt(),
            zombieSpeedKmh = clamp(
                num(field(c, "zombieSpeedKmh"), d.custom.zombieSpeedKmh),
                PrefsConfig.limitsZombieSpeedKmh.min,
                PrefsConfig.limitsZombieSpeedKmh.max,
            ),
            durationMin = PrefsConfig.durationOptionsMin.firstOrNull { it.toDouble() == dur } ?: d.custom.durationMin,
        ),
        mock = bool(field(raw, "mock"), d.mock),
        voice = bool(field(raw, "voice"), d.voice),
        voiceURI = uri as? String,
        voiceRate = clamp(num(field(raw, "voiceRate"), d.voiceRate), 0.7, 1.5),
        beep = bool(field(raw, "beep"), d.beep),
        vibrate = bool(field(raw, "vibrate"), d.vibrate),
        autoPause = bool(field(raw, "autoPause"), d.autoPause),
        largeText = bool(field(raw, "largeText"), d.largeText),
        difficulty = (field(raw, "difficulty") as? String)?.let { Difficulty.from_id(it) } ?: d.difficulty,
        mapSource = map as? String ?: d.mapSource,
        mapCustomUrl = (url as? String)?.take(2000) ?: "",
        voicePacks = read_packs(field(raw, "voicePacks")),
    )
}

private fun read_packs(v: Any?): Map<Lang, String> {
    val out = LinkedHashMap<Lang, String>()
    if (v !is Map<*, *>) return out
    for ((l, id) in v) {
        val lang = Lang.from_id(l as? String) ?: continue
        if (id is String && VOICE_PACKS[lang]?.any { it.id == id } == true) out[lang] = id
    }
    return out
}

fun game_settings(p: Prefs): GameSettings {
    val base = if (p.preset == PresetId.CUSTOM) p.custom else PrefsConfig.presets.getValue(p.preset)
    return GameSettings(p.preset, p.difficulty, base.hordeSize, base.zombieSpeedKmh, base.durationMin, p.autoPause)
}

fun default_game(): GameSettings {
    val b = PrefsConfig.presets.getValue(PresetId.JOG)
    return GameSettings(PresetId.JOG, Difficulty.NORMAL, b.hordeSize, b.zombieSpeedKmh, b.durationMin, false)
}
