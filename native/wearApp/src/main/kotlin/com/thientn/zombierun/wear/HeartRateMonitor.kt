// Đo nhịp tim bằng Health Services MeasureClient (DataType.HEART_RATE_BPM). Dùng chung cho WatchRunService (phiên trên
// điện thoại: gửi bpm lên điện thoại) và SoloRunService (phiên trên đồng hồ: chỉ hiện trên màn hình).
// Không dùng ExerciseClient: nó chiếm suất "bài tập" duy nhất của máy và tự bật GPS (GPS do FusedLocationSource lo).
package com.thientn.zombierun.wear

import android.content.Context
import android.util.Log
import androidx.health.services.client.HealthServices
import androidx.health.services.client.MeasureCallback
import androidx.health.services.client.MeasureClient
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.DataTypeAvailability
import androidx.health.services.client.data.DeltaDataType
import androidx.health.services.client.getCapabilities
import androidx.health.services.client.unregisterMeasureCallback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * [start] / [stop] gọi trên main thread. Mỗi bpm hợp lệ → WatchRepository.setHeartRate + [onBpm]. Tháo đồng hồ khỏi
 * tay / cảm biến chưa sẵn sàng → xoá số trên màn hình. Thiếu quyền hoặc máy không đo được: không làm gì.
 */
class HeartRateMonitor(
    context: Context,
    private val scope: CoroutineScope,
    private val onBpm: (Int) -> Unit = {},
) {
    private val app = context.applicationContext
    private val measureClient: MeasureClient by lazy { HealthServices.getClient(app).measureClient }
    private var supported: Boolean? = null
    private var registered = false
    private var wanted = false
    private var job: Job? = null

    private val callback = object : MeasureCallback {
        override fun onAvailabilityChanged(dataType: DeltaDataType<*, *>, availability: Availability) {
            if (availability is DataTypeAvailability && availability != DataTypeAvailability.AVAILABLE) {
                WatchRepository.setHeartRate(null)
            }
        }

        override fun onDataReceived(data: DataPointContainer) {
            val last = data.getData(DataType.HEART_RATE_BPM).lastOrNull() ?: return
            val bpm = last.value.roundToInt()
            if (bpm <= 0) return
            WatchRepository.setHeartRate(bpm)
            onBpm(bpm)
        }
    }

    fun start() {
        wanted = true
        if (registered || job?.isActive == true) return
        if (!RunController.hasHeartRatePermission(app)) return
        job = scope.launch {
            try {
                val ok = supported
                    ?: (DataType.HEART_RATE_BPM in measureClient.getCapabilities().supportedDataTypesMeasure)
                        .also { supported = it }
                if (!ok || !wanted) return@launch
                measureClient.registerMeasureCallback(DataType.HEART_RATE_BPM, callback)
                registered = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "heart rate unavailable: ${e.message}")
                supported = false
            }
        }
    }

    fun stop() {
        wanted = false
        job?.cancel()
        job = null
        if (!registered) return
        registered = false
        WatchRepository.setHeartRate(null)
        // Huỷ đăng ký không phụ thuộc scope của dịch vụ (scope bị huỷ ở onDestroy).
        val client = measureClient
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                client.unregisterMeasureCallback(DataType.HEART_RATE_BPM, callback)
            } catch (e: Exception) {
                Log.w(TAG, "unregisterMeasureCallback failed: ${e.message}")
            }
        }
    }

    private companion object {
        const val TAG = "HeartRateMonitor"
    }
}
