package com.thientn.zombierun.shared

/**
 * Đồng hồ (ms epoch) tiêm vào core. Bình thường là [wall] (Clocks.wallMs); trong lúc AppController đưa một mẫu GPS vào
 * core thì "ghim" vào thời điểm của mẫu đó ([at]). Port từ native/runtime SessionClock.
 *
 * Lý do: ở LoopMode.EVENT mỗi mẫu hợp lệ chạy một bước mô phỏng step(now()). Khi mẫu được giao dồn (CoreLocation giao
 * nhiều vị trí một lần sau khi app được đánh thức), nếu dùng giờ thật thì bước đầu có dt lớn (bị chặn ở SimConfig.maxDtS
 * → mất thời gian chơi) và các bước sau dt ≈ 0. Ghim giờ theo mẫu làm mỗi mẫu là một bước ~1 s như khi giao ngay.
 *
 * Đơn điệu: không bao giờ trả giá trị nhỏ hơn lần trước, trừ khi đồng hồ hệ thống bị chỉnh lùi quá [BACKWARD_JUMP_MS]
 * (người dùng đổi giờ): khi đó chấp nhận giờ mới để game không đứng. Chỉ dùng trên main thread.
 */
class SessionClock(private val wall: () -> Long) {
    private var pinned = 0L
    private var isPinned = false
    private var last = 0L

    fun now(): Long {
        val t = if (isPinned) pinned else wall()
        if (t >= last || last - t > BACKWARD_JUMP_MS) last = t
        return last
    }

    /** Chạy [block] với now() = [wallMs] (không vượt quá giờ thật). */
    fun <T> at(wallMs: Long, block: () -> T): T {
        val prevPinned = pinned
        val prevIs = isPinned
        pinned = minOf(wallMs, wall())
        isPinned = true
        try {
            return block()
        } finally {
            pinned = prevPinned
            isPinned = prevIs
        }
    }

    private companion object {
        const val BACKWARD_JUMP_MS = 60_000L
    }
}
