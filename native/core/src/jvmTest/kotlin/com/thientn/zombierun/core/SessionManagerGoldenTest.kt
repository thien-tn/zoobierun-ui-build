package com.thientn.zombierun.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

/** So sánh JSON theo cấu trúc, số so với sai số nhỏ (assertClose). Thứ tự khoá object không quan trọng. */
fun assertJsonClose(expected: JsonElement, actual: JsonElement, path: String) {
    when (expected) {
        is JsonNull -> assertTrue(actual is JsonNull, "$path: TS=null, Kotlin=$actual")
        is JsonObject -> {
            if (actual !is JsonObject) fail("$path: TS=$expected, Kotlin=$actual")
            assertEquals(expected.keys, actual.keys, "$path: khoá")
            for ((k, v) in expected) assertJsonClose(v, actual.getValue(k), "$path.$k")
        }
        is JsonArray -> {
            if (actual !is JsonArray) fail("$path: TS=$expected, Kotlin=$actual")
            assertEquals(expected.size, actual.size, "$path: độ dài")
            expected.forEachIndexed { i, v -> assertJsonClose(v, actual[i], "$path[$i]") }
        }
        is JsonPrimitive -> {
            if (actual !is JsonPrimitive || actual is JsonNull) fail("$path: TS=$expected, Kotlin=$actual")
            val isNum = { p: JsonPrimitive -> !p.isString && p.content != "true" && p.content != "false" }
            if (isNum(expected) && isNum(actual)) {
                assertClose(expected.content.toDouble(), actual.content.toDouble(), path)
            } else {
                assertEquals(expected.isString, actual.isString, "$path: kiểu ($expected / $actual)")
                assertEquals(expected.content, actual.content, path)
            }
        }
    }
}

/** Giá trị Kotlin (Map/List/số/chuỗi/bool/null/JsonElement) → JsonElement để so với golden. */
fun to_json(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to to_json(x) })
    is List<*> -> JsonArray(v.map(::to_json))
    is Number -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is String -> JsonPrimitive(v)
    else -> error("to_json: ${v::class}")
}

/** Phát lại các kịch bản do scripts/golden/session_manager.ts ghi từ src/session_manager.ts (LoopMode.INTERVAL). */
class SessionManagerGoldenTest {
    private val g: JsonElement = Golden.load("session_manager")
    private val grid = ZombieFixtures.grid()
    private val compassLabels = g["compass"].jsonArray.map { it.jsonPrimitive.content }

    private fun JsonElement.str(): String? = if (this is JsonNull) null else jsonPrimitive.content

    private fun JsonElement.rawFix() = RawFix(
        lat = this["lat"].num(),
        lng = this["lng"].num(),
        accuracy = this["accuracy"].num(),
        timestamp = this["timestamp"].jsonPrimitive.long,
        heading = this["heading"].numOrNull(),
        speed = this["speed"].numOrNull(),
    )

    private fun JsonElement.game(): GameSettings? = if (this is JsonNull) null else STORE_JSON.decodeFromJsonElement(GameSettingsSerializer, this)

    @Test
    fun fixture_center_matches_ts() {
        assertClose(g["center"].latLng(), ZombieFixtures.center(), "center")
        // compass_index của Kotlin khớp thứ tự nhãn compass_label của TS
        assertEquals(8, compassLabels.size)
    }

    private class FakeSpeech : SpeechBackend {
        val spoken = ArrayList<String>()
        var active: SpeechUtteranceLike? = null
        override fun speak(u: SpeechUtteranceLike) {
            active = u
            spoken.add(u.text)
        }
        override fun cancel() {
            active = null
        }
        override fun makeUtterance(text: String) = SpeechUtteranceLike(text)
        fun finish() {
            val u = active
            active = null
            u?.onend?.invoke()
        }
    }

    private fun event_row(e: SessionEvent): JsonElement = to_json(
        when (e) {
            is SessionEvent.Sim -> when (val s = e.event) {
                is SimEvent.IntersectionWarning -> linkedMapOf(
                    "type" to s.type, "id" to s.spawn.id, "intersectionId" to s.spawn.intersectionId,
                    "etaS" to s.etaS, "distanceM" to s.distanceM, "dir" to s.dir.id,
                )
                is SimEvent.ZombieSpawned -> linkedMapOf("type" to s.type, "id" to s.zombie.id, "distanceM" to s.distanceM, "dir" to s.dir.id)
                is SimEvent.ZombieNear -> linkedMapOf("type" to s.type, "id" to s.zombieId, "distanceM" to s.distanceM, "dir" to s.dir.id, "level" to s.level.id)
                is SimEvent.SpeedUp -> linkedMapOf("type" to s.type, "nearestM" to s.nearestM, "requiredMps" to s.requiredMps)
                is SimEvent.Caught -> linkedMapOf("type" to s.type, "id" to s.zombieId)
            }
            is SessionEvent.RunEnd -> linkedMapOf("type" to e.type, "result" to e.result.name.lowercase())
            else -> linkedMapOf("type" to e.type)
        },
    )

    private fun fix_json(f: SmoothedFix?): JsonElement = if (f == null) JsonNull else to_json(
        linkedMapOf("lat" to f.lat, "lng" to f.lng, "accuracy" to f.accuracy, "timestamp" to f.timestamp, "speedMps" to f.speedMps, "headingDeg" to f.headingDeg),
    )

    private fun game_json(gs: GameSettings): JsonElement = STORE_JSON.encodeToJsonElement(GameSettingsSerializer, gs)

    private fun view_row(v: SessionView, full: Boolean): JsonElement {
        val n = v.nearest
        val out = linkedMapOf<String, Any?>(
            "phase" to v.phase.id,
            "pauseReason" to v.pauseReason?.id,
            "gps" to v.gps.id,
            "rawAccuracy" to v.rawAccuracy,
            "elapsedS" to v.elapsedS,
            "remainingS" to v.remainingS,
            "durationS" to v.durationS,
            "distanceM" to v.distanceM,
            "speedMps" to v.speedMps,
            "avgSpeedMps" to v.avgSpeedMps,
            "fix" to fix_json(v.fix),
            "nZombies" to v.zombies.size,
            "nPending" to v.pending.size,
            "nTrack" to v.track.size,
            "nearest" to n?.let {
                linkedMapOf("id" to it.id, "kind" to it.kind.id, "distanceM" to it.distanceM, "dir" to it.dir.id, "relDeg" to it.relDeg, "compass" to it.compass)
            },
            "threat" to v.threat.id,
            "lastMessage" to v.lastMessage,
            "roadOffline" to v.roadOffline,
        )
        if (full) {
            out["mock"] = v.mock
            out["game"] = game_json(v.game)
            out["zombies"] = v.zombies.map { listOf(it.id, it.kind.id, it.pos.lat, it.pos.lng, it.path.size, it.snapped, it.spawnedAt) }
            out["pending"] = v.pending.map { listOf(it.id, it.kind.id, it.pos.lat, it.pos.lng, it.intersectionId, it.spawnAtS) }
            out["trackLast"] = v.track.lastOrNull()?.let { linkedMapOf("lat" to it.lat, "lng" to it.lng, "t" to it.t) }
            out["result"] = v.result?.let { r ->
                val o = STORE_JSON.encodeToJsonElement(RunRecord.serializer(), r).jsonObject.toMutableMap()
                o["route"] = to_json(r.route?.size)
                JsonObject(o)
            }
        }
        return to_json(out)
    }

    private fun compact_snapshot(raw: String?): JsonElement {
        if (raw == null) return JsonNull
        val s = Json.parseToJsonElement(raw).jsonObject.toMutableMap()
        val track = s.getValue("track").jsonArray
        s["track"] = JsonObject(mapOf("n" to JsonPrimitive(track.size), "last" to (track.lastOrNull() ?: JsonNull)))
        val eng = s["engine"]?.jsonObject?.toMutableMap()
        if (eng != null) {
            eng["zombies"] = JsonArray(
                eng.getValue("zombies").jsonArray.map { z ->
                    JsonObject(z.jsonObject.toMutableMap().also { it["path"] = JsonPrimitive(z["path"].jsonArray.size) })
                },
            )
            s["engine"] = JsonObject(eng)
        }
        return JsonObject(s)
    }

    private fun compact_runs(raw: String?): JsonElement {
        if (raw == null) return JsonNull
        return JsonArray(
            Json.parseToJsonElement(raw).jsonArray.map { r ->
                val o = r.jsonObject.toMutableMap()
                val route = o["route"]?.jsonArray
                o["route"] = if (route == null) JsonNull else JsonObject(
                    mapOf(
                        "n" to JsonPrimitive(route.size),
                        "first" to (route.firstOrNull() ?: JsonNull),
                        "last" to (route.lastOrNull() ?: JsonNull),
                        "mid" to (route.getOrNull(route.size / 2) ?: JsonNull),
                    ),
                )
                JsonObject(o)
            },
        )
    }

    private fun run_scenario(sc: JsonElement) {
        val name = sc["name"].str()!!
        var clock = g["t0"].jsonPrimitive.long
        val now = { clock }
        val kv = MemoryKV()
        val engine = LegacyZombieEngine()
        val audio = AudioCoach(ManualScheduler(clock))
        val store = Store(kv, now)
        val geo = FakeLocationSource()
        var speech = FakeSpeech()
        val events = ArrayList<JsonElement>()
        val logs = ArrayList<JsonElement>()
        var sm: SessionManager? = null
        var lastSaved: String? = null
        var lastRuns: String? = null
        val ops = sc["ops"].jsonArray
        val steps = sc["steps"].jsonArray
        assertEquals(ops.size, steps.size, "$name: số bước")

        for ((i, o) in ops.withIndex()) {
            val w = "$name#$i(${o["op"].str()})"
            val op = o["op"].str()!!
            if (op != "tick" && o.jsonObject.containsKey("t")) clock = o["t"].jsonPrimitive.long
            var ret: JsonElement = JsonNull
            when (op) {
                "boot" -> {
                    val seed = o["seed"].jsonPrimitive.int
                    val loader = o["loader"].str()
                    var calls = 0
                    store.init_store(kv, now)
                    speech = FakeSpeech()
                    audio.init_audio(speech, now)
                    sm?.tracker?.stop() // init_session_manager dừng tracker cũ (log vào onLog cũ)
                    sm = SessionManager(
                        engine = engine,
                        audio = audio,
                        store = store,
                        i18n = I18n(),
                        now = now,
                        loadArea = {
                            calls++
                            if (loader == "flaky" && calls % 5 >= 3) LoadOutcome(ok = false, offline = calls % 2 == 0) else LoadOutcome(ok = true, offline = false)
                        },
                        scope = CoroutineScope(Dispatchers.Unconfined),
                        locationSource = geo,
                        cfg = SessionConfig(loopMode = LoopMode.INTERVAL, rewards = false, useReportedSpeed = false, roadRetryMs = 0), // như bản web: không phần thưởng, tốc độ từ vị trí
                        engineOpts = EngineOverrides(rng = ZombieMulberry32(seed), graph = grid, hordeSize = o["hordeSize"].numOrNull()?.toInt()),
                        onLog = { e -> logs.add(to_json(e)) },
                        onEvent = { e -> events.add(event_row(e)) },
                    )
                }
                "start" -> sm!!.start_session(
                    mock = o["mock"].jsonPrimitive.boolean,
                    mockStart = o["mockStart"].let { if (it is JsonNull) null else it.latLng() },
                    game = o["game"].game(),
                )
                "begin" -> sm!!.begin_run()
                "cancel" -> sm!!.cancel_arming()
                "pause" -> sm!!.pause_session()
                "resume" -> sm!!.resume_running()
                "end" -> ret = to_json(sm!!.end_session(RunResult.valueOf(o["res"].str()!!.uppercase()))?.id)
                "reset" -> sm!!.reset_to_idle()
                "try_resume" -> ret = to_json(sm!!.try_resume()?.id)
                "persist" -> ret = to_json(sm!!.persist_now())
                "discard" -> sm!!.discard_saved()
                "tick" -> {
                    clock = o["t"].jsonPrimitive.long
                    sm!!.tick(clock)
                }
                "pos" -> geo.send(o["fix"].rawFix())
                "raw" -> ret = to_json(sm!!.ingest_raw(o["fix"].rawFix()) != null)
                "move" -> sm!!.mock_move_to(o["target"].latLng())
                "speed" -> sm!!.mock_set_speed(o["mps"].num())
                "shutdown" -> sm!!.shutdown()
                else -> fail("$w: thao tác lạ")
            }
            speech.finish()
            val e = steps[i]
            assertJsonClose(e["ret"], ret, "$w.ret")
            assertEquals(e["spoken"].jsonArray.map { it.str() }, speech.spoken.toList(), "$w.spoken")
            assertJsonClose(e["events"], JsonArray(events.toList()), "$w.events")
            assertJsonClose(e["logs"], JsonArray(logs.toList()), "$w.logs")
            val ev = e["view"]
            assertJsonClose(ev, view_row(sm!!.get_view(), ev.jsonObject.containsKey("zombies")), "$w.view")
            val saved = kv.getItem(StoreConfig.sessionKey)
            val runs = kv.getItem(StoreConfig.runsKey)
            assertEquals(e.jsonObject.containsKey("saved"), saved != lastSaved, "$w: snapshot có ghi lại không")
            if (saved != lastSaved) assertJsonClose(e["saved"], compact_snapshot(saved), "$w.saved")
            assertEquals(e.jsonObject.containsKey("runs"), runs != lastRuns, "$w: lịch sử chạy có đổi không")
            if (runs != lastRuns) assertJsonClose(e["runs"], compact_runs(runs), "$w.runs")
            lastSaved = saved
            lastRuns = runs
            speech.spoken.clear()
            events.clear()
            logs.clear()
        }
    }

    @Test
    fun scenarios_match_ts() {
        val scs = g["scenarios"].jsonArray
        assertEquals(6, scs.size)
        for (sc in scs) run_scenario(sc)
    }
}
