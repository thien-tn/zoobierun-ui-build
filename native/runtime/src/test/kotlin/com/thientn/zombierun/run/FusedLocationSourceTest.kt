package com.thientn.zombierun.run

import android.Manifest
import android.app.Application
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Tasks
import com.thientn.zombierun.core.Cancellable
import com.thientn.zombierun.core.GpsErrorCode
import com.thientn.zombierun.core.LocationRequestSpec
import com.thientn.zombierun.core.RawFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.time.Duration

/**
 * FusedLocationSource với FusedLocationProviderClient giả (java.lang.reflect.Proxy: không cần Play services thật) và
 * LocationManager của Robolectric (ShadowLocationManager) cho đường lùi khi không có / lỗi Play services.
 */
@RunWith(RobolectricTestRunner::class)
class FusedLocationSourceTest {
    private enum class Fail { NONE, THROW, TASK, SECURITY }

    /** Fused giả: ghi lại yêu cầu / callback; có thể lỗi đồng bộ (ném), bất đồng bộ (Task thất bại) hoặc SecurityException. */
    private class FakeFused : InvocationHandler {
        var fail = Fail.NONE
        val requests = ArrayList<LocationRequest>()
        var callback: LocationCallback? = null
        var removed = 0
        var flushed = 0
        val client: FusedLocationProviderClient = Proxy.newProxyInstance(
            FusedLocationProviderClient::class.java.classLoader,
            arrayOf(FusedLocationProviderClient::class.java),
            this,
        ) as FusedLocationProviderClient

        override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? = when (method.name) {
            "requestLocationUpdates" -> when (fail) {
                Fail.THROW -> throw IllegalStateException("Google Play services missing")
                Fail.SECURITY -> throw SecurityException("revoked")
                Fail.TASK -> Tasks.forException<Void?>(RuntimeException("API_UNAVAILABLE"))
                Fail.NONE -> {
                    requests.add(args!![0] as LocationRequest)
                    callback = args[1] as? LocationCallback
                    Tasks.forResult<Void?>(null)
                }
            }
            "removeLocationUpdates" -> {
                removed++
                Tasks.forResult<Void?>(null)
            }
            "flushLocations" -> {
                flushed++
                Tasks.forResult<Void?>(null)
            }
            "equals" -> proxy === args?.get(0)
            "hashCode" -> System.identityHashCode(proxy)
            "toString" -> "FakeFused"
            else -> throw UnsupportedOperationException(method.name)
        }
    }

    private val app: Application = RuntimeEnvironment.getApplication()
    private val fused = FakeFused()
    private val fixes = ArrayList<RawFix>()
    private val errors = ArrayList<GpsErrorCode>()
    private val raw = ArrayList<RawFix>()
    private val spec = LocationRequestSpec(highAccuracy = true, timeoutMs = 0, maximumAgeMs = 0)
    private lateinit var src: FusedLocationSource
    private lateinit var lm: LocationManager

    @Before
    fun setUp() {
        lm = app.getSystemService(LocationManager::class.java)
        val slm = shadowOf(lm)
        slm.setLocationEnabled(true)
        slm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        slm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        src = FusedLocationSource(app, SessionClock()) { fused.client }
        src.onRawFix = { raw.add(it) }
        // Đồng hồ máy chạy được một lúc: elapsedRealtimeNanos của mẫu (quá khứ) là số dương.
        idle(Duration.ofSeconds(60))
    }

    private fun grant() = shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun idle(d: Duration = Duration.ZERO) {
        val l = shadowOf(Looper.getMainLooper())
        if (d.isZero) l.idle() else l.idleFor(d)
    }

    private fun watch(s: LocationRequestSpec = spec): Cancellable = src.watch({ fixes.add(it) }, { errors.add(it) }, s)

    /** Mẫu [agoMs] trước thời điểm hiện tại của SystemClock. */
    private fun loc(provider: String, lat: Double, agoMs: Long, speed: Float? = null): Location = Location(provider).apply {
        latitude = lat
        longitude = 105.85
        accuracy = 5f
        time = System.currentTimeMillis() - agoMs
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - agoMs * 1_000_000
        if (speed != null) this.speed = speed
    }

    @Test
    fun withoutPermissionReportsDeniedAndRequestsNothing() {
        watch()
        assertEquals(listOf(GpsErrorCode.PERMISSION_DENIED), errors)
        assertTrue(fused.requests.isEmpty())
    }

    @Test
    fun realtimeRequestIsHighAccuracyOneSecondNoBatching() {
        grant()
        watch()
        val r = fused.requests.single()
        assertEquals(Priority.PRIORITY_HIGH_ACCURACY, r.priority)
        assertEquals(1_000L, r.intervalMillis)
        // Play services trả maxUpdateDelay = interval khi không gom lô (≤ interval nghĩa là tắt batching).
        assertTrue("maxUpdateDelay ${r.maxUpdateDelayMillis}", r.maxUpdateDelayMillis <= r.intervalMillis)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun lowAccuracySpecUsesBalancedPower() {
        grant()
        watch(spec.copy(highAccuracy = false))
        assertEquals(Priority.PRIORITY_BALANCED_POWER_ACCURACY, fused.requests.single().priority)
    }

    @Test
    fun batchedFixesAreSortedDeduplicatedAndTimestampsIncrease() {
        grant()
        watch()
        val a = loc("fused", 21.001, agoMs = 3_000)
        val b = loc("fused", 21.002, agoMs = 2_000)
        val c = loc("fused", 21.003, agoMs = 1_000)
        fused.callback!!.onLocationResult(LocationResult.create(listOf(c, a, b)))
        assertEquals(listOf(21.001, 21.002, 21.003), fixes.map { it.lat })
        assertTrue(fixes.zipWithNext().all { (x, y) -> y.timestamp > x.timestamp })
        // Mẫu trùng / cũ hơn mẫu đã đưa: bỏ.
        fused.callback!!.onLocationResult(LocationResult.create(listOf(b, c)))
        assertEquals(3, fixes.size)
        assertEquals(3, raw.size)
        val last = fixes.last()
        assertEquals(5.0, last.accuracy, 0.0)
    }

    @Test
    fun fixWithoutAccuracyIsInfinitelyInaccurate() {
        grant()
        watch()
        val l = Location("fused").apply {
            latitude = 21.0
            longitude = 105.0
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - 500_000_000
        }
        fused.callback!!.onLocationResult(LocationResult.create(listOf(l)))
        assertTrue(fixes.single().accuracy.isInfinite())
        assertEquals(null, fixes.single().speed)
    }

    @Test
    fun setModeRerequestsOnlyOnChangeAndFlushesWhenLeavingBatched() {
        grant()
        watch()
        src.setMode(LocationMode.REALTIME) // không đổi
        assertEquals(1, fused.requests.size)
        src.setMode(LocationMode.BATCHED)
        assertEquals(2, fused.requests.size)
        assertEquals(BATCH_DELAY_MS, fused.requests.last().maxUpdateDelayMillis)
        assertEquals(0, fused.flushed)
        src.setMode(LocationMode.REALTIME)
        assertEquals(1, fused.flushed)
        assertEquals(3, fused.requests.size)
        src.setMode(LocationMode.PAUSED_LOW)
        val low = fused.requests.last()
        assertEquals(Priority.PRIORITY_BALANCED_POWER_ACCURACY, low.priority)
        assertEquals(5_000L, low.intervalMillis)
        assertEquals(1, fused.flushed)
    }

    @Test
    fun setModeBeforeWatchOnlyRemembersMode() {
        src.setMode(LocationMode.BATCHED)
        assertEquals(LocationMode.BATCHED, src.mode)
        assertTrue(fused.requests.isEmpty())
        grant()
        watch()
        assertEquals(BATCH_DELAY_MS, fused.requests.single().maxUpdateDelayMillis)
    }

    @Test
    fun stillLowKeepsFixesOutOfCoreButReportsRawFixes() {
        grant()
        watch()
        src.setMode(LocationMode.STILL_LOW)
        fused.callback!!.onLocationResult(LocationResult.create(listOf(loc("fused", 21.0, 1_000, speed = 2.5f))))
        assertTrue(fixes.isEmpty())
        assertEquals(2.5, raw.single().speed!!, 1e-6)
        // Về REALTIME: mẫu lại vào core.
        src.setMode(LocationMode.REALTIME)
        fused.callback!!.onLocationResult(LocationResult.create(listOf(loc("fused", 21.1, 500))))
        assertEquals(1, fixes.size)
    }

    @Test
    fun silenceReportsTimeoutExceptInStillLow() {
        grant()
        watch(spec.copy(timeoutMs = 5_000))
        idle(Duration.ofMillis(4_900))
        assertTrue(errors.isEmpty())
        idle(Duration.ofMillis(200))
        assertEquals(listOf(GpsErrorCode.TIMEOUT), errors)
        // Có mẫu: hẹn lại từ đầu.
        fused.callback!!.onLocationResult(LocationResult.create(listOf(loc("fused", 21.0, 100))))
        idle(Duration.ofMillis(4_900))
        assertEquals(1, errors.size)
        // STILL_LOW (giao 5 s): chờ ≥ 15 s nhưng không báo lỗi cho core.
        src.setMode(LocationMode.STILL_LOW)
        idle(Duration.ofSeconds(60))
        assertEquals(1, errors.size)
    }

    @Test
    fun cancelStopsDeliveryAndRemovesUpdates() {
        grant()
        val c = watch(spec.copy(timeoutMs = 5_000))
        val cb = fused.callback!!
        c.cancel()
        assertTrue(fused.removed >= 1)
        cb.onLocationResult(LocationResult.create(listOf(loc("fused", 21.0, 100))))
        idle(Duration.ofSeconds(30))
        assertTrue(fixes.isEmpty())
        assertTrue(errors.isEmpty())
        // Đổi chế độ sau khi huỷ: không xin lại.
        val n = fused.requests.size
        src.setMode(LocationMode.BATCHED)
        assertEquals(n, fused.requests.size)
    }

    @Test
    fun newWatchReplacesPreviousOne() {
        grant()
        watch()
        val first = fused.callback!!
        watch()
        assertTrue(fused.removed >= 1)
        first.onLocationResult(LocationResult.create(listOf(loc("fused", 21.0, 100))))
        assertTrue("watch cũ đã bị huỷ", fixes.isEmpty())
    }

    @Test
    fun securityExceptionFromFusedIsPermissionDenied() {
        grant()
        fused.fail = Fail.SECURITY
        watch()
        assertEquals(listOf(GpsErrorCode.PERMISSION_DENIED), errors)
    }

    @Test
    fun permissionRevokedMidRunReportsDeniedOnNextRequest() {
        grant()
        watch()
        val cb = fused.callback!!
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        src.setMode(LocationMode.BATCHED) // xin lại → phát hiện mất quyền
        assertEquals(listOf(GpsErrorCode.PERMISSION_DENIED), errors)
        assertEquals("không xin lại khi mất quyền", 1, fused.requests.size)
        assertTrue(fused.removed >= 1)
        cb.onLocationResult(LocationResult.create(listOf(loc("fused", 21.0, 100))))
        assertTrue(fixes.isEmpty())
    }

    @Test
    fun synchronousFusedFailureFallsBackToGpsProvider() {
        grant()
        fused.fail = Fail.THROW
        watch()
        assertTrue(errors.isEmpty())
        shadowOf(lm).simulateLocation(loc(LocationManager.GPS_PROVIDER, 21.01, 1_000))
        idle()
        assertEquals(21.01, fixes.single().lat, 0.0)
        // Sau lần lùi, cả nguồn dùng LocationManager: đổi chế độ không gọi Fused nữa.
        fused.fail = Fail.NONE
        src.setMode(LocationMode.BATCHED)
        assertTrue(fused.requests.isEmpty())
    }

    @Test
    fun asynchronousFusedFailureFallsBackToLocationManager() {
        grant()
        fused.fail = Fail.TASK
        watch()
        idle() // addOnFailureListener chạy trên main looper
        assertTrue(errors.isEmpty())
        assertTrue("đã gỡ yêu cầu Fused", fused.removed >= 1)
        shadowOf(lm).simulateLocation(loc(LocationManager.GPS_PROVIDER, 21.02, 1_000))
        idle()
        assertEquals(1, fixes.size)
    }

    @Test
    fun fallbackUsesNetworkProviderInLowPowerModes() {
        grant()
        fused.fail = Fail.THROW
        src.setMode(LocationMode.PAUSED_LOW)
        watch()
        shadowOf(lm).simulateLocation(loc(LocationManager.GPS_PROVIDER, 21.03, 2_000))
        idle()
        assertTrue("không bật GNSS ở chế độ thấp", fixes.isEmpty())
        shadowOf(lm).simulateLocation(loc(LocationManager.NETWORK_PROVIDER, 21.04, 1_000))
        idle()
        assertEquals(21.04, fixes.single().lat, 0.0)
    }

    @Test
    fun wallTimeUsesElapsedRealtime() {
        val l = loc("fused", 21.0, agoMs = 2_000)
        l.time = 0 // giờ GNSS sai: bỏ qua, dùng elapsedRealtimeNanos
        val wall = l.wallTimeMs()
        val expected = System.currentTimeMillis() - 2_000
        assertTrue("$wall vs $expected", kotlin.math.abs(wall - expected) < 1_000)
        val noNanos = Location("x").apply { time = 1234L }
        assertEquals(1234L, noNanos.wallTimeMs())
        assertNotNull(l.toRawFix())
        assertFalse(l.toRawFix().accuracy.isInfinite())
    }
}
