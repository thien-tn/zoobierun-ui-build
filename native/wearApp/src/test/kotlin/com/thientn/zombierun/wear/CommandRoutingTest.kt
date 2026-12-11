package com.thientn.zombierun.wear

import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.WatchCommand
import com.thientn.zombierun.core.WatchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lệnh từ đồng hồ (solo → RunRepository, ghép → PhoneLink) và nút vật phẩm bật theo WatchState.us. */
class CommandRoutingTest {

    @Test
    fun companionSendsEverythingToPhone() {
        for (c in WatchCommand.entries) assertEquals("$c", CommandRoute.PHONE, commandRoute(c, soloLive = false))
    }

    @Test
    fun soloRoutesToRunRepository() {
        assertEquals(CommandRoute.SOLO_PAUSE, commandRoute(WatchCommand.PAUSE, true))
        assertEquals(CommandRoute.SOLO_RESUME, commandRoute(WatchCommand.RESUME, true))
        assertEquals(CommandRoute.SOLO_END, commandRoute(WatchCommand.END, true))
        for (k in ItemKind.entries) {
            val c = WatchCommand.use(k)
            assertEquals("$c", CommandRoute.SOLO_ITEM, commandRoute(c, true))
            assertEquals(k, c.item)
        }
        // Không lệnh nào của phiên solo đi lên điện thoại.
        for (c in WatchCommand.entries) assertTrue("$c", commandRoute(c, true) != CommandRoute.PHONE)
    }

    private fun st(us: List<String>) = WatchState(ph = "running", el = 1, rem = 1, dist = 1, th = "none", us = us)

    @Test
    fun itemButtonsFollowUsableList() {
        val none = st(emptyList())
        for (k in ItemKind.entries) assertFalse("$k", itemEnabled(none, k))

        val some = st(listOf("freeze", "decoy", "smite"))
        assertTrue(itemEnabled(some, ItemKind.FREEZE))
        assertTrue(itemEnabled(some, ItemKind.DECOY))
        assertTrue(itemEnabled(some, ItemKind.SMITE))
        assertFalse(itemEnabled(some, ItemKind.BOMB))

        // Id lạ (bản điện thoại mới hơn) bị bỏ qua, không làm bật nhầm nút.
        val unknown = st(listOf("laser", "BOMB"))
        for (k in ItemKind.entries) assertFalse("$k", itemEnabled(unknown, k))

        val all = st(ItemKind.entries.map { it.id })
        for (k in ItemKind.entries) assertTrue("$k", itemEnabled(all, k))
    }

    @Test
    fun itemCostsMatchButtons() {
        assertEquals(listOf(5, 10, 15, 20), ItemKind.entries.map { it.cost })
    }
}
