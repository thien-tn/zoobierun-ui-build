// Điện thoại có ZoobieRun đang ở gần không (cho cài đặt "Chế độ": Tự động / khuyên dùng Ghép).
// Không polling: một lần CapabilityClient.getCapability(zombierun_phone, FILTER_REACHABLE) khi màn hình chờ hiện, và
// một listener capability chỉ trong lúc màn hình chờ đang hiển thị (MainActivity gỡ khi ẩn / khi bắt đầu chạy).
// Capability zombierun_phone khai báo tĩnh trong res/values/wear.xml của app điện thoại nên có cả khi app điện thoại
// không chạy. Node.isNearby = nối trực tiếp Bluetooth (điện thoại mang theo người), không thì chỉ qua cloud.
package com.thientn.zombierun.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import com.thientn.zombierun.core.PhoneReach
import com.thientn.zombierun.core.WearPaths
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object PhoneProximity {
    private const val TAG = "PhoneProximity"

    private val _reach = MutableStateFlow(PhoneReach.UNKNOWN)
    val reach: StateFlow<PhoneReach> = _reach.asStateFlow()

    /** Kết quả thật của Data Layer (khi có [debugOverride] thì [reach] theo override). */
    private var real = PhoneReach.UNKNOWN

    /** Bản debug (DemoStates zr_demo=phone_near / phone_none): giả trạng thái để chụp màn hình trên máy ảo. */
    private var debugOverride: PhoneReach? = null

    private var client: CapabilityClient? = null
    private var listening = false

    private val listener = CapabilityClient.OnCapabilityChangedListener { info -> apply(info) }

    /** Main thread. Màn hình chờ hiện: tra một lần + nghe thay đổi. Gọi lại khi đang nghe thì không làm gì. */
    fun start(context: Context) {
        if (listening) return
        val c = try {
            client ?: Wearable.getCapabilityClient(context.applicationContext).also { client = it }
        } catch (e: RuntimeException) {
            Log.i(TAG, "CapabilityClient unavailable: ${e.message}")
            setReal(PhoneReach.NONE)
            return
        }
        listening = true
        try {
            c.getCapability(WearPaths.CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE)
                .addOnSuccessListener { info -> apply(info) }
                .addOnFailureListener { e ->
                    Log.i(TAG, "getCapability failed: ${e.message}")
                    setReal(PhoneReach.NONE)
                }
            c.addListener(listener, WearPaths.CAPABILITY_PHONE)
        } catch (e: RuntimeException) {
            Log.w(TAG, "capability query failed: ${e.message}")
            setReal(PhoneReach.NONE)
        }
    }

    /** Main thread. Màn hình chờ ẩn / bắt đầu chạy: gỡ listener (giữ kết quả cuối). */
    fun stop() {
        if (!listening) return
        listening = false
        try {
            client?.removeListener(listener, WearPaths.CAPABILITY_PHONE)
        } catch (e: RuntimeException) {
            Log.w(TAG, "removeListener failed: ${e.message}")
        }
    }

    private fun apply(info: CapabilityInfo) {
        val nodes: Set<Node> = info.nodes
        // Gửi lệnh / nhịp tim: dùng luôn danh sách vừa tra, khỏi tra lại trong PhoneLink.
        PhoneLink.primeNodes(nodes.sortedByDescending { it.isNearby }.map { it.id })
        setReal(reachFrom(nodes.map { it.isNearby }))
    }

    private fun setReal(r: PhoneReach) {
        real = r
        _reach.value = debugOverride ?: r
    }

    fun setDebugOverride(r: PhoneReach?) {
        debugOverride = r
        _reach.value = r ?: real
    }
}

/** Các nút có capability zombierun_phone (true = nối trực tiếp Bluetooth) → mức "điện thoại ở gần". */
internal fun reachFrom(nearby: List<Boolean>): PhoneReach = when {
    nearby.any { it } -> PhoneReach.NEARBY
    nearby.isNotEmpty() -> PhoneReach.REMOTE
    else -> PhoneReach.NONE
}
