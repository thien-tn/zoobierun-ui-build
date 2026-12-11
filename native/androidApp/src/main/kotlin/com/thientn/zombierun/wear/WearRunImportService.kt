// Nhận lịch sử phiên solo từ đồng hồ (DataItem `/zr/run/<id>`, xem wearApp RunSync.kt) và thêm vào lịch sử điện thoại.
// Hệ thống (Play Services) chỉ đánh thức service này khi có DataItem khớp intent-filter (DATA_CHANGED, wear://*/zr/run),
// kể cả khi app điện thoại không chạy; xử lý xong thì tự dừng. Không có gì chạy nền giữa hai lần.
package com.thientn.zombierun.wear

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.thientn.zombierun.core.KV
import com.thientn.zombierun.core.RunImport
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.STORE_JSON
import com.thientn.zombierun.core.Store
import com.thientn.zombierun.core.StoreConfig
import com.thientn.zombierun.core.WearPaths
import com.thientn.zombierun.core.decode_run_record
import com.thientn.zombierun.core.plan_run_import
import com.thientn.zombierun.core.run_id_from_path
import com.thientn.zombierun.platform.SharedPrefsKV
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import java.util.concurrent.TimeUnit

class WearRunImportService : WearableListenerService() {

    /** Gọi trên luồng nền của WearableListenerService; buffer bị giải phóng sau khi hàm trả về nên chép dữ liệu trước. */
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        val items = ArrayList<Pair<Uri, ByteArray?>>()
        for (ev in dataEvents) {
            if (ev.type != DataEvent.TYPE_CHANGED) continue
            val item = ev.dataItem
            if (run_id_from_path(item.uri.path) == null) continue
            items.add(item.uri to item.data?.copyOf())
        }
        if (items.isEmpty()) return
        processItems(this, items)
    }

    companion object {
        private const val TAG = "WearRunImport"
        private const val DELETE_TIMEOUT_S = 15L
        private const val SCAN_TIMEOUT_S = 20L

        /**
         * Nhập các DataItem `/zr/run/<id>` đã chép ra. Luồng nền (chờ main thread để ghi Store, chờ xoá DataItem).
         * Chỉ xoá DataItem khi đã chắc chắn có trong lịch sử. Bản ghi KHÔNG giải mã được (đồng hồ bản mới hơn đổi định
         * dạng) thì GIỮ NGUYÊN trong Data Layer: bản app điện thoại sau khi cập nhật sẽ nhập được ở [rescan], thay vì
         * mất phiên chạy (đồng hồ đã coi là "đã gửi").
         */
        internal fun processItems(context: Context, items: List<Pair<Uri, ByteArray?>>) {
            // Chỉ lấy DataClient khi có gì để xoá (bản ghi không đọc được thì không đụng tới Data Layer).
            val client by lazy {
                try {
                    Wearable.getDataClient(context)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "DataClient unavailable: ${e.message}")
                    null
                }
            }
            for ((uri, data) in items) {
                val rec = data?.let(::decode_run_record)
                if (rec == null) {
                    Log.w(TAG, "undecodable run item ${uri.path} (${data?.size ?: 0} bytes): kept for a newer app version")
                    continue
                }
                // Store của RunRepository được ghi trên main thread: nhập trên main thread để không chen ngang.
                val done = runBlocking(Dispatchers.Main) {
                    importRun(context.applicationContext, rec).also { ok -> if (ok) com.thientn.zombierun.run.RunRepository.reloadRuns() }
                }
                if (done) client?.let { delete(it, uri) }
            }
        }

        /**
         * Quét lại mọi DataItem `/zr/run/...` còn trong Data Layer (gọi nền khi mở app): nhập các phiên bị bỏ lỡ hoặc
         * trước đây không giải mã được (app vừa cập nhật). Máy không có Wear OS / Play Services: bỏ qua im lặng.
         * Luồng nền.
         */
        fun rescan(context: Context) {
            val app = context.applicationContext
            val items = ArrayList<Pair<Uri, ByteArray?>>()
            try {
                val client = Wearable.getDataClient(app)
                val buf = Tasks.await(
                    client.getDataItems(Uri.parse("wear://*" + WearPaths.RUN + "/"), DataClient.FILTER_PREFIX),
                    SCAN_TIMEOUT_S,
                    TimeUnit.SECONDS,
                )
                try {
                    for (item in buf) {
                        if (run_id_from_path(item.uri.path) == null) continue
                        items.add(item.uri to item.data?.copyOf())
                    }
                } finally {
                    buf.release()
                }
            } catch (e: Exception) {
                Log.d(TAG, "rescan skipped: ${e.message}")
                return
            }
            if (items.isEmpty()) return
            Log.i(TAG, "rescan: ${items.size} pending run item(s) from watch")
            processItems(app, items)
        }

        private fun delete(client: com.google.android.gms.wearable.DataClient, uri: Uri) {
            try {
                Tasks.await(client.deleteDataItems(uri), DELETE_TIMEOUT_S, TimeUnit.SECONDS)
            } catch (e: Exception) {
                // Lần sau đồng hồ gửi lại cùng id thì bị bỏ qua (trùng id) rồi xoá.
                Log.w(TAG, "deleteDataItems ${uri.path} failed: ${e.message}")
            }
        }

        /**
         * Thêm [rec] vào lịch sử (cùng kho SharedPreferences "zr.store" với RunRepository, ghi bằng commit() để chắc
         * chắn đã lên đĩa trước khi xoá DataItem). true = đã có trong lịch sử / đã nhập / bỏ qua có chủ ý; false = ghi
         * lỗi (giữ DataItem). Gọi trên main thread.
         *
         * Hạn chế: RunRepository.runs (StateFlow) không có hàm nạp lại công khai, nên nếu app điện thoại đang mở thì
         * danh sách lịch sử trên màn hình chỉ cập nhật ở lần nạp kế tiếp (phiên kết thúc / khởi động lại tiến trình).
         */
        fun importRun(context: Context, rec: RunRecord): Boolean {
            val sp = context.applicationContext.getSharedPreferences(SharedPrefsKV.FILE, Context.MODE_PRIVATE)
            val kv = CommitKV(sp)
            val store = Store(kv) { System.currentTimeMillis() }
            val plan = plan_run_import(store.list_runs(), rec)
            return try {
                when (plan.action) {
                    RunImport.SKIP -> Unit
                    RunImport.PREPEND -> store.append_run(rec)
                    RunImport.REBUILD -> {
                        // Phiên đồng hồ cũ hơn phiên mới nhất (đồng bộ muộn): ghi lại danh sách theo thời gian bắt đầu.
                        val arr = JsonArray(plan.merged.map { STORE_JSON.encodeToJsonElement(RunRecord.serializer(), it) })
                        kv.setItem(StoreConfig.runsKey, arr.toString())
                    }
                }
                val ok = plan.action == RunImport.SKIP || store.list_runs().any { it.id == rec.id }
                Log.i(TAG, "run ${rec.id} from watch: ${plan.action} ok=$ok")
                ok
            } catch (e: Exception) {
                Log.w(TAG, "import ${rec.id} failed", e)
                false
            }
        }
    }
}

/** KV trên cùng SharedPreferences với SharedPrefsKV nhưng ghi đồng bộ (commit) và báo lỗi bằng ngoại lệ. */
private class CommitKV(private val sp: SharedPreferences) : KV {
    override fun getItem(k: String): String? = sp.getString(k, null)

    override fun setItem(k: String, v: String) {
        check(sp.edit().putString(k, v).commit()) { "commit failed" }
    }

    override fun removeItem(k: String) {
        sp.edit().remove(k).commit()
    }
}
