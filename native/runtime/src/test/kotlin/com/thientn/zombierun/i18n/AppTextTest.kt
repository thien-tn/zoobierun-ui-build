package com.thientn.zombierun.i18n

import com.thientn.zombierun.core.GpsStatus
import com.thientn.zombierun.core.I18n
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.ItemResult
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.ZombieKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTextTest {
    private val placeholder = Regex("""\{(\w+)\}""")

    private fun placeholders(s: String): Set<String> = placeholder.findAll(s).map { it.groupValues[1] }.toSet()

    @Test
    fun everyStringIsNonBlankInEveryLanguage() {
        for (s in AppStr.entries) {
            for (l in Lang.entries) assertTrue("${s.name}/${l.id} trống", s.text(l).isNotBlank())
        }
    }

    @Test
    fun textMapsLanguageToItsColumn() {
        for (s in AppStr.entries) {
            assertEquals(s.vi, s.text(Lang.VI))
            assertEquals(s.ja, s.text(Lang.JA))
            assertEquals(s.en, s.text(Lang.EN))
        }
    }

    @Test
    fun placeholdersAreTheSameInEveryLanguage() {
        for (s in AppStr.entries) {
            val vi = placeholders(s.vi)
            assertEquals("${s.name} ja", vi, placeholders(s.ja))
            assertEquals("${s.name} en", vi, placeholders(s.en))
        }
    }

    @Test
    fun appReplacesPlaceholders() {
        val i = I18n(Lang.EN)
        assertEquals("+1 in 42 m", i.app(AppStr.EXP_TO_NEXT, mapOf("m" to 42)))
        i.set_lang(Lang.VI)
        assertEquals("Chưa đủ EXP: cần 15, đang có 3.", i.app(AppStr.ITEM_ERR_EXP, mapOf("cost" to 15, "have" to 3)))
        assertEquals(AppStr.RUNNING.vi, i.app(AppStr.RUNNING))
    }

    @Test
    fun itemTextsForEveryKindResultAndLanguage() {
        for (l in Lang.entries) {
            val i = I18n(l)
            for (k in ItemKind.entries) {
                assertTrue(i.itemName(k).isNotBlank())
                val done = i.itemDone(k, 3)
                assertTrue(done.isNotBlank())
                assertFalse("$l $k: $done", done.contains("{"))
                for (r in ItemResult.entries) {
                    val err = i.itemError(r, k, have = 2, cooldownS = 12.3)
                    if (r == ItemResult.OK) {
                        assertNull(err)
                    } else {
                        assertNotNull(err)
                        assertFalse("$l $k $r: $err", err!!.contains("{"))
                    }
                }
            }
        }
    }

    @Test
    fun cooldownSecondsRoundUpAndAtLeastOne() {
        val i = I18n(Lang.EN)
        assertEquals("Cooling down: 13 s left.", i.itemError(ItemResult.COOLDOWN, ItemKind.FREEZE, 0, 12.1))
        assertEquals("Cooling down: 1 s left.", i.itemError(ItemResult.COOLDOWN, ItemKind.FREEZE, 0, 0.0))
        assertEquals("Not enough EXP: need 20, have 7.", i.itemError(ItemResult.NOT_ENOUGH_EXP, ItemKind.BOMB, 7, 0.0))
        assertEquals("BOOM! 4 zombies destroyed!", i.itemDone(ItemKind.BOMB, 4))
    }

    @Test
    fun gpsMessageForEveryStatus() {
        for (l in Lang.entries) {
            val i = I18n(l)
            for (st in GpsStatus.entries) {
                val m = i.gpsMessage(st)
                if (st == GpsStatus.OK || st == GpsStatus.MOCK) assertNull(m) else assertTrue("$l $st", !m.isNullOrBlank())
            }
            assertEquals(AppStr.LOCATION_NEEDED.text(l), i.gpsMessage(GpsStatus.DENIED))
        }
    }

    @Test
    fun kindNamesVietnameseUsesAppTranslation() {
        val vi = I18n(Lang.VI)
        assertEquals(AppStr.KIND_WALKER.vi, vi.kindName(ZombieKind.WALKER))
        assertEquals(AppStr.KIND_RUNNER.vi, vi.kindName(ZombieKind.RUNNER))
        assertEquals(AppStr.KIND_TANK.vi, vi.kindName(ZombieKind.TANK))
        for (l in listOf(Lang.JA, Lang.EN)) {
            val i = I18n(l)
            for (k in ZombieKind.entries) assertTrue(i.kindName(k).isNotBlank())
        }
    }

    @Test
    fun languageNamesInViJaEnOrder() {
        assertEquals(listOf(Lang.VI, Lang.JA, Lang.EN), LANG_NAMES.map { it.first })
        assertEquals(Lang.entries.toSet(), LANG_NAMES.map { it.first }.toSet())
    }
}
