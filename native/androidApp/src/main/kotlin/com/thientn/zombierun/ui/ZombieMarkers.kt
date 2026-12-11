package com.thientn.zombierun.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.thientn.zombierun.core.ZombieKind
import org.maplibre.android.maps.Style

/**
 * Biểu tượng zombie trên bản đồ, giống `.zmk` của PWA (src/style.css): emoji 🧟 trong hình tròn tối rgba(8,11,14,.88),
 * viền 2 dp màu theo loại + quầng sáng. Walker = accent, runner = đỏ, tank = tím (to hơn: icon-size theo loại).
 * Thêm hai biến thể trạng thái: đóng băng (viền xanh băng, phủ lớp băng) và bị mồi nhử (xám, mờ).
 *
 * Mỗi ảnh vẽ MỘT lần bằng Canvas (phần mềm) rồi style.addImage; MapLibre giữ trên GPU, cập nhật vị trí chỉ đổi GeoJSON.
 * Vẽ ở cỡ tank (44 dp) + lề cho quầng sáng; walker/runner thu nhỏ bằng icon-size [ZOMBIE_SMALL_SCALE].
 * Bitmap.createBitmap mang mật độ màn hình nên MapLibre hiển thị đúng kích thước dp.
 */
internal object ZombieMarkers {
    const val IMG_WALKER = "zr-z-walker"
    const val IMG_RUNNER = "zr-z-runner"
    const val IMG_TANK = "zr-z-tank"
    const val IMG_FROZEN = "zr-z-frozen"
    const val IMG_DECOY = "zr-z-decoy"

    /** Đường kính hình tròn ở icon-size 1 (tank, 44 dp như PWA); walker/runner 36 dp. */
    private const val CIRCLE_DP = 44f
    private const val GLOW_DP = 8f
    const val ZOMBIE_SMALL_SCALE = 36f / 44f

    private val BG = 0xE0080B0E.toInt() // rgba(8,11,14,.88)
    private val ACCENT = 0xFFBCFF36.toInt()
    private val RUNNER = 0xFFFF6068.toInt()
    private val TANK = 0xFFC084FC.toInt()
    private val ICE = 0xFF7DD3FC.toInt()
    private val DECOY_GREY = 0xFF8A949C.toInt()
    private val WARNING = 0xFFFFC45B.toInt()

    fun imageFor(kind: ZombieKind, frozen: Boolean, decoy: Boolean): String = when {
        frozen -> IMG_FROZEN
        decoy -> IMG_DECOY
        else -> when (kind) {
            ZombieKind.WALKER -> IMG_WALKER
            ZombieKind.RUNNER -> IMG_RUNNER
            ZombieKind.TANK -> IMG_TANK
        }
    }

    fun baseScale(kind: ZombieKind): Double = if (kind == ZombieKind.TANK) 1.0 else ZOMBIE_SMALL_SCALE.toDouble()

    /** Vẽ (một lần cho mỗi tiến trình) và thêm 5 ảnh zombie vào [style]. */
    fun addTo(style: Style, density: Float, cache: MutableMap<String, Bitmap>) {
        fun put(name: String, make: () -> Bitmap) {
            style.addImage(name, cache.getOrPut(name, make))
        }
        put(IMG_WALKER) { zombieBitmap(density, ACCENT, ice = false, faded = false) }
        put(IMG_RUNNER) { zombieBitmap(density, RUNNER, ice = false, faded = false) }
        put(IMG_TANK) { zombieBitmap(density, TANK, ice = false, faded = false) }
        put(IMG_FROZEN) { zombieBitmap(density, ICE, ice = true, faded = false) }
        put(IMG_DECOY) { zombieBitmap(density, DECOY_GREY, ice = false, faded = true) }
    }

    private fun zombieBitmap(density: Float, ring: Int, ice: Boolean, faded: Boolean): Bitmap {
        val d = density
        val px = ((CIRCLE_DP + 2 * GLOW_DP) * d).toInt().coerceAtLeast(24)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = px / 2f
        val r = CIRCLE_DP / 2f * d
        // Nền tối + quầng sáng màu viền (box-shadow 0 0 12px của PWA). Shadow layer chạy trên Canvas phần mềm.
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = BG
            if (!faded) setShadowLayer(GLOW_DP * 0.8f * d, 0f, 0f, (ring and 0x00FFFFFF) or 0x99000000.toInt())
        }
        c.drawCircle(cx, cx, r - d, fill)
        // Emoji 🧟 (Noto Color Emoji của hệ thống); mờ đi khi bị mồi nhử.
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 26f * d
            typeface = Typeface.DEFAULT
            if (faded) alpha = 140
        }
        val fm = text.fontMetrics
        c.drawText("🧟", cx, cx - (fm.ascent + fm.descent) / 2f, text)
        if (ice) {
            // Lớp băng mờ phủ lên + bông tuyết nhỏ ở góc.
            val frost = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = 0x557DD3FC
            }
            c.drawCircle(cx, cx, r - 2 * d, frost)
            val flake = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = 13f * d
                color = ICE
            }
            c.drawText("❄", cx + r * 0.62f, cx - r * 0.42f, flake)
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * d // 2 px CSS trên cỡ 36 → ~2.4 dp ở cỡ 44 rồi thu nhỏ
            color = ring
            if (faded) alpha = 170
        }
        c.drawCircle(cx, cx, r - 1.2f * d, stroke)
        if (faded) {
            // Dấu "?" nhỏ: zombie đang đuổi theo mồi nhử, không phải bạn.
            val q = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = 14f * d
                typeface = Typeface.DEFAULT_BOLD
                color = 0xFFF5F8FA.toInt()
            }
            c.drawText("?", cx + r * 0.62f, cx - r * 0.38f, q)
        }
        return bmp
    }

    /**
     * Điểm sắp xuất hiện (`.pmk` của PWA): vòng cảnh báo vàng 44 dp, nền vàng 15 %, số giây đếm ngược ở giữa.
     * Vẽ số vào ảnh (không dùng text-field của SymbolLayer) để không phụ thuộc glyph của style (style dự phòng
     * offline không có glyph). Mỗi số giây một ảnh, tạo lười, cache theo tiến trình.
     */
    fun pendingImage(style: Style, density: Float, seconds: Int, cache: MutableMap<String, Bitmap>, added: MutableSet<String>): String {
        val n = seconds.coerceIn(0, 99)
        val name = "zr-p-$n"
        if (name !in added) {
            style.addImage(name, cache.getOrPut(name) { pendingBitmap(density, n) })
            added += name
        }
        return name
    }

    private fun pendingBitmap(density: Float, n: Int): Bitmap {
        val d = density
        val px = (48f * d).toInt().coerceAtLeast(16)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = px / 2f
        val r = 22f * d
        c.drawCircle(cx, cx, r - 1.5f * d, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFC45B })
        c.drawCircle(
            cx, cx, r - 1.5f * d,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3f * d
                color = WARNING
            },
        )
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 17f * d
            typeface = Typeface.DEFAULT_BOLD
            color = WARNING
        }
        val fm = text.fontMetrics
        c.drawText(n.toString(), cx, cx - (fm.ascent + fm.descent) / 2f, text)
        return bmp
    }
}
