package com.thientn.zombierun.voice

import android.content.Context
import android.util.Log
import com.thientn.zombierun.core.ClipIndex
import org.json.JSONObject

/**
 * Gói giọng AI đóng trong APK (assets/voice/<lang>/<pack>/), do task Gradle bundleVoicePacks* chép từ public/voice.
 * :runtime đóng gói mặc định của mỗi ngôn ngữ (đồng hồ chỉ có gói này); app điện thoại đóng thêm mọi gói còn lại.
 * assets/voice/packs.json = {"vi": "ngoc-huyen", ...}.
 * [clips] là trường "clips" của index.json = ClipIndex của core (văn bản đã chuẩn hoá → id clip), dùng cho parse_speech.
 * Lưu ý: khác core.VoicePack (siêu dữ liệu gói trong voice_packs.json).
 */
class VoicePack(val lang: String, val id: String, val clips: ClipIndex) {
    /** Câu (đã chuẩn hoá như khoá trong index.json) -> id clip, null nếu không có. */
    fun clipFor(phrase: String): String? = clips[phrase]

    fun assetUri(clipId: String): String = "asset:///voice/$lang/$id/$clipId.mp3"

    companion object {
        private const val TAG = "VoicePack"

        /** Id các gói có trong APK cho ngôn ngữ [lang] (thư mục assets/voice/<lang>/<id>/). */
        fun bundledIds(context: Context, lang: String): Set<String> = try {
            context.assets.list("voice/$lang")?.toSet() ?: emptySet()
        } catch (e: Exception) {
            emptySet()
        }

        /** assets/voice/packs.json (lang → id gói mặc định), đọc một lần cho cả tiến trình (asset không đổi). */
        @Volatile
        private var defaultsCache: Map<String, String>? = null

        private fun defaults(context: Context): Map<String, String> {
            defaultsCache?.let { return it }
            val m = HashMap<String, String>()
            try {
                val packs = JSONObject(context.assets.open("voice/packs.json").bufferedReader().use { it.readText() })
                for (k in packs.keys()) packs.optString(k).takeIf { it.isNotEmpty() }?.let { m[k] = it }
            } catch (e: Exception) {
                return emptyMap() // thiếu / hỏng: không lưu lại, lần sau đọc lại
            }
            defaultsCache = m
            return m
        }

        /** Gói mặc định của ngôn ngữ (assets/voice/packs.json). */
        fun defaultId(context: Context, lang: String): String? = defaults(context)[lang]

        /** Đọc gói [id] (null = mặc định); gói chưa có trong APK thì dùng gói mặc định. null nếu không có gì (im lặng). */
        fun load(context: Context, lang: String, id: String?): VoicePack? {
            if (id != null && id in bundledIds(context, lang)) read(context, lang, id)?.let { return it }
            return loadDefault(context, lang)
        }

        /** Đọc gói mặc định của ngôn ngữ; null nếu thiếu (khi đó không có giọng đọc, không crash). */
        fun loadDefault(context: Context, lang: String): VoicePack? {
            val id = defaultId(context, lang) ?: return null
            return read(context, lang, id)
        }

        private fun read(context: Context, lang: String, id: String): VoicePack? = try {
            parse(lang, id, context.assets.open("voice/$lang/$id/index.json").bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            Log.w(TAG, "Không đọc được gói giọng $lang/$id", e)
            null
        }

        /** Nội dung index.json → VoicePack (trường "clips": câu → id clip). Ném lỗi nếu JSON hỏng / thiếu "clips". */
        internal fun parse(lang: String, id: String, indexJson: String): VoicePack {
            val clipsJson = JSONObject(indexJson).getJSONObject("clips")
            val clips = HashMap<String, String>(clipsJson.length())
            val keys = clipsJson.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                clips[k] = clipsJson.getString(k)
            }
            return VoicePack(lang, id, clips)
        }
    }
}
