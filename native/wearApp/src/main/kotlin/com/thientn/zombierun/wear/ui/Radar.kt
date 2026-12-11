// Radar tròn toàn màn hình: vòng mức nguy hiểm ở mép, vòng 50/100/250 m, chấm zombie theo loại (gần nhất to hơn).
// Hướng lên = phía trước người chạy nếu WatchState.hd, không thì hướng Bắc (có vạch "N").
// Vật phẩm Đóng băng (WatchState.fz > 0): mọi chấm zombie nhuốm xanh băng + viền băng.
package com.thientn.zombierun.wear.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thientn.zombierun.core.WATCH_RADAR_RANGE_M
import com.thientn.zombierun.core.WatchBlip
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private val RING_DISTANCES_M = intArrayOf(50, 100, 250)
private val RadarDisc = Color(0xFF0C1216)
private val RingColor: Color get() = Outline.copy(alpha = 0.6f)

/** Xanh băng của vật phẩm Đóng băng. */
val Icy = Color(0xFF8BE3FF)
private const val ICY_MIX = 0.7f

/**
 * Tỉ lệ căn bậc hai: 50 m ở ~45 % bán kính, 100 m ở ~63 %, 250 m ở mép. Tuyến tính thì vùng nguy hiểm (< 50 m)
 * chỉ chiếm 1/5 bán kính, quá nhỏ trên màn hình đồng hồ.
 */
fun radarScale(distanceM: Int): Float =
    sqrt(distanceM.coerceIn(0, WATCH_RADAR_RANGE_M.toInt()) / WATCH_RADAR_RANGE_M.toFloat())

@Composable
fun RadarDial(
    threat: String,
    blips: List<WatchBlip>,
    headingUp: Boolean,
    modifier: Modifier = Modifier,
    frozen: Boolean = false,
) {
    val measurer = rememberTextMeasurer()
    val north = remember(measurer) {
        measurer.measure("N", TextStyle(color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold))
    }
    val ringColor = threatColor(threat)
    Canvas(modifier) {
        val c = center
        val outer = size.minDimension / 2f
        val ringW = 6.dp.toPx()
        // Vòng mức nguy hiểm sát mép (màn hình tròn: không bị cắt góc).
        drawCircle(ringColor, radius = outer - ringW / 2f, center = c, style = Stroke(width = ringW))
        val r = outer - ringW - 4.dp.toPx()
        drawCircle(RadarDisc, radius = r, center = c)
        val thin = Stroke(width = 1.dp.toPx())
        for (m in RING_DISTANCES_M) drawCircle(RingColor, radius = r * radarScale(m), center = c, style = thin)

        if (headingUp) {
            // Tam giác nhỏ ở đỉnh: "phía trước".
            val h = 7.dp.toPx()
            val w = 5.dp.toPx()
            val top = c.y - r + 2.dp.toPx()
            val tri = Path().apply {
                moveTo(c.x, top)
                lineTo(c.x - w, top + h)
                lineTo(c.x + w, top + h)
                close()
            }
            drawPath(tri, Accent)
        } else {
            drawLine(Muted, Offset(c.x, c.y - r), Offset(c.x, c.y - r + 5.dp.toPx()), strokeWidth = 2.dp.toPx())
            drawText(north, topLeft = Offset(c.x - north.size.width / 2f, c.y - r + 6.dp.toPx()))
        }

        // Zombie: danh sách gần nhất trước → vẽ ngược để chấm gần nhất nằm trên cùng.
        val small = 3.5.dp.toPx()
        val big = 6.dp.toPx()
        val outline = Stroke(width = 1.5.dp.toPx())
        for (i in blips.indices.reversed()) {
            val z = blips[i]
            val rr = r * radarScale(z.d)
            val a = Math.toRadians(z.b.toDouble())
            val p = Offset(c.x + rr * sin(a).toFloat(), c.y - rr * cos(a).toFloat())
            val color = if (frozen) lerp(kindColor(z.k), Icy, ICY_MIX) else kindColor(z.k)
            if (i == 0) {
                drawCircle(color, radius = big, center = p)
                drawCircle(if (frozen) Icy else Color.White, radius = big, center = p, style = outline)
            } else {
                drawCircle(color, radius = small, center = p)
                if (frozen) drawCircle(Icy, radius = small + 1.dp.toPx(), center = p, style = thin)
            }
        }
        // Người chạy ở tâm.
        drawCircle(Accent, radius = 3.dp.toPx(), center = c)
    }
}
