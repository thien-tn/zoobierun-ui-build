package com.thientn.zombierun.wear

import com.thientn.zombierun.theme.ThemeStore
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.PhoneReach
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.WatchBlip
import com.thientn.zombierun.core.WatchEvent
import com.thientn.zombierun.core.WatchRunMode
import com.thientn.zombierun.core.WatchState
import com.thientn.zombierun.run.RunRepository

/**
 * Chỉ dùng cho bản debug (chụp màn hình trên máy ảo không có điện thoại ghép đôi):
 * `adb shell am start -n com.thientn.zombierun/.wear.MainActivity --es zr_demo running --es zr_lang vi`.
 * Bản release (không debuggable) bỏ qua hoàn toàn.
 *
 * Trạng thái giả của phiên điện thoại (companion): idle, running, danger, paused, ended; `items` = đang chạy với 17 EXP
 * (dùng được ❄️ 🎯 ⚡, vuốt lên một trang để thấy trang vật phẩm), `frozen` = vừa dùng Đóng băng (radar xanh băng,
 * hồi chiêu 12 s, mọi nút tắt).
 * Phiên solo THẬT trên đồng hồ: `solo` = bắt đầu phiên Mock GPS (đường thật qua Overpass, zombie thật của core, như nút
 * Mock GPS của điện thoại; cần quyền vị trí), `solo_end` = kết thúc phiên solo đang chạy (→ màn hình kết quả).
 * zr_lang (vi/ja/en) cũng đặt ngôn ngữ của đồng hồ (RunRepository prefs).
 *
 * Chế độ chạy (cài đặt "Chế độ"): `mode_auto` / `mode_solo` / `mode_paired` đặt chế độ (lưu như người dùng chọn);
 * `phone_near` / `phone_far` / `phone_none` giả điện thoại ở gần / chỉ qua cloud / không có (PhoneProximity), `phone_real`
 * bỏ giả; `press_start` = bấm nút Bắt đầu (chế độ Ghép → thẻ "Bấm Bắt đầu trên điện thoại"). Mỗi lần đều về màn hình chờ.
 */
object DemoStates {
    const val EXTRA = "zr_demo"

    enum class Action { NONE, START_SOLO_MOCK, PRESS_START }

    fun apply(context: Context, intent: Intent?): Action {
        val which = intent?.getStringExtra(EXTRA) ?: return Action.NONE
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return Action.NONE
        val lang = intent.getStringExtra("zr_lang") ?: "vi"
        Lang.from_id(lang)?.let { RunRepository.setLanguage(it) }
        // zr_theme=<id> (neon, classic, mint, sky, periwinkle, sand, graphite): đổi bảng màu để chụp màn hình.
        intent.getStringExtra("zr_theme")?.let { ThemeStore.select(context, it) }
        when (which) {
            "mode_auto", "mode_solo", "mode_paired" -> {
                WearSettings.setMode(context, WatchRunMode.from_id(which.removePrefix("mode_")))
                WatchRepository.setPrompt(null)
                return Action.NONE
            }
            "phone_near", "phone_far", "phone_none", "phone_real" -> {
                WearSettings.suggestDismissed = false
                WatchRepository.setPrompt(null)
                PhoneProximity.setDebugOverride(
                    when (which) {
                        "phone_near" -> PhoneReach.NEARBY
                        "phone_far" -> PhoneReach.REMOTE
                        "phone_none" -> PhoneReach.NONE
                        else -> null
                    },
                )
                return Action.NONE
            }
            "press_start" -> {
                WatchRepository.setPrompt(null)
                return Action.PRESS_START
            }
            "solo" -> {
                WatchRepository.clearPhoneState()
                WatchRepository.clearFinished()
                return Action.START_SOLO_MOCK
            }
            // Mock GPS chỉ đi khi có đích (điện thoại: chạm bản đồ). Đồng hồ không có bản đồ: chạy thẳng 3 km theo hướng 30°.
            "solo_move" -> {
                val f = RunRepository.view.value?.fix
                if (f != null) {
                    RunRepository.mockMoveTo(
                        com.thientn.zombierun.core.destination_point(com.thientn.zombierun.core.LatLng(f.lat, f.lng), 30.0, 3_000.0),
                    )
                }
                return Action.NONE
            }
            "solo_end" -> {
                if (WatchRepository.soloLive()) RunRepository.finish()
                return Action.NONE
            }
        }
        val blips = listOf(
            WatchBlip(b = 175, d = 38, k = "runner"),
            WatchBlip(b = 220, d = 85, k = "walker"),
            WatchBlip(b = 40, d = 140, k = "walker"),
            WatchBlip(b = 300, d = 210, k = "tank"),
        )
        val base = WatchState(
            ph = "running", el = 754, rem = 446, dist = 2140, pace = 352, th = "approach",
            nd = 62, nb = 175, hd = true, zs = blips.map { if (it.d == 38) it.copy(d = 62) else it }, lang = lang,
        )
        val s = when (which) {
            "idle" -> null
            "danger" -> base.copy(th = "danger", nd = 38, zs = blips)
            "paused" -> base.copy(ph = "paused", th = "none")
            "items" -> base.copy(exp = 17, rx = 6, us = listOf("freeze", "decoy", "smite"))
            "frozen" -> base.copy(exp = 12, rx = 6, fz = 52, cd = 12)
            "ended" -> base.copy(ph = "ended", th = "none", rem = 0, el = 1200, dist = 3420, zs = emptyList(), nd = null, nb = null)
            else -> base
        }
        if (s == null) {
            WatchRepository.setPrompt(null)
            if (WatchRepository.solo.value != null && RunRepository.phase() == SessionPhase.ENDED) RunRepository.resetToIdle()
            WatchRepository.clearFinished()
            return Action.NONE
        }
        WatchRepository.onState(s, null)
        if (which == "danger") WatchRepository.onEvent(WatchEvent("danger", null))
        return Action.NONE
    }
}
