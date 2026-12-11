// Chuỗi giao diện và câu đọc (Tiếng Việt, 日本語, English), port từ src/i18n.ts.
// Bảng chuỗi nằm ở I18nStrings.kt (sinh tự động từ TS). Biến `lang` toàn cục của TS thành trạng thái của một I18n.
// Lưu ý: câu đọc phải giống bản TS từng byte vì clip giọng thu sẵn được khớp theo văn bản.
package com.thientn.zombierun.core

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

class I18n(private var lang: Lang = Lang.VI) {
    fun set_lang(l: Lang) {
        lang = l
    }

    fun get_lang(): Lang = lang

    /** BCP-47 cho giọng đọc / định dạng số. */
    fun lang_tag(l: Lang = lang): String = when (l) {
        Lang.VI -> "vi-VN"
        Lang.JA -> "ja-JP"
        Lang.EN -> "en-US"
    }

    /** Tham số số được đổi ra chữ như String(x) của JS; chuỗi giữ nguyên. Thay theo thứ tự của map. */
    fun t(key: StrKey, params: Map<String, Any>? = null): String {
        var s = table(lang)[key.ordinal]
        if (params != null) for ((k, v) in params) s = s.replace("{$k}", param_string(v))
        return s
    }

    fun dir_text(d: RelDir): String = t(
        when (d) {
            RelDir.FRONT -> StrKey.dirFront
            RelDir.RIGHT -> StrKey.dirRight
            RelDir.BACK -> StrKey.dirBack
            RelDir.LEFT -> StrKey.dirLeft
        },
    )

    fun spoken_m(d: Double): String = t(StrKey.vMeters, mapOf("n" to spoken_m_value(d)))

    /** Hướng + khoảng cách, ví dụ "bên phải, cách 50 mét". */
    fun spoken_where(dir: RelDir, d: Double): String = t(StrKey.vWhere, mapOf("dir" to dir_text(dir), "m" to spoken_m(d)))

    fun spoken_s(sec: Double): String {
        val n = min(SPOKEN_S_MAX.toDouble(), max(1.0, js_round(sec)))
        return if (lang == Lang.EN && n == 1.0) "in 1 second" else t(StrKey.vSeconds, mapOf("n" to n))
    }

    fun spoken_min(minutes: Double): String {
        val n = min(SPOKEN_MIN_MAX.toDouble(), max(1.0, js_round(minutes)))
        return if (lang == Lang.EN && n == 1.0) "1 minute left" else t(StrKey.vMinutes, mapOf("n" to n))
    }

    fun spoken_dist(d: Double): String {
        if (d < 1000) return t(StrKey.vMeters, mapOf("n" to js_round(d)))
        val km = js_to_fixed(d / 1000, 2)
        return t(StrKey.vKm, mapOf("n" to if (lang == Lang.VI) km.replaceFirst('.', ',') else km))
    }

    companion object {
        /** Thứ tự hiển thị ngôn ngữ và tên gốc. */
        val LANGS: List<Pair<Lang, String>> get() = I18nStrings.langs
        const val SPOKEN_S_MAX = 30
        const val SPOKEN_MIN_MAX = 60

        private fun table(l: Lang): Array<String> = when (l) {
            Lang.VI -> I18nStrings.vi
            Lang.JA -> I18nStrings.ja
            Lang.EN -> I18nStrings.en
        }

        private fun param_string(v: Any): String = when (v) {
            is String -> v
            is Double -> js_string(v)
            is Float -> js_string(v.toDouble())
            is Number -> js_string(v.toDouble())
            else -> v.toString()
        }
    }
}

/** Khoảng cách để đọc to: dưới 200 m làm tròn 10 m, tới 1000 m làm tròn 50 m, tối đa 1000 m.
 *  Tập giá trị hữu hạn để giọng đọc thu sẵn phủ hết (xem VoicePhrases.kt). */
fun spoken_m_value(d: Double): Double {
    if (d < 195) return max(10.0, js_round(d / 10) * 10)
    return min(1000.0, max(200.0, js_round(d / 50) * 50))
}

// ---- định dạng hiển thị (không phụ thuộc ngôn ngữ)
fun fmt_time(s: Double): String {
    val tt = max(0.0, js_round(s))
    val h = floor(tt / 3600)
    val m = floor((tt % 3600) / 60)
    val ss = tt % 60
    val mm = if (h > 0) js_string(m).padStart(2, '0') else js_string(m)
    return (if (h > 0) "${js_string(h)}:" else "") + mm.padStart(2, '0') + ":" + js_string(ss).padStart(2, '0')
}

fun fmt_dist(d: Double): String = if (d >= 1000) "${js_to_fixed(d / 1000, 2)} km" else "${js_string(js_round(d))} m"

fun fmt_kmh(mps: Double): String = "${js_to_fixed(mps * 3.6, 1)} km/h"

/** Pace phút/km; "--" khi gần như đứng yên. */
fun fmt_pace(mps: Double): String {
    if (mps < 0.3) return "--"
    val secPerKm = 1000 / mps
    if (secPerKm > 60 * 60) return "--"
    return "${js_string(floor(secPerKm / 60))}:${js_string(js_round(secPerKm % 60)).padStart(2, '0')} /km"
}
