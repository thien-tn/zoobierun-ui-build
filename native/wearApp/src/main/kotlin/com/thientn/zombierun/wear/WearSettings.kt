// Cài đặt riêng của app đồng hồ (không thuộc Prefs của core, không đồng bộ với điện thoại): chế độ chạy
// (Tự động / Độc lập / Ghép điện thoại). Lưu trong SharedPreferences "zr.wear.settings" của đồng hồ.
package com.thientn.zombierun.wear

import android.content.Context
import com.thientn.zombierun.core.WatchRunMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object WearSettings {
    private const val PREFS = "zr.wear.settings"
    private const val KEY_MODE = "mode"

    private val _mode = MutableStateFlow(WatchRunMode.AUTO)

    /** Chế độ chạy đã chọn; AUTO tới khi [load] xong. */
    val mode: StateFlow<WatchRunMode> = _mode.asStateFlow()

    private var loaded = false

    /**
     * Người dùng đã bỏ qua lời khuyên "dùng Ghép để tiết kiệm pin" (chỉ trong bộ nhớ: mở lại app sau khi tiến trình bị
     * dọn thì khuyên lại, không làm phiền mỗi lần màn hình sáng).
     */
    @Volatile
    var suggestDismissed = false

    /** Main thread. File nhỏ (một khoá); gọi sau khung hình đầu (MainActivity.ensureReady). */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _mode.value = WatchRunMode.from_id(sp.getString(KEY_MODE, null))
    }

    fun setMode(context: Context, m: WatchRunMode) {
        // Chưa nạp: nạp trước, không thì chọn đúng giá trị mặc định (AUTO) bị bỏ qua mà cũng không ghi, còn giá trị đã
        // lưu (vd. SOLO) không bao giờ được nạp trong tiến trình này rồi lại hiện ra ở lần mở sau.
        if (!loaded) load(context)
        if (_mode.value == m) return
        _mode.value = m
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, m.id).apply()
    }

    /** Chỉ cho test: về trạng thái lúc tiến trình mới khởi động (chưa nạp, AUTO, chưa bỏ qua lời khuyên). */
    internal fun resetForTest() {
        loaded = false
        _mode.value = WatchRunMode.AUTO
        suggestDismissed = false
    }
}
