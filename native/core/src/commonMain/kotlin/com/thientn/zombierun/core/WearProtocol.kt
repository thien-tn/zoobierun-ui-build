// Giao thức điện thoại <-> đồng hồ (Wear OS bây giờ, watchOS sau này).
// Điện thoại chạy toàn bộ game; đồng hồ chỉ hiển thị radar, rung và gửi nhịp tim + lệnh tạm dừng/tiếp tục/kết thúc.
// Gói tin là JSON gọn (khóa 1-3 ký tự) để mỗi tin nhắn Bluetooth < 300 byte.
@file:Suppress("FunctionName", "FunctionNaming")

package com.thientn.zombierun.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.ceil
import kotlin.math.roundToInt

object WearPaths {
    /** Điện thoại -> đồng hồ: [WatchState] (ghi đè trạng thái trước). */
    const val STATE = "/zr/state"

    /** Điện thoại -> đồng hồ: [WatchEvent] một lần (rung, thông báo ngắn). */
    const val EVENT = "/zr/event"

    /** Đồng hồ -> điện thoại: [WatchCommand.id] dạng UTF-8. */
    const val CMD = "/zr/cmd"

    /** Đồng hồ -> điện thoại: nhịp tim (bpm) dạng chuỗi số UTF-8. */
    const val HR = "/zr/hr"

    /**
     * Đồng hồ -> điện thoại: lịch sử phiên solo, mỗi phiên một DataItem `/zr/run/<RunRecord.id>` (DataClient, đồng bộ
     * lại khi kết nối lại). Nội dung = RunRecord JSON cùng định dạng Store. Điện thoại nhập rồi xoá DataItem.
     */
    const val RUN = "/zr/run"

    /**
     * Điện thoại -> đồng hồ: kết thúc phiên companion, DataItem bền ([SessionEnd]). Tin STATE ENDED qua MessageClient
     * có thể mất (Bluetooth chập chờn, điện thoại dừng dịch vụ ngay sau đó); DataItem được Play Services đồng bộ lại
     * khi kết nối lại, nên đồng hồ luôn gỡ được thông báo "đang chạy" và hiện kết quả.
     */
    const val SESSION = "/zr/session"

    /** Capability mà app đồng hồ khai báo trong res/values/wear.xml. */
    const val CAPABILITY_WATCH = "zombierun_watch"

    /** Capability mà app điện thoại khai báo. */
    const val CAPABILITY_PHONE = "zombierun_phone"

    /**
     * URI đồng hồ mở trên điện thoại (RemoteActivityHelper, chế độ Ghép) để người dùng bấm Bắt đầu ở đó.
     * RemoteActivityHelper chỉ gửi ACTION_VIEW + CATEGORY_BROWSABLE + URI (bỏ package / component), nên app điện thoại
     * cần intent-filter VIEW/BROWSABLE/DEFAULT với scheme "zoobierun", host "run" (xem native/docs/wear.md).
     */
    const val PHONE_LAUNCH_URI = "zoobierun://run"
}

/**
 * Chế độ chạy chọn trên đồng hồ (cài đặt "Chế độ", lưu trên đồng hồ):
 * AUTO = ghép nếu điện thoại ở gần, không thì độc lập; SOLO = luôn dùng GPS đồng hồ; PAIRED = điện thoại chạy game,
 * đồng hồ chỉ là màn hình phụ (GPS đồng hồ tắt: tiết kiệm pin nhất).
 */
enum class WatchRunMode(val id: String) {
    AUTO("auto"), SOLO("solo"), PAIRED("paired");

    /** Thứ tự đổi khi chạm chip: Tự động → Độc lập → Ghép → Tự động. */
    fun next(): WatchRunMode = entries[(ordinal + 1) % entries.size]

    companion object {
        fun from_id(id: String?): WatchRunMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

/**
 * Điện thoại có ZoobieRun (capability zombierun_phone, FILTER_REACHABLE) đang ở đâu.
 * NEARBY = nối trực tiếp (Bluetooth, Node.isNearby); REMOTE = chỉ qua cloud / Wi-Fi; NONE = không thấy; UNKNOWN = chưa tra.
 */
enum class PhoneReach { UNKNOWN, NONE, REMOTE, NEARBY }

/** Bấm Bắt đầu trên đồng hồ thì làm gì. ASK_SOLO = đã chọn Ghép nhưng không thấy điện thoại: hỏi chạy độc lập lần này. */
enum class WatchStartPlan { SOLO, PAIRED, ASK_SOLO }

fun plan_watch_start(mode: WatchRunMode, reach: PhoneReach): WatchStartPlan = when (mode) {
    WatchRunMode.SOLO -> WatchStartPlan.SOLO
    // Tự động: chỉ ghép khi điện thoại ở ngay bên (Bluetooth); qua cloud thì điện thoại có thể đang ở nhà.
    WatchRunMode.AUTO -> if (reach == PhoneReach.NEARBY) WatchStartPlan.PAIRED else WatchStartPlan.SOLO
    // Ghép: người dùng đã chọn; chưa tra xong (UNKNOWN) vẫn thử mở trên điện thoại, chỉ hỏi khi chắc là không có.
    WatchRunMode.PAIRED -> if (reach == PhoneReach.NONE) WatchStartPlan.ASK_SOLO else WatchStartPlan.PAIRED
}

/** Khuyên chuyển sang Ghép (tiết kiệm pin đồng hồ): đang chọn Độc lập, điện thoại ở gần, người dùng chưa bỏ qua. */
fun should_suggest_paired(mode: WatchRunMode, reach: PhoneReach, dismissed: Boolean): Boolean =
    mode == WatchRunMode.SOLO && reach == PhoneReach.NEARBY && !dismissed

/**
 * Lệnh từ đồng hồ. Đồng hồ không bắt đầu phiên (Android cấm bật dịch vụ vị trí từ nền): chỉ điều khiển phiên đang chạy.
 * USE_* = dùng vật phẩm [item] (EXP), id "use:<ItemKind.id>"; điện thoại gọi RunRepository.useItem.
 */
enum class WatchCommand(val id: String, val item: ItemKind? = null) {
    PAUSE("pause"), RESUME("resume"), END("end"),
    USE_FREEZE("use:freeze", ItemKind.FREEZE),
    USE_DECOY("use:decoy", ItemKind.DECOY),
    USE_SMITE("use:smite", ItemKind.SMITE),
    USE_BOMB("use:bomb", ItemKind.BOMB),
    ;

    companion object {
        fun from_id(id: String?): WatchCommand? = entries.firstOrNull { it.id == id }

        /** Lệnh dùng vật phẩm [kind]. */
        fun use(kind: ItemKind): WatchCommand = entries.first { it.item == kind }
    }
}

/** Câu ngắn (vi/ja/en) cho kết quả dùng vật phẩm không thành công; OK → null. Đồng hồ hiện ở đáy màn hình. */
fun item_result_text(r: ItemResult, lang: Lang): String? {
    val i = when (r) {
        ItemResult.OK -> return null
        ItemResult.NOT_RUNNING -> 0
        ItemResult.NOT_ENOUGH_EXP -> 1
        ItemResult.COOLDOWN -> 2
        ItemResult.NO_TARGET -> 3
        ItemResult.LIMIT -> 4
    }
    val table = when (lang) {
        Lang.VI -> ITEM_RESULT_VI
        Lang.JA -> ITEM_RESULT_JA
        Lang.EN -> ITEM_RESULT_EN
    }
    return table[i]
}

private val ITEM_RESULT_VI = listOf("Chỉ dùng khi đang chạy", "Chưa đủ EXP", "Đang hồi chiêu", "Không có zombie", "Đã dùng rồi")
private val ITEM_RESULT_JA = listOf("ラン中のみ使えます", "EXPが足りません", "クールダウン中", "ゾンビがいません", "使用済みです")
private val ITEM_RESULT_EN = listOf("Only while running", "Not enough EXP", "Cooling down", "No zombie in range", "Already used")

/** Một zombie trên radar đồng hồ. b = hướng (độ, 0 = phía trước nếu có hướng chạy, không thì Bắc), d = mét, k = loại. */
@Serializable
data class WatchBlip(val b: Int, val d: Int, val k: String)

/**
 * Trạng thái hiển thị trên đồng hồ.
 * ph = SessionPhase.id, el/rem = giây đã chạy/còn lại, dist = mét, pace = giây/km (null khi chưa chạy),
 * th = ThreatLevel.id, nd/nb = khoảng cách/hướng zombie gần nhất, hd = true nếu b tương đối theo hướng chạy,
 * zs = các zombie trong tầm radar (gần nhất trước), lang = Lang.id, mock = GPS giả.
 * EXP + vật phẩm (null / rỗng = không có, gói tin cũ vẫn giải mã được): exp = ví EXP, rx = EXP của phiên này,
 * us = id các vật phẩm dùng được ngay (ItemKind.id, theo thứ tự ItemKind), fz = giây đóng băng còn lại,
 * cd = giây hồi chiêu còn lại.
 */
@Serializable
data class WatchState(
    val v: Int = WEAR_PROTOCOL_VERSION,
    val ph: String,
    val el: Int,
    val rem: Int,
    val dist: Int,
    val pace: Int? = null,
    val th: String,
    val nd: Int? = null,
    val nb: Int? = null,
    val hd: Boolean = false,
    val zs: List<WatchBlip> = emptyList(),
    val lang: String = Lang.VI.id,
    val mock: Boolean = false,
    val exp: Int? = null,
    val rx: Int? = null,
    val us: List<String> = emptyList(),
    val fz: Int? = null,
    val cd: Int? = null,
    /** true = đang chạy mà không có dữ liệu đường (zombie đuổi thẳng, xuất hiện quanh người chạy). null = bình thường. */
    val ro: Boolean? = null,
)

/** Sự kiện một lần. t = tên mẫu rung trong FEEDBACK_CONFIG.vibrate (warning/approach/danger/caught/survived), msg = câu ngắn đã dịch. */
@Serializable
data class WatchEvent(val t: String, val msg: String? = null)

const val WEAR_PROTOCOL_VERSION = 1

/** Bán kính radar trên đồng hồ (m): rộng hơn ngưỡng "lại gần" để thấy zombie từ xa. */
const val WATCH_RADAR_RANGE_M = 250.0
const val WATCH_MAX_BLIPS = 8

private val wearJson = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

fun encode_watch_state(s: WatchState): ByteArray = wearJson.encodeToString(s).encodeToByteArray()
fun decode_watch_state(b: ByteArray): WatchState? = runCatching { wearJson.decodeFromString<WatchState>(b.decodeToString()) }.getOrNull()
/** Nội dung DataItem [WearPaths.SESSION]: trạng thái cuối cùng (ENDED, hoặc IDLE khi phiên bị huỷ lúc chờ GPS) + lúc kết thúc (giờ hệ thống điện thoại, ms). */
@Serializable
data class SessionEnd(val t: Long, val s: WatchState)

fun encode_session_end(e: SessionEnd): ByteArray = wearJson.encodeToString(e).encodeToByteArray()
fun decode_session_end(b: ByteArray): SessionEnd? =
    runCatching { wearJson.decodeFromString<SessionEnd>(b.decodeToString()) }.getOrNull()?.takeIf { it.s.ph == SessionPhase.ENDED.id || it.s.ph == SessionPhase.IDLE.id }

/** Lệch giờ điện thoại / đồng hồ chấp nhận được khi so [SessionEnd.t] với lúc đồng hồ thấy phiên mới. */
const val SESSION_END_SKEW_MS = 30_000L

/**
 * Đồng hồ có áp dụng [end] (DataItem kết thúc phiên) không:
 * - đã áp dụng đúng trạng thái này rồi (tin STATE ENDED đã tới, hoặc DataItem được giao lại) → không;
 * - đồng hồ đang hiện một phiên khác bắt đầu SAU lúc [end] kết thúc (DataItem cũ tới muộn) → không;
 * - còn lại (đang chạy / không có trạng thái mà thông báo "đang chạy" có thể còn treo) → có.
 * [activeSinceWallMs]: giờ hệ thống đồng hồ lúc thấy phiên đang hiện chuyển sang ARMING/RUNNING/PAUSED (0 = không rõ).
 */
fun should_apply_session_end(current: WatchState?, activeSinceWallMs: Long, lastEnded: WatchState?, end: SessionEnd): Boolean {
    if (end.s.ph != SessionPhase.ENDED.id && end.s.ph != SessionPhase.IDLE.id) return false
    if (lastEnded == end.s || current == end.s) return false
    val active = current != null &&
        (current.ph == SessionPhase.ARMING.id || current.ph == SessionPhase.RUNNING.id || current.ph == SessionPhase.PAUSED.id)
    if (active && activeSinceWallMs > end.t + SESSION_END_SKEW_MS) return false
    return true
}

fun encode_watch_event(e: WatchEvent): ByteArray = wearJson.encodeToString(e).encodeToByteArray()
fun decode_watch_event(b: ByteArray): WatchEvent? = runCatching { wearJson.decodeFromString<WatchEvent>(b.decodeToString()) }.getOrNull()

// --- Lịch sử phiên solo: đồng hồ -> điện thoại ---

/** Đường DataItem của một phiên; id của core ("run-" + base36) chỉ có [a-z0-9-] nên an toàn trong URI. */
fun run_record_path(id: String): String = WearPaths.RUN + "/" + id

/** Id phiên từ đường DataItem, null nếu không phải `/zr/run/<id>`. */
fun run_id_from_path(path: String?): String? {
    val prefix = WearPaths.RUN + "/"
    if (path == null || !path.startsWith(prefix)) return null
    return path.substring(prefix.length).takeIf { it.isNotEmpty() && '/' !in it }
}

fun encode_run_record(r: RunRecord): ByteArray = STORE_JSON.encodeToString(RunRecord.serializer(), r).encodeToByteArray()
fun decode_run_record(b: ByteArray): RunRecord? =
    runCatching { STORE_JSON.decodeFromString(RunRecord.serializer(), b.decodeToString()) }.getOrNull()
        ?.takeIf { it.id.isNotEmpty() && it.distanceM.isFinite() && it.durationS.isFinite() && it.avgSpeedMps.isFinite() }

/**
 * Cách nhập [incoming] vào lịch sử [existing] (mới nhất trước, như Store.list_runs).
 * - SKIP: đã có (cùng id) hoặc cũ hơn mọi phiên khi lịch sử đã đầy [max].
 * - PREPEND: mới nhất → Store.append_run giữ nguyên phần còn lại.
 * - REBUILD: phiên cũ hơn phiên đầu (đồng hồ đồng bộ muộn) → ghi lại cả danh sách theo [merged].
 */
enum class RunImport { SKIP, PREPEND, REBUILD }

data class RunImportPlan(val action: RunImport, val merged: List<RunRecord>)

fun plan_run_import(existing: List<RunRecord>, incoming: RunRecord, max: Int = StoreConfig.maxRuns): RunImportPlan {
    if (existing.any { it.id == incoming.id }) return RunImportPlan(RunImport.SKIP, existing)
    val first = existing.firstOrNull()
    if (first == null || incoming.startedAt >= first.startedAt) {
        return RunImportPlan(RunImport.PREPEND, (listOf(incoming) + existing).take(max))
    }
    val merged = (existing + incoming).sortedByDescending { it.startedAt }.take(max)
    if (merged.none { it.id == incoming.id }) return RunImportPlan(RunImport.SKIP, existing)
    return RunImportPlan(RunImport.REBUILD, merged)
}

/** Tóm tắt SessionView cho đồng hồ. */
fun watch_state_from_view(
    v: SessionView,
    lang: Lang,
    rangeM: Double = WATCH_RADAR_RANGE_M,
    maxBlips: Int = WATCH_MAX_BLIPS,
): WatchState {
    val fix = v.fix
    val heading = fix?.headingDeg
    val blips = if (fix == null) {
        emptyList()
    } else {
        val me = LatLng(fix.lat, fix.lng)
        v.zombies.asSequence()
            .map { z -> z to haversine_distance(me, z.pos) }
            .filter { it.second <= rangeM }
            .sortedBy { it.second }
            .take(maxBlips)
            .map { (z, d) ->
                val abs = bearing(me, z.pos)
                val rel = if (heading != null) normalize_deg(abs - heading) else abs
                WatchBlip(b = rel.roundToInt() % 360, d = d.roundToInt(), k = z.kind.id)
            }
            .toList()
    }
    val r = v.rewards
    val hasRewards = r != RewardsView.EMPTY
    val pace = if (v.avgSpeedMps > 0.3 && v.distanceM >= 50) (1000.0 / v.avgSpeedMps).roundToInt() else null
    return WatchState(
        ph = v.phase.id,
        el = v.elapsedS.roundToInt(),
        rem = v.remainingS.roundToInt().coerceAtLeast(0),
        dist = v.distanceM.roundToInt(),
        pace = pace,
        th = v.threat.id,
        nd = v.nearest?.distanceM?.roundToInt(),
        nb = v.nearest?.let { n -> (if (heading != null) n.relDeg else n.compass * 45.0).let { normalize_deg(it).roundToInt() % 360 } },
        hd = heading != null,
        zs = blips,
        lang = lang.id,
        mock = v.mock,
        exp = if (hasRewards) r.wallet else null,
        rx = if (hasRewards) r.runExp else null,
        us = if (r.usable.isEmpty()) emptyList() else ItemKind.entries.filter { it in r.usable }.map { it.id },
        fz = r.freezeLeftS.takeIf { it > 0 }?.let { ceil(it).toInt() },
        cd = r.cooldownLeftS.takeIf { it > 0 }?.let { ceil(it).toInt() },
        ro = true.takeIf { v.roadOffline && v.phase == SessionPhase.RUNNING },
    )
}

/**
 * Có nên gửi trạng thái mới lên đồng hồ không (tiết kiệm Bluetooth/pin cả hai máy).
 * Gửi ngay khi đổi pha hoặc mức nguy hiểm; còn lại tối đa mỗi 1 s khi zombie đang lại gần, mỗi 3 s khi an toàn,
 * mỗi 10 s khi tạm dừng. Cũng gửi ngay khi tập vật phẩm dùng được đổi hoặc vừa được EXP (nút trên đồng hồ bật/tắt
 * đúng lúc, "+1 EXP" hiện kịp; ~1 lần / 100 m nên không tốn).
 */
fun should_send_watch_state(prev: WatchState?, next: WatchState, lastSentMs: Long, nowMs: Long): Boolean {
    if (prev == null) return true
    if (prev.ph != next.ph || prev.th != next.th) return true
    if (prev.us != next.us || prev.rx != next.rx) return true
    if (prev == next) return nowMs - lastSentMs >= 10_000
    val minGap = when {
        next.ph == SessionPhase.PAUSED.id -> 10_000L
        next.th == ThreatLevel.APPROACH.id || next.th == ThreatLevel.DANGER.id -> 1_000L
        else -> 3_000L
    }
    return nowMs - lastSentMs >= minGap
}
