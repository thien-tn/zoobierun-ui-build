package com.thientn.zombierun.ui

import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.ZombieKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Hàm thuần của giao diện bản đồ: ảnh zombie theo loại/trạng thái, nguồn bản đồ, màu loại zombie, hàng hiệu ứng. */
@RunWith(RobolectricTestRunner::class)
class UiHelpersTest {
    @Test
    fun zombieImageByKindAndState() {
        assertEquals(ZombieMarkers.IMG_WALKER, ZombieMarkers.imageFor(ZombieKind.WALKER, frozen = false, decoy = false))
        assertEquals(ZombieMarkers.IMG_RUNNER, ZombieMarkers.imageFor(ZombieKind.RUNNER, frozen = false, decoy = false))
        assertEquals(ZombieMarkers.IMG_TANK, ZombieMarkers.imageFor(ZombieKind.TANK, frozen = false, decoy = false))
        for (k in ZombieKind.entries) {
            // Đóng băng thắng mồi nhử (cả hai: hiện băng).
            assertEquals(ZombieMarkers.IMG_FROZEN, ZombieMarkers.imageFor(k, frozen = true, decoy = false))
            assertEquals(ZombieMarkers.IMG_FROZEN, ZombieMarkers.imageFor(k, frozen = true, decoy = true))
            assertEquals(ZombieMarkers.IMG_DECOY, ZombieMarkers.imageFor(k, frozen = false, decoy = true))
        }
        val names = listOf(ZombieMarkers.IMG_WALKER, ZombieMarkers.IMG_RUNNER, ZombieMarkers.IMG_TANK, ZombieMarkers.IMG_FROZEN, ZombieMarkers.IMG_DECOY)
        assertEquals(names.size, names.toSet().size)
        // Ảnh của app bắt đầu bằng "zr-" (localizeLabels bỏ qua layer/ảnh của app).
        assertTrue(names.all { it.startsWith("zr-") })
    }

    @Test
    fun tankIsBiggerThanWalkerAndRunner() {
        assertEquals(1.0, ZombieMarkers.baseScale(ZombieKind.TANK), 0.0)
        assertEquals(36.0 / 44.0, ZombieMarkers.baseScale(ZombieKind.WALKER), 1e-6)
        assertEquals(ZombieMarkers.baseScale(ZombieKind.WALKER), ZombieMarkers.baseScale(ZombieKind.RUNNER), 0.0)
    }

    @Test
    fun mapSourceFallsBackToOpenFreeMapLight() {
        assertEquals(MapSourceOpt.OFM_LIBERTY, MapSourceOpt.of(null))
        assertEquals(MapSourceOpt.OFM_LIBERTY, MapSourceOpt.of("auto"))
        assertEquals(MapSourceOpt.OFM_LIBERTY, MapSourceOpt.of("custom"))
        assertEquals(MapSourceOpt.OFM_LIBERTY, MapSourceOpt.of("nope"))
        for (o in MapSourceOpt.entries) {
            assertEquals(o, MapSourceOpt.of(o.id))
            assertTrue(o.url.startsWith("https://"))
            for (l in Lang.entries) assertTrue(o.label.text(l).isNotBlank())
        }
        assertEquals(MapSourceOpt.entries.size, MapSourceOpt.entries.map { it.id }.toSet().size)
    }

    @Test
    fun kindColorsAreDistinctHex() {
        val hex = ZombieKind.entries.map { kindColorHex(it) }
        assertEquals(hex.size, hex.toSet().size)
        assertTrue(hex.all { Regex("^#[0-9A-F]{6}$").matches(it) })
    }

    @Test
    fun fxQueueKeepsAtMostSixAndRemovesById() {
        val q = FxQueue()
        repeat(8) { q.add(FxType.EXP, label = "+$it") }
        assertEquals(6, q.items.size)
        assertEquals("+2", q.items.first().label)
        val ids = q.items.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        q.remove(ids.first())
        assertEquals(5, q.items.size)
        q.remove(-1)
        assertEquals(5, q.items.size)
    }
}
