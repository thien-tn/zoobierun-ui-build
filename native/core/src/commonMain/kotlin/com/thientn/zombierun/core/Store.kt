// W2: lưu phiên đang chạy (resume) và lịch sử các lần chạy, tùy chọn người dùng. Port từ src/store.ts.
// Khác TS: module singleton thành class Store; KV và đồng hồ do app tiêm vào (Android: SharedPreferences/DataStore).
// JSON đọc/ghi cùng định dạng với bản PWA (số nguyên có thể ghi thành "12.0": JSON.parse đọc ra cùng giá trị).
package com.thientn.zombierun.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** Kho key-value chuỗi (localStorage của web). Mọi hàm có thể ném (hết dung lượng...): Store tự bắt. */
interface KV {
    fun getItem(k: String): String?
    fun setItem(k: String, v: String)
    fun removeItem(k: String)
}

/** KV trong bộ nhớ (mặc định, và cho test). */
class MemoryKV : KV {
    val m = LinkedHashMap<String, String>()
    override fun getItem(k: String): String? = m[k]
    override fun setItem(k: String, v: String) {
        m[k] = v
    }
    override fun removeItem(k: String) {
        m.remove(k)
    }
}

/** Cấu hình JSON chung: bỏ qua trường lạ, không ghi trường tùy chọn đang null (game/stats/route như `undefined` của TS). */
val STORE_JSON: Json = Json { ignoreUnknownKeys = true }

private val RUN_LIST: KSerializer<List<RunRecord>> = ListSerializer(RunRecord.serializer())

class Store(storage: KV = MemoryKV(), nowFn: () -> Long) {
    private var kv: KV = storage
    private var now: () -> Long = nowFn

    fun init_store(storage: KV, nowFn: () -> Long) {
        kv = storage
        now = nowFn
    }

    fun save_session(s: SessionSnapshot): Boolean = try {
        val max = StoreConfig.maxTrackPoints
        val track = if (s.track.size > max) s.track.subList(s.track.size - max, s.track.size).toList() else s.track
        val out = s.copy(track = track, savedAt = now())
        kv.setItem(StoreConfig.sessionKey, STORE_JSON.encodeToString(SessionSnapshot.serializer(), out))
        true
    } catch (e: Exception) {
        false
    }

    fun load_session(): SessionSnapshot? = try {
        val raw = kv.getItem(StoreConfig.sessionKey)
        if (raw == null) null else decode_snapshot(Json.parseToJsonElement(raw))
    } catch (e: Exception) {
        null
    }

    fun clear_session() {
        try {
            kv.removeItem(StoreConfig.sessionKey)
        } catch (e: Exception) {
            // bỏ qua
        }
    }

    fun resume_session(): SessionSnapshot? = resume_snapshot(load_session())

    /**
     * Phần sau load_session() của [resume_session], cho người gọi đã có kết quả load_session() (tránh đọc và giải mã
     * snapshot lần hai lúc mở app): quá hạn thì xoá và trả null, còn hạn thì trả bản ở trạng thái tạm dừng.
     */
    fun resume_snapshot(loaded: SessionSnapshot?): SessionSnapshot? {
        val s = loaded ?: return null
        if ((now() - s.savedAt).toDouble() > StoreConfig.resumeMaxAgeMin * 60_000) {
            clear_session()
            return null
        }
        return s.copy(status = SessionStatus.PAUSED)
    }

    /** Như list_runs của TS: các phần tử object/mảng của danh sách đã lưu, chưa kiểm tra. */
    fun list_runs_raw(): List<JsonElement> = try {
        val raw = kv.getItem(StoreConfig.runsKey)
        if (raw == null) {
            emptyList()
        } else {
            val parsed = Json.parseToJsonElement(raw)
            if (parsed is JsonArray) parsed.filter(::is_obj) else emptyList()
        }
    } catch (e: Exception) {
        emptyList()
    }

    /** Lịch sử chạy, mới nhất trước. Khác TS: phần tử không giải mã được thành RunRecord bị bỏ qua. */
    fun list_runs(): List<RunRecord> {
        val raw = try {
            kv.getItem(StoreConfig.runsKey)
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        // Nhanh (lúc mở app, main thread): giải mã thẳng từ chuỗi, không dựng cây JsonElement rồi giải mã lại từng phần tử
        // (~2-3 lần nhanh hơn với lịch sử đầy). Chỉ dùng khi mọi phần tử đều hợp lệ; có phần tử hỏng thì đi đường chậm
        // ở dưới để bỏ riêng phần tử đó, cùng kết quả như trước.
        try {
            return STORE_JSON.decodeFromString(RUN_LIST, raw)
        } catch (e: Exception) {
            // rơi xuống đường chậm
        }
        return list_runs_raw().mapNotNull { if (it is JsonObject) try_decode(RunRecord.serializer(), it) else null }
    }

    /**
     * Thêm [r] vào đầu lịch sử. true nếu đã ghi. Không ném (quota...: false, không làm hỏng luồng kết thúc phiên).
     * Khác TS: lịch sử cũ đọc lỗi (KV ném) thì KHÔNG ghi (false) để không ghi đè cả lịch sử bằng một bản ghi. Giá trị cũ
     * đọc được nhưng không phải mảng JSON thì vẫn bị thay bằng danh sách mới như bản TS (đáp án vàng kiểm tra cả KV).
     */
    fun append_run(r: RunRecord): Boolean = try {
        val raw = kv.getItem(StoreConfig.runsKey)
        var old: List<JsonElement> = emptyList()
        if (raw != null) {
            val parsed = try {
                Json.parseToJsonElement(raw)
            } catch (e: Exception) {
                null
            }
            if (parsed is JsonArray) old = parsed.filter(::is_obj)
        }
        // Giữ nguyên các phần tử cũ (kể cả không hợp lệ) như bản TS
        val runs = (listOf(STORE_JSON.encodeToJsonElement(RunRecord.serializer(), r)) + old).take(StoreConfig.maxRuns)
        kv.setItem(StoreConfig.runsKey, JsonArray(runs).toString())
        true
    } catch (e: Exception) {
        false
    }

    /** Ghi đè cả lịch sử (đồng bộ cloud đã gộp xong). Trả false nếu không ghi được. */
    fun replace_runs(runs: List<JsonElement>): Boolean = try {
        kv.setItem(StoreConfig.runsKey, JsonArray(runs.take(StoreConfig.maxRuns)).toString())
        true
    } catch (e: Exception) {
        false
    }

    /** Xoá một lần chạy theo id. Trả true nếu có xoá. */
    fun delete_run(id: String): Boolean {
        val all = list_runs_raw()
        val kept = all.filter { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.content != id }
        return kept.size != all.size && replace_runs(kept)
    }

    /** Kho key-value bên dưới (cho trạng thái đồng bộ). */
    fun kv(): KV = kv

    fun clear_runs() {
        try {
            kv.removeItem(StoreConfig.runsKey)
        } catch (e: Exception) {
            // bỏ qua
        }
    }

    /** Tùy chọn người dùng (object hoặc mảng JSON như TS). Trả null nếu chưa có / hỏng; người gọi tự trộn với mặc định. */
    fun load_prefs(): JsonElement? = try {
        val raw = kv.getItem(StoreConfig.prefsKey)
        if (raw == null) null else Json.parseToJsonElement(raw).takeIf(::is_obj)
    } catch (e: Exception) {
        null
    }

    fun save_prefs(p: JsonElement): Boolean = try {
        kv.setItem(StoreConfig.prefsKey, p.toString())
        true
    } catch (e: Exception) {
        false
    }

    /** load_prefs của src/prefs.ts: đọc prefs đã lưu, trường hỏng dùng mặc định. */
    fun read_saved_prefs(navLanguage: String? = null): Prefs = read_prefs(load_prefs()?.let(::json_to_any), navLanguage)

    /** save_prefs của src/prefs.ts. */
    fun save_prefs(p: Prefs): Boolean = save_prefs(prefs_to_json(p))

    /** Lần read_exp_wallet gần nhất bị lỗi đọc (KV ném): giá trị đã lưu chưa biết, không được ghi đè. */
    private var walletUnreadable = false

    /** Ví EXP bền (bản native). Chưa có / hỏng → 0. */
    fun read_exp_wallet(): Int = try {
        val raw = kv.getItem(RewardsConfig.walletKey)
        walletUnreadable = false
        raw?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }?.toInt() ?: 0
    } catch (e: Exception) {
        walletUnreadable = true
        0
    }

    /**
     * Ghi ví. Không ghi khi giá trị đã lưu không đọc được (lần đọc trước hoặc lần đọc ở đây ném lỗi): số dư trong bộ nhớ
     * lúc đó bắt đầu từ 0 và sẽ ghi đè số dư thật. Giá trị cũ có nhưng không phải số thì giữ lại dưới khoá
     * walletKey + CORRUPT_SUFFIX trước khi ghi.
     */
    fun write_exp_wallet(exp: Int) {
        try {
            if (walletUnreadable) return
            val raw = kv.getItem(RewardsConfig.walletKey)
            if (raw != null && raw.trim().toDoubleOrNull() == null) kv.setItem(RewardsConfig.walletKey + CORRUPT_SUFFIX, raw)
            kv.setItem(RewardsConfig.walletKey, maxOf(0, exp).toString())
        } catch (e: Exception) {
            // quota / lỗi đọc: bỏ qua
        }
    }

    companion object {
        /** Hậu tố khoá giữ giá trị ví gốc không phải số trước khi ghi giá trị mới. */
        const val CORRUPT_SUFFIX = ".corrupt"
    }
}

// --- Kiểm tra dữ liệu đã lưu (port valid_snapshot) ---

/** typeof v === 'object' && v !== null: object hoặc mảng JSON. */
private fun is_obj(v: JsonElement?): Boolean = v is JsonObject || v is JsonArray

private fun is_num(v: JsonElement?): Boolean =
    v is JsonPrimitive && v !is JsonNull && !v.isString && v.doubleOrNull?.isFinite() == true

/** v[k] của JS (mảng và giá trị khác: không có trường). */
private fun field(v: JsonElement?, k: String): JsonElement? = (v as? JsonObject)?.get(k)

private fun valid_latlng(v: JsonElement?): Boolean = is_obj(v) && is_num(field(v, "lat")) && is_num(field(v, "lng"))

private fun valid_fix(v: JsonElement?): Boolean =
    valid_latlng(v) && is_num(field(v, "accuracy")) && is_num(field(v, "timestamp")) && is_num(field(v, "speedMps"))

private fun is_str(v: JsonElement?, value: String? = null): Boolean =
    v is JsonPrimitive && v.isString && (value == null || v.content == value)

fun valid_snapshot(v: JsonElement): Boolean {
    if (v !is JsonObject) return false
    val sv = v["schemaVersion"]
    if (!is_num(sv) || (sv as JsonPrimitive).doubleOrNull != StoreConfig.schemaVersion.toDouble()) return false
    if (!is_str(v["id"])) return false
    if (!is_str(v["status"], "running") && !is_str(v["status"], "paused")) return false
    if (!is_num(v["startedAt"]) || !is_num(v["savedAt"]) || !is_num(v["elapsedS"]) || !is_num(v["distanceM"])) return false
    val lf = v["lastFix"]
    if (lf !is JsonNull && !valid_fix(lf)) return false // thiếu (undefined) cũng không hợp lệ, như TS
    val track = v["track"] as? JsonArray ?: return false
    if (!track.all { valid_latlng(it) && is_num(field(it, "t")) }) return false
    val mock = v["mock"]
    if (mock !is JsonPrimitive || mock is JsonNull || mock.isString || mock.booleanOrNull == null) return false
    return true
}

private fun <T> try_decode(s: KSerializer<T>, e: JsonElement): T? = try {
    STORE_JSON.decodeFromJsonElement(s, e)
} catch (ex: Exception) {
    null
}

/**
 * Snapshot hợp lệ → SessionSnapshot. game/stats bản TS không kiểm tra: hỏng thì bỏ (null = dùng mặc định).
 * Khác TS: timestamp không nguyên (không xảy ra với Date.now()) làm snapshot bị loại; trường lạ bị bỏ.
 */
fun decode_snapshot(v: JsonElement): SessionSnapshot? {
    if (!valid_snapshot(v)) return null
    val obj = v as JsonObject
    val base = try_decode(SessionSnapshot.serializer(), JsonObject(obj - "game" - "stats" - "rewards")) ?: return null
    return base.copy(
        game = obj["game"]?.let { try_decode(GameSettingsSerializer, it) },
        stats = obj["stats"]?.let { try_decode(RunStats.serializer(), it) },
        rewards = obj["rewards"]?.let { try_decode(RewardsState.serializer(), it) },
    )
}

// --- Prefs <-> JSON (cùng thứ tự trường như default_prefs của TS) ---

fun prefs_to_json(p: Prefs): JsonObject = JsonObject(
    linkedMapOf(
        "version" to JsonPrimitive(p.version),
        "lang" to JsonPrimitive(p.lang.id),
        "onboarded" to JsonPrimitive(p.onboarded),
        "preset" to JsonPrimitive(p.preset.id),
        "custom" to JsonObject(
            linkedMapOf(
                "hordeSize" to JsonPrimitive(p.custom.hordeSize),
                "zombieSpeedKmh" to JsonPrimitive(p.custom.zombieSpeedKmh),
                "durationMin" to JsonPrimitive(p.custom.durationMin),
            ),
        ),
        "mock" to JsonPrimitive(p.mock),
        "voice" to JsonPrimitive(p.voice),
        "voiceURI" to JsonPrimitive(p.voiceURI),
        "voiceRate" to JsonPrimitive(p.voiceRate),
        "beep" to JsonPrimitive(p.beep),
        "vibrate" to JsonPrimitive(p.vibrate),
        "autoPause" to JsonPrimitive(p.autoPause),
        "largeText" to JsonPrimitive(p.largeText),
        "difficulty" to JsonPrimitive(p.difficulty.id),
        "mapSource" to JsonPrimitive(p.mapSource),
        "mapCustomUrl" to JsonPrimitive(p.mapCustomUrl),
        "voicePacks" to JsonObject(p.voicePacks.entries.associate { (l, id) -> l.id to JsonPrimitive(id) }),
    ),
)

/** JsonElement → Map/List/String/Double/Boolean/null (dạng read_prefs nhận). */
fun json_to_any(e: JsonElement): Any? = when (e) {
    is JsonNull -> null
    is JsonObject -> LinkedHashMap<String, Any?>().also { m -> e.forEach { (k, v) -> m[k] = json_to_any(v) } }
    is JsonArray -> e.map(::json_to_any)
    is JsonPrimitive -> if (e.isString) e.content else e.booleanOrNull ?: e.doubleOrNull
}
