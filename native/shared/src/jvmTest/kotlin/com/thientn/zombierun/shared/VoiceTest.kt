package com.thientn.zombierun.shared

import com.thientn.zombierun.core.I18n
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.SpeechUtteranceLike
import com.thientn.zombierun.core.StrKey
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Gói giọng thật trong public/voice (bundle iOS chép nguyên thư mục này thành "voice/"). */
class VoiceTest {
    private val voiceDir = File("../../public/voice")
    private val bundle = object : ResourcePort {
        override fun readText(path: String): String? {
            val f = File(voiceDir.parentFile, path)
            return if (f.isFile) f.readText() else null
        }
    }

    @Test
    fun defaultPackFromCoreWhenNoPacksJson() {
        val packs = VoicePacks(bundle)
        assertEquals("ngoc-huyen", packs.defaultId(Lang.VI))
        val p = packs.load(Lang.VI, "not-bundled")!!
        assertEquals("ngoc-huyen", p.id)
        assertTrue(p.clips.isNotEmpty())
        assertTrue(packs.isBundled(Lang.VI, "mai-anh"))
        assertEquals("voice/vi/ngoc-huyen/abc.mp3", p.clipPath("abc"))
    }

    @Test
    fun clipSpeechPlaysClipsAndNeverUsesSystemVoice() {
        val clips = FakeClips()
        val speech = ClipSpeech(clips, VoicePacks(bundle))
        speech.setVoice(Lang.VI, null)
        var ended = 0
        val u = SpeechUtteranceLike(I18n(Lang.VI).t(StrKey.vStart), onend = { ended++ })
        speech.speak(u)
        assertEquals(1, ended)
        assertTrue(clips.played.single().startsWith("vi/ngoc-huyen:"), clips.played.toString())
        // Không có gói nào: không phát gì, báo lỗi cho hàng đợi (không dùng giọng máy).
        var errors = 0
        val none = ClipSpeech(clips, VoicePacks(FakeResources()))
        none.setVoice(Lang.EN, null)
        none.speak(SpeechUtteranceLike("hello there", onend = { ended++ }, onerror = { errors++ }))
        assertEquals(1, clips.played.size)
        assertEquals(1, ended)
        assertEquals(1, errors)
        // Câu không ghép được từ clip của gói: cũng bỏ qua.
        speech.speak(SpeechUtteranceLike("câu lạ không có clip", onend = { ended++ }, onerror = { errors++ }))
        assertEquals(1, clips.played.size)
        assertEquals(2, errors)
        assertNull(VoicePacks(FakeResources()).load(Lang.JA, null))
    }
}
