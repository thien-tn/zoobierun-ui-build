package com.thientn.zombierun.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Server giả theo đúng quy tắc của server/src/app.ts (một tài khoản). */
private class FakeServer {
    private data class Row(val data: JsonElement?, val deleted: Boolean, val seq: Long)
    private val runs = LinkedHashMap<String, Row>()
    private var prefs: Triple<JsonObject, Long, Long>? = null // data, updatedAt, seq
    private var seq = 0L
    val liveIds: Set<String> get() = runs.filterValues { !it.deleted }.keys

    fun sync(req: JsonObject): JsonObject {
        val cursor = req["cursor"]!!.jsonPrimitive.long
        val inRuns = (req["runs"] as JsonArray).map { it.jsonObject }
        val inDel = (req["deletedRunIds"] as JsonArray).map { it.jsonPrimitive.content }
        val inPrefs = req["prefs"] as? JsonObject
        val writes = inRuns.isNotEmpty() || inDel.isNotEmpty() || inPrefs != null
        val next = if (writes) seq + 1 else seq
        for (r in inRuns) runs.getOrPut(r["id"]!!.jsonPrimitive.content) { Row(r, false, next) }
        for (id in inDel) if (runs[id]?.deleted != true) runs[id] = Row(null, true, next)
        var accepted = false
        if (inPrefs != null) {
            val at = inPrefs["updatedAt"]!!.jsonPrimitive.long
            if (prefs == null || prefs!!.second < at) {
                prefs = Triple(inPrefs["data"]!!.jsonObject, at, next)
                accepted = true
            }
        }
        seq = next
        val pushed = inRuns.map { it["id"]!!.jsonPrimitive.content }
        val mine = (pushed + inDel).toSet()
        val outRuns = ArrayList<JsonElement>()
        val outDel = ArrayList<JsonElement>()
        for ((id, row) in runs) {
            if (!(row.seq > cursor || (row.deleted && id in pushed))) continue
            val echo = row.seq == next && writes && id in mine
            if (row.deleted) {
                if (!(echo && id in inDel)) outDel += JsonPrimitive(id)
            } else if (!echo) outRuns += row.data!!
        }
        val p = prefs
        val outPrefs: JsonElement = if (!accepted && p != null && (p.third > cursor || inPrefs != null)) {
            JsonObject(mapOf("data" to p.first, "updatedAt" to JsonPrimitive(p.second)))
        } else JsonNull
        return JsonObject(mapOf("cursor" to JsonPrimitive(next), "runs" to JsonArray(outRuns), "deletedRunIds" to JsonArray(outDel), "prefs" to outPrefs))
    }
}

/** Một thiết bị: dữ liệu trên máy + trạng thái đồng bộ. */
private class Device(id: String, val server: FakeServer, var clock: Long = 1_000) {
    var st = sync_signed_in(SyncState(deviceId = id), SyncAccount("u1", "u1@example.com"), "tok")
    var runs: List<JsonElement> = emptyList()
    var prefs: Prefs = default_prefs(Lang.VI)
    var wallet = 0
    val local get() = SyncLocal(runs, prefs, wallet)
    val ids get() = runs.map { it.jsonObject["id"]!!.jsonPrimitive.content }

    fun add(id: String, startedAt: Long, mock: Boolean = false, exp: Int = 0) {
        runs = listOf(run(id, startedAt, mock)) + runs
        wallet += exp
    }

    fun change(p: Prefs) {
        st = sync_mark_prefs_changed(st, prefs, p)
        prefs = p
    }

    fun delete(id: String) {
        runs = runs.filter { it.jsonObject["id"]!!.jsonPrimitive.content != id }
        st = sync_mark_deleted(st, listOf(id))
    }

    /** Như app: gọi tới khi không còn gì để đẩy (tối đa 4 vòng). Trả số vòng. */
    fun sync(): Int {
        var rounds = 0
        do {
            val req = build_sync_request(st, local, ++clock)
            val a = apply_sync_response(st, local, req, server.sync(req), clock)
            st = a.state
            a.runs?.let { runs = it }
            a.prefs?.let { prefs = it }
            a.wallet?.let { wallet = it }
            rounds++
        } while (sync_needs_push(st, local) && rounds < 4)
        return rounds
    }
}

private fun run(id: String, startedAt: Long, mock: Boolean = false): JsonObject = JsonObject(
    mapOf(
        "id" to JsonPrimitive(id), "startedAt" to JsonPrimitive(startedAt), "endedAt" to JsonPrimitive(startedAt + 60_000),
        "distanceM" to JsonPrimitive(500.0), "mock" to JsonPrimitive(mock),
        "route" to JsonArray(listOf(JsonArray(listOf(JsonPrimitive(35.0), JsonPrimitive(139.0))))),
        "futureField" to JsonPrimitive("kept"),
    ),
)

class SyncTest {
    @Test
    fun signed_out_never_syncs() {
        val st = SyncState(deviceId = "d")
        val local = SyncLocal(listOf(run("a", 1)), default_prefs(Lang.VI), 5)
        assertFalse(st.signedIn)
        assertFalse(sync_needs_push(st, local))
        assertEquals(st, sync_mark_deleted(st, listOf("a")))
        assertEquals(st, sync_mark_cleared(st))
    }

    @Test
    fun two_devices_merge_runs_newest_first() {
        val s = FakeServer()
        val a = Device("A", s)
        val b = Device("B", s)
        a.add("a1", 100); a.add("a2", 300)
        b.add("b1", 200); b.add("mock", 400, mock = true)
        a.sync(); b.sync(); a.sync()
        assertEquals(listOf("a2", "b1", "a1"), a.ids)
        assertEquals(listOf("mock", "a2", "b1", "a1"), b.ids) // ván Mock GPS ở lại máy, không lên server
        assertEquals(setOf("a1", "a2", "b1"), s.liveIds)
        assertEquals("kept", a.runs[1].jsonObject["futureField"]!!.jsonPrimitive.content) // trường lạ giữ nguyên
        assertFalse(sync_needs_push(a.st, a.local))
        assertFalse(sync_needs_push(b.st, b.local))
        assertEquals(1, a.sync()) // không còn gì: một vòng, không đổi
    }

    @Test
    fun delete_propagates_and_is_not_resurrected() {
        val s = FakeServer()
        val a = Device("A", s)
        val b = Device("B", s)
        a.add("r1", 100); a.add("r2", 200)
        a.sync(); b.sync()
        b.delete("r1"); b.sync()
        a.sync()
        assertEquals(listOf("r2"), a.ids)
        // Thiết bị thứ ba còn giữ r1 từ trước khi đăng nhập
        val c = Device("C", s)
        c.add("r1", 100)
        c.sync()
        assertEquals(listOf("r2"), c.ids)
        assertEquals(setOf("r2"), s.liveIds)
    }

    @Test
    fun local_history_stays_capped() {
        val s = FakeServer()
        val a = Device("A", s)
        repeat(StoreConfig.maxRuns) { a.add("a$it", 1_000L + it) }
        a.sync()
        val b = Device("B", s)
        repeat(10) { b.add("b$it", 5_000L + it) }
        b.sync()
        assertEquals(StoreConfig.maxRuns, b.ids.size)
        assertEquals("b9", b.ids.first())
        assertEquals(StoreConfig.maxRuns + 10, s.liveIds.size)
        assertFalse(sync_needs_push(b.st, b.local))
    }

    @Test
    fun routes_can_be_kept_off_the_server() {
        val a = Device("A", FakeServer())
        a.st = a.st.copy(syncRoutes = false)
        a.add("r", 1)
        val req = build_sync_request(a.st, a.local, 1)
        assertNull((req["runs"] as JsonArray)[0].jsonObject["route"])
        assertTrue(a.runs[0].jsonObject.containsKey("route")) // trên máy vẫn còn
    }

    @Test
    fun new_device_adopts_account_prefs_but_keeps_device_only_fields() {
        val s = FakeServer()
        val a = Device("A", s)
        a.change(a.prefs.copy(lang = Lang.JA, vibrate = false, difficulty = Difficulty.HARD))
        a.sync()
        val b = Device("B", s)
        b.prefs = b.prefs.copy(onboarded = true, mapSource = "custom", mapCustomUrl = "https://example.com/s.json", mock = true)
        b.sync()
        assertEquals(Lang.JA, b.prefs.lang)
        assertFalse(b.prefs.vibrate)
        assertEquals(Difficulty.HARD, b.prefs.difficulty)
        assertTrue(b.prefs.onboarded && b.prefs.mock)
        assertEquals("custom", b.prefs.mapSource)
        assertEquals("https://example.com/s.json", b.prefs.mapCustomUrl)
    }

    @Test
    fun latest_prefs_change_wins_even_with_a_slow_clock() {
        val s = FakeServer()
        val a = Device("A", s, clock = 9_000_000)
        val b = Device("B", s, clock = 1_000) // đồng hồ chậm
        a.change(a.prefs.copy(beep = false)); a.sync()
        b.sync()
        assertFalse(b.prefs.beep)
        b.change(b.prefs.copy(largeText = true)); b.sync()
        a.sync()
        assertTrue(a.prefs.largeText)
        assertFalse(a.prefs.beep)
    }

    @Test
    fun exp_wallet_adds_up_across_devices_and_survives_relogin() {
        val s = FakeServer()
        val a = Device("A", s)
        val b = Device("B", s)
        a.wallet = 30 // EXP có sẵn trước khi đăng nhập
        b.wallet = 12
        a.sync(); b.sync(); a.sync()
        assertEquals(42, a.wallet)
        assertEquals(42, b.wallet)
        a.wallet -= 10 // dùng vật phẩm
        b.add("r", 100, exp = 5)
        a.sync(); b.sync(); a.sync(); b.sync()
        assertEquals(37, a.wallet)
        assertEquals(37, b.wallet)
        // Đăng xuất rồi đăng nhập lại cùng tài khoản: không cộng hai lần
        a.st = sync_signed_in(sync_signed_out(a.st), SyncAccount("u1"), "tok2")
        a.sync(); b.sync(); a.sync()
        assertEquals(37, a.wallet)
        assertEquals(37, b.wallet)
        assertFalse(sync_needs_push(a.st, a.local))
    }

    @Test
    fun state_round_trips_through_storage() {
        val kv = MemoryKV()
        val st = load_sync_state(kv) { "dev-1" }
        assertEquals("dev-1", load_sync_state(kv) { "other" }.deviceId)
        val signed = sync_signed_in(st, SyncAccount("u", "e@x"), "t").copy(cursor = 7, synced = listOf("a"), expOthers = mapOf("z" to 3))
        save_sync_state(kv, signed)
        assertEquals(signed, load_sync_state(kv) { "x" })
    }
}
