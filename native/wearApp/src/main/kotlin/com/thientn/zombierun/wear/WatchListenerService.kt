// Nhận tin nhắn Data Layer từ điện thoại (/zr/state, /zr/event) và DataItem kết thúc phiên (/zr/session). Hệ thống chỉ khởi động service này khi có tin
// khớp intent-filter (MESSAGE_RECEIVED, wear://*/zr...), xử lý xong thì tự dừng: không có gì chạy nền giữa hai tin.
package com.thientn.zombierun.wear

import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.thientn.zombierun.core.SessionEnd
import com.thientn.zombierun.core.WEAR_PROTOCOL_VERSION
import com.thientn.zombierun.core.WearPaths
import com.thientn.zombierun.core.decode_session_end
import com.thientn.zombierun.core.decode_watch_event
import com.thientn.zombierun.core.decode_watch_state

class WatchListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        when (messageEvent.path) {
            WearPaths.STATE -> {
                val s = decode_watch_state(messageEvent.data) ?: return logBad(messageEvent)
                if (s.v > WEAR_PROTOCOL_VERSION) Log.i(TAG, "phone protocol v${s.v} > v$WEAR_PROTOCOL_VERSION; extra fields ignored")
                WatchRepository.onState(s, messageEvent.sourceNodeId)
                RunController.onState(this, s)
            }
            WearPaths.EVENT -> {
                val e = decode_watch_event(messageEvent.data) ?: return logBad(messageEvent)
                // Đồng hồ đang chạy phiên độc lập: sự kiện của phiên điện thoại (rung + câu ngắn) không thuộc phiên này.
                if (WatchRepository.soloLive()) return
                WatchRepository.onEvent(e)
                Haptics.vibrate(this, e.t)
            }
            else -> Unit
        }
    }

    /** DataItem /zr/session (kết thúc phiên companion, xem WearPaths.SESSION). Luồng nền của service. */
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        val ends = ArrayList<SessionEnd>()
        for (ev in dataEvents) {
            if (ev.type != DataEvent.TYPE_CHANGED) continue
            val item = ev.dataItem
            if (item.uri.path != WearPaths.SESSION) continue
            val end = item.data?.let(::decode_session_end)
            if (end == null) {
                Log.w(TAG, "undecodable session item (${item.data?.size ?: 0} bytes)")
                continue
            }
            ends.add(end)
        }
        for (end in ends.sortedBy { it.t }) {
            if (!WatchRepository.applySessionEnd(end)) continue
            Log.i(TAG, "session end from DataItem: ${end.s.ph}")
            RunController.onState(this, end.s)
        }
    }

    private fun logBad(e: MessageEvent) {
        Log.w(TAG, "undecodable message on ${e.path} (${e.data.size} bytes)")
    }

    private companion object {
        const val TAG = "WatchListener"
    }
}
