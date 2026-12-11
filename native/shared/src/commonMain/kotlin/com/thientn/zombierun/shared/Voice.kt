// Giọng đọc AI thu sẵn: đọc index.json của gói trong bundle (ResourcePort) và SpeechBackend của core AudioCoach phát
// bằng ClipPlayerPort. Port từ native/runtime voice/{VoicePacks,ClipSpeechBackend,VoicePlayer}.kt.
package com.thientn.zombierun.shared

import com.thientn.zombierun.core.ClipIndex
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.SpeechBackend
import com.thientn.zombierun.core.SpeechUtteranceLike
import com.thientn.zombierun.core.parse_speech
import com.thientn.zombierun.core.voice_pack
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * Một gói giọng trong bundle (voice/<lang>/<id>/). [clips] = trường "clips" của index.json (câu đã chuẩn hoá → id clip),
 * là ClipIndex của core cho parse_speech. File clip: "voice/<lang>/<id>/<clipId>.mp3".
 */
class VoicePackIndex(val lang: Lang, val id: String, val clips: ClipIndex) {
    fun clipPath(clipId: String): String = "voice/${lang.id}/$id/$clipId.mp3"
}

/**
 * Đọc gói giọng qua [ResourcePort], có cache (bundle không đổi). Gói mặc định: "voice/packs.json" ({"vi": "ngoc-huyen", ...})
 * nếu bundle có, không thì gói đầu tiên của core VOICE_PACKS. Gói được chọn mà không có trong bundle → gói mặc định;
 * không có gì → null (không đọc, không crash; app không dùng giọng máy).
 */
class VoicePacks(private val resources: ResourcePort) {
    private val cache = HashMap<String, VoicePackIndex?>()
    private var defaults: Map<String, String>? = null

    fun defaultId(lang: Lang): String {
        val d = defaults ?: readDefaults().also { defaults = it }
        return d[lang.id] ?: voice_pack(lang).id
    }

    /** Gói [id] (null = mặc định) của [lang]; thiếu thì gói mặc định; null nếu không có gói nào. */
    fun load(lang: Lang, id: String?): VoicePackIndex? {
        if (id != null) read(lang, id)?.let { return it }
        return read(lang, defaultId(lang))
    }

    /** Gói [id] có trong bundle không. */
    fun isBundled(lang: Lang, id: String): Boolean = read(lang, id) != null

    private fun read(lang: Lang, id: String): VoicePackIndex? {
        val key = "${lang.id}/$id"
        if (cache.containsKey(key)) return cache[key]
        val p = try {
            resources.readText("voice/$key/index.json")?.let { VoicePackIndex(lang, id, parseVoiceIndex(it)) }
        } catch (e: Exception) {
            null
        }
        cache[key] = p
        return p
    }

    private fun readDefaults(): Map<String, String> = try {
        val text = resources.readText("voice/packs.json")
        if (text == null) {
            emptyMap()
        } else {
            val o = Json.parseToJsonElement(text).jsonObject
            o.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap()
        }
    } catch (e: Exception) {
        emptyMap()
    }
}

/** Nội dung index.json → ClipIndex (trường "clips": câu → id clip). Ném lỗi nếu JSON hỏng / thiếu "clips". */
fun parseVoiceIndex(indexJson: String): ClipIndex {
    val clips = Json.parseToJsonElement(indexJson).jsonObject["clips"] as? JsonObject ?: error("thiếu clips")
    val out = HashMap<String, String>(clips.size)
    for ((k, v) in clips) (v as? JsonPrimitive)?.content?.let { out[k] = it }
    return out
}

/**
 * SpeechBackend của core (audio_coach) phát bằng clip AI thu sẵn, như src/clip_speech.ts:
 * speak(u) → parse_speech(u.text, index, lang) → id clip → ClipPlayerPort.play. Gọi đúng một trong onend/onerror cho
 * mỗi utterance. Không có gói, hoặc câu không tách được thành clip → onerror, bỏ qua câu đó (không dùng giọng máy).
 * Chạy trên main thread (cùng luồng với AudioCoach).
 */
class ClipSpeech(private val player: ClipPlayerPort, private val packs: VoicePacks) : SpeechBackend {
    private var lang: Lang = Lang.VI
    private var packId: String? = null
    private var pack: VoicePackIndex? = null
    private var loaded = false

    /** Đổi ngôn ngữ / gói ([packId] null = mặc định). Dừng câu đang đọc. */
    fun setVoice(lang: Lang, packId: String?) {
        if (loaded && lang == this.lang && packId == this.packId) return
        player.stop()
        this.lang = lang
        this.packId = packId
        loaded = false
        pack = null
    }

    private fun currentPack(): VoicePackIndex? {
        if (!loaded) {
            loaded = true
            pack = packs.load(lang, packId)
        }
        return pack
    }

    override fun makeUtterance(text: String): SpeechUtteranceLike = SpeechUtteranceLike(text)

    override fun speak(u: SpeechUtteranceLike) {
        var fired = false
        val finish = DoneCallback { ok ->
            if (!fired) {
                fired = true
                if (ok) u.onend?.invoke() else u.onerror?.invoke()
            }
        }
        val p = currentPack()
        val ids = p?.let { parse_speech(u.text, it.clips, lang) }
        if (p == null || ids.isNullOrEmpty()) {
            finish.done(false)
            return
        }
        player.play(lang.id, p.id, ids, finish)
    }

    override fun cancel() {
        player.stop()
    }
}
