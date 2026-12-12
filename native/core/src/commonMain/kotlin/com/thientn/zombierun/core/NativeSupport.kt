// Tiện ích thuần cho app native (không có ở bản TS, không ảnh hưởng đáp án vàng):
// lưu phiên dở dang vào lịch sử thay vì bỏ mất, và kiểm tra phản hồi Overpass trước khi ghi cache đĩa.
package com.thientn.zombierun.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Bản ghi lịch sử (kết quả ABORTED) từ một phiên dở dang đã lưu: dùng khi phiên bị bỏ mà không được tiếp tục (quá hạn
 * khôi phục, người dùng bắt đầu ván mới hoặc chọn không tiếp tục, snapshot không khôi phục được) để quãng đường đã chạy
 * không biến mất khỏi lịch sử. endedAt = lần lưu cuối (savedAt). null nếu phiên chưa chạy giây nào.
 */
fun snapshot_to_record(s: SessionSnapshot): RunRecord? {
    if (!(s.elapsedS > 0.0)) return null
    return RunRecord(
        id = s.id,
        startedAt = s.startedAt,
        endedAt = maxOf(s.savedAt, s.startedAt),
        distanceM = js_round(s.distanceM),
        durationS = js_round(s.elapsedS),
        avgSpeedMps = s.distanceM / s.elapsedS,
        result = RunResult.ABORTED,
        mock = s.mock,
        game = s.game,
        stats = s.stats,
        route = downsample(s.track, StoreConfig.routeMaxPoints),
    )
}

/**
 * Thêm phiên dở dang [s] vào lịch sử (ABORTED) nếu chưa có bản ghi cùng id (ví dụ đã được chốt trước khi tiến trình
 * chết). true nếu đã thêm.
 */
fun archive_snapshot(store: Store, s: SessionSnapshot): Boolean {
    val rec = snapshot_to_record(s) ?: return false
    val exists = store.list_runs_raw().any { e -> ((e as? JsonObject)?.get("id") as? JsonPrimitive)?.content == s.id }
    if (exists) return false
    return store.append_run(rec) // false: ghi lỗi (chưa vào lịch sử)
}

/**
 * Phản hồi Overpass (HTTP 2xx) có nên ghi cache đĩa nhiều ngày không: phải là object JSON có mảng "elements" và không
 * có "remark" (Overpass trả 200 kèm remark "runtime error: Query timed out / out of memory" với dữ liệu thiếu hoặc
 * rỗng; cache bản đó sẽ làm ô mất đường suốt thời hạn cache). Thân bị cắt cụt (không đóng "}") cũng bị loại.
 * Chỉ kiểm tra rẻ trên chuỗi (không parse), core vẫn parse và báo lỗi như thường.
 */
fun overpass_body_cacheable(text: String): Boolean {
    val t = text.trim()
    if (!t.startsWith("{") || !t.endsWith("}")) return false
    if (!ELEMENTS_RE.containsMatchIn(t)) return false
    return !REMARK_RE.containsMatchIn(t)
}

private val ELEMENTS_RE = Regex("\"elements\"\\s*:\\s*\\[")
private val REMARK_RE = Regex("\"remark\"\\s*:")
