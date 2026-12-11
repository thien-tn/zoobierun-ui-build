// Đồng hồ có phát được giọng đọc không: theo hướng dẫn "Play audio on wearables" của Google — cần
// FEATURE_AUDIO_OUTPUT và một thiết bị ra thích hợp (loa trong, hoặc tai nghe Bluetooth / BLE đang nối).
// Giọng đọc là câu nhắc ngắn kiểu huấn luyện viên (không phải media dài) nên loa trong được dùng.
package com.thientn.zombierun.wear

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager

object AudioOut {
    private val SUITABLE = intArrayOf(
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
    )

    /** true nếu có thể phát giọng đọc (loa / tai nghe). Gọi khi cần (bấm Bắt đầu, mở màn hình chờ), không theo dõi liên tục. */
    fun available(context: Context): Boolean {
        val pm = context.packageManager
        if (!pm.hasSystemFeature(PackageManager.FEATURE_AUDIO_OUTPUT)) return false
        val am = context.getSystemService(AudioManager::class.java) ?: return false
        return try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in SUITABLE }
        } catch (_: RuntimeException) {
            false
        }
    }
}
