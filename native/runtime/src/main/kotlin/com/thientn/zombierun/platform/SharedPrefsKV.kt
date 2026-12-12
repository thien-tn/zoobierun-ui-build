package com.thientn.zombierun.platform

import android.content.Context
import android.content.SharedPreferences
import com.thientn.zombierun.core.KV
import com.thientn.zombierun.core.RewardsConfig
import com.thientn.zombierun.core.StoreConfig

/**
 * KV của core Store (localStorage của PWA) trên SharedPreferences. Đọc ngay từ bộ nhớ; ghi bằng apply()
 * (cập nhật bộ nhớ ngay, ghi đĩa nền) để không chặn main thread khi lưu phiên mỗi 5 s.
 *
 * Tách file theo khoá (hiệu năng): SharedPreferences đọc/ghi CẢ file mỗi lần. Lịch sử chạy (zr.runs.v1, tới 50 phiên ×
 * 300 điểm, hàng trăm KB) nằm chung file với tùy chọn và phiên dở dang thì:
 * - mở app phải đọc + phân tích cả file XML lớn trên main thread chỉ để lấy tùy chọn (ngôn ngữ, onboarded);
 * - mỗi lần lưu phiên (5 s/lần khi đang chạy) ghi lại cả lịch sử xuống đĩa (tốn pin, mòn flash).
 * Nên tùy chọn ([StoreConfig.prefsKey]) và phiên dở dang ([StoreConfig.sessionKey]) nằm ở file nhỏ riêng
 * ("zr.store.prefs", "zr.store.session"); lịch sử và khoá khác vẫn ở [FILE] ("zr.store", WearRunImportService ghi
 * thẳng vào đó). Dữ liệu cũ trong [FILE] được chuyển sang file mới ở lần đọc/ghi đầu tiên (một lần, có cờ [MIGRATED]).
 * Ví EXP ([RewardsConfig.walletKey], ghi mỗi lần được EXP khi đang chạy) cũng nằm ở file tùy chọn nhỏ, với cờ chuyển
 * riêng [MIGRATED_WALLET] (file tùy chọn của bản cài cũ đã có cờ [MIGRATED] từ trước khi ví được chuyển).
 */
class SharedPrefsKV(
    private val sp: SharedPreferences,
    private val prefsSp: SharedPreferences = sp,
    private val sessionSp: SharedPreferences = sp,
) : KV {
    constructor(context: Context, name: String = FILE) : this(
        context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE),
        context.applicationContext.getSharedPreferences("$name.prefs", Context.MODE_PRIVATE),
        context.applicationContext.getSharedPreferences("$name.session", Context.MODE_PRIVATE),
    )

    /** File chứa khoá [k]; khoá đã chuyển sang file riêng thì bảo đảm đã chuyển dữ liệu cũ. */
    private fun fileFor(k: String): SharedPreferences {
        val f = when (k) {
            StoreConfig.prefsKey, RewardsConfig.walletKey -> prefsSp
            StoreConfig.sessionKey -> sessionSp
            else -> return sp
        }
        val flag = if (k == RewardsConfig.walletKey) MIGRATED_WALLET else MIGRATED
        if (f === sp || f.getBoolean(flag, false)) return f
        // Chuyển không được (ghi đĩa lỗi): dùng tạm file cũ, lần sau thử lại.
        return if (migrate(f, k, flag)) f else sp
    }

    /**
     * Chuyển giá trị cũ của [k] từ [sp] sang [f] (ghi [f] đồng bộ trước rồi mới xoá ở [sp], để không thể mất).
     * [f] đã có [k] thì giữ nguyên giá trị ở [f] (không đè bằng bản cũ), chỉ đặt cờ.
     */
    private fun migrate(f: SharedPreferences, k: String, flag: String): Boolean {
        val old = sp.getString(k, null)
        val e = f.edit().putBoolean(flag, true)
        if (old == null || f.contains(k)) {
            e.apply() // không có gì để mất (cài mới): không chặn main thread chờ ghi đĩa
            return true
        }
        if (!e.putString(k, old).commit()) return false
        sp.edit().remove(k).apply()
        return true
    }

    override fun getItem(k: String): String? = fileFor(k).getString(k, null)

    override fun setItem(k: String, v: String) {
        fileFor(k).edit().putString(k, v).apply()
    }

    override fun removeItem(k: String) {
        fileFor(k).edit().remove(k).apply()
    }

    companion object {
        /** File chính (lịch sử chạy). WearRunImportService ghi lịch sử thẳng vào file này. */
        const val FILE = "zr.store"
        private const val MIGRATED = "_migrated"
        private const val MIGRATED_WALLET = "_migrated.wallet"
    }
}
