package com.thientn.zombierun.sync

import android.content.Context
import android.os.Build
import android.util.Log
import com.thientn.zombierun.core.KV
import com.thientn.zombierun.core.Prefs
import com.thientn.zombierun.core.STORE_JSON
import com.thientn.zombierun.core.SyncAccount
import com.thientn.zombierun.core.SyncConfig
import com.thientn.zombierun.core.SyncLocal
import com.thientn.zombierun.core.SyncState
import com.thientn.zombierun.core.apply_sync_response
import com.thientn.zombierun.core.build_sync_request
import com.thientn.zombierun.core.load_sync_state
import com.thientn.zombierun.core.save_sync_state
import com.thientn.zombierun.core.sync_mark_cleared
import com.thientn.zombierun.core.sync_mark_deleted
import com.thientn.zombierun.core.sync_mark_prefs_changed
import com.thientn.zombierun.core.sync_needs_push
import com.thientn.zombierun.core.sync_signed_in
import com.thientn.zombierun.core.sync_signed_out
import com.thientn.zombierun.core.synced_prefs
import com.thientn.zombierun.run.RunRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Kết quả một lần gọi server. status 0 = lỗi mạng. */
data class HttpResult(val status: Int, val body: String)

enum class SyncError { NETWORK, SERVER, SIGNED_OUT }

data class SyncUi(
    val account: SyncAccount? = null,
    val busy: Boolean = false,
    val lastSyncAt: Long = 0,
    val error: SyncError? = null,
    val syncRoutes: Boolean = true,
)

/** Những gì SyncManager cần từ app (thật: [RunRepository]; test: bản giả). Mọi hàm gọi trên luồng của [scope]. */
interface SyncHost {
    val scope: CoroutineScope
    val kv: KV
    fun local(): SyncLocal
    fun idle(): Boolean
    fun apply(runs: List<JsonElement>?, prefs: Prefs?, wallet: Int?)
}

private object RepoHost : SyncHost {
    override val scope get() = RunRepository.appScope
    override val kv get() = RunRepository.store.kv()
    override fun local() = SyncLocal(RunRepository.store.list_runs_raw(), RunRepository.prefs.value, RunRepository.wallet.value)
    override fun idle() = RunRepository.idleForSync()
    override fun apply(runs: List<JsonElement>?, prefs: Prefs?, wallet: Int?) = RunRepository.applySynced(runs, prefs, wallet)
}

/**
 * Đồng bộ cloud tùy chọn (server/README.md). Chưa đăng nhập: không gọi mạng, app chạy như cũ.
 * Logic gộp nằm ở core (Sync.kt); lớp này lo HTTP, lịch gọi và nối với [RunRepository].
 * Mọi hàm gọi trên main thread; HTTP chạy ở Dispatchers.IO. Không đồng bộ khi đang có phiên chạy (đỡ pin, và ví EXP
 * của phiên do core giữ): lần chạy mới được đẩy lên ngay khi phiên kết thúc.
 */
object SyncManager {
    private const val TAG = "SyncManager"
    private const val MAX_ROUNDS = 4

    /** Test thay bằng server giả. */
    var transport: (method: String, path: String, token: String?, body: String?) -> HttpResult = ::httpCall

    private var host: SyncHost = RepoHost
    private var deviceName: String = "Android"
    private var initialized = false
    private lateinit var st: SyncState
    private var job: Job? = null
    private var again = false
    private var debounce: Job? = null

    private val _ui = MutableStateFlow(SyncUi())
    val ui: StateFlow<SyncUi> = _ui.asStateFlow()

    /** Gọi sau RunRepository.init. Gọi lại không sao. */
    fun init(@Suppress("UNUSED_PARAMETER") context: Context) {
        if (initialized) return
        deviceName = Build.MODEL ?: "Android"
        RunRepository.onLocalDataChanged = ::onLocalDataChanged
        RunRepository.onPrefsChanged = ::onPrefsChanged
        RunRepository.onHistoryCleared = ::onHistoryCleared
        RunRepository.onRunDeleted = ::onRunDeleted
        start(RepoHost, startDelayMs = 1_500) // sau khung hình đầu
    }

    /** Nạp trạng thái đã lưu và bắt đầu (test gọi thẳng với host giả). */
    fun start(h: SyncHost, startDelayMs: Long = 0) {
        host = h
        initialized = true
        st = load_sync_state(h.kv) { UUID.randomUUID().toString() }
        publish()
        requestSync(startDelayMs)
    }

    fun onLocalDataChanged() = requestSync(0)

    fun onPrefsChanged(old: Prefs, new: Prefs) {
        update(sync_mark_prefs_changed(st, old, new))
        if (st.prefsDirty) requestSync(prefsDebounceMs) // gom nhiều lần gạt công tắc liên tiếp
    }

    fun onHistoryCleared() {
        update(sync_mark_cleared(st))
        requestSync(0)
    }

    fun onRunDeleted(id: String) {
        update(sync_mark_deleted(st, listOf(id)))
        requestSync(0)
    }

    var prefsDebounceMs: Long = 3_000

    /** Chờ lần đồng bộ đang xếp hàng / đang chạy xong (test). */
    suspend fun awaitIdle() {
        debounce?.join()
        job?.join()
    }

    fun state(): SyncState = st

    private fun update(next: SyncState) {
        if (next == st) return
        st = next
        save_sync_state(host.kv, st)
        publish()
    }

    private fun publish(busy: Boolean = _ui.value.busy, error: SyncError? = _ui.value.error) {
        _ui.value = SyncUi(st.account.takeIf { st.signedIn }, busy, st.lastSyncAt, error, st.syncRoutes)
    }

    private fun local(): SyncLocal = host.local()

    // ------------------------------------------------------------------ tài khoản

    /** Đổi Google ID token lấy phiên của server rồi đồng bộ. Trả false nếu thất bại ([ui].error cho biết lý do). */
    suspend fun signInWithGoogle(idToken: String): Boolean {
        _ui.value = _ui.value.copy(busy = true, error = null)
        val body = JsonObject(mapOf("idToken" to JsonPrimitive(idToken), "device" to JsonPrimitive(deviceName)))
        val r = call("POST", "/v1/auth/google", null, body.toString())
        val parsed = if (r.status == 200) runCatching {
            val o = Json.parseToJsonElement(r.body).jsonObject
            val account = STORE_JSON.decodeFromJsonElement(SyncAccount.serializer(), o.getValue("user"))
            account to (o.getValue("token") as JsonPrimitive).content
        }.getOrNull() else null
        if (parsed == null) {
            publish(busy = false, error = if (r.status == 0) SyncError.NETWORK else SyncError.SERVER)
            return false
        }
        update(sync_signed_in(st, parsed.first, parsed.second))
        publish(busy = false, error = null)
        requestSync(0)
        return true
    }

    /** Đăng xuất: dữ liệu trên máy giữ nguyên, ngừng đồng bộ. */
    fun signOut() {
        val token = st.token
        job?.cancel()
        update(sync_signed_out(st))
        publish(busy = false, error = null)
        if (token != null) host.scope.launch { call("POST", "/v1/auth/logout", token, "{}") }
    }

    /** Xoá tài khoản và toàn bộ dữ liệu trên server. Dữ liệu trên máy giữ nguyên. Trả false nếu không xoá được. */
    suspend fun deleteAccount(): Boolean {
        val token = st.token ?: return false
        job?.cancel()
        val r = call("DELETE", "/v1/me", token, null)
        if (r.status != 200 && r.status != 401) {
            publish(busy = false, error = if (r.status == 0) SyncError.NETWORK else SyncError.SERVER)
            return false
        }
        update(sync_signed_out(st, forget = true))
        publish(busy = false, error = null)
        return true
    }

    /** Toàn bộ dữ liệu của tài khoản trên server, dạng JSON; null nếu không tải được. */
    suspend fun export(): String? {
        val token = st.token ?: return null
        return call("GET", "/v1/export", token, null).takeIf { it.status == 200 }?.body
    }

    fun setSyncRoutes(on: Boolean) = update(st.copy(syncRoutes = on))

    // ------------------------------------------------------------------ đồng bộ

    fun syncNow() = requestSync(0)

    private fun requestSync(delayMs: Long) {
        if (!initialized || !st.signedIn) return
        debounce?.cancel()
        debounce = host.scope.launch {
            if (delayMs > 0) delay(delayMs)
            if (job?.isActive == true) {
                again = true
                return@launch
            }
            job = host.scope.launch {
                do {
                    again = false
                    runSync()
                } while (again && st.signedIn)
            }
        }
    }

    private suspend fun runSync() {
        if (!st.signedIn || !host.idle()) return
        publish(busy = true, error = null)
        var error: SyncError? = null
        try {
            var rounds = 0
            do {
                val token = st.token ?: break
                if (st.pendingClear) {
                    val c = call("POST", "/v1/runs/clear", token, "{}")
                    if (c.status != 200) {
                        error = failure(c)
                        break
                    }
                    update(st.copy(pendingClear = false))
                }
                val before = local()
                val request = build_sync_request(st, before, System.currentTimeMillis())
                val r = call("POST", "/v1/sync", token, request.toString())
                if (r.status != 200) {
                    error = failure(r)
                    break
                }
                // Có phiên bắt đầu trong lúc chờ mạng, hoặc đã đăng xuất: bỏ kết quả, lần sau làm lại từ con trỏ cũ.
                if (!host.idle() || st.token != token) break
                val now = local()
                val applied = apply_sync_response(st, now, request, Json.parseToJsonElement(r.body).jsonObject, System.currentTimeMillis())
                // Người dùng đổi cài đặt trong lúc chờ mạng: giữ bản trên máy và đẩy lại ở vòng sau.
                val prefsTouched = synced_prefs(now.prefs) != synced_prefs(before.prefs)
                host.apply(applied.runs, applied.prefs.takeIf { !prefsTouched }, applied.wallet)
                update(if (prefsTouched) applied.state.copy(prefsDirty = true) else applied.state)
                rounds++
            } while (rounds < MAX_ROUNDS && sync_needs_push(st, local()))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "sync failed", e)
            error = SyncError.SERVER
        } finally {
            publish(busy = false, error = error)
        }
    }

    /** 401: phiên trên server đã hết (đăng xuất từ xa / tài khoản bị xoá ở máy khác) → đăng xuất trên máy. */
    private fun failure(r: HttpResult): SyncError = when (r.status) {
        0 -> SyncError.NETWORK
        401 -> {
            update(sync_signed_out(st))
            SyncError.SIGNED_OUT
        }
        else -> SyncError.SERVER
    }

    private suspend fun call(method: String, path: String, token: String?, body: String?): HttpResult =
        withContext(Dispatchers.IO) {
            try {
                transport(method, path, token, body)
            } catch (e: Exception) {
                Log.d(TAG, "$method $path: $e")
                HttpResult(0, "")
            }
        }

    private fun httpCall(method: String, path: String, token: String?, body: String?): HttpResult {
        val c = URL(SyncConfig.baseUrl + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            c.setRequestProperty("Accept", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = c.responseCode
            val text = (if (status in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } ?: ""
            return HttpResult(status, text)
        } finally {
            c.disconnect()
        }
    }

    /** Chỉ cho test: quên trạng thái đã nạp. */
    fun resetForTest() {
        job?.cancel()
        debounce?.cancel()
        initialized = false
        host = RepoHost
        prefsDebounceMs = 3_000
        _ui.value = SyncUi()
        transport = ::httpCall
    }
}
