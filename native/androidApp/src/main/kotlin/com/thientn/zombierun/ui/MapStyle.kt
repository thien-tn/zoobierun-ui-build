package com.thientn.zombierun.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.Log
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.i18n.AppStr
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.types.Formatted

/**
 * Nguồn bản đồ chọn trong Cài đặt (prefs.mapSource, cùng id với MAP_SOURCES của src/config.ts).
 * "auto" / id lạ → OpenFreeMap sáng (Liberty), bản đồ chính của app. Chỉ dùng style vector không cần key.
 */
enum class MapSourceOpt(val id: String, val url: String, val label: AppStr) {
    OFM_LIBERTY("ofm_liberty", "https://tiles.openfreemap.org/styles/liberty", AppStr.MAP_OFM_LIBERTY),
    OFM_DARK("ofm_dark", "https://tiles.openfreemap.org/styles/dark", AppStr.MAP_OFM_DARK),
    CARTO_DARK("carto_dark", "https://basemaps.cartocdn.com/gl/dark-matter-gl-style/style.json", AppStr.MAP_CARTO_DARK),
    ;

    companion object {
        fun of(id: String?): MapSourceOpt = entries.firstOrNull { it.id == id } ?: OFM_LIBERTY
    }
}

private const val TAG = "MapStyle"

/** Nhãn có dùng tên địa danh (name, name_en, name:latin...)? Nhãn khác (số nhà, biển số đường "ref") giữ nguyên. */
private val NAME_FIELD = Regex("""\bname""")

/** Biểu thức tên theo ngôn ngữ: coalesce(name:<lang>, name); tiếng Anh thêm name_en (schema OpenMapTiles/CARTO). */
private fun nameExpression(lang: Lang): Expression = when (lang) {
    Lang.EN -> Expression.coalesce(Expression.get("name:en"), Expression.get("name_en"), Expression.get("name"))
    else -> Expression.coalesce(Expression.get("name:${lang.id}"), Expression.get("name"))
}

/**
 * Đổi text-field của mọi symbol layer hiển thị tên (trừ layer của app, id "zr-...") thành tên theo ngôn ngữ app.
 * Gọi sau khi style tải xong và mỗi khi đổi ngôn ngữ (biểu thức mới vẫn chứa "name" nên gọi lại được).
 */
internal fun localizeLabels(style: Style, lang: Lang) {
    val expr = nameExpression(lang)
    var n = 0
    for (layer in style.layers) {
        if (layer !is SymbolLayer || layer.id.startsWith("zr-")) continue
        try {
            val tf = layer.textField
            if (tf.isNull()) continue
            val desc = if (tf.isExpression()) {
                tf.getExpression()?.toString()
            } else {
                val v: Any? = tf.getValue()
                (v as? Formatted)?.formattedSections?.joinToString(" ") { it.text } ?: v?.toString()
            }
            if (desc == null || !NAME_FIELD.containsMatchIn(desc)) continue
            layer.setProperties(PropertyFactory.textField(expr))
            n++
        } catch (e: Exception) {
            Log.w(TAG, "Không đổi được nhãn của layer ${layer.id}", e)
        }
    }
    Log.d(TAG, "Đổi nhãn sang ${lang.id}: $n layer")
}

/**
 * Mũi tên hướng chạy của người chạy: ảnh vuông 56 dp, đỉnh tam giác ở mép trên (nằm ngoài chấm vị trí ở tâm), xoay
 * quanh tâm bằng icon-rotate. Bitmap mang mật độ màn hình nên MapLibre hiển thị đúng kích thước dp.
 */
internal fun userArrowBitmap(density: Float, accent: Int): Bitmap {
    val sizeDp = 56f
    val px = (sizeDp * density).toInt().coerceAtLeast(16)
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val d = density
    val cx = px / 2f
    val path = Path().apply {
        moveTo(cx, 1f * d) // đỉnh
        lineTo(cx + 8f * d, 15f * d)
        lineTo(cx, 12f * d)
        lineTo(cx - 8f * d, 15f * d)
        close()
    }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = accent
    }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * d
        strokeJoin = Paint.Join.ROUND
        color = 0xFF080B0E.toInt()
    }
    c.drawPath(path, fill)
    c.drawPath(path, stroke)
    return bmp
}
