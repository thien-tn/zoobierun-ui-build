// Đồng bộ lịch sử phiên solo từ đồng hồ lên điện thoại qua Data Layer DataClient.
// Mỗi phiên = một DataItem `/zr/run/<id>` (RunRecord JSON, định dạng Store). DataClient lưu DataItem trong kho của Play
// Services trên đồng hồ và tự đồng bộ khi điện thoại kết nối (Bluetooth / cloud), kể cả khi app điện thoại không chạy
// (WearRunImportService của điện thoại được hệ thống đánh thức). Điện thoại nhập xong thì xoá DataItem.
// Không polling, không giữ kết nối: chỉ chạy một lần khi phiên kết thúc (và gửi bù các phiên chưa gửi được).
package com.thientn.zombierun.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.encode_run_record
import com.thientn.zombierun.core.run_record_path

object RunSync {
    private const val TAG = "RunSync"
    private const val PREFS = "zr.wear.sync"
    private const val KEY_SENT = "sent_ids"

    /** Gửi bù tối đa từng này phiên gần nhất chưa gửi (lịch sử có trước tính năng này, lỗi Play Services). */
    internal const val BACKFILL_MAX = 20

    /** Giữ danh sách id đã gửi gọn (lịch sử Store tối đa 50 phiên). */
    internal const val SENT_KEEP = 100

    /**
     * Gọi trên main thread sau khi phiên solo chốt ([latest] = RunRecord vừa lưu). Đưa [latest] và các phiên gần đây
     * chưa gửi trong [history] (mới nhất trước) vào DataClient. Không ném lỗi.
     */
    fun push(context: Context, latest: RunRecord?, history: List<RunRecord>) {
        val app = context.applicationContext
        val pending = pendingRuns(latest, history, sentIds(app))
        if (pending.isEmpty()) return
        val client = try {
            Wearable.getDataClient(app)
        } catch (e: RuntimeException) {
            Log.i(TAG, "DataClient unavailable: ${e.message}")
            return
        }
        for (r in pending) {
            try {
                val req = PutDataRequest.create(run_record_path(r.id))
                    .setData(encode_run_record(r))
                    // Urgent: điện thoại nhận ngay khi đang kết nối thay vì chờ tới 30 phút; mỗi phiên chỉ một lần.
                    .setUrgent()
                client.putDataItem(req)
                    .addOnSuccessListener { markSent(app, r.id) }
                    .addOnFailureListener { e -> Log.w(TAG, "putDataItem ${r.id} failed: ${e.message}") }
            } catch (e: RuntimeException) {
                Log.w(TAG, "putDataItem ${r.id}", e)
            }
        }
    }

    /**
     * Phiên cần gửi: [latest] (nếu chưa gửi) rồi các phiên chưa gửi trong [BACKFILL_MAX] phiên gần nhất của [history]
     * (mới nhất trước), không trùng. Phiên Mock GPS cũng gửi (cờ mock đi cùng RunRecord).
     */
    internal fun pendingRuns(latest: RunRecord?, history: List<RunRecord>, sent: Set<String>): List<RunRecord> = buildList {
        if (latest != null && latest.id !in sent) add(latest)
        history.asSequence()
            .take(BACKFILL_MAX)
            .filter { it.id !in sent && it.id != latest?.id }
            .forEach { add(it) }
    }

    /** Id đã gửi thành công (prefs zr.wear.sync). */
    internal fun sentIds(context: Context): Set<String> =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_SENT, emptySet()).orEmpty()

    /** [cur] + [id], cắt còn [SENT_KEEP] id mới nhất (id "run-<base36 ms>" sắp theo chuỗi = theo thời gian). */
    internal fun withSentId(cur: Set<String>, id: String): Set<String> {
        if (id in cur) return cur
        // Bản sao mới (không sửa Set do getStringSet trả về); thứ tự không quan trọng, chỉ cắt khi quá dài.
        val next = LinkedHashSet<String>(cur.size + 1)
        if (cur.size >= SENT_KEEP) next.addAll(cur.sorted().takeLast(SENT_KEEP - 1)) else next.addAll(cur)
        next.add(id)
        return next
    }

    /** Listener của Task chạy trên main thread: không cần khoá. */
    internal fun markSent(context: Context, id: String) {
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cur = sp.getStringSet(KEY_SENT, emptySet()).orEmpty()
        if (id in cur) return
        sp.edit().putStringSet(KEY_SENT, withSentId(cur, id)).apply()
    }
}
