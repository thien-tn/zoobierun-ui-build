// Đồng bộ cloud (tùy chọn, sau khi đăng nhập): trạng thái bền, dựng yêu cầu /v1/sync và áp kết quả trả về.
// Thuần logic, không gọi mạng: app (Android/iOS) lo HTTP và đăng nhập Google, rồi gọi các hàm ở đây.
// Quy tắc của server (server/README.md): lần chạy bất biến, gộp theo id; xoá thắng ghi; cài đặt thì updatedAt lớn hơn thắng.
package com.thientn.zombierun.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

object SyncConfig {
    const val stateKey: String = "zr.sync.v1"
    const val baseUrl: String = "https://sync.invalid/api" // stub: bản kiểm tra CI, không có địa chỉ máy chủ

    /**
     * OAuth client ID loại "Web application" của project Google Cloud (không phải bí mật). App dùng nó làm
     * serverClientId khi xin Google ID token; server kiểm tra token có đúng audience này (GOOGLE_CLIENT_IDS).
     * Để trống = ẩn nút đăng nhập.
     */
    const val googleWebClientId: String = ""

    /** Số lần chạy / id xoá tối đa mỗi lần gọi (server nhận tới 500). */
    const val maxPush: Int = 200

    /** Các trường Prefs được đồng bộ. Không gồm trường riêng của máy: onboarded, mock, voiceURI, mapSource, mapCustomUrl. */
    val prefKeys: List<String> = listOf(
        "lang", "preset", "custom", "voice", "voiceRate", "beep", "vibrate", "autoPause", "largeText", "difficulty", "voicePacks",
    )

    /** Khoá trong tài liệu cài đặt trên server: EXP ròng (kiếm trừ tiêu) của từng thiết bị. */
    const val expKey: String = "exp"
}

@Serializable
data class SyncAccount(val id: String, val email: String? = null, val name: String? = null)

/**
 * Trạng thái đồng bộ lưu trên máy (Store, khoá [SyncConfig.stateKey]). Chưa đăng nhập: token == null, app chạy như cũ.
 * Ví EXP: mỗi thiết bị chỉ ghi phần ròng của chính nó (ví trên máy trừ [expOthers]); ví = tổng mọi thiết bị.
 */
@Serializable
data class SyncState(
    val deviceId: String,
    val account: SyncAccount? = null,
    val token: String? = null,
    val cursor: Long = 0,
    /** Đã nhận trả lời đầu tiên sau khi đăng nhập (trước đó không đẩy cài đặt, để không đè bản trên server). */
    val pulled: Boolean = false,
    /** Id các lần chạy trên máy đã có trên server. */
    val synced: List<String> = emptyList(),
    val pendingDeletes: List<String> = emptyList(),
    /** Người dùng bấm "Xoá lịch sử" khi đã đăng nhập: xoá mọi lần chạy của tài khoản ở lần đồng bộ tới. */
    val pendingClear: Boolean = false,
    val prefsDirty: Boolean = false,
    val prefsUpdatedAt: Long = 0,
    /** EXP ròng của các thiết bị khác (theo bản cài đặt gần nhất từ server). */
    val expOthers: Map<String, Int> = emptyMap(),
    /** EXP ròng của máy này mà server đang giữ; null = chưa gửi lần nào. */
    val expPushed: Int? = null,
    /** Tài khoản gắn với [expOthers] (giữ qua đăng xuất để đăng nhập lại không cộng EXP hai lần). */
    val expAccountId: String? = null,
    val syncRoutes: Boolean = true,
    val lastSyncAt: Long = 0,
) {
    val signedIn: Boolean get() = token != null && account != null
}

/** Dữ liệu trên máy tại thời điểm gọi. runs = Store.list_runs_raw() (giữ nguyên JSON, kể cả trường lạ). */
data class SyncLocal(val runs: List<JsonElement>, val prefs: Prefs, val wallet: Int)

/** Kết quả áp trả lời của server. Trường null = không đổi, app không cần ghi lại. */
data class SyncApplied(val state: SyncState, val runs: List<JsonElement>?, val prefs: Prefs?, val wallet: Int?)

private fun run_id(r: JsonElement): String? = ((r as? JsonObject)?.get("id") as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun run_started(r: JsonElement): Double = ((r as? JsonObject)?.get("startedAt") as? JsonPrimitive)?.doubleOrNull ?: 0.0
private fun is_mock(r: JsonElement): Boolean = ((r as? JsonObject)?.get("mock") as? JsonPrimitive)?.booleanOrNull == true
private fun own_exp(st: SyncState, wallet: Int): Int = wallet - st.expOthers.values.sum()

fun load_sync_state(kv: KV, newDeviceId: () -> String): SyncState {
    val saved = try {
        kv.getItem(SyncConfig.stateKey)?.let { STORE_JSON.decodeFromString(SyncState.serializer(), it) }
    } catch (e: Exception) {
        null
    }
    return saved ?: SyncState(deviceId = newDeviceId()).also { save_sync_state(kv, it) }
}

fun save_sync_state(kv: KV, st: SyncState) {
    try {
        kv.setItem(SyncConfig.stateKey, STORE_JSON.encodeToString(SyncState.serializer(), st))
    } catch (e: Exception) {
        // quota: bỏ qua
    }
}

/** Sau khi server trả token cho Google ID token. Dữ liệu trên máy được giữ và sẽ gộp lên tài khoản. */
fun sync_signed_in(st: SyncState, account: SyncAccount, token: String): SyncState {
    val same = st.expAccountId == account.id
    return SyncState(
        deviceId = st.deviceId,
        account = account,
        token = token,
        expOthers = if (same) st.expOthers else emptyMap(),
        expAccountId = account.id,
        syncRoutes = st.syncRoutes,
    )
}

/** Đăng xuất (forget = true khi tài khoản đã bị xoá trên server). Dữ liệu trên máy giữ nguyên. */
fun sync_signed_out(st: SyncState, forget: Boolean = false): SyncState = SyncState(
    deviceId = st.deviceId,
    expOthers = if (forget) emptyMap() else st.expOthers,
    expAccountId = if (forget) null else st.expAccountId,
    syncRoutes = st.syncRoutes,
)

/** Người dùng xoá các lần chạy trên máy: xếp hàng để xoá trên server (không làm gì khi chưa đăng nhập). */
fun sync_mark_deleted(st: SyncState, ids: Collection<String>): SyncState =
    if (!st.signedIn) st else st.copy(pendingDeletes = (st.pendingDeletes + ids).distinct(), synced = st.synced - ids.toSet())

fun sync_mark_cleared(st: SyncState): SyncState =
    if (!st.signedIn) st else st.copy(pendingClear = true, pendingDeletes = emptyList(), synced = emptyList())

fun sync_mark_prefs_changed(st: SyncState, old: Prefs, new: Prefs): SyncState =
    if (!st.signedIn || synced_prefs(old) == synced_prefs(new)) st else st.copy(prefsDirty = true)

/** Phần Prefs được đồng bộ, dạng JSON. */
fun synced_prefs(p: Prefs): JsonObject {
    val all = prefs_to_json(p)
    return JsonObject(SyncConfig.prefKeys.mapNotNull { k -> all[k]?.let { k to it } }.toMap())
}

/** Còn gì cần đẩy lên không (app gọi lại sync khi true, tối đa vài vòng). */
fun sync_needs_push(st: SyncState, local: SyncLocal): Boolean {
    if (!st.signedIn) return false
    if (st.pendingClear || st.pendingDeletes.isNotEmpty()) return true
    if (st.pulled && (st.prefsDirty || st.expPushed != own_exp(st, local.wallet))) return true
    val synced = st.synced.toSet()
    return local.runs.any { r -> run_id(r)?.let { it !in synced } == true && !is_mock(r) }
}

/** Thân yêu cầu POST /v1/sync. Ván Mock GPS không gửi; lộ trình GPS bị bỏ khi người dùng tắt [SyncState.syncRoutes]. */
fun build_sync_request(st: SyncState, local: SyncLocal, nowMs: Long): JsonObject {
    val synced = st.synced.toSet()
    val runs = local.runs.asSequence()
        .filter { r -> run_id(r)?.let { it !in synced } == true && !is_mock(r) }
        .take(SyncConfig.maxPush)
        .map { r -> if (st.syncRoutes) r else JsonObject((r as JsonObject).filterKeys { it != "route" }) }
        .toList()
    val out = linkedMapOf<String, JsonElement>(
        "cursor" to JsonPrimitive(st.cursor),
        "runs" to JsonArray(runs),
        "deletedRunIds" to JsonArray(st.pendingDeletes.take(SyncConfig.maxPush).map(::JsonPrimitive)),
    )
    val own = own_exp(st, local.wallet)
    if (st.pulled && (st.prefsDirty || st.expPushed != own)) {
        val exp = JsonObject((st.expOthers + (st.deviceId to own)).mapValues { JsonPrimitive(it.value) })
        out["prefs"] = JsonObject(
            mapOf(
                "data" to JsonObject(synced_prefs(local.prefs) + (SyncConfig.expKey to exp)),
                "updatedAt" to JsonPrimitive(maxOf(nowMs, st.prefsUpdatedAt + 1)),
            ),
        )
    }
    return JsonObject(out)
}

/**
 * Áp trả lời của /v1/sync. [local] là dữ liệu trên máy LÚC NÀY (có thể đã có thêm lần chạy so với lúc dựng [request]);
 * [request] là thân đã gửi. Ném IllegalArgumentException nếu trả lời không đúng dạng.
 */
fun apply_sync_response(st: SyncState, local: SyncLocal, request: JsonObject, response: JsonObject, nowMs: Long): SyncApplied {
    val cursor = (response["cursor"] as? JsonPrimitive)?.longOrNull ?: throw IllegalArgumentException("cursor")
    val remoteRuns = (response["runs"] as? JsonArray ?: JsonArray(emptyList())).filter { run_id(it) != null }
    val remoteDeleted = (response["deletedRunIds"] as? JsonArray ?: JsonArray(emptyList()))
        .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.toSet()
    val pushed = (request["runs"] as? JsonArray).orEmpty().mapNotNull(::run_id)
    val sentDeletes = (request["deletedRunIds"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }.toSet()

    // --- lần chạy: bỏ cái đã xoá ở nơi khác, thêm cái mới từ thiết bị khác, mới nhất trước
    var runs: List<JsonElement>? = null
    val localIds = local.runs.mapNotNull(::run_id).toSet()
    val incoming = remoteRuns.filter { run_id(it) !in localIds && run_id(it) !in remoteDeleted }.distinctBy(::run_id)
    if (incoming.isNotEmpty() || localIds.any { it in remoteDeleted }) {
        runs = (local.runs.filter { run_id(it) !in remoteDeleted } + incoming)
            .sortedByDescending(::run_started) // sắp xếp ổn định: cùng thời điểm thì giữ thứ tự cũ
            .take(StoreConfig.maxRuns)
    }
    val keptIds = (runs ?: local.runs).mapNotNull(::run_id).toSet()
    val synced = (st.synced + pushed + remoteRuns.mapNotNull(::run_id)).distinct().filter { it in keptIds && it !in remoteDeleted }

    // --- cài đặt + ví EXP
    var st2 = st.copy(
        cursor = cursor,
        pulled = true,
        synced = synced,
        pendingDeletes = st.pendingDeletes.filter { it !in sentDeletes },
        lastSyncAt = nowMs,
    )
    var prefs: Prefs? = null
    var wallet: Int? = null
    val remotePrefs = response["prefs"] as? JsonObject
    val sentPrefs = request["prefs"] as? JsonObject
    if (remotePrefs != null) {
        val data = remotePrefs["data"] as? JsonObject ?: throw IllegalArgumentException("prefs.data")
        val merged = JsonObject(prefs_to_json(local.prefs) + data.filterKeys { it in SyncConfig.prefKeys })
        prefs = read_prefs(json_to_any(merged)).copy(
            // read_prefs chỉ đọc các trường nó biết; giữ nguyên trường riêng của máy
            onboarded = local.prefs.onboarded, mock = local.prefs.mock, voiceURI = local.prefs.voiceURI,
            mapSource = local.prefs.mapSource, mapCustomUrl = local.prefs.mapCustomUrl,
        ).takeIf { it != local.prefs }
        val exp = (data[SyncConfig.expKey] as? JsonObject).orEmpty()
            .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.let { k to it.toInt() } }.toMap()
        val own = own_exp(st, local.wallet)
        val others = exp - st.deviceId
        wallet = maxOf(0, own + others.values.sum()).takeIf { it != local.wallet }
        st2 = st2.copy(
            prefsDirty = false,
            prefsUpdatedAt = (remotePrefs["updatedAt"] as? JsonPrimitive)?.longOrNull ?: st.prefsUpdatedAt,
            expOthers = others,
            expPushed = exp[st.deviceId],
        )
    } else if (sentPrefs != null) {
        // Server nhận bản của máy này.
        val sentExp = ((sentPrefs["data"] as? JsonObject)?.get(SyncConfig.expKey) as? JsonObject)?.get(st.deviceId) as? JsonPrimitive
        st2 = st2.copy(
            prefsDirty = false,
            prefsUpdatedAt = (sentPrefs["updatedAt"] as? JsonPrimitive)?.longOrNull ?: st.prefsUpdatedAt,
            expPushed = sentExp?.doubleOrNull?.toInt(),
        )
    }
    return SyncApplied(st2, runs, prefs, wallet)
}
