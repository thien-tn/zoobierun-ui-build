package com.thientn.zombierun.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.text
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Bộ thành phần giao diện kiểu mới (thiết kế "thẻ lớn vuốt ngang", 12/2026): thẻ bo tròn có viền mảnh, nút tròn biểu
// tượng, đầu màn có mũi tên quay lại. Biểu tượng vẽ bằng Canvas (không thêm thư viện icon). Màu lấy từ bảng màu đang
// chọn (Theme.kt) nên đổi theo "Màu giao diện".

internal val CardShape = RoundedCornerShape(20.dp)

/** Khoảng thở thêm phía trên, dưới vùng an toàn, cho các màn thường (đầu trang không dính sát thanh trạng thái). */
internal val ScreenTopGap = 20.dp

/**
 * Vùng an toàn của mọi màn hình: thanh trạng thái, thanh điều hướng, tai thỏ / camera đục lỗ (kể cả khi máy báo vùng
 * khuyết lớn hơn thanh trạng thái) và bàn phím, cộng thêm [extraTop] để nội dung không dính sát mép trên. Máy không báo
 * vùng khuyết nào (0 dp) vẫn có tối thiểu 24 dp phía trên.
 */
internal fun Modifier.screenSafeArea(extraTop: Dp = ScreenTopGap): Modifier = composed {
    val density = LocalDensity.current
    val safe = WindowInsets.safeDrawing
    val top = with(density) { safe.getTop(this).toDp() }.coerceAtLeast(24.dp)
    this
        .windowInsetsPadding(safe.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
        .padding(top = top + extraTop)
}

/** Loại biểu tượng vẽ tay; nét theo màu truyền vào. */
internal enum class Glyph { BACK, HISTORY, GEAR, BOLT, CHEVRON, CHECK, PAUSE, PLAY, FLAG, CLOSE, SPEAKER, MIC, RADAR, VIBRATE, BOOK, USER }

@Composable
internal fun GlyphIcon(glyph: Glyph, color: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size).clearAndSetSemantics { }) { drawGlyph(glyph, color) }
}

private fun DrawScope.drawGlyph(glyph: Glyph, color: Color) {
    val w = size.minDimension
    val sw = w * 0.11f
    val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun p(x: Float, y: Float) = Offset(w * x, w * y)
    when (glyph) {
        Glyph.BACK -> {
            drawLine(color, p(0.82f, 0.5f), p(0.2f, 0.5f), sw, StrokeCap.Round)
            drawLine(color, p(0.2f, 0.5f), p(0.46f, 0.24f), sw, StrokeCap.Round)
            drawLine(color, p(0.2f, 0.5f), p(0.46f, 0.76f), sw, StrokeCap.Round)
        }
        Glyph.CHEVRON -> {
            drawLine(color, p(0.38f, 0.22f), p(0.66f, 0.5f), sw, StrokeCap.Round)
            drawLine(color, p(0.66f, 0.5f), p(0.38f, 0.78f), sw, StrokeCap.Round)
        }
        Glyph.CHECK -> {
            drawLine(color, p(0.2f, 0.54f), p(0.42f, 0.74f), sw, StrokeCap.Round)
            drawLine(color, p(0.42f, 0.74f), p(0.8f, 0.28f), sw, StrokeCap.Round)
        }
        Glyph.CLOSE -> {
            drawLine(color, p(0.24f, 0.24f), p(0.76f, 0.76f), sw, StrokeCap.Round)
            drawLine(color, p(0.76f, 0.24f), p(0.24f, 0.76f), sw, StrokeCap.Round)
        }
        Glyph.HISTORY -> {
            drawCircle(color, radius = w * 0.36f, center = p(0.5f, 0.5f), style = stroke)
            drawLine(color, p(0.5f, 0.5f), p(0.5f, 0.3f), sw, StrokeCap.Round)
            drawLine(color, p(0.5f, 0.5f), p(0.64f, 0.6f), sw, StrokeCap.Round)
        }
        Glyph.GEAR -> {
            // Tám răng (hình chữ nhật xoay quanh tâm) + vành + lỗ giữa.
            val tooth = Size(w * 0.16f, w * 0.2f)
            for (i in 0 until 8) {
                rotate(i * 45f, pivot = p(0.5f, 0.5f)) {
                    drawRect(color, topLeft = Offset(w * 0.5f - tooth.width / 2, w * 0.08f), size = tooth)
                }
            }
            drawCircle(color, radius = w * 0.3f, center = p(0.5f, 0.5f))
            drawCircle(SurfaceBg, radius = w * 0.13f, center = p(0.5f, 0.5f))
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
        Glyph.MIC -> {
            drawRoundRect(
                color,
                topLeft = p(0.38f, 0.1f),
                size = Size(w * 0.24f, w * 0.48f),
                cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
            )
            drawArc(color, 0f, 180f, false, topLeft = p(0.26f, 0.2f), size = Size(w * 0.48f, w * 0.48f), style = stroke)
            drawLine(color, p(0.5f, 0.68f), p(0.5f, 0.88f), sw, StrokeCap.Round)
            drawLine(color, p(0.36f, 0.88f), p(0.64f, 0.88f), sw, StrokeCap.Round)
        }
        Glyph.RADAR -> {
            drawCircle(color, radius = w * 0.38f, center = p(0.5f, 0.5f), style = stroke)
            drawCircle(color, radius = w * 0.21f, center = p(0.5f, 0.5f), style = stroke)
            drawCircle(color, radius = w * 0.07f, center = p(0.5f, 0.5f))
        }
        Glyph.VIBRATE -> {
            drawRoundRect(
                color,
                topLeft = p(0.34f, 0.14f),
                size = Size(w * 0.32f, w * 0.72f),
                cornerRadius = CornerRadius(w * 0.07f, w * 0.07f),
                style = stroke,
            )
            drawLine(color, p(0.19f, 0.36f), p(0.19f, 0.64f), sw, StrokeCap.Round)
            drawLine(color, p(0.06f, 0.44f), p(0.06f, 0.56f), sw, StrokeCap.Round)
            drawLine(color, p(0.81f, 0.36f), p(0.81f, 0.64f), sw, StrokeCap.Round)
            drawLine(color, p(0.94f, 0.44f), p(0.94f, 0.56f), sw, StrokeCap.Round)
        }
        Glyph.USER -> {
            drawCircle(color, radius = w * 0.17f, center = p(0.5f, 0.32f))
            drawArc(color, 180f, 180f, true, topLeft = p(0.16f, 0.56f), size = Size(w * 0.68f, w * 0.68f))
        }
        Glyph.BOOK -> {
            drawRoundRect(
                color,
                topLeft = p(0.12f, 0.2f),
                size = Size(w * 0.76f, w * 0.6f),
                cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
                style = stroke,
            )
            drawLine(color, p(0.5f, 0.2f), p(0.5f, 0.8f), sw, StrokeCap.Round)
        }
        Glyph.PAUSE -> {
            drawRect(color, topLeft = p(0.26f, 0.2f), size = Size(w * 0.17f, w * 0.6f))
            drawRect(color, topLeft = p(0.57f, 0.2f), size = Size(w * 0.17f, w * 0.6f))
        }
        Glyph.PLAY -> {
            val path = Path().apply {
                moveTo(w * 0.3f, w * 0.18f)
                lineTo(w * 0.82f, w * 0.5f)
                lineTo(w * 0.3f, w * 0.82f)
                close()
            }
            drawPath(path, color)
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
    }
}

/** Nút tròn có biểu tượng (vùng chạm 48 dp); TalkBack và chụp màn hình CI tìm theo [label]. */
@Composable
internal fun CircleIconButton(glyph: Glyph, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(SurfaceBg)
            .border(1.dp, Outline, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, TextMain, 22.dp)
    }
}

/** Đầu màn con: mũi tên quay lại + tiêu đề. Màn gọi đã có screenSafeArea nên không bị tai thỏ / đục lỗ che. */
@Composable
internal fun ScreenHeader(title: String, backLabel: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        CircleIconButton(Glyph.BACK, backLabel, onBack)
        Text(
            title,
            color = Accent,
            fontSize = 30.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
    }
}

/** Nhãn nhóm (chữ thường, màu mờ) phía trên một thẻ. */
@Composable
internal fun GroupLabel(text: String) {
    Text(
        text,
        color = Muted,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp).semantics { heading() },
    )
}

/** Thẻ bo tròn có viền mảnh. */
@Composable
internal fun PanelCard(
    modifier: Modifier = Modifier,
    borderColor: Color = Outline,
    spacing: Dp = 10.dp,
    content: @Composable () -> Unit,
) {
    Column(
        modifier.fillMaxWidth().background(SurfaceBg, CardShape).border(1.dp, borderColor, CardShape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) { content() }
}

/** Đường kẻ mảnh giữa các hàng trong một thẻ. */
@Composable
internal fun RowDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Outline.copy(alpha = 0.5f)))
}

/** Hàng công tắc: ký hiệu + nhãn (+ mô tả) + công tắc. Cả hàng là một công tắc (TalkBack đọc một lần). */
@Composable
internal fun ToggleRow(glyph: Glyph, label: String, desc: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlyphIcon(glyph, TextMain, 26.dp)
        Column(Modifier.weight(1f)) {
            Text(label, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            if (desc != null) Text(desc, color = Muted, fontSize = 13.sp)
        }
        // Công tắc theo thiết kế: bật = nền màu nhấn, núm trắng; tắt = nền xám, không viền.
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Accent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = Outline,
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

/** Hàng điều hướng: ký hiệu + nhãn + giá trị hiện tại + mũi tên. */
@Composable
internal fun NavRow(glyph: Glyph, label: String, value: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlyphIcon(glyph, TextMain, 26.dp)
        Text(label, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (value != null) Text(value, color = Muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        GlyphIcon(Glyph.CHEVRON, TextMain, 20.dp)
    }
}

/** Dãy lựa chọn liền nhau (một được chọn): ô chọn tô màu nhấn. */
@Composable
internal fun <T> Segmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    prefix: ((T) -> String)? = null,
    /** true (cần [prefix]): ô chỉ hiện ký hiệu, nhãn chữ chỉ còn cho TalkBack / kiểm thử. */
    iconOnly: Boolean = false,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.fillMaxWidth().background(SurfaceBg, shape).border(1.dp, Outline, shape).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (value, label) ->
            val on = value == selected
            val inner = RoundedCornerShape(12.dp)
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(inner)
                    .background(if (on) Accent else Color.Transparent, inner)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(value) })
                    .then(
                        if (iconOnly && prefix != null) {
                            Modifier.semantics {
                                contentDescription = label
                                text = AnnotatedString(label)
                            }
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (iconOnly && prefix != null) {
                    Text(prefix(value), fontSize = 18.sp, maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
                    return@Row
                }
                if (prefix != null) {
                    Text(prefix(value), fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(end = 4.dp).clearAndSetSemantics { })
                }
                Text(
                    label,
                    color = if (on) OnSignal else TextMain,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Thẻ cảnh báo viền cam (thiếu quyền, thông báo tạm...). */
@Composable
internal fun WarnCard(text: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Text(
        "⚠️ $text",
        color = TextMain,
        fontSize = 14.sp,
        modifier = modifier.fillMaxWidth().background(SurfaceBg, shape).border(1.dp, Warning, shape).padding(12.dp),
    )
}
