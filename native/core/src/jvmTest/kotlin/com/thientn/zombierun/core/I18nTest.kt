// Port các kiểm tra chính của tests/prefs_i18n.test.ts và tests/voice_phrases.test.ts.
package com.thientn.zombierun.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class I18nTest {
    @Test
    fun prefs_defaults_when_nothing_saved() {
        val p = read_prefs(null)
        assertEquals(false, p.onboarded)
        assertEquals(PresetId.JOG, p.preset)
        val g = game_settings(p)
        assertEquals(PresetId.JOG, g.preset)
        assertEquals(PrefsConfig.presets[PresetId.JOG], PresetValues(g.hordeSize, g.zombieSpeedKmh, g.durationMin))
    }

    @Test
    fun prefs_validate_each_field() {
        val ok = read_prefs(
            mapOf("lang" to "en", "onboarded" to true, "preset" to "custom", "custom" to mapOf("hordeSize" to 7, "zombieSpeedKmh" to 6, "durationMin" to 10)),
        )
        assertEquals(Lang.EN, ok.lang)
        val g = game_settings(ok)
        assertEquals(GameSettings(PresetId.CUSTOM, Difficulty.NORMAL, 7, 6.0, 10, false), g)

        val q = read_prefs(
            mapOf(
                "lang" to "fr", "preset" to "nope", "voiceRate" to "x", "beep" to "yes",
                "custom" to mapOf("hordeSize" to 999, "zombieSpeedKmh" to -3, "durationMin" to 7),
            ),
        )
        assertEquals(PresetId.JOG, q.preset)
        assertEquals(PrefsConfig.limitsHordeSize.max, q.custom.hordeSize)
        assertEquals(PrefsConfig.limitsZombieSpeedKmh.min, q.custom.zombieSpeedKmh)
        assertEquals(PrefsConfig.presets.getValue(PresetId.JOG).durationMin, q.custom.durationMin)
        assertEquals(PrefsConfig.audioRate, q.voiceRate)
        assertEquals(true, q.beep)
    }

    @Test
    fun auto_pause_flows_into_game_settings() {
        assertEquals(true, game_settings(default_prefs(Lang.VI).copy(autoPause = true)).autoPause)
    }

    @Test
    fun formats_params_and_switches_language() {
        val i = I18n(Lang.VI)
        val p = mapOf("horde" to 15, "speed" to 4.5, "min" to 5)
        assertEquals("15 zombie · 4.5 km/h · 5 phút", i.t(StrKey.gameSummary, p))
        assertEquals("40 mét", i.spoken_m(37.0))
        assertEquals("10 mét", i.spoken_m(2.0))
        assertEquals("1,23 ki lô mét", i.spoken_dist(1234.0))
        assertEquals("450 mét", i.spoken_m(437.0))
        assertEquals("1000 mét", i.spoken_m(5000.0))
        i.set_lang(Lang.EN)
        assertEquals("15 zombies · 4.5 km/h · 5 min", i.t(StrKey.gameSummary, p))
        assertEquals("1.23 kilometers", i.spoken_dist(1234.0))
        assertEquals("in 1 second", i.spoken_s(1.2))
        assertEquals("1 minute left", i.spoken_min(0.0))
    }

    @Test
    fun formats_time_and_pace() {
        assertEquals("01:05", fmt_time(65.0))
        assertEquals("1:02:05", fmt_time(3725.0))
        assertEquals("5:30 /km", fmt_pace(1000.0 / 330))
        assertEquals("--", fmt_pace(0.0))
    }

    @Test
    fun japanese() {
        assertEquals(listOf(Lang.VI, Lang.JA, Lang.EN), I18n.LANGS.map { it.first })
        val i = I18n(Lang.JA)
        assertEquals("ja-JP", i.lang_tag())
        assertEquals("スタート", i.t(StrKey.start))
        assertEquals("50メートル", i.t(StrKey.vMeters, mapOf("n" to 50)))
    }

    @Test
    fun js_number_helpers() {
        assertEquals("1e+21", js_string(1e21))
        assertEquals("1e-7", js_string(1e-7))
        assertEquals("0.000001", js_string(1e-6))
        assertEquals("0.30000000000000004", js_string(0.1 + 0.2))
        assertEquals("1.00", js_to_fixed(1.005, 2)) // 1.005 thực ra là 1.00499999…
        assertEquals("1.01", js_to_fixed(1.0050000000000001, 2))
        assertEquals("-0.00", js_to_fixed(-0.001, 2))
        assertEquals(3.0, js_round(2.5))
        assertEquals(-2.0, js_round(-2.5))
    }

    @Test
    fun every_voice_message_is_covered_by_clips() {
        for (lang in Lang.entries) {
            val idx = LinkedHashMap<String, String>()
            voice_segments(lang).forEachIndexed { n, s -> idx[normalize_speech(s)] = "c$n" }
            val msgs = all_voice_messages(lang)
            assertTrue(msgs.size > 100)
            assertEquals(emptyList(), msgs.filter { parse_speech(it, idx, lang) == null }, "$lang")
            val n = voice_segments(lang).size
            assertTrue(n in 151..399, "$lang: $n đoạn")
        }
    }

    @Test
    fun longest_match_first_whole_words() {
        val idx = mapOf("zombie" to "a", "zombie xuất hiện" to "b", "sau" to "c", "5 giây" to "d")
        assertEquals(listOf("b", "c", "d"), parse_speech("Zombie xuất hiện sau 5 giây.", idx, Lang.VI))
        assertNull(parse_speech("Zombies", idx, Lang.EN))
    }
}
