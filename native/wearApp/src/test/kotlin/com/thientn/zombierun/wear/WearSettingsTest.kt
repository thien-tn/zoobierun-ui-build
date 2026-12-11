package com.thientn.zombierun.wear

import android.content.Context
import com.thientn.zombierun.core.WatchRunMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Cài đặt "Chế độ" của đồng hồ: mặc định, lưu / nạp, lời khuyên Ghép chỉ trong bộ nhớ. */
@RunWith(RobolectricTestRunner::class)
class WearSettingsTest {
    private lateinit var ctx: Context

    private fun prefs() = ctx.getSharedPreferences("zr.wear.settings", Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        prefs().edit().clear().commit()
        WearSettings.resetForTest()
    }

    @After
    fun tearDown() = WearSettings.resetForTest()

    @Test
    fun defaultsToAutoBeforeAndAfterLoadingEmptyPrefs() {
        assertEquals(WatchRunMode.AUTO, WearSettings.mode.value)
        WearSettings.load(ctx)
        assertEquals(WatchRunMode.AUTO, WearSettings.mode.value)
        assertFalse(WearSettings.suggestDismissed)
    }

    @Test
    fun setModePersistsAndIsLoadedInNewProcess() {
        WearSettings.load(ctx)
        WearSettings.setMode(ctx, WatchRunMode.PAIRED)
        assertEquals(WatchRunMode.PAIRED, WearSettings.mode.value)
        assertEquals("paired", prefs().getString("mode", null))

        WearSettings.resetForTest() // tiến trình mới
        assertEquals(WatchRunMode.AUTO, WearSettings.mode.value)
        WearSettings.load(ctx)
        assertEquals(WatchRunMode.PAIRED, WearSettings.mode.value)
    }

    @Test
    fun unknownStoredValueFallsBackToAuto() {
        prefs().edit().putString("mode", "bogus").commit()
        WearSettings.load(ctx)
        assertEquals(WatchRunMode.AUTO, WearSettings.mode.value)
    }

    @Test
    fun loadIsIdempotentAndDoesNotOverrideInMemoryChoice() {
        WearSettings.load(ctx)
        WearSettings.setMode(ctx, WatchRunMode.SOLO)
        prefs().edit().putString("mode", "paired").commit()
        WearSettings.load(ctx) // đã nạp: bỏ qua
        assertEquals(WatchRunMode.SOLO, WearSettings.mode.value)
    }

    /** Lỗi cũ: setMode(AUTO) trước load() bị bỏ qua mà không ghi, giá trị đã lưu (SOLO) không bao giờ được nạp. */
    @Test
    fun setModeBeforeLoadStillPersistsTheChoice() {
        prefs().edit().putString("mode", "solo").commit()
        WearSettings.setMode(ctx, WatchRunMode.AUTO)
        assertEquals(WatchRunMode.AUTO, WearSettings.mode.value)
        assertEquals("auto", prefs().getString("mode", null))
        WearSettings.resetForTest()
        WearSettings.load(ctx)
        assertEquals(WatchRunMode.AUTO, WearSettings.mode.value)
    }

    @Test
    fun setModeBeforeLoadWithDifferentValuePersists() {
        WearSettings.setMode(ctx, WatchRunMode.SOLO)
        assertEquals("solo", prefs().getString("mode", null))
        WearSettings.load(ctx)
        assertEquals(WatchRunMode.SOLO, WearSettings.mode.value)
    }

    @Test
    fun chipCyclesAutoSoloPaired() {
        WearSettings.load(ctx)
        val seen = mutableListOf<WatchRunMode>()
        repeat(3) {
            WearSettings.setMode(ctx, WearSettings.mode.value.next())
            seen += WearSettings.mode.value
        }
        assertEquals(listOf(WatchRunMode.SOLO, WatchRunMode.PAIRED, WatchRunMode.AUTO), seen)
    }

    @Test
    fun suggestDismissedIsNotPersisted() {
        WearSettings.load(ctx)
        WearSettings.suggestDismissed = true
        WearSettings.setMode(ctx, WatchRunMode.SOLO)
        assertTrue(WearSettings.suggestDismissed) // đổi chế độ không khuyên lại trong cùng tiến trình
        assertNull(prefs().all.keys.firstOrNull { it != "mode" })
        WearSettings.resetForTest() // tiến trình mới: khuyên lại
        WearSettings.load(ctx)
        assertFalse(WearSettings.suggestDismissed)
    }
}
