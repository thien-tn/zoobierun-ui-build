// Bộ thành phần giao diện kiểu mới của đồng hồ (cùng phong cách app điện thoại, 12/2026): chữ Be Vietnam Pro, nút tròn
// biểu tượng, nút viên thuốc, thẻ nền surface + viền mảnh. Biểu tượng vẽ bằng Canvas (không thêm thư viện icon). Màu lấy
// từ bảng màu đang chọn (Theme.kt). Nút tự dựng bằng Box + clickable để chữ luôn dùng đúng phông của app.
package com.thientn.zombierun.wear.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Text
import com.thientn.zombierun.R

// Phông của bản thiết kế mới: Be Vietnam Pro (SIL OFL 1.1, đóng gói trong res/font). Chữ Nhật không có trong phông nên
// hệ thống tự dùng phông dự phòng.
val AppFont = FontFamily(
    Font(R.font.be_vietnam_pro_regular, FontWeight.Normal),
    Font(R.font.be_vietnam_pro_medium, FontWeight.Medium),
    Font(R.font.be_vietnam_pro_bold, FontWeight.Bold),
    Font(R.font.be_vietnam_pro_extrabold, FontWeight.ExtraBold),
)

internal val CardShape = RoundedCornerShape(16.dp)
internal val PillShape = RoundedCornerShape(50)

/** Chữ của app: luôn Be Vietnam Pro, giãn chữ 0. */
@Composable
internal fun Label(
    text: String,
    color: Color,
    size: TextUnit,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
    align: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    val style = TextStyle(
        color = color,
        fontSize = size,
        fontWeight = weight,
        fontFamily = AppFont,
        letterSpacing = 0.sp,
    )
    if (align != null) {
        Text(text, modifier = modifier, textAlign = align, maxLines = maxLines, overflow = TextOverflow.Ellipsis, style = style)
    } else {
        Text(text, modifier = modifier, maxLines = maxLines, overflow = TextOverflow.Ellipsis, style = style)
    }
}

/** Loại biểu tượng vẽ tay; nét theo màu truyền vào. */
internal enum class Glyph { PLAY, PAUSE, FLAG, CLOSE, CHECK, BOLT, HEART, PHONE, WATCH, SPEAKER, CLOCK, PIN }

@Composable
internal fun GlyphIcon(glyph: Glyph, color: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size).clearAndSetSemantics { }) { drawGlyph(glyph, color) }
}

private fun DrawScope.drawGlyph(glyph: Glyph, color: Color) {
    val w = size.minDimension
    val sw = w * 0.12f
    val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun p(x: Float, y: Float) = Offset(w * x, w * y)
    when (glyph) {
        Glyph.PLAY -> {
            val path = Path().apply {
                moveTo(w * 0.3f, w * 0.16f)
                lineTo(w * 0.84f, w * 0.5f)
                lineTo(w * 0.3f, w * 0.84f)
                close()
            }
            drawPath(path, color)
        }
        Glyph.PAUSE -> {
            val bar = Size(w * 0.18f, w * 0.62f)
            val r = CornerRadius(w * 0.05f, w * 0.05f)
            drawRoundRect(color, topLeft = p(0.24f, 0.19f), size = bar, cornerRadius = r)
            drawRoundRect(color, topLeft = p(0.58f, 0.19f), size = bar, cornerRadius = r)
        }
        Glyph.FLAG -> {
            drawLine(color, p(0.26f, 0.14f), p(0.26f, 0.88f), sw, StrokeCap.Round)
            val path = Path().apply {
                moveTo(w * 0.26f, w * 0.16f)
                lineTo(w * 0.82f, w * 0.26f)
                lineTo(w * 0.66f, w * 0.4f)
                lineTo(w * 0.82f, w * 0.56f)
                lineTo(w * 0.26f, w * 0.56f)
                close()
            }
            drawPath(path, color)
        }
        Glyph.CLOSE -> {
            drawLine(color, p(0.24f, 0.24f), p(0.76f, 0.76f), sw, StrokeCap.Round)
            drawLine(color, p(0.76f, 0.24f), p(0.24f, 0.76f), sw, StrokeCap.Round)
        }
        Glyph.CHECK -> {
            drawLine(color, p(0.2f, 0.54f), p(0.42f, 0.74f), sw, StrokeCap.Round)
            drawLine(color, p(0.42f, 0.74f), p(0.8f, 0.28f), sw, StrokeCap.Round)
        }
        Glyph.BOLT -> {
            val path = Path().apply {
                moveTo(w * 0.58f, w * 0.06f)
                lineTo(w * 0.2f, w * 0.56f)
                lineTo(w * 0.46f, w * 0.56f)
                lineTo(w * 0.4f, w * 0.94f)
                lineTo(w * 0.8f, w * 0.42f)
                lineTo(w * 0.54f, w * 0.42f)
                close()
            }
            drawPath(path, color)
        }
        Glyph.HEART -> {
            // Hai hình tròn + tam giác đáy.
            drawCircle(color, radius = w * 0.21f, center = p(0.31f, 0.36f))
            drawCircle(color, radius = w * 0.21f, center = p(0.69f, 0.36f))
            val path = Path().apply {
                moveTo(w * 0.115f, w * 0.44f)
                lineTo(w * 0.885f, w * 0.44f)
                lineTo(w * 0.5f, w * 0.88f)
                close()
            }
            drawPath(path, color)
        }
        Glyph.PHONE -> {
            drawRoundRect(
                color,
                topLeft = p(0.29f, 0.1f),
                size = Size(w * 0.42f, w * 0.8f),
                cornerRadius = CornerRadius(w * 0.09f, w * 0.09f),
                style = stroke,
            )
            drawLine(color, p(0.44f, 0.74f), p(0.56f, 0.74f), sw * 0.8f, StrokeCap.Round)
        }
        Glyph.WATCH -> {
            // Dây trên / dưới + mặt tròn.
            drawLine(color, p(0.4f, 0.08f), p(0.6f, 0.08f), sw, StrokeCap.Round)
            drawLine(color, p(0.4f, 0.92f), p(0.6f, 0.92f), sw, StrokeCap.Round)
            drawCircle(color, radius = w * 0.29f, center = p(0.5f, 0.5f), style = stroke)
            drawLine(color, p(0.5f, 0.5f), p(0.5f, 0.36f), sw * 0.8f, StrokeCap.Round)
            drawLine(color, p(0.5f, 0.5f), p(0.6f, 0.56f), sw * 0.8f, StrokeCap.Round)
        }
        Glyph.SPEAKER -> {
            val path = Path().apply {
                moveTo(w * 0.12f, w * 0.4f)
                lineTo(w * 0.28f, w * 0.4f)
                lineTo(w * 0.48f, w * 0.22f)
                lineTo(w * 0.48f, w * 0.78f)
                lineTo(w * 0.28f, w * 0.6f)
                lineTo(w * 0.12f, w * 0.6f)
                close()
            }
            drawPath(path, color)
            drawArc(color, -45f, 90f, false, topLeft = p(0.36f, 0.32f), size = Size(w * 0.36f, w * 0.36f), style = stroke)
            drawArc(color, -45f, 90f, false, topLeft = p(0.26f, 0.18f), size = Size(w * 0.64f, w * 0.64f), style = stroke)
        }
        Glyph.CLOCK -> {
            drawCircle(color, radius = w * 0.36f, center = p(0.5f, 0.5f), style = stroke)
            drawLine(color, p(0.5f, 0.5f), p(0.5f, 0.3f), sw, StrokeCap.Round)
            drawLine(color, p(0.5f, 0.5f), p(0.64f, 0.6f), sw, StrokeCap.Round)
        }
        Glyph.PIN -> {
            // Ghim vị trí (GPS): vòng tròn + mũi nhọn.
            drawCircle(color, radius = w * 0.26f, center = p(0.5f, 0.38f), style = stroke)
            drawLine(color, p(0.31f, 0.56f), p(0.5f, 0.9f), sw, StrokeCap.Round)
            drawLine(color, p(0.69f, 0.56f), p(0.5f, 0.9f), sw, StrokeCap.Round)
            drawCircle(color, radius = w * 0.07f, center = p(0.5f, 0.38f))
        }
    }
}

/** Kiểu nút tròn: nền accent, nền đỏ nguy hiểm, hoặc nền surface có viền. */
internal enum class RoundStyle { ACCENT, DANGER, OUTLINE }

/**
 * Nút tròn chỉ có biểu tượng; TalkBack đọc [label]. [caption] = true: thêm dòng chữ nhỏ dưới nút (các nút dễ nhầm như
 * Tạm dừng / Kết thúc).
 */
@Composable
internal fun RoundIconButton(
    glyph: Glyph,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: RoundStyle = RoundStyle.ACCENT,
    size: Dp = 52.dp,
    caption: Boolean = false,
) {
    val (bg, fg) = when (style) {
        RoundStyle.ACCENT -> Accent to OnSignal
        RoundStyle.DANGER -> Danger to OnSignal
        RoundStyle.OUTLINE -> SurfaceBg to TextMain
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(bg, CircleShape)
                .then(if (style == RoundStyle.OUTLINE) Modifier.border(1.dp, Outline, CircleShape) else Modifier)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(glyph, fg, size * 0.46f)
        }
        if (caption) {
            Spacer(Modifier.height(3.dp))
            Label(label, Muted, 11.sp, weight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/** Nút viên thuốc có chữ: [filled] = nền [color] (chữ tối), không thì nền surface + viền [color]. */
@Composable
internal fun CapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    color: Color = Accent,
    glyph: Glyph? = null,
    height: Dp = 40.dp,
    fontSize: TextUnit = 14.sp,
    weight: FontWeight = FontWeight.Bold,
) {
    val fg = if (filled) OnSignal else if (color == Accent) TextMain else color
    Row(
        modifier
            .height(height)
            .clip(PillShape)
            .background(if (filled) color else SurfaceBg, PillShape)
            .then(if (filled) Modifier else Modifier.border(1.dp, if (color == Accent) Outline else color, PillShape))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) {
            GlyphIcon(glyph, fg, 14.dp)
            Spacer(Modifier.width(5.dp))
        }
        Label(text, fg, fontSize, weight = weight, align = TextAlign.Center, maxLines = 1)
    }
}

/** Huy hiệu tròn nhỏ có biểu tượng (kết quả phiên, tiêu đề thẻ). */
@Composable
internal fun Badge(glyph: Glyph, bg: Color, fg: Color, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).background(bg, CircleShape), contentAlignment = Alignment.Center) {
        GlyphIcon(glyph, fg, size * 0.56f)
    }
}

/** Nền thẻ: surface + viền 1 dp. */
internal fun Modifier.card(shape: androidx.compose.ui.graphics.Shape = CardShape): Modifier =
    this.background(SurfaceBg, shape).border(1.dp, Outline, shape)

/** Làm mờ nội dung khi tắt. */
internal fun Modifier.dimmed(off: Boolean): Modifier = if (off) graphicsLayer { alpha = 0.45f } else this
