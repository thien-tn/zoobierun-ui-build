package com.thientn.zombierun.wear

import com.thientn.zombierun.core.PhoneReach
import com.thientn.zombierun.core.WatchRunMode
import com.thientn.zombierun.core.WatchStartPlan
import com.thientn.zombierun.core.plan_watch_start
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** PhoneProximity (nút → PhoneReach) + nút Bắt đầu + thẻ khuyên Ghép, theo chế độ × điện thoại gần / xa / không có. */
class ModeDecisionTest {

    @Test
    fun reachFromNodes() {
        assertEquals(PhoneReach.NONE, reachFrom(emptyList()))
        assertEquals(PhoneReach.REMOTE, reachFrom(listOf(false)))
        assertEquals(PhoneReach.REMOTE, reachFrom(listOf(false, false)))
        assertEquals(PhoneReach.NEARBY, reachFrom(listOf(false, true)))
        assertEquals(PhoneReach.NEARBY, reachFrom(listOf(true)))
    }

    @Test
    fun startPlanPerModeAndPhone() {
        val near = reachFrom(listOf(true))
        val far = reachFrom(listOf(false))
        val none = reachFrom(emptyList())
        val expected = mapOf(
            (WatchRunMode.AUTO to near) to WatchStartPlan.PAIRED,
            (WatchRunMode.AUTO to far) to WatchStartPlan.SOLO,
            (WatchRunMode.AUTO to none) to WatchStartPlan.SOLO,
            (WatchRunMode.AUTO to PhoneReach.UNKNOWN) to WatchStartPlan.SOLO,
            (WatchRunMode.SOLO to near) to WatchStartPlan.SOLO,
            (WatchRunMode.SOLO to far) to WatchStartPlan.SOLO,
            (WatchRunMode.SOLO to none) to WatchStartPlan.SOLO,
            (WatchRunMode.SOLO to PhoneReach.UNKNOWN) to WatchStartPlan.SOLO,
            (WatchRunMode.PAIRED to near) to WatchStartPlan.PAIRED,
            (WatchRunMode.PAIRED to far) to WatchStartPlan.PAIRED,
            (WatchRunMode.PAIRED to none) to WatchStartPlan.ASK_SOLO,
            // Chưa tra xong: thử Ghép (thẻ chờ điện thoại có nút Huỷ).
            (WatchRunMode.PAIRED to PhoneReach.UNKNOWN) to WatchStartPlan.PAIRED,
        )
        for ((k, plan) in expected) assertEquals("$k", plan, plan_watch_start(k.first, k.second))
    }

    @Test
    fun suggestionOnlyInSoloModeWithNearbyPhoneWhileIdle() {
        for (mode in WatchRunMode.entries) {
            for (reach in PhoneReach.entries) {
                val p = nextSuggestPrompt(null, mode, reach, dismissed = false, idle = true)
                val want = if (mode == WatchRunMode.SOLO && reach == PhoneReach.NEARBY) StartPrompt.SUGGEST_PAIRED else null
                assertEquals("$mode/$reach", want, p)
            }
        }
        // Đang có phiên: không phủ thẻ.
        assertNull(nextSuggestPrompt(null, WatchRunMode.SOLO, PhoneReach.NEARBY, dismissed = false, idle = false))
    }

    @Test
    fun suggestionShownOncePerProcess() {
        var prompt: StartPrompt? = null
        var dismissed = false
        fun update(mode: WatchRunMode, reach: PhoneReach) {
            prompt = nextSuggestPrompt(prompt, mode, reach, dismissed, idle = true)
        }
        update(WatchRunMode.SOLO, PhoneReach.NEARBY)
        assertEquals(StartPrompt.SUGGEST_PAIRED, prompt)
        // "Để sau" (MainActivity.onPrompt): xoá thẻ + nhớ trong tiến trình.
        prompt = null
        dismissed = true
        update(WatchRunMode.SOLO, PhoneReach.NEARBY)
        assertNull(prompt)
        update(WatchRunMode.SOLO, PhoneReach.REMOTE)
        update(WatchRunMode.SOLO, PhoneReach.NEARBY) // điện thoại đi rồi quay lại
        assertNull(prompt)
    }

    @Test
    fun suggestionHiddenWhenReasonGoesAwayAndNeverReplacesOtherPrompts() {
        val shown = StartPrompt.SUGGEST_PAIRED
        assertNull(nextSuggestPrompt(shown, WatchRunMode.SOLO, PhoneReach.REMOTE, false, true))
        assertNull(nextSuggestPrompt(shown, WatchRunMode.PAIRED, PhoneReach.NEARBY, false, true)) // "Dùng Ghép"
        assertNull(nextSuggestPrompt(shown, WatchRunMode.SOLO, PhoneReach.NEARBY, false, idle = false))
        for (other in StartPrompt.entries - shown) {
            assertEquals(other, nextSuggestPrompt(other, WatchRunMode.SOLO, PhoneReach.NEARBY, false, true))
            assertEquals(other, nextSuggestPrompt(other, WatchRunMode.AUTO, PhoneReach.NONE, false, true))
        }
    }
}
