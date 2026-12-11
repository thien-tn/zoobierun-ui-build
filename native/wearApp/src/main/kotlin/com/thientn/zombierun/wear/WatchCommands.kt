// Logic thuần của màn hình chạy / màn hình chờ, tách khỏi MainActivity và Compose để test được (không Android):
// - phiên nào được hiện (solo ưu tiên);
// - lệnh từ đồng hồ đi đâu (phiên solo → RunRepository; phiên điện thoại → PhoneLink /zr/cmd);
// - nút vật phẩm nào bật (theo WatchState.us do core quyết định);
// - thẻ "Điện thoại ở gần: dùng Ghép" hiện / ẩn.
package com.thientn.zombierun.wear

import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.PhoneReach
import com.thientn.zombierun.core.WatchCommand
import com.thientn.zombierun.core.WatchRunMode
import com.thientn.zombierun.core.WatchState
import com.thientn.zombierun.core.should_suggest_paired

/** Nơi xử lý một [WatchCommand]. */
enum class CommandRoute { SOLO_ITEM, SOLO_PAUSE, SOLO_RESUME, SOLO_END, PHONE }

/** Đồng hồ đang chạy phiên solo ([soloLive]) → thẳng vào RunRepository; không thì gửi lên điện thoại. */
fun commandRoute(cmd: WatchCommand, soloLive: Boolean): CommandRoute = when {
    !soloLive -> CommandRoute.PHONE
    cmd.item != null -> CommandRoute.SOLO_ITEM
    cmd == WatchCommand.PAUSE -> CommandRoute.SOLO_PAUSE
    cmd == WatchCommand.RESUME -> CommandRoute.SOLO_RESUME
    else -> CommandRoute.SOLO_END // END; đang ARMING: chỉ huỷ
}

/** Màn hình hiện phiên nào: phiên solo trên đồng hồ ưu tiên, không thì phiên điện thoại (companion). */
fun shownState(phone: WatchState?, solo: WatchState?): WatchState? = solo ?: phone

/** Nút vật phẩm [kind] bấm được: core đã đưa id vào WatchState.us (đúng pha, đủ EXP, hết hồi chiêu, bom chưa dùng). */
fun itemEnabled(s: WatchState, kind: ItemKind): Boolean = kind.id in s.us

/**
 * Thẻ phủ màn hình chờ sau khi chế độ / điện thoại ở gần đổi: hiện SUGGEST_PAIRED khi core khuyên (Độc lập + điện thoại
 * ở gần + chưa bỏ qua) và đang chờ (không phiên nào) và chưa có thẻ khác; ẩn nó khi hết lý do. Thẻ khác giữ nguyên.
 */
fun nextSuggestPrompt(
    current: StartPrompt?,
    mode: WatchRunMode,
    reach: PhoneReach,
    dismissed: Boolean,
    idle: Boolean,
): StartPrompt? {
    val suggest = should_suggest_paired(mode, reach, dismissed) && idle
    return when {
        suggest && current == null -> StartPrompt.SUGGEST_PAIRED
        !suggest && current == StartPrompt.SUGGEST_PAIRED -> null
        else -> current
    }
}
