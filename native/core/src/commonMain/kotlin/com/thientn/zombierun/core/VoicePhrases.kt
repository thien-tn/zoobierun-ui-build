// Tập câu thoại hữu hạn cho giọng đọc thu sẵn, port từ src/voice_phrases.ts.
// Một câu cảnh báo = ghép các đoạn: phần tĩnh của mẫu câu + cụm giá trị (hướng/khoảng cách, giây, phút).
package com.thientn.zombierun.core

/** Gói giọng AI thu sẵn. gender: "f" | "m". */
data class VoicePack(val id: String, val engine: String, val voice: String, val name: String, val gender: String, val code: String? = null)

/** Các gói giọng theo ngôn ngữ (từ src/voice_packs.json); gói đầu tiên là mặc định. */
val VOICE_PACKS: Map<Lang, List<VoicePack>> get() = VoicePacksData.packs

fun voice_pack(lang: Lang, id: String? = null): VoicePack {
    val list = VOICE_PACKS.getValue(lang)
    return list.firstOrNull { it.id == id } ?: list[0]
}

/** Các mẫu câu được đọc to. */
val VOICE_KEYS: List<StrKey> = listOf(
    StrKey.vStartMock, StrKey.vStart, StrKey.vPause, StrKey.vAutoPause, StrKey.vResume, StrKey.vWarnIntersection,
    StrKey.vWarnFallback, StrKey.vSpawned, StrKey.vApproach, StrKey.vDanger, StrKey.vSpeedUp, StrKey.vCaught,
    StrKey.vSurvived, StrKey.vEnded, StrKey.vHalfway, StrKey.vOneMinute, StrKey.vAudioOn, StrKey.vTest,
    // Vật phẩm / EXP (chỉ bản native đọc).
    StrKey.vItemFreeze, StrKey.vItemDecoy, StrKey.vItemSmite, StrKey.vItemBomb, StrKey.vFreezeEnd, StrKey.vDecoyEnd,
    StrKey.vExpReady,
)
val DIRS: List<RelDir> = listOf(RelDir.FRONT, RelDir.RIGHT, RelDir.BACK, RelDir.LEFT)

/** Mọi giá trị khoảng cách mà spoken_m có thể trả về. */
fun meter_values(): List<Int> = (10..190 step 10).toList() + (200..1000 step 50).toList()

// \s của JS (Unicode), khác \s của Java (chỉ ASCII).
private const val JS_WS = "\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
private val PUNCT = Regex("[.,!?:;…、。！？，：；「」()（）\"“”'’\\-–—]")
private val WS_RUN = Regex("[$JS_WS]+")
private val LEAD = Regex("^[.,!?:;、。！？，$JS_WS]+")
private val TRIM = Regex("^[$JS_WS]+|[$JS_WS]+$")
private val VAR = Regex("\\{(\\w+)\\}")

/** String.prototype.trim của JS. */
private fun js_trim(s: String) = s.replace(TRIM, "")

/** Chuẩn hóa để so khớp: bỏ dấu câu, gộp khoảng trắng, chữ thường. */
fun normalize_speech(s: String): String = s.replace(PUNCT, " ").replace(WS_RUN, " ").trim(' ').lowercase()

/** Danh sách đoạn cần thu cho một ngôn ngữ (văn bản gốc, giữ dấu câu để ngữ điệu tự nhiên). */
fun voice_segments(lang: Lang): List<String> {
    val i = I18n(lang)
    val set = LinkedHashSet<String>()
    fun add(s: String) {
        val x = js_trim(s).replace(LEAD, "")
        if (normalize_speech(x).isNotEmpty()) set.add(x)
    }
    for (k in VOICE_KEYS) for (piece in i.t(k).split(VAR)) add(piece)
    for (d in DIRS) for (m in meter_values()) add(i.spoken_where(d, m.toDouble()))
    for (n in 1..I18n.SPOKEN_S_MAX) add(i.spoken_s(n.toDouble()))
    for (n in 1..I18n.SPOKEN_MIN_MAX) add(i.spoken_min(n.toDouble()))
    return set.toList()
}

/** Mọi câu có thể được đọc (dùng cho test phủ). */
fun all_voice_messages(lang: Lang): List<String> {
    val i = I18n(lang)
    val out = ArrayList<String>()
    val wheres = DIRS.flatMap { d -> meter_values().map { m -> i.spoken_where(d, m.toDouble()) } }
    for (k in VOICE_KEYS) {
        val tpl = i.t(k)
        val vars = VAR.findAll(tpl).map { it.groupValues[1] }.toList()
        if (vars.isEmpty()) out.add(tpl)
        if ("where" in vars) for (w in wheres) out.add(i.t(k, linkedMapOf("where" to w, "s" to i.spoken_s(10.0))))
        if ("s" in vars) for (n in 1..I18n.SPOKEN_S_MAX) out.add(i.t(k, linkedMapOf("where" to wheres[0], "s" to i.spoken_s(n.toDouble()))))
        if ("min" in vars) for (n in 1..I18n.SPOKEN_MIN_MAX) out.add(i.t(k, mapOf("min" to i.spoken_min(n.toDouble()))))
    }
    return out
}

/** Bảng tra: văn bản đã chuẩn hóa → id clip (trường "clips" của public/voice/<lang>/<pack>/index.json). */
typealias ClipIndex = Map<String, String>

/**
 * Tách một câu thành chuỗi id clip bằng so khớp dài nhất trước. Trả về null nếu có phần không khớp.
 * Với ngôn ngữ có dấu cách (vi, en) chỉ khớp trọn từ.
 */
fun parse_speech(message: String, index: ClipIndex, lang: Lang): List<String>? {
    val s = normalize_speech(message)
    val keys = index.keys.sortedByDescending { it.length }
    val spaced = lang != Lang.JA
    val ids = ArrayList<String>()
    var i = 0
    while (i < s.length) {
        if (s[i] == ' ') {
            i++
            continue
        }
        var hit: String? = null
        for (k in keys) {
            if (!s.startsWith(k, i)) continue
            val end = i + k.length
            if (spaced && end < s.length && s[end] != ' ') continue
            hit = k
            break
        }
        if (hit == null) return null
        ids.add(index.getValue(hit))
        i += hit.length
    }
    return ids
}
