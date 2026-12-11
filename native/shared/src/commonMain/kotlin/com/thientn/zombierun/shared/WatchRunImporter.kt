package com.thientn.zombierun.shared

import com.thientn.zombierun.core.KV
import com.thientn.zombierun.core.RunImport
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.STORE_JSON
import com.thientn.zombierun.core.Store
import com.thientn.zombierun.core.StoreConfig
import com.thientn.zombierun.core.decode_run_record
import com.thientn.zombierun.core.plan_run_import
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Nhập phiên solo từ đồng hồ vào lịch sử của [store] (bài học 2 của bản Wear OS: điện thoại từng xoá bản ghi không đọc
 * được). Bản ghi không giải mã được / ghi lỗi → danh sách cách ly trong [quarantineKv] (khoá AppController.QUARANTINE_KEY).
 * [runsKv] = KV mà [store] đang dùng (cảnh demo đổi sang KV tạm). Gọi trên main thread.
 */
internal class WatchRunImporter(
    private val store: Store,
    private val runsKv: () -> KV,
    private val quarantineKv: KV,
    private val log: (String) -> Unit,
) {
    fun import(json: String): ImportStatus {
        val rec = decode(json)
        val st = if (rec == null) null else importDecoded(rec)
        if (st == null) {
            quarantine(json)
            return ImportStatus.QUARANTINED
        }
        return st
    }

    private fun decode(json: String): RunRecord? = try {
        decode_run_record((LinkCodec.runRecordJson(json) ?: json).encodeToByteArray())
    } catch (e: Exception) {
        null
    }

    /** Thêm [rec] vào lịch sử; null nếu ghi lỗi (người gọi cách ly). */
    private fun importDecoded(rec: RunRecord): ImportStatus? {
        val plan = plan_run_import(store.list_runs(), rec)
        when (plan.action) {
            RunImport.SKIP -> return ImportStatus.DUPLICATE // đã có, hoặc cũ hơn cả lịch sử đã đầy (bỏ qua có chủ ý)
            RunImport.PREPEND -> store.append_run(rec)
            RunImport.REBUILD -> insertRawByStart(rec)
        }
        if (store.list_runs().none { it.id == rec.id }) {
            log("nhập phiên ${rec.id} từ đồng hồ: ghi lỗi")
            return null
        }
        return ImportStatus.IMPORTED
    }

    /**
     * Chèn [rec] vào danh sách thô của Store theo startedAt (mới nhất trước), GIỮ NGUYÊN các phần tử cũ (kể cả phần tử
     * không giải mã được), cắt ở StoreConfig.maxRuns.
     */
    private fun insertRawByStart(rec: RunRecord) {
        val raw = store.list_runs_raw()
        var at = raw.size
        for (i in raw.indices) {
            val s = startedAtOf(raw[i]) ?: continue
            if (s < rec.startedAt) {
                at = i
                break
            }
        }
        val out = ArrayList<JsonElement>(raw.size + 1)
        out.addAll(raw.subList(0, at))
        out.add(STORE_JSON.encodeToJsonElement(RunRecord.serializer(), rec))
        out.addAll(raw.subList(at, raw.size))
        try {
            runsKv().setItem(StoreConfig.runsKey, JsonArray(out.take(StoreConfig.maxRuns)).toString())
        } catch (e: Exception) {
            // ghi lỗi: importDecoded thấy phiên chưa có trong lịch sử → cách ly
        }
    }

    private fun startedAtOf(e: JsonElement): Double? = ((e as? JsonObject)?.get("startedAt") as? JsonPrimitive)?.doubleOrNull

    private fun quarantine(raw: String) {
        val list = quarantined().toMutableList()
        if (raw in list) return
        list.add(raw)
        while (list.size > AppController.QUARANTINE_MAX) list.removeAt(0) // chỉ khi vượt trần: bỏ bản cũ nhất
        val ok = write(list)
        log("cách ly bản ghi đồng hồ không đọc được (${raw.length} ký tự), lưu=$ok")
    }

    fun quarantined(): List<String> = try {
        val raw = quarantineKv.getItem(AppController.QUARANTINE_KEY)
        if (raw == null) {
            emptyList()
        } else {
            (Json.parseToJsonElement(raw) as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()
        }
    } catch (e: Exception) {
        emptyList()
    }

    /** Nhập lại các bản cách ly đọc được; trả số bản đã xử lý (IMPORTED / DUPLICATE). */
    fun retry(): Int {
        val list = quarantined()
        if (list.isEmpty()) return 0
        val keep = ArrayList<String>()
        var done = 0
        for (raw in list) {
            val rec = decode(raw)
            if (rec != null && importDecoded(rec) != null) done++ else keep.add(raw)
        }
        write(keep)
        return done
    }

    private fun write(list: List<String>): Boolean = try {
        quarantineKv.setItem(AppController.QUARANTINE_KEY, JsonArray(list.map { JsonPrimitive(it) }).toString())
        true
    } catch (e: Exception) {
        false
    }
}
