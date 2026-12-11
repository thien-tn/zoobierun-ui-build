package com.thientn.zombierun.wear

import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.WatchState
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chuỗi vi / ja / en của đồng hồ, chọn ngôn ngữ, định dạng giờ / quãng đường / pace, tiêu đề kết quả. */
class WearTextTest {
    private val getters = WearText::class.java.methods
        .filter { it.name.startsWith("get") && it.parameterCount == 0 && it.returnType == String::class.java }

    private fun values(t: WearText): Map<String, String> = getters.associate { it.name to it.invoke(t) as String }

    @Test
    fun everyStringPresentInEveryLanguage() {
        assertTrue("có đủ chuỗi để kiểm tra", getters.size >= 50)
        for (lang in Lang.entries) {
            for ((k, v) in values(WearText.forLang(lang))) assertTrue("$lang.$k trống", v.isNotBlank())
        }
    }

    @Test
    fun formatSpecifiersMatchAcrossLanguages() {
        val spec = Regex("%[-#+ 0,(]*\\d*(\\.\\d+)?[a-zA-Z%]")
        val vi = values(WearText.forLang(Lang.VI))
        for (lang in listOf(Lang.JA, Lang.EN)) {
            val other = values(WearText.forLang(lang))
            for ((k, v) in vi) {
                assertEquals("$lang.$k", spec.findAll(v).map { it.value }.toList(), spec.findAll(other.getValue(k)).map { it.value }.toList())
            }
        }
        // Chuỗi có %d phải định dạng được với một số nguyên.
        for (lang in Lang.entries) {
            val t = WearText.forLang(lang)
            for (f in listOf(t.gpsAccuracy, t.cooldown, t.frozen)) assertTrue(String.format(Locale.US, f, 12).contains("12"))
        }
    }

    @Test
    fun languagesAreActuallyTranslated() {
        val vi = values(WearText.forLang(Lang.VI))
        val ja = values(WearText.forLang(Lang.JA))
        val en = values(WearText.forLang(Lang.EN))
        for (k in listOf("getStart", "getPause", "getSurvived", "getCaught", "getSuggestBody", "getNoPhoneTitle", "getItems")) {
            assertNotEquals(k, vi[k], en[k])
            assertNotEquals(k, ja[k], en[k])
        }
    }

    @Test
    fun forIdFallsBackToWatchLocale() {
        val saved = Locale.getDefault()
        try {
            assertSame(WearText.forLang(Lang.JA), WearText.forId("ja"))
            assertSame(WearText.forLang(Lang.VI), WearText.forId("vi"))
            Locale.setDefault(Locale.JAPAN)
            assertEquals(Lang.JA, WearText.deviceLang())
            assertSame(WearText.forLang(Lang.JA), WearText.forId(null))
            assertSame(WearText.forLang(Lang.JA), WearText.forId("xx"))
            Locale.setDefault(Locale.forLanguageTag("vi-VN"))
            assertSame(WearText.forLang(Lang.VI), WearText.forId(null))
            Locale.setDefault(Locale.GERMANY)
            assertSame(WearText.forLang(Lang.EN), WearText.forId(null))
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test
    fun formatters() {
        assertEquals("0:00", formatClock(-5))
        assertEquals("0:59", formatClock(59))
        assertEquals("12:05", formatClock(725))
        assertEquals("1:00:01", formatClock(3601))
        assertEquals("0 m", formatDistance(0))
        assertEquals("999 m", formatDistance(999))
        assertEquals("1.00 km", formatDistance(1000))
        assertEquals("3.42 km", formatDistance(3420))
        assertEquals("5'30\"", formatPace(330))
        assertEquals("–'––\"", formatPace(null))
        assertEquals("–'––\"", formatPace(0))
        assertEquals("–'––\"", formatPace(3600))
        assertEquals("59'59\"", formatPace(3599))
    }

    @Test
    fun resultTitleCaughtSurvivedEnded() {
        val t = WearText.forLang(Lang.EN)
        fun st(th: String, rem: Int) = WatchState(ph = "ended", el = 600, rem = rem, dist = 1000, th = th)
        assertEquals(t.caught, resultTitle(st("caught", 120), t))
        assertEquals(t.survived, resultTitle(st("none", 0), t))
        assertEquals(t.ended, resultTitle(st("none", 120), t))
        // Kết quả thật của phiên solo thắng suy luận.
        assertEquals(t.ended, resultTitle(st("caught", 0), t, RunResult.ABORTED))
        assertEquals(t.caught, resultTitle(st("none", 0), t, RunResult.CAUGHT))
        assertEquals(t.survived, resultTitle(st("none", 50), t, RunResult.SURVIVED))
    }
}
