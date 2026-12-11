package com.thientn.zombierun.voice

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Đọc index.json của gói giọng (org.json thật trong Robolectric) và gói đóng trong assets (nếu có trong test). */
@RunWith(RobolectricTestRunner::class)
class VoicePacksTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Test
    fun parsesClipsField() {
        val p = VoicePack.parse("vi", "ngoc-huyen", """{"version":1,"clips":{"zombie phía sau":"c001","chạy":"c002"},"extra":[1,2]}""")
        assertEquals("vi", p.lang)
        assertEquals("ngoc-huyen", p.id)
        assertEquals(2, p.clips.size)
        assertEquals("c001", p.clipFor("zombie phía sau"))
        assertNull(p.clipFor("không có"))
        assertEquals("asset:///voice/vi/ngoc-huyen/c002.mp3", p.assetUri("c002"))
    }

    @Test
    fun emptyClipsIsValid() {
        assertTrue(VoicePack.parse("en", "x", """{"clips":{}}""").clips.isEmpty())
    }

    @Test(expected = Exception::class)
    fun missingClipsThrows() {
        VoicePack.parse("en", "x", """{"version":1}""")
    }

    @Test(expected = Exception::class)
    fun brokenJsonThrows() {
        VoicePack.parse("en", "x", """{"clips":{"a":""")
    }

    @Test
    fun missingPackFallsBackToNothingWithoutCrashing() {
        // Ngôn ngữ không có gói: null (không có giọng đọc), không ném lỗi.
        assertNull(VoicePack.load(app, "xx", "nope"))
        assertTrue(VoicePack.bundledIds(app, "xx").isEmpty())
    }

    @Test
    fun bundledDefaultPacksLoadWhenAssetsArePresent() {
        // Assets do task bundleVoicePacks sinh ra; chỉ kiểm tra khi môi trường test có gộp assets.
        val langs = try {
            app.assets.list("voice")?.toList().orEmpty()
        } catch (e: Exception) {
            emptyList()
        }
        assumeTrue("assets/voice không có trong môi trường test", "vi" in langs)
        for (lang in listOf("vi", "ja", "en")) {
            val id = VoicePack.defaultId(app, lang)
            assertNotNull(lang, id)
            val pack = VoicePack.load(app, lang, null)
            assertNotNull(lang, pack)
            assertEquals(id, pack!!.id)
            assertTrue("$lang: gói rỗng", pack.clips.isNotEmpty())
            // Id gói lạ / chưa đóng: dùng gói mặc định.
            assertEquals(id, VoicePack.load(app, lang, "not-bundled")!!.id)
        }
    }
}
