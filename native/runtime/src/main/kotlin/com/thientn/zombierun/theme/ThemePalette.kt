// Bảng màu giao diện người dùng chọn được (điện thoại và đồng hồ dùng chung). Màu ARGB dạng Long để module này không
// phụ thuộc Compose; mỗi app đổi sang androidx.compose.ui.graphics.Color trong ui/Theme.kt của nó.
// 6 bảng màu dịu (classic..graphite) do Gemini (gemini-4-neon-xhigh, qua CLIPME) thiết kế 12/2026, đã kiểm tương phản
// WCAG: accent >= 7:1 trên nền và surfaceRaised, chữ trên accent >= 8:1, chữ chính >= 17:1 (ThemePaletteTest).
package com.thientn.zombierun.theme

import android.content.Context
import com.thientn.zombierun.core.Lang
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ThemePalette(
    val id: String,
    val nameVi: String,
    val nameJa: String,
    val nameEn: String,
    val accent: Long,
    val onAccent: Long,
    val bg: Long,
    val surface: Long,
    val surfaceRaised: Long,
    val outline: Long,
    val text: Long,
    val muted: Long,
    val warning: Long,
    val danger: Long,
) {
    fun name(lang: Lang): String = when (lang) {
        Lang.VI -> nameVi
        Lang.JA -> nameJa
        Lang.EN -> nameEn
    }

    /** "#RRGGBB" của accent (thuộc tính màu của lớp MapLibre). */
    val accentHex: String get() = "#%06X".format(accent and 0xFFFFFF)
}

object ThemePalettes {
    /** Bảng màu gốc của ZoobieRun (giống PWA, src/style.css). Mặc định để người dùng cũ không thấy đổi. */
    val NEON = ThemePalette(
        "neon", "Neon gốc", "オリジナル・ネオン", "Original neon",
        accent = 0xFFBCFF36, onAccent = 0xFF0A0D10, bg = 0xFF080B0E, surface = 0xFF151C22, surfaceRaised = 0xFF202A32,
        outline = 0xFF52606B, text = 0xFFF5F8FA, muted = 0xFFBCC8D0, warning = 0xFFFFC45B, danger = 0xFFFF6068,
    )

    val ALL: List<ThemePalette> = listOf(
        NEON,
        ThemePalette(
            "classic", "Xanh lá dịu", "クラシック・セージ", "Classic sage",
            accent = 0xFFA8D86A, onAccent = 0xFF131F07, bg = 0xFF0B0E0A, surface = 0xFF151B14, surfaceRaised = 0xFF20291F,
            outline = 0xFF4F5E4D, text = 0xFFF2F6F0, muted = 0xFFB4C2B1, warning = 0xFFF2BD66, danger = 0xFFF26D74,
        ),
        ThemePalette(
            "mint", "Bạc hà", "カーム・ミント", "Calm mint",
            accent = 0xFF6FD4C0, onAccent = 0xFF061F1B, bg = 0xFF090E0E, surface = 0xFF121C1B, surfaceRaised = 0xFF1C2A29,
            outline = 0xFF495E5C, text = 0xFFEFF7F6, muted = 0xFFAEC4C1, warning = 0xFFF4C16A, danger = 0xFFF2707A,
        ),
        ThemePalette(
            "sky", "Trời đêm", "ソフト・スカイ", "Soft sky",
            accent = 0xFF7CC4F5, onAccent = 0xFF071A2B, bg = 0xFF090C10, surface = 0xFF121821, surfaceRaised = 0xFF1C2533,
            outline = 0xFF4A596E, text = 0xFFF0F5FA, muted = 0xFFB0C0D4, warning = 0xFFF5C26B, danger = 0xFFF46E78,
        ),
        ThemePalette(
            "periwinkle", "Oải hương", "ペリウィンクル", "Periwinkle",
            accent = 0xFF9FAEE8, onAccent = 0xFF0E111E, bg = 0xFF0B0C12, surface = 0xFF151722, surfaceRaised = 0xFF202333,
            outline = 0xFF4F5570, text = 0xFFF1F2F8, muted = 0xFFB2B6CC, warning = 0xFFF2BD66, danger = 0xFFF26D74,
        ),
        ThemePalette(
            "sand", "Cát ấm", "ウォームサンド", "Warm sand",
            accent = 0xFFDEC2A6, onAccent = 0xFF1A140E, bg = 0xFF100D0B, surface = 0xFF1B1613, surfaceRaised = 0xFF28211C,
            outline = 0xFF63554A, text = 0xFFF6F2EE, muted = 0xFFC4B8AD, warning = 0xFFF5C24C, danger = 0xFFF26D74,
        ),
        ThemePalette(
            "graphite", "Than chì", "グラファイト", "Graphite",
            accent = 0xFFCFD4DC, onAccent = 0xFF111317, bg = 0xFF0C0D0F, surface = 0xFF16181C, surfaceRaised = 0xFF22252B,
            outline = 0xFF525761, text = 0xFFF3F4F6, muted = 0xFFB5BAC2, warning = 0xFFF2BD66, danger = 0xFFF26D74,
        ),
    )

    fun of(id: String?): ThemePalette = ALL.firstOrNull { it.id == id } ?: NEON

    fun next(p: ThemePalette): ThemePalette = ALL[(ALL.indexOf(p) + 1).mod(ALL.size)]
}

/**
 * Bảng màu đang chọn, lưu trong SharedPreferences "zr.theme" của từng thiết bị (điện thoại và đồng hồ chọn riêng).
 * Gọi [load] trước setContent (file nhỏ một khoá).
 */
object ThemeStore {
    private const val PREFS = "zr.theme"
    private const val KEY = "palette"

    private val _palette = MutableStateFlow(ThemePalettes.NEON)
    val palette: StateFlow<ThemePalette> = _palette.asStateFlow()

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _palette.value = ThemePalettes.of(sp.getString(KEY, null))
    }

    fun select(context: Context, id: String) {
        if (!loaded) load(context)
        val p = ThemePalettes.of(id)
        if (_palette.value == p) return
        _palette.value = p
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, p.id).apply()
    }

    /** Chỉ cho test / ảnh chụp demo: đổi trong bộ nhớ, không ghi file. */
    fun setForTest(p: ThemePalette) {
        loaded = true
        _palette.value = p
    }

    internal fun resetForTest() {
        loaded = false
        _palette.value = ThemePalettes.NEON
    }
}
