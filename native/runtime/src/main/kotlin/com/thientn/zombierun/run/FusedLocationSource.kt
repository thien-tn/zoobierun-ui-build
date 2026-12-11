package com.thientn.zombierun.run

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.thientn.zombierun.core.Cancellable
import com.thientn.zombierun.core.GpsErrorCode
import com.thientn.zombierun.core.LocationRequestSpec
import com.thientn.zombierun.core.LocationSource
import com.thientn.zombierun.core.RawFix

/**
 * LocationSource của core GpsTracker trên Fused Location (giống navigator.geolocation.watchPosition), với chế độ xin
 * vị trí thích ứng [LocationMode] (đổi bằng [setMode]; chỉ xin lại khi chế độ đổi: requestLocationUpdates với cùng
 * callback thay thế yêu cầu cũ). Callback trên main looper (cùng luồng với tracker/session).
 *
 * Mẫu gom (BATCHED): LocationResult có thể chứa nhiều mẫu. Chúng được sắp theo elapsedRealtimeNanos, bỏ mẫu trùng/cũ
 * hơn mẫu đã đưa, và đưa vào core lần lượt, mỗi mẫu với [SessionClock] ghim vào thời điểm của nó (một bước mô phỏng
 * ~1 s cho mỗi mẫu, xem SessionClock).
 *
 * RawFix.timestamp = thời điểm mẫu quy về đồng hồ hệ thống qua elapsedRealtimeNanos (cùng gốc với now() của core;
 * Location.time của GNSS có thể lệch giờ máy vài giây).
 *
 * Ánh xạ lỗi sang GpsErrorCode:
 * - thiếu quyền / SecurityException → PERMISSION_DENIED
 * - requestLocationUpdates thất bại, hoặc onLocationAvailability = false (tắt GPS, mất tín hiệu) → POSITION_UNAVAILABLE
 * - không có mẫu nào trong max(spec.timeoutMs, 3 × khoảng giao của chế độ) → TIMEOUT
 * Ở STILL_LOW mẫu và lỗi không đưa vào core (xem LocationMode); [onRawFix] vẫn được gọi để phát hiện di chuyển.
 *
 * Không có Google Play services (máy Huawei/Honor đời mới, ROM không GMS) hoặc Fused Location từ chối yêu cầu: lùi về
 * LocationManager của hệ thống (GPS_PROVIDER cho chế độ chính xác cao, NETWORK_PROVIDER nếu có cho chế độ thấp), không
 * gom mẫu. Sau lần lùi đầu tiên, cả tiến trình dùng LocationManager (không thử lại Fused mỗi lần đổi chế độ).
 */
class FusedLocationSource internal constructor(
    context: Context,
    private val clock: SessionClock,
    fusedFactory: (Context) -> FusedLocationProviderClient,
) : LocationSource {
    constructor(context: Context, clock: SessionClock) :
        this(context, clock, { c -> LocationServices.getFusedLocationProviderClient(c) })

    private val appContext = context.applicationContext

    /**
     * Tạo lười: chỉ khi thật sự xin vị trí (không khởi tạo Play services lúc RunRepository.init / mở app, và phiên Mock
     * GPS không bao giờ chạm tới). Test tiêm client giả qua [fusedFactory] (không cần Play services thật).
     */
    private val fused: FusedLocationProviderClient by lazy { fusedFactory(appContext) }
    private val handler = Handler(Looper.getMainLooper())

    var mode: LocationMode = LocationMode.REALTIME
        private set

    /** Mọi mẫu thô nhận được (kể cả khi không đưa vào core). */
    var onRawFix: ((RawFix) -> Unit)? = null

    private var current: Watch? = null

    /** true = dùng LocationManager thay Fused (Fused không dùng được trên máy này). */
    private var usePlatform = false
    private val platform: LocationManager? = try {
        appContext.getSystemService(LocationManager::class.java)
    } catch (e: RuntimeException) {
        null
    }

    /** Đổi chế độ; xin lại vị trí chỉ khi chế độ thật sự đổi và đang theo dõi. */
    fun setMode(m: LocationMode) {
        if (m == mode) return
        Log.d(TAG, "mode $mode -> $m")
        val wasBatched = mode == LocationMode.BATCHED
        mode = m
        val w = current ?: return
        // Rời BATCHED (màn hình bật, zombie tới gần): giao ngay các mẫu chip GNSS đang giữ (tới 4 s) trước khi xin lại,
        // để bản đồ / mô phỏng bắt kịp vị trí thật ngay thay vì chờ hết lượt gom.
        if (wasBatched) w.flush()
        w.request()
    }

    override fun watch(
        onFix: (RawFix) -> Unit,
        onError: (GpsErrorCode) -> Unit,
        spec: LocationRequestSpec,
    ): Cancellable {
        current?.cancel()
        current = null
        if (!hasPermission()) {
            onError(GpsErrorCode.PERMISSION_DENIED)
            return Cancellable { }
        }
        val w = Watch(onFix, onError, spec)
        current = w
        if (!w.request()) {
            if (current === w) current = null
            return Cancellable { }
        }
        return Cancellable {
            w.cancel()
            if (current === w) current = null
        }
    }

    private inner class Watch(
        val onFix: (RawFix) -> Unit,
        val onError: (GpsErrorCode) -> Unit,
        val spec: LocationRequestSpec,
    ) {
        var active = true
        private var lastNanos = Long.MIN_VALUE
        private var lastWallMs = Long.MIN_VALUE

        private val timeout = object : Runnable {
            override fun run() {
                if (!active) return
                if (mode.forwardFixes) onError(GpsErrorCode.TIMEOUT)
                handler.postDelayed(this, timeoutMs())
            }
        }

        private val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                if (!active) return
                rearmTimeout()
                val locs = result.locations
                val ordered = if (locs.size <= 1) locs else locs.sortedBy { it.elapsedRealtimeNanos }
                for (loc in ordered) {
                    if (!active) return
                    deliver(loc)
                }
            }

            override fun onLocationAvailability(availability: LocationAvailability) {
                if (active && mode.forwardFixes && !availability.isLocationAvailable) {
                    onError(GpsErrorCode.POSITION_UNAVAILABLE)
                }
            }
        }

        /** Nguồn dự phòng LocationManager: mỗi mẫu một lần giao (không gom). Ghi đè đủ 4 hàm (API 26-29 chưa có default). */
        private val platformListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (!active) return
                rearmTimeout()
                deliver(location)
            }

            override fun onProviderDisabled(provider: String) {
                if (active && mode.forwardFixes) onError(GpsErrorCode.POSITION_UNAVAILABLE)
            }

            override fun onProviderEnabled(provider: String) = Unit

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }

        private fun deliver(loc: Location) {
            val nanos = loc.elapsedRealtimeNanos
            if (nanos > 0 && nanos <= lastNanos) return // trùng hoặc cũ hơn mẫu đã đưa
            val wall = loc.wallTimeMs()
            if (wall <= lastWallMs) return // smooth_position cần timestamp tăng dần
            lastNanos = nanos
            lastWallMs = wall
            val raw = loc.toRawFix(wall)
            onRawFix?.invoke(raw)
            if (!mode.forwardFixes) return
            clock.at(wall) { onFix(raw) }
        }

        fun timeoutMs(): Long = maxOf(spec.timeoutMs, mode.deliveryGapMs * 3)

        fun rearmTimeout() {
            handler.removeCallbacks(timeout)
            if (active && spec.timeoutMs > 0) handler.postDelayed(timeout, timeoutMs())
        }

        /** (Xin lại) vị trí theo [mode]. false nếu bị từ chối quyền (đã báo lỗi và tự huỷ). */
        @SuppressLint("MissingPermission") // đã kiểm tra hasPermission(); SecurityException vẫn được bắt
        fun request(): Boolean {
            if (!active) return false
            val m = mode
            val priority = if (spec.highAccuracy && m.highAccuracy) {
                Priority.PRIORITY_HIGH_ACCURACY
            } else {
                Priority.PRIORITY_BALANCED_POWER_ACCURACY
            }
            val request = LocationRequest.Builder(priority, m.intervalMs)
                .setMinUpdateIntervalMillis(m.intervalMs)
                .setMaxUpdateDelayMillis(m.maxDelayMs)
                .setMaxUpdateAgeMillis(spec.maximumAgeMs)
                .setWaitForAccurateLocation(false)
                .build()
            try {
                if (!hasPermission()) throw SecurityException("location permission revoked")
                if (usePlatform) {
                    if (!requestPlatform(m)) onError(GpsErrorCode.POSITION_UNAVAILABLE)
                } else {
                    fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
                        .addOnFailureListener { e -> onFusedFailure(e) }
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "requestLocationUpdates bị từ chối", e)
                cancel()
                onError(GpsErrorCode.PERMISSION_DENIED)
                return false
            } catch (e: RuntimeException) {
                Log.w(TAG, "requestLocationUpdates lỗi", e)
                if (usePlatform) {
                    if (active) onError(GpsErrorCode.POSITION_UNAVAILABLE)
                } else {
                    onFusedFailure(e) // lỗi đồng bộ của Play services: lùi về LocationManager
                    return active
                }
            }
            rearmTimeout()
            return true
        }

        /** Fused từ chối (thường là thiếu / lỗi Play services): lùi về LocationManager nếu vẫn còn quyền. */
        private fun onFusedFailure(e: Exception) {
            Log.w(TAG, "requestLocationUpdates thất bại", e)
            if (!active) return
            if (e is SecurityException || !hasPermission()) {
                onError(GpsErrorCode.PERMISSION_DENIED)
                return
            }
            if (!usePlatform && platform != null) {
                Log.i(TAG, "Fused Location không dùng được, chuyển sang LocationManager")
                usePlatform = true
                removeFused()
                request()
                return
            }
            onError(GpsErrorCode.POSITION_UNAVAILABLE)
        }

        /** Xin vị trí từ LocationManager theo chế độ [m]. false nếu máy không có nhà cung cấp vị trí nào. */
        @SuppressLint("MissingPermission") // người gọi đã kiểm tra quyền; SecurityException được người gọi bắt
        private fun requestPlatform(m: LocationMode): Boolean {
            val lm = platform ?: return false
            val providers = try {
                lm.allProviders
            } catch (e: RuntimeException) {
                emptyList<String>()
            }
            val wantGps = spec.highAccuracy && m.highAccuracy
            val provider = when {
                !wantGps && LocationManager.NETWORK_PROVIDER in providers -> LocationManager.NETWORK_PROVIDER
                LocationManager.GPS_PROVIDER in providers -> LocationManager.GPS_PROVIDER
                LocationManager.NETWORK_PROVIDER in providers -> LocationManager.NETWORK_PROVIDER
                else -> return false
            }
            lm.removeUpdates(platformListener)
            lm.requestLocationUpdates(provider, m.intervalMs, 0f, platformListener, Looper.getMainLooper())
            return true
        }

        /** Fused: giao ngay mọi mẫu đang gom vào [callback] (không đổi yêu cầu). LocationManager không gom: bỏ qua. */
        fun flush() {
            if (!active || usePlatform) return
            try {
                fused.flushLocations()
            } catch (e: RuntimeException) {
                Log.w(TAG, "flushLocations lỗi", e)
            }
        }

        private fun removeFused() {
            try {
                fused.removeLocationUpdates(callback)
            } catch (e: RuntimeException) {
                Log.w(TAG, "removeLocationUpdates lỗi", e)
            }
        }

        fun cancel() {
            if (!active) return
            active = false
            handler.removeCallbacks(timeout)
            removeFused()
            try {
                platform?.removeUpdates(platformListener)
            } catch (e: RuntimeException) {
                Log.w(TAG, "LocationManager.removeUpdates lỗi", e)
            }
        }
    }

    private fun hasPermission(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            appContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val TAG = "FusedLocationSource"
    }
}

/** Thời điểm mẫu theo đồng hồ hệ thống (ms epoch), quy đổi qua elapsedRealtimeNanos; không có thì Location.time. */
fun Location.wallTimeMs(): Long {
    val nanos = elapsedRealtimeNanos
    if (nanos <= 0) return time
    val ageMs = (SystemClock.elapsedRealtimeNanos() - nanos) / 1_000_000
    return System.currentTimeMillis() - maxOf(0L, ageMs)
}

fun Location.toRawFix(timestampMs: Long = wallTimeMs()): RawFix = RawFix(
    lat = latitude,
    lng = longitude,
    accuracy = if (hasAccuracy()) accuracy.toDouble() else Double.POSITIVE_INFINITY,
    timestamp = timestampMs,
    heading = if (hasBearing()) bearing.toDouble() else null,
    speed = if (hasSpeed()) speed.toDouble() else null,
)
