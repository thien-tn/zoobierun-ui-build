// Dịch vụ nền trước (loại health) chỉ chạy khi điện thoại có phiên đang chạy và đã được bật lúc app đang hiển thị
// (xem RunController). Việc làm:
// - giữ thông báo Ongoing Activity (biểu tượng trên mặt đồng hồ, chạm để quay lại app), cập nhật khi đổi pha / mức nguy hiểm;
// - đo nhịp tim bằng Health Services MeasureClient chỉ khi pha RUNNING (chờ GPS / tạm dừng thì tắt cảm biến),
//   gửi lên điện thoại tối đa mỗi 5 s và chỉ khi lệch >= 2 bpm so với lần gửi trước;
// - giữ tiến trình ở mức nền trước để rung theo sự kiện (Haptics, gọi từ WatchListenerService) không bị bỏ qua;
// - tự dừng khi phiên kết thúc / về IDLE, hoặc không nhận được STATE nào trong 2 phút (mất kết nối điện thoại).
package com.thientn.zombierun.wear

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.WatchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class WatchRunService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false
    private var stopping = false

    // --- Nhịp tim (HeartRateMonitor), gửi lên điện thoại ---
    private val hr by lazy { HeartRateMonitor(this, scope, ::maybeSendHeartRate) }
    private val hrThrottle = HeartRateThrottle(HR_MIN_INTERVAL_MS, HR_MIN_DELTA_BPM)
    private var sendJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Đã được bật bằng startForegroundService(): PHẢI gọi startForeground() mỗi lần (kể cả khi sắp dừng ngay),
        // nếu không hệ thống làm sập app ("did not then call Service.startForeground()").
        val s = WatchRepository.state.value
        val active = s != null && isActivePhase(s.ph)
        val notification = if (s != null && active) RunNotifier.buildOngoing(this, s) else RunNotifier.buildPlaceholder(this)
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0
        try {
            ServiceCompat.startForeground(this, RunNotifier.ONGOING_ID, notification, type)
        } catch (e: RuntimeException) {
            // ForegroundServiceStartNotAllowedException / SecurityException (mất quyền nhịp tim): dùng thông báo thường.
            Log.w(TAG, "startForeground failed: ${e.message}")
            stopSelf()
            if (s != null && active) RunNotifier.showOngoing(this, s, force = true)
            return START_NOT_STICKY
        }
        if (!active) {
            finish(null)
            return START_NOT_STICKY
        }
        if (stopping) {
            // Bản dịch vụ này đang dừng (phiên trước vừa kết thúc): để nó dừng hẳn; STATE kế tiếp sẽ bật bản mới.
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            RunNotifier.cancelOngoing(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            WatchRepository.setServiceRunning(true)
            observe()
        }
        // Bị hệ thống giết thì không tự khởi động lại: không bật lại được từ nền, STATE kế tiếp sẽ đăng thông báo thường.
        return START_NOT_STICKY
    }

    private fun observe() {
        scope.launch {
            WatchRepository.state.collect { s ->
                if (s == null) finish(null) else onState(s)
            }
        }
        // Canh mất kết nối bằng vòng lặp riêng, không gắn với lần phát của StateFlow: StateFlow bỏ qua giá trị bằng
        // nhau, nên khi tạm dừng điện thoại gửi lại CÙNG một WatchState mỗi 10 s thì không có lần phát mới nào để đặt
        // lại bộ canh (trước đây sau một lần kiểm tra là bộ canh tắt hẳn, mất kết nối sau đó làm dịch vụ treo mãi).
        // lastStateAtMs được cập nhật ở mọi tin STATE kể cả trùng.
        scope.launch {
            while (!stopping) {
                delay(WATCHDOG_TICK_MS)
                if (SystemClock.elapsedRealtime() - WatchRepository.lastStateAtMs >= STALE_MS) {
                    Log.i(TAG, "no STATE for ${STALE_MS / 1000} s: stopping")
                    finish(null)
                    // Điện thoại mất kết nối: bỏ trạng thái cũ để đồng hồ có thể chạy phiên độc lập.
                    WatchRepository.dropStalePhoneState(STALE_MS)
                }
            }
        }
    }

    private fun onState(s: WatchState) {
        when {
            isActivePhase(s.ph) -> {
                RunNotifier.showOngoing(this, s)
                // Chờ GPS (ARMING) có thể kéo dài vài phút và điện thoại không hiện nhịp tim lúc đó: không bật cảm biến.
                val wantHr = s.ph == SessionPhase.RUNNING.id
                if (wantHr) startHeartRate() else stopHeartRate()
            }
            s.ph == SessionPhase.ENDED.id -> finish(s)
            else -> finish(null)
        }
    }

    /** Dừng dịch vụ; [ended] != null thì đăng thông báo kết quả (màn hình kết quả do MainActivity vẽ). */
    private fun finish(ended: WatchState?) {
        if (stopping) return
        stopping = true
        stopHeartRate()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (ended != null) RunNotifier.showResult(this, ended) else RunNotifier.cancelOngoing(this)
        stopSelf()
    }

    private fun startHeartRate() = hr.start()

    private fun stopHeartRate() = hr.stop()

    /** Gửi nhịp tim tối đa mỗi 5 s, khi lệch >= 2 bpm so với lần gửi trước hoặc đã 10 s chưa gửi (giữ nhịp). */
    private fun maybeSendHeartRate(bpm: Int) {
        if (sendJob?.isActive == true) return
        if (!hrThrottle.shouldSend(bpm, SystemClock.elapsedRealtime())) return
        sendJob = scope.launch { PhoneLink.sendHeartRate(this@WatchRunService, bpm) }
    }

    override fun onDestroy() {
        stopHeartRate()
        scope.cancel()
        if (started) WatchRepository.setServiceRunning(false)
        super.onDestroy()
    }

    private companion object {
        const val TAG = "WatchRunService"
        const val STALE_MS = PHONE_STATE_STALE_MS
        const val WATCHDOG_TICK_MS = 30_000L
        const val HR_MIN_INTERVAL_MS = 5_000L
        const val HR_MIN_DELTA_BPM = 2
    }
}
