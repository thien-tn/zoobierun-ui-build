package com.thientn.zombierun.ui

import android.graphics.Paint
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.SessionView
import com.thientn.zombierun.core.ThreatLevel
import com.thientn.zombierun.core.ZombieEngineConfig
import com.thientn.zombierun.core.ZombieKind
import com.thientn.zombierun.core.bearing
import com.thientn.zombierun.core.haversine_distance
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Màu theo loại zombie (KIND_COLOR của src/ui/radar.ts), dùng chung cho radar và bản đồ. */
internal fun kindColorHex(k: ZombieKind): String = when (k) {
    ZombieKind.WALKER -> "#7CFC6A"
    ZombieKind.RUNNER -> "#FF5A4E"
    ZombieKind.TANK -> "#C084FC"
}

internal fun kindColor(k: ZombieKind): Color = when (k) {
    ZombieKind.WALKER -> Color(0xFF7CFC6A)
    ZombieKind.RUNNER -> Color(0xFFFF5A4E)
    ZombieKind.TANK -> Color(0xFFC084FC)
}

/**
 * Radar tròn (port src/ui/radar.ts): người chạy ở tâm, hướng chạy luôn hướng lên trên; zombie theo hướng tương đối +
 * khoảng cách, thang căn bậc hai để vùng gần chiếm nhiều diện tích hơn. Zombie sắp xuất hiện: tam giác vàng nhấp nháy.
 */
@Composable
fun RadarView(v: SessionView, modifier: Modifier = Modifier, size: Dp = 156.dp) {
    // Nhấp nháy chỉ khi có zombie sắp xuất hiện hoặc zombie đang áp sát. Hoạt ảnh vô hạn vẽ lại Canvas ở 60 fps suốt
    // buổi chạy (ép cả cửa sổ cập nhật 60 fps trong khi bản đồ chỉ cần 30 fps): tốn pin khi không có gì cần báo.
    val alert = v.pending.isNotEmpty() || v.threat == ThreatLevel.APPROACH || v.threat == ThreatLevel.DANGER
    val blinkState = if (alert) {
        val blinkAnim = rememberInfiniteTransition(label = "radar")
        blinkAnim.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(300, easing = LinearEasing), RepeatMode.Reverse),
            label = "blink",
        )
    } else {
        null
    }
    val labelPaint = remember {
        Paint().apply {
            isAntiAlias = true
            color = android.graphics.Color.argb(140, 200, 255, 200)
            textAlign = Paint.Align.CENTER
        }
    }
    val zc = ZombieEngineConfig.zombie
    val maxD = zc.spawnMaxM
    // Khi nhấp nháy, Canvas vẽ lại mỗi khung hình (60 fps): không cấp phát trong lambda vẽ (Path dùng lại, chuỗi nhãn và
    // danh sách vòng tính một lần).
    val rings = remember { doubleArrayOf(zc.approachM, 200.0, maxD) }
    val approachLabel = remember { "${zc.approachM.toInt()}" }
    val maxLabel = remember { "${maxD.toInt()} m" }
    val path = remember { Path() }

    Canvas(modifier.size(size)) {
        val blink = blinkState?.value ?: 1f
        val px = 1.dp.toPx()
        val c = Offset(this.size.width / 2, this.size.height / 2)
        val r0 = this.size.minDimension / 2 - 6 * px
        fun rOf(d: Double): Float = r0 * sqrt(min(1.0, max(0.0, d) / maxD)).toFloat()

        // nền
        drawCircle(Color(0xD1080E0A), radius = r0 + 4 * px, center = c)
        // vùng nguy hiểm
        val danger = v.threat == ThreatLevel.DANGER
        drawCircle(Color(1f, 60 / 255f, 60 / 255f, if (danger) 0.28f else 0.12f), radius = rOf(zc.dangerM), center = c)
        // vòng khoảng cách
        val ring = Color(124 / 255f, 252 / 255f, 106 / 255f, 0.25f)
        val ringStroke = Stroke(width = px)
        for (d in rings) drawCircle(ring, radius = rOf(d), center = c, style = ringStroke)
        labelPaint.textSize = 9 * px
        drawContext.canvas.nativeCanvas.apply {
            drawText(approachLabel, c.x, c.y - rOf(zc.approachM) + 10 * px, labelPaint)
            drawText(maxLabel, c.x, c.y - rOf(maxD) + 10 * px, labelPaint)
        }

        val fix = v.fix
        if (fix != null) {
            val user = LatLng(fix.lat, fix.lng)
            val heading = fix.headingDeg ?: 0.0
            fun pos(p: LatLng, d: Double): Offset {
                val rel = (bearing(user, p) - heading) * PI / 180
                val r = rOf(d)
                return Offset(c.x + r * sin(rel).toFloat(), c.y - r * cos(rel).toFloat())
            }
            // sắp xuất hiện
            val warn = Color(1f, 200 / 255f, 0f, blink)
            val warnStroke = Stroke(width = 2 * px)
            for (p in v.pending) {
                val q = pos(p.pos, haversine_distance(user, p.pos))
                val s = 6 * px
                path.reset()
                path.moveTo(q.x, q.y - s)
                path.lineTo(q.x + s, q.y + s * 0.8f)
                path.lineTo(q.x - s, q.y + s * 0.8f)
                path.close()
                drawPath(path, warn, style = warnStroke)
            }
            // zombie
            for (z in v.zombies) {
                val d = haversine_distance(user, z.pos)
                val q = pos(z.pos, d)
                val out = d > maxD
                val col = kindColor(z.kind)
                val alpha = if (out) 0.5f else 1f
                drawCircle(col, radius = (if (z.kind == ZombieKind.TANK) 6f else 4.5f) * px, center = q, alpha = alpha)
                if (v.nearest?.id == z.id) {
                    drawCircle(col, radius = (8 + 3 * blink) * px, center = q, style = Stroke(width = 1.5f * px), alpha = alpha)
                }
            }
        }
        // người chạy: mũi tên hướng lên
        path.reset()
        path.moveTo(c.x, c.y - 8 * px)
        path.lineTo(c.x + 6 * px, c.y + 6 * px)
        path.lineTo(c.x, c.y + 3 * px)
        path.lineTo(c.x - 6 * px, c.y + 6 * px)
        path.close()
        drawPath(path, Color(0xFF4FC3FF))
    }
}
