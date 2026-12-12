package com.thientn.zombierun.sync

import com.thientn.zombierun.core.KV
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.MemoryKV
import com.thientn.zombierun.core.Prefs
import com.thientn.zombierun.core.SyncLocal
import com.thientn.zombierun.core.default_prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun run(id: String, startedAt: Long, mock: Boolean = false): JsonObject = JsonObject(
    mapOf("id" to JsonPrimitive(id), "startedAt" to JsonPrimitive(startedAt), "endedAt" to JsonPrimitive(startedAt + 1), "mock" to JsonPrimitive(mock)),
)

private class FakeHost : SyncHost {
    override val scope = CoroutineScope(Dispatchers.Unconfined)
    override val kv: KV = MemoryKV()
    var runs: List<JsonElement> = emptyList()
    var prefs: Prefs = default_prefs(Lang.VI)
    var wallet = 0
    var isIdle = true
    override fun local() = SyncLocal(runs, prefs, wallet)
    override fun idle() = isIdle
    override fun apply(runs: List<JsonElement>?, prefs: Prefs?, wallet: Int?) {
        runs?.let { this.runs = it }
        prefs?.let { this.prefs = it }
        wallet?.let { this.wallet = it }
    }
}

/** Server giả: ghi lại các lần gọi, trả lời theo [onSync]. */
private class FakeApi {
    val calls = ArrayList<Pair<String, JsonObject?>>()
    var cursor = 0L
    var status = 200
    var remoteRuns: List<JsonObject> = emptyList()

    fun handle(method: String, path: String, token: String?, body: String?): HttpResult {
        val json = body?.let { Json.parseToJsonElement(it).jsonObject }
        synchronized(calls) { calls += "$method $path" to json }
        if (path == "/v1/auth/google") {
            return HttpResult(200, """{"token":"tok","user":{"id":"u1","email":"a@example.com","name":"A"}}""")
        }
        if (status != 200) return HttpResult(status, "{}")
        if (token != "tok") return HttpResult(401, "{}")
        return when (path) {
            "/v1/sync" -> {
                if (json!!.getValue("runs").jsonArray.isNotEmpty() || json["prefs"] != null) cursor++
                val out = JsonObject(
                    mapOf("cursor" to JsonPrimitive(cursor), "runs" to JsonArray(remoteRuns), "deletedRunIds" to JsonArray(emptyList())),
                )
                remoteRuns = emptyList()
                HttpResult(200, out.toString())
            }
            "/v1/runs/clear" -> HttpResult(200, """{"cursor":${++cursor}}""")
            else -> HttpResult(200, """{"ok":true}""")
        }
    }

    fun paths() = synchronized(calls) { calls.map { it.first } }
    fun syncBodies() = synchronized(calls) { calls.filter { it.first == "POST /v1/sync" }.map { it.second!! } }
}

class SyncManagerTest {
    private val host = FakeHost()
    private val api = FakeApi()

    private fun started(signIn: Boolean = true) = runBlocking {
        SyncManager.resetForTest()
        SyncManager.transport = api::handle
        SyncManager.prefsDebounceMs = 0
        SyncManager.start(host)
        if (signIn) {
            assertTrue(SyncManager.signInWithGoogle("google-id-token"))
            SyncManager.awaitIdle()
        }
    }

    @After
    fun tearDown() = SyncManager.resetForTest()

    @Test
    fun signed_out_makes_no_network_calls() = runBlocking {
        started(signIn = false)
        host.runs = listOf(run("a", 1))
        SyncManager.onLocalDataChanged()
        SyncManager.syncNow()
        SyncManager.awaitIdle()
        assertTrue(api.paths().isEmpty())
        assertNull(SyncManager.ui.value.account)
    }

    @Test
    fun sign_in_merges_local_and_account_data() = runBlocking {
        host.runs = listOf(run("mock", 30, mock = true), run("mine", 10))
        host.wallet = 7
        api.remoteRuns = listOf(run("theirs", 20))
        started()
        assertEquals("a@example.com", SyncManager.ui.value.account?.email)
        assertEquals(listOf("mock", "theirs", "mine"), host.runs.map { it.jsonObject.getValue("id").jsonPrimitive.content })
        val first = api.syncBodies().first()
        assertEquals(listOf("mine"), first.getValue("runs").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content })
        assertNull(first["prefs"]) // lần đầu chỉ kéo cài đặt về, không đè bản trên server
        // Vòng hai đẩy cài đặt + EXP của máy này
        val exp = api.syncBodies().last().getValue("prefs").jsonObject.getValue("data").jsonObject.getValue("exp").jsonObject
        assertEquals(7, exp.getValue(SyncManager.state().deviceId).jsonPrimitive.content.toInt())
        assertNull(SyncManager.ui.value.error)
        assertFalse(SyncManager.ui.value.busy)
        // Không còn gì thay đổi: không gọi thêm
        val n = api.paths().size
        SyncManager.onLocalDataChanged()
        SyncManager.awaitIdle()
        assertEquals(n + 1, api.paths().size) // một lần kéo, không vòng lặp
    }

    @Test
    fun nothing_is_synced_while_a_run_is_active() = runBlocking {
        started()
        val n = api.paths().size
        host.isIdle = false
        host.runs = listOf(run("new", 99))
        SyncManager.onLocalDataChanged()
        SyncManager.awaitIdle()
        assertEquals(n, api.paths().size)
        host.isIdle = true
        SyncManager.onLocalDataChanged()
        SyncManager.awaitIdle()
        assertTrue(SyncManager.state().synced.contains("new"))
    }

    @Test
    fun clear_history_clears_the_account_first() = runBlocking {
        host.runs = listOf(run("a", 1))
        started()
        host.runs = emptyList()
        SyncManager.onHistoryCleared()
        SyncManager.awaitIdle()
        val p = api.paths()
        assertTrue(p.indexOf("POST /v1/runs/clear") in 0 until p.lastIndexOf("POST /v1/sync"))
        assertFalse(SyncManager.state().pendingClear)
    }

    @Test
    fun network_error_keeps_the_session_and_expired_session_signs_out() = runBlocking {
        started()
        host.runs = listOf(run("x", 5))
        api.status = 0
        SyncManager.syncNow()
        SyncManager.awaitIdle()
        assertEquals(SyncError.NETWORK, SyncManager.ui.value.error)
        assertTrue(SyncManager.state().signedIn)
        assertFalse(SyncManager.state().synced.contains("x"))
        api.status = 401
        SyncManager.syncNow()
        SyncManager.awaitIdle()
        assertEquals(SyncError.SIGNED_OUT, SyncManager.ui.value.error)
        assertFalse(SyncManager.state().signedIn)
        assertEquals(1, host.runs.size) // dữ liệu trên máy còn nguyên
    }

    @Test
    fun delete_account_forgets_the_account_but_keeps_local_data() = runBlocking {
        host.runs = listOf(run("a", 1))
        started()
        assertTrue(SyncManager.deleteAccount())
        assertTrue(api.paths().contains("DELETE /v1/me"))
        assertNull(SyncManager.ui.value.account)
        assertEquals(1, host.runs.size)
    }
}
