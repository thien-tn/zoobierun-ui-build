package com.thientn.zombierun.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.assertTrue
import kotlin.test.fail

/** Đọc đáp án vàng do scripts/export-golden.ts sinh từ code TS. */
object Golden {
    fun load(name: String): JsonObject {
        val text = Golden::class.java.getResource("/golden/$name.json")?.readText()
            ?: fail("Thiếu golden/$name.json: chạy `npx tsx scripts/export-golden.ts` ở thư mục gốc repo")
        return Json.parseToJsonElement(text).jsonObject
    }
}

/** Số trong JSON, kể cả "NaN"/"Infinity" do script mã hoá thành chuỗi. */
fun JsonElement.num(): Double {
    val p = jsonPrimitive
    return when (p.content) {
        "NaN" -> Double.NaN
        "Infinity" -> Double.POSITIVE_INFINITY
        "-Infinity" -> Double.NEGATIVE_INFINITY
        else -> p.content.toDouble()
    }
}

fun JsonElement.numOrNull(): Double? = if (this is JsonNull) null else num()

operator fun JsonElement.get(key: String): JsonElement = jsonObject[key] ?: JsonNull

fun JsonElement.latLng() = LatLng(this["lat"].num(), this["lng"].num())

/** So sánh số thực: JS và JVM có thể lệch ở bit cuối của sin/cos, nên cho phép sai số tương đối rất nhỏ. */
fun assertClose(expected: Double, actual: Double, what: String, tol: Double = 1e-9) {
    if (expected.isNaN() && actual.isNaN()) return
    val ok = expected == actual || abs(expected - actual) <= tol * max(1.0, max(abs(expected), abs(actual)))
    assertTrue(ok, "$what: TS=$expected, Kotlin=$actual")
}

fun assertClose(expected: LatLng, actual: LatLng, what: String) {
    assertClose(expected.lat, actual.lat, "$what.lat")
    assertClose(expected.lng, actual.lng, "$what.lng")
}
