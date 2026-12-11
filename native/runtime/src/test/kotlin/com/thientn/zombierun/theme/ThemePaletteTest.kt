package com.thientn.zombierun.theme

import android.app.Application
import android.content.Context
import com.thientn.zombierun.core.Lang
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Bảng màu: tương phản WCAG, id duy nhất, tên đủ 3 ngôn ngữ, ThemeStore lưu / nạp lại. */
@RunWith(RobolectricTestRunner::class)
class ThemePaletteTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @After
    fun reset() = ThemeStore.resetForTest()

    private fun lum(c: Long): Double {
        fun ch(v: Long): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }

    private fun contrast(a: Long, b: Long): Double {
        val la = lum(a)
        val lb = lum(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    @Test
    fun everyPaletteMeetsContrast() {
        for (p in ThemePalettes.ALL) {
            assertTrue("${p.id} accent/bg", contrast(p.accent, p.bg) >= 7.0)
            assertTrue("${p.id} accent/raised", contrast(p.accent, p.surfaceRaised) >= 4.5)
            assertTrue("${p.id} onAccent/accent", contrast(p.onAccent, p.accent) >= 7.0)
            assertTrue("${p.id} text/bg", contrast(p.text, p.bg) >= 7.0)
            assertTrue("${p.id} muted/surface", contrast(p.muted, p.surface) >= 4.5)
            assertTrue("${p.id} warning/surface", contrast(p.warning, p.surface) >= 4.5)
            assertTrue("${p.id} danger/surface", contrast(p.danger, p.surface) >= 4.5)
            assertTrue("${p.id} onAccent/danger", contrast(p.onAccent, p.danger) >= 4.5)
        }
    }

    @Test
    fun idsUniqueAndNamesPresent() {
        val ids = ThemePalettes.ALL.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(7, ids.size)
        for (p in ThemePalettes.ALL) for (l in Lang.entries) assertTrue(p.name(l).isNotBlank())
    }

    @Test
    fun lookupFallsBackToNeonAndCycles() {
        assertEquals(ThemePalettes.NEON, ThemePalettes.of(null))
        assertEquals(ThemePalettes.NEON, ThemePalettes.of("nope"))
        assertEquals("mint", ThemePalettes.of("mint").id)
        var p = ThemePalettes.NEON
        repeat(ThemePalettes.ALL.size) { p = ThemePalettes.next(p) }
        assertEquals(ThemePalettes.NEON, p)
        assertEquals("#BCFF36", ThemePalettes.NEON.accentHex)
    }

    @Test
    fun storePersistsSelection() {
        ThemeStore.load(app)
        assertEquals("neon", ThemeStore.palette.value.id)
        ThemeStore.select(app, "sky")
        assertEquals("sky", ThemeStore.palette.value.id)
        assertEquals("sky", app.getSharedPreferences("zr.theme", Context.MODE_PRIVATE).getString("palette", null))
        ThemeStore.resetForTest()
        ThemeStore.load(app)
        assertEquals("sky", ThemeStore.palette.value.id)
    }
}
