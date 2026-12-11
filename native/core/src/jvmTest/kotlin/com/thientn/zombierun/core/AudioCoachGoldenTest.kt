package com.thientn.zombierun.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Backend giả như trong tests/audio_coach.test.ts; câu chứa "!throw" làm speak ném lỗi. */
class FakeSpeech : SpeechBackend {
    val spoken = mutableListOf<SpeechUtteranceLike>()
    var cancels = 0
    override fun speak(u: SpeechUtteranceLike) {
        spoken.add(u)
        if (u.text.contains("!throw")) error("boom")
    }
    override fun cancel() {
        cancels++
    }
    override fun makeUtterance(text: String) = SpeechUtteranceLike(text, lang = "", rate = 0.0)
}

class AudioCoachGoldenTest {
    private val g: JsonElement = Golden.load("audio_coach")

    private fun str(e: JsonElement): String? = if (e is JsonNull) null else e.jsonPrimitive.content
    private fun int(e: JsonElement): Int? = if (e is JsonNull) null else e.jsonPrimitive.int

    @Test
    fun config_matches_ts() {
        val a = g["audio"]
        assertEquals(str(a["lang"]), AUDIO_CONFIG.lang)
        assertEquals(str(a["fallbackLang"]), AUDIO_CONFIG.fallbackLang)
        assertEquals(a["rate"].num(), AUDIO_CONFIG.rate)
        assertEquals(int(a["maxQueue"]), AUDIO_CONFIG.maxQueue)
        val cd = a["cooldownMs"].jsonObject
        assertEquals(cd.keys.map { it.toInt() }, AUDIO_CONFIG.cooldownMs.keys.toList())
        cd.forEach { (k, v) -> assertEquals(v.jsonPrimitive.long, AUDIO_CONFIG.cooldownMs[k.toInt()], "cooldown $k") }

        val f = g["feedback"]
        assertEquals(f["beepFarMs"].num(), FEEDBACK_CONFIG.beepFarMs)
        assertEquals(f["beepNearMs"].num(), FEEDBACK_CONFIG.beepNearMs)
        assertEquals(int(f["beepFreqHz"]["approach"]), FEEDBACK_CONFIG.beepFreqHz.approach)
        assertEquals(int(f["beepFreqHz"]["danger"]), FEEDBACK_CONFIG.beepFreqHz.danger)
        assertEquals(f["beepDurMs"].jsonPrimitive.long, FEEDBACK_CONFIG.beepDurMs)
        assertEquals(f["beepGain"].num(), FEEDBACK_CONFIG.beepGain)
        val vib = f["vibrate"].jsonObject
        assertEquals(vib.keys.toList(), FEEDBACK_CONFIG.vibrate.keys.toList())
        vib.forEach { (k, v) -> assertEquals(v.jsonArray.map { it.jsonPrimitive.long }, FEEDBACK_CONFIG.vibrate[k], "vibrate.$k") }
    }

    @Test
    fun beep_interval_matches_ts() {
        g["beep"].jsonArray.forEachIndexed { i, c ->
            val d = c["d"].numOrNull()
            val exp = c["iv"].numOrNull()
            val act = beep_interval_ms(d)
            if (exp == null) assertNull(act, "beep[$i] d=$d") else assertClose(exp, act!!, "beep[$i] d=$d")
        }
    }

    private fun log_of(e: JsonElement): AlertLog {
        val o = e.jsonObject
        return AlertLog(
            ev = str(o["ev"]!!)!!,
            priority = o["priority"]?.let { int(it) },
            key = o["key"]?.let { str(it) },
            reason = o["reason"]?.let { str(it) },
            dropped = o["dropped"]?.let { str(it) },
            by = o["by"]?.let { str(it) },
            error = null, // chuỗi lỗi JS ("Error: boom") khác JVM: không so
        )
    }

    private fun state_of(e: JsonElement): AudioState {
        val sp = e["speaking"]
        return AudioState(
            speaking = if (sp is JsonNull) null else SpeakingInfo(sp["priority"].jsonPrimitive.int, str(sp["message"])!!),
            queue = e["queue"].jsonArray.map { QueuedAlert(it["priority"].jsonPrimitive.int, str(it["message"])!!, str(it["key"])!!) },
        )
    }

    @Test
    fun scenarios_match_ts() {
        val scenarios = g["scenarios"].jsonArray
        var steps = 0
        for (s in scenarios) {
            val name = str(s["name"])
            val sched = ManualScheduler(100_000)
            val fake = FakeSpeech()
            val logs = mutableListOf<AlertLog>()
            val coach = AudioCoach(sched)
            coach.init_audio(fake, now = { sched.now }, onLog = { logs.add(it) })
            val events = s["events"].jsonArray
            val expSteps = s["steps"].jsonArray
            assertEquals(events.size, expSteps.size)
            events.forEachIndexed { i, ev ->
                val where = "$name step $i ${ev}"
                val before = fake.spoken.size
                var result: Boolean? = null
                when (str(ev["op"])) {
                    "enqueue" -> {
                        val p = ev["priority"].jsonPrimitive.int
                        val msg = str(ev["message"])!!
                        val key = str(ev["key"])
                        result = if (key == null) coach.enqueue_alert(p, msg) else coach.enqueue_alert(p, msg, key)
                    }
                    "end" -> fake.spoken.getOrNull(ev["idx"].jsonPrimitive.int)?.onend?.invoke()
                    "error" -> fake.spoken.getOrNull(ev["idx"].jsonPrimitive.int)?.onerror?.invoke()
                    "advance" -> sched.advance_by(ev["ms"].jsonPrimitive.long)
                    "mute" -> coach.set_muted(ev["on"].jsonPrimitive.boolean)
                    "flush" -> coach.flush_alerts()
                    else -> error("op lạ: $ev")
                }
                val exp = expSteps[i]
                assertEquals(exp["t"].jsonPrimitive.long, sched.now, "$where: t")
                assertEquals(exp["result"].jsonPrimitive.booleanOrNull, result, "$where: result")
                val expSpoken = exp["spoken"].jsonArray
                val newSpoken = fake.spoken.drop(before)
                assertEquals(expSpoken.map { str(it["text"]) }, newSpoken.map { it.text }, "$where: spoken")
                expSpoken.forEachIndexed { j, u ->
                    assertEquals(str(u["lang"]), newSpoken[j].lang, "$where: lang")
                    assertEquals(u["rate"].num(), newSpoken[j].rate, "$where: rate")
                }
                assertEquals(exp["cancels"].jsonPrimitive.int, fake.cancels, "$where: cancels")
                assertEquals(exp["logs"].jsonArray.map { log_of(it) }, logs.map { it.copy(error = null) }, "$where: logs")
                assertEquals(state_of(exp["state"]), coach.get_audio_state(), "$where: state")
                logs.clear()
                steps++
            }
        }
        assertEquals(true, scenarios.size >= 30 && steps > 1000, "quá ít golden: ${scenarios.size}/$steps")
    }
}
