package com.thientn.zombierun.run

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Activity Recognition Transition API (STILL vào/ra, WALKING/RUNNING vào), chỉ dùng để biết chắc máy ĐANG ĐỨNG YÊN
 * khi core đã tự tạm dừng (auto-pause theo tốc độ GPS), để LocationPolicy tắt GNSS (STILL_LOW). Không dùng AR để
 * kích hoạt auto-pause: AR báo STILL trễ (thường 30-60 s) so với core (10 s dưới 0,5 m/s), và core giữ đúng hành vi
 * bản PWA.
 *
 * Đăng ký suốt phiên (cảm biến gia tốc tần số thấp, chi phí nhỏ), vì Transition API chỉ báo khi trạng thái đổi: đăng ký
 * muộn lúc đã đứng yên có thể không bao giờ nhận được ENTER STILL. Không có quyền / không có Play services: [still]
 * luôn false → auto-pause giữ GNSS (BATCHED), core vẫn tự tiếp tục được.
 * Gọi trên main thread.
 */
object ActivityTransitions {
    private const val TAG = "ActivityTransitions"
    private const val ACTION = "com.thientn.zombierun.action.ACTIVITY_TRANSITION"

    private val _still = MutableStateFlow(false)

    /** true = AR đã báo ENTER STILL và chưa có chuyển động nào sau đó. */
    val still: StateFlow<Boolean> = _still.asStateFlow()

    private var pending: PendingIntent? = null

    fun hasPermission(context: Context): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Manifest.permission.ACTIVITY_RECOGNITION
        } else {
            "com.google.android.gms.permission.ACTIVITY_RECOGNITION"
        }
        return context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission") // đã kiểm tra hasPermission(); SecurityException vẫn được bắt
    fun start(context: Context) {
        if (pending != null) return
        _still.value = false
        val app = context.applicationContext
        if (!hasPermission(app)) return
        val transitions = listOf(
            transition(DetectedActivity.STILL, ActivityTransition.ACTIVITY_TRANSITION_ENTER),
            transition(DetectedActivity.STILL, ActivityTransition.ACTIVITY_TRANSITION_EXIT),
            transition(DetectedActivity.WALKING, ActivityTransition.ACTIVITY_TRANSITION_ENTER),
            transition(DetectedActivity.RUNNING, ActivityTransition.ACTIVITY_TRANSITION_ENTER),
        )
        // Play services điền kết quả vào Intent nên PendingIntent phải MUTABLE; Intent tường minh (bắt buộc từ Android 14).
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or mutable
        val pi = PendingIntent.getBroadcast(
            app, 0, Intent(app, ActivityTransitionReceiver::class.java).setAction(ACTION), flags,
        )
        try {
            ActivityRecognition.getClient(app)
                .requestActivityTransitionUpdates(ActivityTransitionRequest(transitions), pi)
                .addOnFailureListener { e ->
                    Log.w(TAG, "requestActivityTransitionUpdates thất bại", e)
                    if (pending === pi) pending = null
                    _still.value = false
                }
            pending = pi
        } catch (e: RuntimeException) {
            // SecurityException (quyền bị thu hồi) hoặc lỗi Play services: bỏ qua, giữ GNSS.
            Log.w(TAG, "Không đăng ký được Activity Recognition", e)
        }
    }

    @SuppressLint("MissingPermission")
    fun stop(context: Context) {
        val pi = pending ?: return
        pending = null
        _still.value = false
        try {
            ActivityRecognition.getClient(context.applicationContext).removeActivityTransitionUpdates(pi)
                .addOnCompleteListener { pi.cancel() }
        } catch (e: RuntimeException) {
            Log.w(TAG, "removeActivityTransitionUpdates lỗi", e)
            pi.cancel()
        }
    }

    /** Có dấu hiệu di chuyển từ nguồn khác (mẫu GPS thô có tốc độ rõ ràng): thôi coi là đứng yên. */
    fun markMoving() {
        _still.value = false
    }

    fun onResult(intent: Intent) {
        if (pending == null) return // phiên đã dừng
        if (!ActivityTransitionResult.hasResult(intent)) return
        val result = ActivityTransitionResult.extractResult(intent) ?: return
        // Sự kiện theo thứ tự thời gian: sự kiện cuối quyết định.
        for (e in result.transitionEvents) {
            _still.value = e.activityType == DetectedActivity.STILL &&
                e.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER
        }
        Log.d(TAG, "still=${_still.value}")
    }

    private fun transition(type: Int, kind: Int): ActivityTransition =
        ActivityTransition.Builder().setActivityType(type).setActivityTransition(kind).build()

    fun isOurAction(intent: Intent?): Boolean = intent?.action == ACTION
}

/** Nhận kết quả Transition API (không export; Play services gửi qua PendingIntent của app). */
class ActivityTransitionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!ActivityTransitions.isOurAction(intent)) return
        try {
            ActivityTransitions.onResult(intent)
        } catch (e: RuntimeException) {
            Log.w("ActivityTransitions", "Kết quả AR lỗi", e)
        }
    }
}
