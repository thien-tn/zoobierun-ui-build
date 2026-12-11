package com.thientn.zombierun.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Port tests/store.test.ts. */
class StoreTest {
    private val kv = MemoryKV()
    private var t = 1_000_000L
    private val store = Store(kv) { t }

    private fun snap(
        schemaVersion: Int = StoreConfig.schemaVersion,
        status: SessionStatus = SessionStatus.RUNNING,
        track: List<TrackPoint> = listOf(TrackPoint(1.0, 2.0, 1)),
    ) = SessionSnapshot(
        schemaVersion = schemaVersion, id = "s1", status = status, startedAt = 1000, savedAt = 0,
        elapsedS = 12.0, distanceM = 34.0, lastFix = SmoothedFix(1.0, 2.0, 5.0, 900, 2.0, null),
        track = track, engine = buildJsonObject { put("a", 1) }, mock = false,
    )

    private fun run(id: String) = RunRecord(id, 0, 1, 1.0, 1.0, 1.0, RunResult.SURVIVED, true)

    @Test
    fun round_trips_and_stamps_savedAt() {
        assertTrue(store.save_session(snap()))
        val l = store.load_session()!!
        assertEquals(t, l.savedAt)
        assertEquals("s1", l.id)
        assertEquals(buildJsonObject { put("a", 1) }, l.engine)
        assertNull(l.lastFix?.headingDeg)
        // headingDeg null vẫn được ghi (TS đọc ra null, không phải undefined)
        val raw = Json.parseToJsonElement(kv.getItem(StoreConfig.sessionKey)!!).jsonObject
        assertTrue("headingDeg" in raw["lastFix"]!!.jsonObject)
        assertFalse("game" in raw)
    }

    @Test
    fun corrupt_json_is_null() {
        kv.setItem(StoreConfig.sessionKey, "{nope")
        assertNull(store.load_session())
    }

    @Test
    fun wrong_schema_is_null() {
        store.save_session(snap(schemaVersion = 99))
        assertNull(store.load_session())
    }

    @Test
    fun invalid_shape_is_null() {
        val base = STORE_JSON.encodeToJsonElement(SessionSnapshot.serializer(), snap()).jsonObject
        kv.setItem(StoreConfig.sessionKey, JsonObject(base + ("track" to JsonPrimitive("x"))).toString())
        assertNull(store.load_session())
        kv.setItem(StoreConfig.sessionKey, JsonObject(base + ("elapsedS" to JsonPrimitive("a"))).toString())
        assertNull(store.load_session())
        kv.setItem(StoreConfig.sessionKey, "null")
        assertNull(store.load_session())
    }

    @Test
    fun reads_ts_written_snapshot() {
        // JSON do bản PWA ghi (số nguyên không có ".0", game không có difficulty)
        kv.setItem(
            StoreConfig.sessionKey,
            """{"schemaVersion":1,"id":"s9","status":"running","startedAt":1000,"savedAt":999000,"elapsedS":12,"distanceM":34.5,""" +
                """"lastFix":{"lat":1,"lng":2,"accuracy":5,"timestamp":900,"speedMps":2,"headingDeg":null},"track":[{"lat":1,"lng":2,"t":1}],""" +
                """"engine":{"z":[1,2]},"mock":true,"game":{"preset":"run","hordeSize":25,"zombieSpeedKmh":7,"durationMin":20,"autoPause":false},""" +
                """"stats":{"closeCalls":1,"zombiesSeen":3,"maxSpeedMps":4.2}}""",
        )
        val s = store.load_session()!!
        assertEquals(12.0, s.elapsedS)
        assertEquals(GameSettings(PresetId.RUN, null, 25, 7.0, 20, false), s.game)
        assertEquals(RunStats(1, 3, 4.2), s.stats)
        assertTrue(s.mock)
    }

    @Test
    fun resume_forces_paused() {
        store.save_session(snap(status = SessionStatus.RUNNING))
        t += 60_000
        assertEquals(SessionStatus.PAUSED, store.resume_session()?.status)
    }

    @Test
    fun expired_is_null_and_cleared() {
        store.save_session(snap())
        t += (StoreConfig.resumeMaxAgeMin * 60_000).toLong() + 1
        assertNull(store.resume_session())
        assertNull(kv.getItem(StoreConfig.sessionKey))
    }

    @Test
    fun trims_track_keeping_newest() {
        val n = StoreConfig.maxTrackPoints + 10
        store.save_session(snap(track = List(n) { TrackPoint(0.0, 0.0, it.toLong()) }))
        val l = store.load_session()!!
        assertEquals(StoreConfig.maxTrackPoints, l.track.size)
        assertEquals((n - 1).toLong(), l.track.last().t)
        assertEquals(10L, l.track.first().t)
    }

    @Test
    fun quota_error_is_false() {
        val bad = object : KV {
            override fun getItem(k: String): String? = null
            override fun setItem(k: String, v: String) = error("QuotaExceeded")
            override fun removeItem(k: String) {}
        }
        store.init_store(bad) { t }
        assertFalse(store.save_session(snap()))
        store.append_run(run("x")) // không ném
        assertFalse(store.save_prefs(default_prefs(Lang.EN)))
    }

    @Test
    fun clear_session() {
        store.save_session(snap())
        store.clear_session()
        assertNull(store.load_session())
    }

    @Test
    fun runs_newest_first_and_capped() {
        for (i in 0 until StoreConfig.maxRuns + 5) store.append_run(run("r$i"))
        val r = store.list_runs()
        assertEquals(StoreConfig.maxRuns, r.size)
        assertEquals("r${StoreConfig.maxRuns + 4}", r[0].id)
    }

    @Test
    fun runs_corrupt_is_empty() {
        kv.setItem(StoreConfig.runsKey, "{{{")
        assertEquals(emptyList(), store.list_runs())
        kv.setItem(StoreConfig.runsKey, """{"a":1}""")
        assertEquals(emptyList(), store.list_runs())
    }

    @Test
    fun runs_empty() = assertEquals(emptyList(), store.list_runs())

    @Test
    fun runs_fast_path_matches_tolerant_path() {
        for (i in 0 until 3) store.append_run(run("r$i"))
        val valid = store.list_runs()
        assertEquals(listOf("r2", "r1", "r0"), valid.map { it.id })
        // Một phần tử hỏng (thiếu trường, mảng, số, null): đường nhanh thất bại, đường chậm chỉ bỏ phần tử đó.
        val arr = kv.getItem(StoreConfig.runsKey)!!
        kv.setItem(StoreConfig.runsKey, arr.dropLast(1) + """,{"id":"bad"},"str",[1,2],7,null]""")
        assertEquals(valid, store.list_runs())
        // Trường lạ được bỏ qua ở cả hai đường.
        kv.setItem(StoreConfig.runsKey, arr.replace("\"id\":\"r1\"", "\"zz\":{\"q\":[1]},\"id\":\"r1\""))
        assertEquals(valid, store.list_runs())
    }

    @Test
    fun resume_snapshot_reuses_loaded() {
        store.save_session(snap(status = SessionStatus.RUNNING))
        t += 60_000
        val loaded = store.load_session()
        assertEquals(store.resume_session(), store.resume_snapshot(loaded))
        assertNull(store.resume_snapshot(null))
        t += (StoreConfig.resumeMaxAgeMin * 60_000).toLong()
        assertNull(store.resume_snapshot(loaded))
        assertNull(kv.getItem(StoreConfig.sessionKey))
    }

    @Test
    fun prefs_round_trip_through_read_prefs() {
        assertEquals(default_prefs(navLanguage = "ja-JP"), store.read_saved_prefs("ja-JP"))
        val p = default_prefs(Lang.JA).copy(onboarded = true, voiceRate = 1.25, voicePacks = emptyMap(), difficulty = Difficulty.HARD)
        assertTrue(store.save_prefs(p))
        assertEquals(p, store.read_saved_prefs())
    }
}
