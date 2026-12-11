// Lối chơi phần thưởng (chỉ có ở bản native, bản web PWA không có): EXP theo quãng đường + vật phẩm.
// +1 EXP mỗi 100 m khi đang RUNNING; EXP thật cộng vào ví bền (Store "zr.exp"), EXP của Mock GPS vào quỹ "giả lập"
// riêng (không vào ví, chống gian lận bằng trình giả lập). Vật phẩm dùng chung thời gian hồi.
package com.thientn.zombierun.core

import kotlinx.serialization.Serializable

/** Vật phẩm đổi bằng EXP. [id] dùng cho log / giao thức đồng hồ; [cost] = số EXP. */
enum class ItemKind(val id: String, val cost: Int) {
    FREEZE("freeze", 5),
    DECOY("decoy", 10),
    SMITE("smite", 15),
    BOMB("bomb", 20);

    companion object {
        fun from_id(id: String?): ItemKind? = entries.firstOrNull { it.id == id }
    }
}

/** Kết quả SessionManager.use_item. Chỉ OK mới trừ EXP và bắt đầu thời gian hồi. */
enum class ItemResult { OK, NOT_RUNNING, NOT_ENOUGH_EXP, COOLDOWN, NO_TARGET, LIMIT }

/** Thông số phần thưởng (có thể tinh chỉnh). */
object RewardsConfig {
    /** Quãng đường cho mỗi EXP. */
    const val expStepM: Double = 100.0
    /** Thời gian hồi chung sau mỗi lần dùng vật phẩm (giây chạy, không tính lúc tạm dừng). */
    const val cooldownS: Double = 20.0
    const val freezeS: Double = 60.0
    /** Zombie trong bán kính này bị dụ. */
    const val decoyRadiusM: Double = 400.0
    /** Điểm dụ cách vị trí hiện tại của zombie ít nhất chừng này (phía xa người chạy). */
    const val decoyDistM: Double = 200.0
    const val decoyMaxS: Double = 90.0
    const val bombRadiusM: Double = 1_000.0
    const val bombsPerRun: Int = 1
    /** Khoá KV của ví EXP bền. */
    const val walletKey: String = "zr.exp"
}

/** Trạng thái phần thưởng của ván cho UI (SessionView.rewards). */
data class RewardsView(
    /** Ví bền, gồm cả EXP (GPS thật) kiếm được trong ván này. */
    val wallet: Int,
    /** EXP kiếm được ván này (thật hoặc giả lập). */
    val runExp: Int,
    /** true = ván Mock GPS: runExp không vào ví (UI ghi "giả lập"). */
    val mockExp: Boolean,
    /** Số mét còn lại tới EXP kế tiếp. */
    val toNextExpM: Double,
    /** > 0 khi FREEZE đang hiệu lực. */
    val freezeLeftS: Double,
    /** Zombie đang bị dụ. */
    val decoyIds: Set<String>,
    /** Thời gian hồi chung còn lại. */
    val cooldownLeftS: Double,
    val bombUsed: Boolean,
    /** Vật phẩm mà use_item chấp nhận ngay lúc này. */
    val usable: Set<ItemKind>,
) {
    companion object {
        val EMPTY = RewardsView(0, 0, false, 0.0, 0.0, emptySet(), 0.0, false, emptySet())
    }
}

/**
 * Phần phần thưởng của snapshot phiên (SessionSnapshot.rewards, tùy chọn). Thời điểm tính theo elapsedS của phiên.
 * Đóng băng / dụ nằm trong trạng thái động cơ (SessionSnapshot.engine).
 */
@Serializable
data class RewardsState(
    /** EXP đã nhận của ván (thật hoặc giả lập). */
    val runExp: Int = 0,
    /** distanceM lúc bắt đầu tính EXP (0; snapshot cũ không có phần thưởng → distanceM lúc khôi phục). */
    val expBaseM: Double = 0.0,
    /** EXP giả lập còn lại để tiêu (ván Mock GPS). */
    val mockBalance: Int = 0,
    val cooldownUntilS: Double = 0.0,
    val bombsUsed: Int = 0,
    val itemsUsed: Int = 0,
    val defeated: Int = 0,
)
