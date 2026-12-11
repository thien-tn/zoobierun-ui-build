// Quyết định phản ứng với trạng thái mới từ điện thoại: bật WatchRunService (nếu được phép) hoặc chỉ đăng thông báo
// Ongoing Activity; kết thúc thì đăng kết quả.
//
// Vì sao không luôn bật dịch vụ nền trước từ WatchListenerService:
// - Android 12+ cấm bật dịch vụ nền trước khi app ở nền, trừ vài ngoại lệ; nhận tin nhắn Data Layer KHÔNG nằm trong
//   danh sách ngoại lệ (developer.android.com/develop/background-work/services/fgs/restrictions-bg-start).
// - Loại "health" dùng quyền cảm biến (BODY_SENSORS / READ_HEART_RATE) là quyền "while-in-use": không tạo được từ nền
//   nếu không có quyền nền (BODY_SENSORS_BACKGROUND / READ_HEALTH_DATA_IN_BACKGROUND), mà app không xin quyền nền.
// Nên: dịch vụ chỉ bật khi MainActivity đang hiển thị (người dùng mở app, hoặc chạm biểu tượng Ongoing Activity).
// Lúc app ở nền vẫn có thông báo Ongoing Activity (chạm → mở app → bật dịch vụ) và vẫn rung theo sự kiện.
package com.thientn.zombierun.wear

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.WatchState

object RunController {
    private const val TAG = "RunController"

    /** Quyền đọc nhịp tim: Wear OS 6 (API 36) dùng quyền sức khoẻ mới, cũ hơn dùng BODY_SENSORS. */
    val heartRatePermission: String
        get() = if (Build.VERSION.SDK_INT >= 36) "android.permission.health.READ_HEART_RATE" else Manifest.permission.BODY_SENSORS

    fun hasHeartRatePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, heartRatePermission) == PackageManager.PERMISSION_GRANTED

    /** Gọi sau mỗi STATE (từ luồng của WatchListenerService) và khi MainActivity hiện lên. */
    fun onState(context: Context, s: WatchState) {
        val app = context.applicationContext
        // Đồng hồ đang chạy phiên độc lập: SoloRunService giữ thông báo / Ongoing Activity (cùng id), không đụng vào.
        if (WatchRepository.soloLive() || WatchRepository.soloServiceRunning.value) return
        val running = WatchRepository.serviceRunning.value
        when {
            isActivePhase(s.ph) -> {
                // Dịch vụ đang chạy tự cập nhật thông báo của nó.
                if (running) return
                // Không có dịch vụ: thông báo tự hết hạn nếu điện thoại im lặng quá lâu (mất kết nối, tin kết thúc bị mất).
                if (!tryStartService(app)) RunNotifier.showOngoing(app, s, expiring = true)
            }
            // Chỉ đăng kết quả một lần mỗi phiên (điện thoại có thể gửi lại ENDED).
            s.ph == SessionPhase.ENDED.id -> if (!running && !RunNotifier.resultPosted) RunNotifier.showResult(app, s)
            else -> if (!running) RunNotifier.cancelOngoing(app)
        }
    }

    /**
     * Bật WatchRunService nếu hợp lệ: app đang hiển thị (miễn hạn chế bật từ nền) và có quyền nhịp tim (điều kiện của
     * loại dịch vụ health). Thiếu quyền → false, chỉ dùng thông báo thường.
     */
    fun tryStartService(context: Context): Boolean {
        if (WatchRepository.serviceRunning.value) return true
        if (!WatchRepository.uiVisible) return false
        if (!hasHeartRatePermission(context)) return false
        return try {
            ContextCompat.startForegroundService(context, Intent(context, WatchRunService::class.java))
            true
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException (API 31+) là IllegalStateException.
            Log.w(TAG, "startForegroundService not allowed: ${e.message}")
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "startForegroundService denied: ${e.message}")
            false
        }
    }
}
