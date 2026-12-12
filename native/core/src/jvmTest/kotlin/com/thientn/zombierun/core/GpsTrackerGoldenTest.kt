package com.thientn.zombierun.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** Nguồn vị trí giả như navigator.geolocation giả của script: chỉ giao mẫu khi đang watch. */
class FakeLocationSource : LocationSource {
    var onFix: ((RawFix) -> Unit)? = null
    var onError: ((GpsErrorCode) -> Unit)? = null
    var active = false
    var lastSpec: LocationRequestSpec? = null
    override fun watch(onFix: (RawFix) -> Unit, onError: (GpsErrorCode) -> Unit, spec: LocationRequestSpec): Cancellable {
        this.onFix = onFix
        this.onError = onError
        lastSpec = spec
        active = true
        return Cancellable { active = false }
    }
    fun send(f: RawFix) {
        if (active) onFix!!(f)
    }
    fun fail(code: GpsErrorCode) {
        if (active) onError!!(code)
    }
}

fun assertFix(expected: JsonElement, actual: SmoothedFix?, what: String) {
    if (expected is JsonNull) {
        assertNull(actual, what)
        return
    }
    if (actual == null) fail("$what: TS=$expected, Kotlin=null")
    assertClose(expected["lat"].num(), actual.lat, "$what.lat")
    assertClose(expected["lng"].num(), actual.lng, "$what.lng")
    assertClose(expected["accuracy"].num(), actual.accuracy, "$what.accuracy")
    assertEquals(expected["timestamp"].jsonPrimitive.long, actual.timestamp, "$what.timestamp")
    assertClose(expected["speedMps"].num(), actual.speedMps, "$what.speedMps")
    val h = expected["headingDeg"].numOrNull()
    if (h == null) assertNull(actual.headingDeg, "$what.headingDeg") else assertClose(h, actual.headingDeg ?: fail("$what.headingDeg null"), "$what.headingDeg")
}

private fun JsonElement.rawFix(): RawFix = RawFix(
    lat = this["lat"].num(),
    lng = this["lng"].num(),
    accuracy = this["accuracy"].num(),
    timestamp = this["timestamp"].jsonPrimitive.long,
    heading = this["heading"].numOrNull(),
    speed = this["speed"].numOrNull(),
)

class GpsTrackerGoldenTest {
    private val g: JsonElement = Golden.load("gps_tracker")

    private sealed interface Ev {
        data class Fix(val f: SmoothedFix) : Ev
        data class Status(val s: GpsStatus) : Ev
        data class Log(val e: Map<String, Any?>) : Ev
    }

    @Test
    fun scenarios_match_ts() {
        var steps = 0
        for (sc in g["scenarios"].jsonArray) {
            val name = sc["name"].jsonPrimitive.content
            var t = 0L
            val events = mutableListOf<Ev>()
            val src = FakeLocationSource()
            val tr = GpsTracker(
                onFix = { events.add(Ev.Fix(it)) },
                now = { t },
                onStatus = { events.add(Ev.Status(it)) },
                onLog = { events.add(Ev.Log(it)) },
                firstFixAccuracyM = 0.0, // bản web không có luật "mẫu đầu tiên hơi yếu"
            )
            val ops = sc["ops"].jsonArray
            val exp = sc["steps"].jsonArray
            ops.forEachIndexed { i, o ->
                val op = o["op"].jsonPrimitive.content
                val what = "$name#$i $op"
                o.jsonObject["t"]?.let { t = it.jsonPrimitive.long }
                var result: SmoothedFix? = null
                when (op) {
                    "start_real" -> {
                        tr.locationSource = if (o["geo"].jsonPrimitive.content == "true") src else null
                        tr.start_real()
                    }
                    "pos" -> src.send(o["fix"].rawFix())
                    "feed" -> result = tr.feed_raw(o["fix"].rawFix())
                    "error" -> src.fail(GpsErrorCode.entries.first { it.code == o["code"].jsonPrimitive.int })
                    "tick" -> tr.tick(t)
                    "start_mock" -> tr.start_mock(o["start"].latLng())
                    "mock_move_to" -> tr.mock_move_to(o["target"].latLng())
                    "mock_set_speed" -> tr.mock_set_speed(o["mps"].num())
                    "stop" -> tr.stop()
                    else -> fail("op lạ: $what")
                }
                val e = exp[i]
                assertFix(e["result"], result, "$what result")
                val ee = e["events"].jsonArray
                assertEquals(ee.size, events.size, "$what: số sự kiện TS=$ee Kotlin=$events")
                ee.forEachIndexed { k, x ->
                    val a = events[k]
                    val xo = x.jsonObject
                    when {
                        "fix" in xo -> assertFix(xo.getValue("fix"), (a as? Ev.Fix ?: fail("$what ev$k: $a")).f, "$what ev$k")
                        "status" in xo -> assertEquals(xo.getValue("status").jsonPrimitive.content, (a as? Ev.Status ?: fail("$what ev$k: $a")).s.id, "$what ev$k")
                        else -> {
                            val log = (a as? Ev.Log ?: fail("$what ev$k: $a")).e
                            val xl = xo.getValue("log") as JsonObject
                            assertEquals(xl.keys, log.keys, "$what ev$k log")
                            for ((key, v) in xl) {
                                when (val av = log[key]) {
                                    is String -> assertEquals(v.jsonPrimitive.content, av, "$what ev$k.$key")
                                    is Number -> assertClose(v.num(), av.toDouble(), "$what ev$k.$key")
                                    else -> fail("$what ev$k.$key: $av")
                                }
                            }
                        }
                    }
                }
                events.clear()
                assertEquals(e["status"].jsonPrimitive.content, tr.status().id, "$what status")
                assertEquals(e["rejected"].jsonPrimitive.int, tr.rejected(), "$what rejected")
                val ra = e["rawAccuracy"].numOrNull()
                if (ra == null) assertNull(tr.raw_accuracy(), "$what rawAccuracy") else assertClose(ra, tr.raw_accuracy() ?: fail("$what rawAccuracy null"), "$what rawAccuracy")
                assertFix(e["last"], tr.last(), "$what last")
                steps++
            }
        }
        assertTrue(steps > 1000)
    }
}
