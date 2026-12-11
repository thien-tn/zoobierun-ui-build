package com.thientn.zombierun.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * So sánh JSON theo cấu trúc: thứ tự khoá object không quan trọng, số so theo giá trị
 * (Kotlin ghi 12.0 nơi JS ghi 12). Chuỗi, bool, null phải giống hệt.
 */
fun assertJsonEquals(expected: JsonElement, actual: JsonElement, path: String) {
    when (expected) {
        is JsonNull -> assertTrue(actual is JsonNull, "$path: TS=null, Kotlin=$actual")
        is JsonObject -> {
            if (actual !is JsonObject) fail("$path: TS=$expected, Kotlin=$actual")
            assertEquals(expected.keys, actual.keys, "$path: khoá")
            for ((k, v) in expected) assertJsonEquals(v, actual.getValue(k), "$path.$k")
        }
        is JsonArray -> {
            if (actual !is JsonArray) fail("$path: TS=$expected, Kotlin=$actual")
            assertEquals(expected.size, actual.size, "$path: độ dài")
            expected.forEachIndexed { i, v -> assertJsonEquals(v, actual[i], "$path[$i]") }
        }
        is JsonPrimitive -> {
            if (actual !is JsonPrimitive || actual is JsonNull) fail("$path: TS=$expected, Kotlin=$actual")
            val isNum = { p: JsonPrimitive -> !p.isString && p.content != "true" && p.content != "false" }
            // Số không hữu hạn: script ghi thành chuỗi "Infinity"/"NaN"
            val nonFinite = expected.isString && expected.content in setOf("NaN", "Infinity", "-Infinity") && isNum(actual)
            if ((isNum(expected) && isNum(actual)) || nonFinite) {
                assertEquals(expected.num(), actual.content.toDouble(), "$path: số")
            } else {
                assertEquals(expected.isString, actual.isString, "$path: kiểu ($expected / $actual)")
                assertEquals(expected.content, actual.content, path)
            }
        }
    }
}

/** KV giả như trong scripts/golden/store.ts: quota = true thì setItem ném lỗi. */
class QuotaKV : KV {
    val m = LinkedHashMap<String, String>()
    var quota = false
    override fun getItem(k: String): String? = m[k]
    override fun setItem(k: String, v: String) {
        if (quota) error("QuotaExceeded")
        m[k] = v
    }
    override fun removeItem(k: String) {
        m.remove(k)
    }
}

fun big_track(n: Int): List<TrackPoint> = List(n) { i -> TrackPoint(21 + i * 1e-5, 105.0, 1000L + i) }

class StoreGoldenTest {
    private val g: JsonElement = Golden.load("store")

    /** Như digest() của script: track dài thay bằng {len, first, last}; chuỗi không phải JSON thành {raw}. */
    private fun digest(raw: String?): JsonElement {
        if (raw == null) return JsonNull
        val v = try {
            Json.parseToJsonElement(raw)
        } catch (e: Exception) {
            return JsonObject(mapOf("raw" to JsonPrimitive(raw)))
        }
        val track = (v as? JsonObject)?.get("track")
        if (track is JsonArray && track.size > 50) {
            return JsonObject(v + ("track" to JsonObject(mapOf("len" to JsonPrimitive(track.size), "first" to track.first(), "last" to track.last()))))
        }
        return v
    }

    private fun snapJson(s: SessionSnapshot?): JsonElement =
        if (s == null) JsonNull else digest(STORE_JSON.encodeToString(SessionSnapshot.serializer(), s))

    @Test
    fun config_matches_ts() {
        val c = g["config"]
        assertEquals(c["schemaVersion"].jsonPrimitive.int, StoreConfig.schemaVersion)
        assertEquals(c["sessionKey"].jsonPrimitive.content, StoreConfig.sessionKey)
        assertEquals(c["runsKey"].jsonPrimitive.content, StoreConfig.runsKey)
        assertEquals(c["prefsKey"].jsonPrimitive.content, StoreConfig.prefsKey)
        assertEquals(c["persistIntervalS"].num(), StoreConfig.persistIntervalS)
        assertEquals(c["resumeMaxAgeMin"].num(), StoreConfig.resumeMaxAgeMin)
        assertEquals(c["maxRuns"].jsonPrimitive.int, StoreConfig.maxRuns)
        assertEquals(c["maxTrackPoints"].jsonPrimitive.int, StoreConfig.maxTrackPoints)
        assertEquals(c["routeMaxPoints"].jsonPrimitive.int, StoreConfig.routeMaxPoints)
        assertEquals(c["trackMinStepM"].num(), StoreConfig.trackMinStepM)
    }

    @Test
    fun scenarios_match_ts() {
        var steps = 0
        for (sc in g["scenarios"].jsonArray) {
            val name = sc["name"].jsonPrimitive.content
            val kv = QuotaKV()
            var t = 1_700_000_000_000L
            val store = Store(kv) { t }
            val ops = sc["ops"].jsonArray
            val expSteps = sc["steps"].jsonArray
            ops.forEachIndexed { i, o ->
                val what = "$name#$i ${o["op"].jsonPrimitive.content}"
                var recKv = true
                val result: JsonElement = when (o["op"].jsonPrimitive.content) {
                    "time" -> {
                        t = o["t"].jsonPrimitive.long
                        recKv = false
                        JsonNull
                    }
                    "save" -> {
                        var s = STORE_JSON.decodeFromJsonElement(SessionSnapshot.serializer(), o["snap"])
                        val big = o.jsonObject["bigTrack"]
                        if (big != null) s = s.copy(track = big_track(big.jsonPrimitive.int))
                        JsonPrimitive(store.save_session(s))
                    }
                    "load" -> snapJson(store.load_session())
                    "resume" -> snapJson(store.resume_session())
                    "clear" -> {
                        store.clear_session()
                        JsonNull
                    }
                    "append" -> {
                        store.append_run(STORE_JSON.decodeFromJsonElement(RunRecord.serializer(), o["run"]))
                        recKv = o.jsonObject["recKv"]?.jsonPrimitive?.boolean != false
                        JsonNull
                    }
                    "list" -> {
                        val raw = store.list_runs_raw()
                        val typed = store.list_runs()
                        // Kiểu RunRecord: mọi phần tử giải mã được phải ghi lại đúng như cũ
                        if (raw.all { it is JsonObject && it.size >= 8 && it.containsKey("result") }) {
                            assertEquals(raw.size, typed.size, "$what: list_runs")
                            typed.forEachIndexed { k, r ->
                                assertJsonEquals(raw[k], STORE_JSON.encodeToJsonElement(RunRecord.serializer(), r), "$what typed[$k]")
                            }
                        }
                        JsonArray(raw)
                    }
                    "clear_runs" -> {
                        store.clear_runs()
                        JsonNull
                    }
                    "load_prefs" -> store.load_prefs() ?: JsonNull
                    "save_prefs" -> JsonPrimitive(store.save_prefs(o["p"]))
                    "set_raw" -> {
                        kv.m[o["key"].jsonPrimitive.content] = o["value"].jsonPrimitive.content
                        JsonNull
                    }
                    "remove_raw" -> {
                        kv.m.remove(o["key"].jsonPrimitive.content)
                        JsonNull
                    }
                    "quota" -> {
                        kv.quota = o["on"].jsonPrimitive.boolean
                        recKv = false
                        JsonNull
                    }
                    else -> fail("op lạ: $what")
                }
                val exp = expSteps[i]
                assertJsonEquals(exp["result"], result, "$what result")
                if (recKv) {
                    assertJsonEquals(exp["kv"], JsonObject(kv.m.mapValues { (_, v) -> digest(v) }), "$what kv")
                } else {
                    assertTrue(exp["kv"] is JsonNull, "$what kv")
                }
                steps++
            }
        }
        assertTrue(steps > 200)
    }
}
