// Đổi số ra chữ và làm tròn đúng như JavaScript (String(x), x.toFixed(d), Math.round).
// Cần thiết vì clip giọng đọc được khớp theo văn bản: "4.5" và "4.50" là hai câu khác nhau.
package com.thientn.zombierun.core

import kotlin.math.abs
import kotlin.math.floor

/** Math.round của JS: làm tròn nửa lên (về +∞), giữ -0 như JS. */
fun js_round(x: Double): Double {
    if (x.isNaN() || x.isInfinite()) return x
    val f = floor(x)
    val r = if (x - f >= 0.5) f + 1 else f
    return if (r == 0.0 && (x < 0 || (x == 0.0 && 1.0 / x < 0))) -0.0 else r
}

/** String(x) của JS (Number::toString): chữ số ngắn nhất đọc lại được đúng x, định dạng theo quy tắc ECMAScript. */
fun js_string(x: Double): String {
    if (x.isNaN()) return "NaN"
    if (x == 0.0) return "0"
    if (x.isInfinite()) return if (x > 0) "Infinity" else "-Infinity"
    if (x < 0) return "-" + js_string(-x)
    val (digits, n) = shortest_digits(x)
    val k = digits.length
    return when {
        n in k..21 -> digits + "0".repeat(n - k)
        n in 1..21 -> digits.substring(0, n) + "." + digits.substring(n)
        n in -5..0 -> "0." + "0".repeat(-n) + digits
        else -> {
            val e = n - 1
            val sign = if (e >= 0) "+" else "-"
            val m = if (k == 1) digits else digits[0] + "." + digits.substring(1)
            m + "e" + sign + abs(e)
        }
    }
}

/** x > 0 hữu hạn → (chữ số s, n) với x = 0.s × 10^n, s ngắn nhất (không có số 0 ở đầu/cuối). */
private fun shortest_digits(x: Double): Pair<String, Int> {
    val str = x.toString()
    val ePos = str.indexOfFirst { it == 'E' || it == 'e' }
    val mant = if (ePos >= 0) str.substring(0, ePos) else str
    val exp = if (ePos >= 0) str.substring(ePos + 1).removePrefix("+").toInt() else 0
    val dot = mant.indexOf('.')
    val intPart = if (dot >= 0) mant.substring(0, dot) else mant
    val frac = if (dot >= 0) mant.substring(dot + 1) else ""
    var digits = intPart + frac
    var n = intPart.length + exp
    while (digits.length > 1 && digits[0] == '0') {
        digits = digits.substring(1)
        n--
    }
    digits = digits.trimEnd('0').ifEmpty { "0" }
    // Double.toString của JVM cũ / Android có thể dư chữ số: thử rút gọn.
    for (len in 1 until digits.length) {
        val head = digits.substring(0, len)
        // Cả hai cùng đọc lại được thì JS lấy số gần x hơn: làm tròn theo chữ số kế tiếp.
        val up = increment_digits(head)
        for (cand in if (digits[len] >= '5') listOf(up, head) else listOf(head, up)) {
            var c = cand
            var cn = n
            if (c.length > len) cn++ // 99 -> 100
            if ("0.${c}e$cn".toDouble() == x) {
                c = c.trimEnd('0').ifEmpty { "0" }
                return c to cn
            }
        }
    }
    return digits to n
}

private fun increment_digits(s: String): String {
    val a = s.toCharArray()
    var i = a.size - 1
    while (i >= 0) {
        if (a[i] == '9') {
            a[i] = '0'
            i--
        } else {
            a[i] = a[i] + 1
            return a.concatToString()
        }
    }
    return "1" + a.concatToString()
}

/** x.toFixed(digits) của JS (0 ≤ digits ≤ 3): dùng giá trị thập phân chính xác của x, hai số gần bằng nhau thì lấy số lớn. */
fun js_to_fixed(x: Double, digits: Int): String {
    require(digits in 0..3)
    if (x.isNaN()) return "NaN"
    if (abs(x) >= 1e21) return js_string(x)
    val neg = x < 0
    val a = abs(x)
    val bits = a.toRawBits()
    val expBits = ((bits ushr 52) and 0x7ffL).toInt()
    var mant = bits and 0xfffffffffffffL
    val e: Int
    if (expBits == 0) {
        e = -1074
    } else {
        mant = mant or (1L shl 52)
        e = expBits - 1075
    }
    var pow10 = 1L
    repeat(digits) { pow10 *= 10 }
    val intDigits: String // a × 10^digits đã làm tròn, dạng chữ số thập phân
    if (e >= 0) {
        intDigits = dec_shift(mant, e) + "0".repeat(digits)
    } else {
        val k = -e
        val nn = mant * pow10 // < 2^63
        val q = if (k >= 63) 0L else nn shr k
        val r = if (k >= 63) nn else nn - (q shl k)
        val up = k - 1 <= 62 && r >= (1L shl (k - 1))
        intDigits = (if (up) q + 1 else q).toString()
    }
    val padded = intDigits.padStart(digits + 1, '0')
    val body = if (digits == 0) padded else padded.substring(0, padded.length - digits) + "." + padded.substring(padded.length - digits)
    return if (neg) "-$body" else body
}

/** Chữ số thập phân của m × 2^e (số nguyên lớn, có thể vượt Long). */
private fun dec_shift(m: Long, e: Int): String {
    var d = m.toString().map { it - '0' }.reversed().toIntArray()
    repeat(e) {
        val out = IntArray(d.size + 1)
        var carry = 0
        for (i in d.indices) {
            val v = d[i] * 2 + carry
            out[i] = v % 10
            carry = v / 10
        }
        out[d.size] = carry
        d = if (carry == 0) out.copyOf(d.size) else out
    }
    return d.reversed().joinToString("")
}
