package com.thientn.zombierun.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/** Dữ liệu JSON → giá trị như JSON.parse của JS (Map/List/String/Double/Boolean/null), đầu vào cho read_prefs. */
internal fun JsonElement.toPlain(): Any? = when (this) {
    is JsonNull -> null
    is JsonObject -> LinkedHashMap<String, Any?>().also { m -> for ((k, v) in this) m[k] = v.toPlain() }
    is JsonArray -> map { it.toPlain() }
    is JsonPrimitive -> when {
        isString -> content
        content == "true" -> true
        content == "false" -> false
        else -> content.toDouble()
    }
}

private fun JsonElement.str(): String = jsonPrimitive.content
private fun JsonElement.strs(): List<String> = jsonArray.map { it.str() }

class I18nGoldenTest {
    private val g: JsonElement = Golden.load("i18n")
    private val langs = listOf(Lang.VI, Lang.JA, Lang.EN)

    /** Tham số như object P của script: số thì truyền Double, chuỗi giữ nguyên, đúng thứ tự. */
    private val params: Map<String, Any> = LinkedHashMap<String, Any>().also { m ->
        for ((k, v) in g["params"].jsonObject) m[k] = if (v.jsonPrimitive.isString) v.str() else v.num()
    }

    @Test
    fun keys_and_langs_match_ts() {
        assertEquals(g["keys"].strs(), StrKey.entries.map { it.name })
        assertEquals(g["langs"].jsonArray.map { it["id"].str() to it["label"].str() }, I18n.LANGS.map { it.first.id to it.second })
    }

    @Test
    fun t_every_key_every_lang() {
        for (l in langs) {
            val i = I18n(l)
            val e = g["strings"][l.id]
            assertEquals(e["lang_tag"].str(), i.lang_tag())
            for (k in StrKey.entries) {
                assertEquals(e["plain"][k.name].str(), i.t(k), "$l.$k")
                assertEquals(e["params"][k.name].str(), i.t(k, params), "$l.$k(params)")
            }
            assertEquals(e["dirs"].strs(), DIRS.map { i.dir_text(it) })
        }
    }

    @Test
    fun number_params_like_js_string() {
        val i = I18n(Lang.VI)
        g["numstr"].jsonArray.forEachIndexed { n, c ->
            assertEquals(c["s"].str(), i.t(StrKey.minutes, mapOf("n" to c["x"].num())), "numstr[$n] x=${c["x"]}")
        }
    }

    @Test
    fun spoken_match_ts() {
        val sp = g["spoken"]
        val dists = sp["dists"].jsonArray.map { it.num() }
        val secs = sp["secs"].jsonArray.map { it.num() }
        val mins = sp["mins"].jsonArray.map { it.num() }
        val kdists = sp["kdists"].jsonArray.map { it.num() }
        sp["m_value"].jsonArray.forEachIndexed { n, v -> assertClose(v.num(), spoken_m_value(dists[n]), "m_value[$n] d=${dists[n]}", 0.0) }
        for (l in langs) {
            val i = I18n(l)
            val e = sp[l.id]
            assertEquals(e["m"].strs(), dists.map { i.spoken_m(it) }, "$l.m")
            assertEquals(e["where"].strs(), dists.mapIndexed { n, d -> i.spoken_where(DIRS[n % 4], d) }, "$l.where")
            assertEquals(e["s"].strs(), secs.map { i.spoken_s(it) }, "$l.s")
            assertEquals(e["min"].strs(), mins.map { i.spoken_min(it) }, "$l.min")
            assertEquals(e["dist"].strs(), kdists.map { i.spoken_dist(it) }, "$l.dist")
        }
    }

    @Test
    fun fmt_match_ts() {
        val f = g["fmt"]
        for ((name, fn) in listOf<Pair<String, (Double) -> String>>("time" to ::fmt_time, "dist" to ::fmt_dist, "kmh" to ::fmt_kmh, "pace" to ::fmt_pace)) {
            f[name].jsonArray.forEachIndexed { n, c -> assertEquals(c["s"].str(), fn(c["x"].num()), "fmt_$name[$n] x=${c["x"]}") }
        }
    }

    @Test
    fun voice_segments_messages_and_parse_match_ts() {
        assertEquals(g["voice_keys"].strs(), VOICE_KEYS.map { it.name })
        assertEquals(g["meter_values"].jsonArray.map { it.num().toInt() }, meter_values())
        for (l in langs) {
            val e = g["voice"][l.id]
            assertEquals(e["segments"].strs(), voice_segments(l), "$l.segments")
            val msgs = all_voice_messages(l)
            assertEquals(e["messages"].strs(), msgs, "$l.messages")
            assertEquals(e["normalized"].strs(), msgs.map { normalize_speech(it) }, "$l.normalized")
            for ((name, idxEl) in e["indexes"].jsonObject) {
                val idx: ClipIndex = LinkedHashMap<String, String>().also { m -> for ((k, v) in idxEl.jsonObject) m[k] = v.str() }
                val exp = e["parsed"][name].jsonArray
                msgs.forEachIndexed { n, m ->
                    val want = exp[n].let { if (it is JsonNull) null else it.str() }
                    assertEquals(want, parse_speech(m, idx, l)?.joinToString(" "), "$l/$name: $m")
                }
            }
        }
        g["normalize"].jsonArray.forEach { assertEquals(it["n"].str(), normalize_speech(it["s"].str()), "normalize(${it["s"]})") }
        val idx = linkedMapOf("zombie" to "a", "zombie xuất hiện" to "b", "sau" to "c", "5 giây" to "d", "ゾンビ" to "e")
        g["parse_cases"].jsonArray.forEach { c ->
            val want = c["r"].let { if (it is JsonNull) null else it.strs() }
            assertEquals(want, parse_speech(c["m"].str(), idx, Lang.from_id(c["lang"].str())!!), "parse(${c["m"]})")
        }
        for (l in langs) {
            val ids = listOf(null, "nope") + VOICE_PACKS.getValue(l).map { it.id }
            assertEquals(g["packs"][l.id].strs(), ids.map { voice_pack(l, it).id })
        }
    }

    private fun assertPrefs(e: JsonElement, p: Prefs, what: String) {
        assertEquals(1, e["version"].num().toInt())
        assertEquals(e["lang"].str(), p.lang.id, "$what.lang")
        assertEquals(e["onboarded"].str().toBoolean(), p.onboarded, "$what.onboarded")
        assertEquals(e["preset"].str(), p.preset.id, "$what.preset")
        assertClose(e["custom"]["hordeSize"].num(), p.custom.hordeSize.toDouble(), "$what.hordeSize", 0.0)
        assertClose(e["custom"]["zombieSpeedKmh"].num(), p.custom.zombieSpeedKmh, "$what.zombieSpeedKmh", 0.0)
        assertClose(e["custom"]["durationMin"].num(), p.custom.durationMin.toDouble(), "$what.durationMin", 0.0)
        for ((k, v) in listOf("mock" to p.mock, "voice" to p.voice, "beep" to p.beep, "vibrate" to p.vibrate, "autoPause" to p.autoPause, "largeText" to p.largeText))
            assertEquals(e[k].str().toBoolean(), v, "$what.$k")
        assertEquals(e["voiceURI"].let { if (it is JsonNull) null else it.str() }, p.voiceURI, "$what.voiceURI")
        assertClose(e["voiceRate"].num(), p.voiceRate, "$what.voiceRate", 0.0)
        assertEquals(e["difficulty"].str(), p.difficulty.id, "$what.difficulty")
        assertEquals(e["mapSource"].str(), p.mapSource, "$what.mapSource")
        assertEquals(e["mapCustomUrl"].str(), p.mapCustomUrl, "$what.mapCustomUrl")
        assertEquals(e["voicePacks"].jsonObject.map { (k, v) -> k to v.str() }, p.voicePacks.map { (k, v) -> k.id to v }, "$what.voicePacks")
    }

    private fun assertGame(e: JsonElement, s: GameSettings, what: String) {
        assertEquals(e["preset"].str(), s.preset.id, "$what.preset")
        assertEquals(e["difficulty"].let { if (it is JsonNull) null else it.str() }, s.difficulty?.id, "$what.difficulty")
        assertClose(e["hordeSize"].num(), s.hordeSize.toDouble(), "$what.hordeSize", 0.0)
        assertClose(e["zombieSpeedKmh"].num(), s.zombieSpeedKmh, "$what.zombieSpeedKmh", 0.0)
        assertClose(e["durationMin"].num(), s.durationMin.toDouble(), "$what.durationMin", 0.0)
        assertEquals(e["autoPause"].str().toBoolean(), s.autoPause, "$what.autoPause")
    }

    @Test
    fun prefs_match_ts() {
        val pr = g["prefs"]
        assertEquals(pr["difficulties"].strs(), DIFFICULTIES.map { it.id })
        pr["defaults"].jsonArray.forEachIndexed { n, c ->
            val nav = c["nav"].let { if (it is JsonNull) null else it.str() }
            assertPrefs(c["d"], default_prefs(navLanguage = nav), "defaults[$n]")
            assertPrefs(c["en"], default_prefs(Lang.EN, nav), "defaults[$n].en")
        }
        pr["cases"].jsonArray.forEachIndexed { n, c ->
            val nav = c["nav"].let { if (it is JsonNull) null else it.str() }
            val p = read_prefs(c["raw"].toPlain(), nav)
            assertPrefs(c["out"], p, "cases[$n]")
            assertGame(c["game"], game_settings(p), "cases[$n].game")
        }
        assertGame(pr["default_game"], default_game(), "default_game")
    }
}
