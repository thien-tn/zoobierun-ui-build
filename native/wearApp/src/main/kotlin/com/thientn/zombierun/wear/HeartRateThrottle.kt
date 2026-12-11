// Quy tắc gửi nhịp tim lên điện thoại (phiên companion): tối đa mỗi [minIntervalMs] và chỉ khi lệch ≥ [minDeltaBpm] so
// với lần gửi trước, hoặc đã [keepAliveMs] chưa gửi (giữ nhịp: điện thoại xoá số nhịp tim khi quá lâu không nhận được,
// nên nhịp tim ổn định vẫn phải gửi lại; giống WatchLinkLogic.heartRateMessage của Apple Watch). Logic thuần (thời gian truyền vào) để test được; WatchRunService dùng SystemClock.elapsedRealtime().
package com.thientn.zombierun.wear

import kotlin.math.abs

class HeartRateThrottle(
    private val minIntervalMs: Long = 5_000L,
    private val minDeltaBpm: Int = 2,
    private val keepAliveMs: Long = 10_000L,
) {
    private var lastSentBpm = 0
    private var lastSentAtMs: Long? = null

    /** true = gửi [bpm] ngay (và ghi nhận là đã gửi lúc [nowMs]). Lần đầu luôn gửi. */
    fun shouldSend(bpm: Int, nowMs: Long): Boolean {
        val last = lastSentAtMs
        if (last != null) {
            if (nowMs - last < minIntervalMs) return false
            if (abs(bpm - lastSentBpm) < minDeltaBpm && nowMs - last < keepAliveMs) return false
        }
        lastSentAtMs = nowMs
        lastSentBpm = bpm
        return true
    }
}
