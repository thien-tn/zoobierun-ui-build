// Thông báo "đang chạy" gắn Ongoing Activity (biểu tượng trên mặt đồng hồ + mục Recents, chạm để mở app),
// và thông báo kết quả khi phiên kết thúc. Dùng chung cho WatchRunService / SoloRunService (startForeground) và cho
// trường hợp không bật được dịch vụ (đăng thông báo thường từ WatchListenerService).
package com.thientn.zombierun.wear

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import com.thientn.zombierun.R
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.ThreatLevel
import com.thientn.zombierun.core.WatchState
import kotlin.math.abs

object RunNotifier {
    const val CHANNEL_ID = "zr_run"
    const val ONGOING_ID = 41
    private const val RESULT_ID = 42
    private const val INTERRUPTED_ID = 43

    /** Khoá của thông báo đã đăng: chỉ đăng lại khi đổi pha / mức nguy hiểm / đồng hồ đếm ngược lệch > 3 s. */
    private var postedPhase: String? = null
    private var postedThreat: String? = null
    private var postedTimeZero = 0L
    private var postedAtMs = 0L

    /**
     * Thông báo "đang chạy" đăng KHÔNG qua dịch vụ (RunController, app đồng hồ ở nền) tự hết hạn sau khoảng này nếu
     * không được đăng lại: điện thoại mất hẳn (hết pin, bị giết) mà tin kết thúc không bao giờ tới thì thông báo +
     * Ongoing Activity cũng không treo mãi. Điện thoại gửi STATE ít nhất mỗi 10 s nên đăng lại mỗi [REFRESH_MS] là đủ.
     */
    const val STALE_TIMEOUT_MS = PHONE_STATE_STALE_MS
    private const val REFRESH_MS = 60_000L

    /** Đã đăng kết quả của phiên vừa xong (đặt lại khi có phiên mới). */
    @Volatile
    var resultPosted = false
        private set

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        // LOW: không kêu / rung theo thông báo; rung do Haptics lo theo sự kiện game.
        val ch = NotificationChannel(
            CHANNEL_ID,
            WearText.forLang(WearText.deviceLang()).channelName,
            NotificationManager.IMPORTANCE_LOW,
        )
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }

    fun canPost(context: Context): Boolean =
        (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            ) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun timeZeroFor(s: WatchState, nowElapsed: Long): Long = nowElapsed + s.rem * 1000L

    /** Thông báo đang chạy (đã gắn Ongoing Activity). Gọi được từ mọi luồng. */
    @Synchronized
    fun buildOngoing(context: Context, s: WatchState, timeoutMs: Long = 0L): Notification {
        ensureChannel(context)
        val t = WearText.forId(s.lang)
        val lang = Lang.from_id(s.lang) ?: WearText.deviceLang()
        val now = SystemClock.elapsedRealtime()
        val timeZero = timeZeroFor(s, now)
        val label = when (s.ph) {
            SessionPhase.ARMING.id -> t.arming
            SessionPhase.PAUSED.id -> t.pausedLabel
            else -> t.runningLabel
        }
        val status = when (s.ph) {
            SessionPhase.ARMING.id -> Status.Builder().addTemplate("#label#").addPart("label", Status.TextPart(t.arming)).build()
            else -> {
                // Đồng hồ đếm ngược tự chạy (hệ thống vẽ), không cần đăng lại mỗi giây. Tạm dừng: đứng yên.
                val timer = if (s.ph == SessionPhase.PAUSED.id) Status.TimerPart(timeZero, now) else Status.TimerPart(timeZero)
                val template = when {
                    s.ph == SessionPhase.PAUSED.id -> "#label# #time#"
                    lang == Lang.JA -> "${t.left} #time#"
                    else -> "#time# ${t.left}"
                }
                Status.Builder()
                    .addTemplate(template)
                    .addPart("label", Status.TextPart(label))
                    .addPart("time", timer)
                    .build()
            }
        }
        val text = when {
            s.th == ThreatLevel.DANGER.id || s.th == ThreatLevel.APPROACH.id ->
                s.nd?.let { "$label · ${t.zombie} $it m" } ?: label
            else -> label
        }
        val pi = openAppIntent(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_zr)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
        if (timeoutMs > 0) builder.setTimeoutAfter(timeoutMs)
        OngoingActivity.Builder(context.applicationContext, ONGOING_ID, builder)
            .setStaticIcon(R.drawable.ic_zr)
            .setTouchIntent(pi)
            .setStatus(status)
            .build()
            .apply(context.applicationContext)
        postedPhase = s.ph
        postedThreat = s.th
        postedTimeZero = timeZero
        postedAtMs = now
        resultPosted = false
        return builder.build()
    }

    /** Thông báo tạm cho startForeground() khi dịch vụ được bật nhưng phiên đã hết (sẽ bị gỡ ngay). */
    fun buildPlaceholder(context: Context): Notification {
        ensureChannel(context)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_zr)
            .setContentTitle(context.getString(R.string.app_name))
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setSilent(true)
            .build()
    }

    /** Có cần đăng lại thông báo đang chạy cho trạng thái mới không (tiết kiệm pin: không đăng mỗi STATE). */
    @Synchronized
    fun needsUpdate(s: WatchState, refreshAged: Boolean = false): Boolean {
        if (s.ph != postedPhase || s.th != postedThreat) return true
        if (refreshAged && SystemClock.elapsedRealtime() - postedAtMs >= REFRESH_MS) return true
        if (s.ph != SessionPhase.RUNNING.id) return false
        return abs(timeZeroFor(s, SystemClock.elapsedRealtime()) - postedTimeZero) > 3_000L
    }

    /**
     * Đăng / cập nhật thông báo đang chạy (khi không có dịch vụ nền trước, hoặc dịch vụ cập nhật nội dung).
     * [expiring]: thông báo không thuộc dịch vụ, tự hết hạn sau [STALE_TIMEOUT_MS] nếu không còn STATE mới.
     */
    @SuppressLint("MissingPermission") // canPost() đã kiểm tra POST_NOTIFICATIONS; SecurityException vẫn được bắt
    fun showOngoing(context: Context, s: WatchState, force: Boolean = false, expiring: Boolean = false) {
        if (!force && !needsUpdate(s, refreshAged = expiring)) return
        if (!canPost(context)) return
        val n = buildOngoing(context, s, if (expiring) STALE_TIMEOUT_MS else 0L)
        try {
            NotificationManagerCompat.from(context).notify(ONGOING_ID, n)
        } catch (_: SecurityException) {
        }
    }

    /** Kết quả (không ongoing, chạm để mở app, tự xoá khi chạm). */
    @SuppressLint("MissingPermission") // canPost() đã kiểm tra POST_NOTIFICATIONS; SecurityException vẫn được bắt
    fun showResult(context: Context, s: WatchState, title: String? = null) {
        cancelOngoing(context)
        resultPosted = true
        if (!canPost(context)) return
        ensureChannel(context)
        val t = WearText.forId(s.lang)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_zr)
            .setContentTitle(title ?: resultTitle(s, t))
            .setContentText("${formatDistance(s.dist)} · ${formatClock(s.el)}")
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(true)
            .setSilent(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(RESULT_ID, n)
        } catch (_: SecurityException) {
        }
    }

    /** Phiên solo bị hệ thống dừng (đã lưu): chạm mở app → màn hình chờ có nút Tiếp tục. */
    @SuppressLint("MissingPermission") // canPost() đã kiểm tra POST_NOTIFICATIONS; SecurityException vẫn được bắt
    fun showInterrupted(context: Context, title: String, body: String) {
        if (!canPost(context)) return
        ensureChannel(context)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_zr)
            .setContentTitle(title)
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(INTERRUPTED_ID, n)
        } catch (_: SecurityException) {
        }
    }

    @Synchronized
    fun cancelOngoing(context: Context) {
        NotificationManagerCompat.from(context).cancel(ONGOING_ID)
        postedPhase = null
        postedThreat = null
        postedTimeZero = 0L
        postedAtMs = 0L
    }

    fun cancelResult(context: Context) {
        NotificationManagerCompat.from(context).cancel(RESULT_ID)
    }
}

/**
 * Kết quả suy ra từ WatchState cuối (giao thức chưa có trường kết quả riêng): bị bắt nếu mức nguy hiểm = caught,
 * sống sót nếu hết giờ, còn lại = kết thúc sớm.
 */
fun resultTitle(s: WatchState, t: WearText, result: RunResult? = null): String = when {
    result == RunResult.CAUGHT -> t.caught
    result == RunResult.SURVIVED -> t.survived
    result == RunResult.ABORTED -> t.ended
    s.th == ThreatLevel.CAUGHT.id -> t.caught
    s.rem <= 0 -> t.survived
    else -> t.ended
}
