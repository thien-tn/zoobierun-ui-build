// Giao thức iPhone <-> Apple Watch (WatchConnectivity). Gói tin = JSON object có "k" (loại) + "v" (phiên bản giao thức),
// dùng lại kiểu của core WearProtocol (WatchState, WatchEvent, WatchCommand, SessionEnd, RunRecord).
// Swift gửi chuỗi JSON trong từ điển WCSession dưới khoá [LINK_PAYLOAD_KEY]: ["j": json].
//
//  phone→watch realtime  "st":  {k,v,sid,seq,s:WatchState}         sendMessage, điều tiết bởi should_send_watch_state
//  phone→watch event     "ev":  {k,v,sid,e:WatchEvent}              sendMessage, best effort
//  phone→watch durable   "ctx": {k,v,sid,seq,ph,end:SessionEnd?}    updateApplicationContext mỗi lần đổi pha
//  watch→phone command   "cmd": {k,v,c:WatchCommand.id}             sendMessage, phone trả {"k":"ack","v":1,"r":"ok|unsupported|rejected"}
//  watch→phone hr        "hr":  {k,v,bpm}                           sendMessage, ≤ 1 lần / 5 s
//  watch→phone run       "run": {k,v,rec:<RunRecord JSON>}          transferUserInfo (bền)
//  phone→watch run ack   "rack":{k,v,id,st:"imported|duplicate|quarantined"}  transferUserInfo
//  watch→phone status    "wctx":{k,v,solo,sid?}                     updateApplicationContext (phone cảnh báo nếu đồng hồ đang chạy solo)
package com.thientn.zombierun.shared

import com.thientn.zombierun.core.SessionEnd
import com.thientn.zombierun.core.WatchEvent
import com.thientn.zombierun.core.WatchState
import com.thientn.zombierun.core.decode_session_end
import com.thientn.zombierun.core.decode_watch_event
import com.thientn.zombierun.core.decode_watch_state
import com.thientn.zombierun.core.encode_session_end
import com.thientn.zombierun.core.encode_watch_event
import com.thientn.zombierun.core.encode_watch_state
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Phiên bản giao thức Apple link. Gói có "v" khác bị LinkCodec.decode từ chối (trả null). */
const val APPLE_LINK_VERSION = 1

/** Khoá trong từ điển WCSession chứa chuỗi JSON envelope. */
const val LINK_PAYLOAD_KEY = "j"

/** Một gói tin của Apple link (mỗi loại "k" một lớp con). Swift: LinkMsgState, LinkMsgContext, ... (dùng `as?`). */
sealed class LinkMsg {
    abstract val kind: String

    /** "st": trạng thái realtime. [seq] tăng dần trên điện thoại (dùng chung với "ctx"). */
    data class State(val sid: String, val seq: Long, val state: WatchState) : LinkMsg() {
        override val kind get() = KIND_STATE
    }

    /** "ev": sự kiện một lần (rung + câu ngắn). */
    data class Event(val sid: String, val event: WatchEvent) : LinkMsg() {
        override val kind get() = KIND_EVENT
    }

    /** "ctx": trạng thái bền (pha + kết quả khi kết thúc). [phase] = SessionPhase.id. */
    data class Context(val sid: String, val seq: Long, val phase: String, val end: SessionEnd?) : LinkMsg() {
        override val kind get() = KIND_CONTEXT
    }

    /** "cmd": lệnh từ đồng hồ, [command] = WatchCommand.id. */
    data class Command(val command: String) : LinkMsg() {
        override val kind get() = KIND_COMMAND
    }

    /** "ack": trả lời lệnh ([result] = ok | unsupported | rejected; [msg] câu ngắn khi bị từ chối, có thể null). */
    data class CommandAck(val result: String, val msg: String?) : LinkMsg() {
        override val kind get() = KIND_ACK
    }

    /** "hr": nhịp tim (bpm). */
    data class HeartRate(val bpm: Int) : LinkMsg() {
        override val kind get() = KIND_HR
    }

    /** "run": một phiên solo đã xong; [recordJson] = RunRecord JSON (định dạng Store của core). */
    data class Run(val recordJson: String) : LinkMsg() {
        override val kind get() = KIND_RUN
    }

    /** "rack": điện thoại xác nhận đã xử lý phiên [id]; [status] = ImportStatus.id. */
    data class RunAck(val id: String, val status: String) : LinkMsg() {
        override val kind get() = KIND_RUN_ACK
    }

    /** "wctx": đồng hồ đang chạy solo ([solo]) với phiên [sid] (có thể null). */
    data class WatchContext(val solo: Boolean, val sid: String?) : LinkMsg() {
        override val kind get() = KIND_WATCH_CONTEXT
    }

    companion object {
        const val KIND_STATE = "st"
        const val KIND_EVENT = "ev"
        const val KIND_CONTEXT = "ctx"
        const val KIND_COMMAND = "cmd"
        const val KIND_ACK = "ack"
        const val KIND_HR = "hr"
        const val KIND_RUN = "run"
        const val KIND_RUN_ACK = "rack"
        const val KIND_WATCH_CONTEXT = "wctx"

        const val ACK_OK = "ok"
        const val ACK_UNSUPPORTED = "unsupported"
        const val ACK_REJECTED = "rejected"
    }
}

/** Mã hoá / giải mã envelope. Thuần Kotlin, không ném lỗi. Swift: `LinkCodec.shared.encode(m:)`, `.decode(json:)`. */
object LinkCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(m: LinkMsg): String {
        val o = LinkedHashMap<String, JsonElement>()
        o["k"] = JsonPrimitive(m.kind)
        o["v"] = JsonPrimitive(APPLE_LINK_VERSION)
        when (m) {
            is LinkMsg.State -> {
                o["sid"] = JsonPrimitive(m.sid)
                o["seq"] = JsonPrimitive(m.seq)
                o["s"] = parse(encode_watch_state(m.state).decodeToString())
            }
            is LinkMsg.Event -> {
                o["sid"] = JsonPrimitive(m.sid)
                o["e"] = parse(encode_watch_event(m.event).decodeToString())
            }
            is LinkMsg.Context -> {
                o["sid"] = JsonPrimitive(m.sid)
                o["seq"] = JsonPrimitive(m.seq)
                o["ph"] = JsonPrimitive(m.phase)
                m.end?.let { o["end"] = parse(encode_session_end(it).decodeToString()) }
            }
            is LinkMsg.Command -> o["c"] = JsonPrimitive(m.command)
            is LinkMsg.CommandAck -> {
                o["r"] = JsonPrimitive(m.result)
                m.msg?.let { o["msg"] = JsonPrimitive(it) }
            }
            is LinkMsg.HeartRate -> o["bpm"] = JsonPrimitive(m.bpm)
            // RunRecord nhúng dạng object; chuỗi không phải JSON (không nên xảy ra) nhúng dạng chuỗi để không mất.
            is LinkMsg.Run -> o["rec"] = tryParse(m.recordJson) ?: JsonPrimitive(m.recordJson)
            is LinkMsg.RunAck -> {
                o["id"] = JsonPrimitive(m.id)
                o["st"] = JsonPrimitive(m.status)
            }
            is LinkMsg.WatchContext -> {
                o["solo"] = JsonPrimitive(m.solo)
                m.sid?.let { o["sid"] = JsonPrimitive(it) }
            }
        }
        return JsonObject(o).toString()
    }

    /** Giải mã envelope; null nếu không phải JSON object, thiếu trường, "v" khác [APPLE_LINK_VERSION] hoặc "k" lạ. */
    fun decode(json: String): LinkMsg? = try {
        val o = tryParse(json) as? JsonObject
        if (o == null || o.int("v") != APPLE_LINK_VERSION) null else decodeObject(o)
    } catch (e: Exception) {
        null
    }

    private fun decodeObject(o: JsonObject): LinkMsg? = when (o.str("k")) {
        LinkMsg.KIND_STATE -> {
            val s = o["s"]?.let { decode_watch_state(it.toString().encodeToByteArray()) }
            val sid = o.str("sid")
            val seq = o.long("seq")
            if (s == null || sid == null || seq == null) null else LinkMsg.State(sid, seq, s)
        }
        LinkMsg.KIND_EVENT -> {
            val e = o["e"]?.let { decode_watch_event(it.toString().encodeToByteArray()) }
            val sid = o.str("sid")
            if (e == null || sid == null) null else LinkMsg.Event(sid, e)
        }
        LinkMsg.KIND_CONTEXT -> {
            val sid = o.str("sid")
            val seq = o.long("seq")
            val ph = o.str("ph")
            val endEl = o["end"]
            val end = if (endEl == null || endEl is JsonNull) null else decode_session_end(endEl.toString().encodeToByteArray())
            if (sid == null || seq == null || ph == null) null else LinkMsg.Context(sid, seq, ph, end)
        }
        LinkMsg.KIND_COMMAND -> o.str("c")?.let { LinkMsg.Command(it) }
        LinkMsg.KIND_ACK -> o.str("r")?.let { LinkMsg.CommandAck(it, o.str("msg")) }
        LinkMsg.KIND_HR -> o.int("bpm")?.let { LinkMsg.HeartRate(it) }
        LinkMsg.KIND_RUN -> elementText(o["rec"])?.let { LinkMsg.Run(it) }
        LinkMsg.KIND_RUN_ACK -> {
            val id = o.str("id")
            val st = o.str("st")
            if (id == null || st == null) null else LinkMsg.RunAck(id, st)
        }
        LinkMsg.KIND_WATCH_CONTEXT -> (o["solo"] as? JsonPrimitive)?.booleanOrNull?.let { LinkMsg.WatchContext(it, o.str("sid")) }
        else -> null
    }

    /** Trường "k" của envelope (kể cả phiên bản lạ); null nếu không đọc được. */
    fun kindOf(json: String): String? = (tryParse(json) as? JsonObject)?.str("k")

    /** Trường "v" của envelope; null nếu không có. */
    fun versionOf(json: String): Int? = (tryParse(json) as? JsonObject)?.int("v")

    /**
     * Nếu [json] là envelope "run" (phiên bản bất kỳ): RunRecord JSON bên trong ("rec"); null nếu không phải. Dùng để
     * thử nhập cả gói của phiên bản giao thức khác.
     */
    fun runRecordJson(json: String): String? {
        val o = tryParse(json) as? JsonObject ?: return null
        if (o.str("k") != LinkMsg.KIND_RUN) return null
        return elementText(o["rec"])
    }

    /** Id phiên trong gói "run" / RunRecord JSON, đọc lỏng (cho "rack" của gói không giải mã được); null nếu không thấy. */
    fun runIdOf(json: String): String? {
        val o = tryParse(json) as? JsonObject ?: return null
        val rec = runRecordJson(json)?.let { tryParse(it) as? JsonObject } ?: o
        return rec.str("id")?.takeIf { it.isNotEmpty() }
    }

    private fun elementText(e: JsonElement?): String? = when {
        e == null || e is JsonNull -> null
        e is JsonPrimitive && e.isString -> e.content
        else -> e.toString()
    }

    private fun parse(text: String): JsonElement = json.parseToJsonElement(text)

    private fun tryParse(text: String): JsonElement? = try {
        json.parseToJsonElement(text)
    } catch (e: Exception) {
        null
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
    private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
}
