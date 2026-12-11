// Gửi lệnh / nhịp tim lên điện thoại qua Wearable Data Layer MessageClient.
// Ưu tiên nút vừa gửi STATE; không có thì tìm nút khai báo capability zombierun_phone (đang kết nối được).
// Chế độ Ghép: mở ZoobieRun trên điện thoại bằng RemoteActivityHelper ([openOnPhone]).
package com.thientn.zombierun.wear

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import com.thientn.zombierun.core.WatchCommand
import com.thientn.zombierun.core.WearPaths
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

object PhoneLink {
    private const val TAG = "PhoneLink"
    private const val CAPABILITY_CACHE_MS = 60_000L

    @Volatile
    private var cachedNodes: List<String> = emptyList()

    @Volatile
    private var cachedAtMs = 0L

    /** Danh sách nút vừa tra được ở PhoneProximity (main thread): dùng làm cache, khỏi tra lại khi gửi lệnh. */
    fun primeNodes(ids: List<String>) {
        cachedNodes = ids
        cachedAtMs = SystemClock.elapsedRealtime()
    }

    /** Một luồng dùng chung cho RemoteActivityHelper (mặc định của nó tạo luồng mới mỗi lần, không bao giờ đóng). */
    private val remoteExecutor: ExecutorService by lazy { Executors.newSingleThreadExecutor() }

    /**
     * Chế độ Ghép: mở ZoobieRun trên điện thoại đồng hành (URI [WearPaths.PHONE_LAUNCH_URI]). RemoteActivityHelper chỉ
     * gửi ACTION_VIEW + CATEGORY_BROWSABLE + URI (package / component bị bỏ), nên chỉ mở được app khi app điện thoại có
     * intent-filter khớp; không thì [onResult] = false và màn hình hướng dẫn người dùng tự mở app.
     * Gọi trên main thread khi người dùng vừa bấm (app ở tiền cảnh). [onResult] chạy trên main thread.
     */
    fun openOnPhone(context: Context, onResult: (Boolean) -> Unit) {
        val app = context.applicationContext
        val main = ContextCompat.getMainExecutor(app)
        val intent = Intent(Intent.ACTION_VIEW)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .setData(Uri.parse(WearPaths.PHONE_LAUNCH_URI))
        val future = try {
            // targetNodeId = null: trên đồng hồ là điện thoại đồng hành.
            RemoteActivityHelper(app, remoteExecutor).startRemoteActivity(intent, null)
        } catch (e: RuntimeException) {
            Log.w(TAG, "startRemoteActivity rejected: ${e.message}")
            onResult(false)
            return
        }
        future.addListener(
            {
                val ok = try {
                    future.get()
                    true
                } catch (e: Exception) {
                    // ExecutionException(RemoteIntentException): không có điện thoại / không có activity khớp.
                    Log.i(TAG, "startRemoteActivity failed: ${e.cause?.message ?: e.message}")
                    false
                }
                onResult(ok)
            },
            main,
        )
    }

    suspend fun sendCommand(context: Context, cmd: WatchCommand): Boolean =
        send(context, WearPaths.CMD, cmd.id.encodeToByteArray())

    suspend fun sendHeartRate(context: Context, bpm: Int): Boolean =
        send(context, WearPaths.HR, bpm.toString().encodeToByteArray())

    /** true nếu ít nhất một nút điện thoại nhận tin. Không ném lỗi (trừ huỷ coroutine). */
    private suspend fun send(context: Context, path: String, data: ByteArray): Boolean {
        val app = context.applicationContext
        val client = Wearable.getMessageClient(app)
        val direct = WatchRepository.phoneNodeId
        if (direct != null && trySend(client, direct, path, data)) return true
        val nodes = phoneNodes(app, forceRefresh = direct != null).filter { it != direct }
        var ok = false
        for (id in nodes) {
            if (trySend(client, id, path, data)) {
                WatchRepository.phoneNodeId = id
                ok = true
                break
            }
        }
        return ok
    }

    private suspend fun trySend(
        client: MessageClient,
        nodeId: String,
        path: String,
        data: ByteArray,
    ): Boolean = try {
        client.sendMessage(nodeId, path, data).await()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "sendMessage $path -> $nodeId failed: ${e.message}")
        false
    }

    private suspend fun phoneNodes(context: Context, forceRefresh: Boolean): List<String> {
        val now = SystemClock.elapsedRealtime()
        if (!forceRefresh && cachedNodes.isNotEmpty() && now - cachedAtMs < CAPABILITY_CACHE_MS) return cachedNodes
        return try {
            val info = Wearable.getCapabilityClient(context)
                .getCapability(WearPaths.CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE)
                .await()
            // Nút nối trực tiếp (Bluetooth) trước nút qua cloud.
            val ids = info.nodes.sortedByDescending { it.isNearby }.map { it.id }
            cachedNodes = ids
            cachedAtMs = now
            ids
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "getCapability failed: ${e.message}")
            emptyList()
        }
    }
}
