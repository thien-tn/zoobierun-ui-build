package com.thientn.zombierun.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GeoGoldenTest {
    private val g: JsonElement = Golden.load("geo")

    @Test
    fun pairs_match_ts() {
        g["pairs"].jsonArray.forEachIndexed { i, c ->
            val p1 = c["p1"].latLng()
            val p2 = c["p2"].latLng()
            assertClose(c["haversine"].num(), haversine_distance(p1, p2), "pairs[$i].haversine")
            assertClose(c["bearing"].num(), bearing(p1, p2), "pairs[$i].bearing")
            assertClose(c["destination"].latLng(), destination_point(p1, c["brg"].num(), c["dist"].num()), "pairs[$i].destination")
            assertClose(c["move"].latLng(), move_toward(p1, p2, c["dist"].num()), "pairs[$i].move")
        }
    }

    @Test
    fun angles_match_ts() {
        g["angles"].jsonArray.forEachIndexed { i, c ->
            val a = c["a"].num()
            val b = c["b"].num()
            assertClose(c["norm"].num(), normalize_deg(a), "angles[$i].norm")
            assertClose(c["diff"].num(), angle_diff(a, b), "angles[$i].diff")
            assertEquals(c["dir"].jsonPrimitive.content, bearing_to_direction(a, b).id, "angles[$i].dir")
        }
    }

    @Test
    fun smoothing_chain_matches_ts() {
        var prev: SmoothedFix? = null
        g["smooth"].jsonArray.forEachIndexed { i, c ->
            val r = c["raw"]
            val raw = RawFix(
                lat = r["lat"].num(),
                lng = r["lng"].num(),
                accuracy = r["accuracy"].num(),
                timestamp = r["timestamp"].jsonPrimitive.long,
                heading = r["heading"].numOrNull(),
                speed = r["speed"].numOrNull(),
            )
            val out = smooth_position(raw, prev)
            val exp = c["out"]
            if (exp is JsonNull) {
                assertNull(out, "smooth[$i] TS loại mẫu nhưng Kotlin nhận")
            } else {
                assertNotNull(out, "smooth[$i] TS nhận mẫu nhưng Kotlin loại")
                assertClose(exp["lat"].num(), out.lat, "smooth[$i].lat")
                assertClose(exp["lng"].num(), out.lng, "smooth[$i].lng")
                assertClose(exp["accuracy"].num(), out.accuracy, "smooth[$i].accuracy")
                assertClose(exp["speedMps"].num(), out.speedMps, "smooth[$i].speedMps")
                val h = exp["headingDeg"].numOrNull()
                if (h == null) assertNull(out.headingDeg, "smooth[$i].headingDeg") else assertClose(h, out.headingDeg!!, "smooth[$i].headingDeg")
                prev = out
            }
        }
    }

    @Test
    fun compass_index_matches_ts_labels() {
        // geo.ts: Bắc, Đông Bắc, Đông, Đông Nam, Nam, Tây Nam, Tây, Tây Bắc
        assertEquals(0, compass_index(0.0))
        assertEquals(0, compass_index(22.4))
        assertEquals(1, compass_index(22.5))
        assertEquals(4, compass_index(180.0))
        assertEquals(7, compass_index(337.4))
        assertEquals(0, compass_index(337.5))
        assertEquals(6, compass_index(-90.0))
    }
}
