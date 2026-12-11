package com.thientn.zombierun.ui

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.ItemResult
import com.thientn.zombierun.core.RewardsView
import com.thientn.zombierun.i18n.AppStr
import com.thientn.zombierun.i18n.app
import com.thientn.zombierun.i18n.itemError
import com.thientn.zombierun.i18n.itemName
import com.thientn.zombierun.run.RunRepository
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Hồi chiêu chung sau mỗi lần dùng vật phẩm (game brief; core giữ giá trị thật, UI chỉ dùng để vẽ thanh tiến độ). */
internal const val ITEM_COOLDOWN_S = 20.0

/** Mỗi bao nhiêu mét được 1 EXP (để vẽ tiến độ tới EXP kế từ RewardsView.toNextExpM). */
internal const val EXP_STEP_M = 100.0

internal val Ice = Color(0xFF7DD3FC)
private val Blast = Color(0xFFFF8A3D)
private val Bolt = Color(0xFFFFE066)
private val PanelBg = Color(0xF00E1419)

/**
 * Hệ thống có tắt hiệu ứng chuyển động không (Tuỳ chọn nhà phát triển / Hỗ trợ tiếp cận "Xoá hiệu ứng động" đặt
 * ANIMATOR_DURATION_SCALE = 0)? Khi tắt: bỏ mọi hiệu ứng trang trí (không ảnh hưởng thông tin).
 */
internal fun animationsEnabled(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f

/** Vẽ một hiệu ứng theo sự kiện. [at] = toạ độ pixel trên màn hình (null = tâm, tức vị trí người chạy). */
internal enum class FxType { EXP, FREEZE, DECOY, SMITE, BOMB }

internal data class Fx(val id: Long, val type: FxType, val at: Offset? = null, val label: String? = null)

/** Danh sách hiệu ứng đang chạy; mỗi hiệu ứng tự xoá khi xong (≤ 1,5 s). Giới hạn số lượng để không dồn khi về lại app. */
internal class FxQueue {
    val items: SnapshotStateList<Fx> = mutableStateListOf()
    private var next = 0L

    fun add(type: FxType, at: Offset? = null, label: String? = null) {
        if (items.size >= 6) items.removeAt(0)
        items.add(Fx(next++, type, at, label))
    }

    fun remove(id: Long) {
        items.removeAll { it.id == id }
    }
}

/**
 * Lớp phủ hiệu ứng (không nhận chạm, ẩn với TalkBack). Chỉ vẽ khi có hiệu ứng đang chạy; mỗi hiệu ứng là một
 * Animatable ngắn chạy trong LaunchedEffect: rời màn hình / tắt màn hình thì bị huỷ cùng composition / khung hình dừng.
 */
@Composable
internal fun FxLayer(fx: FxQueue, modifier: Modifier = Modifier) {
    if (fx.items.isEmpty()) return
    Box(modifier.fillMaxSize().clearAndSetSemantics { }) {
        for (f in fx.items.toList()) {
            androidx.compose.runtime.key(f.id) {
                when (f.type) {
                    FxType.EXP -> ExpFloat(f) { fx.remove(f.id) }
                    FxType.FREEZE -> FrostVignette { fx.remove(f.id) }
                    FxType.DECOY -> Ripple(f.at) { fx.remove(f.id) }
                    FxType.SMITE -> Burst(f.at) { fx.remove(f.id) }
                    FxType.BOMB -> Shockwave(f.at) { fx.remove(f.id) }
                }
                f.label?.let { FxLabel(it) }
            }
        }
    }
}

@Composable
private fun rememberProgress(durationMs: Int, onDone: () -> Unit): Animatable<Float, AnimationVector1D> {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        p.animateTo(1f, tween(durationMs, easing = LinearEasing))
        onDone()
    }
    return p
}

/** "+1 EXP" bay lên từ người chạy (tâm bản đồ) và mờ dần, 900 ms. */
@Composable
private fun BoxScope.ExpFloat(f: Fx, onDone: () -> Unit) {
    val i18n = LocalI18n.current
    val p = rememberProgress(900, onDone)
    val density = LocalDensity.current
    val rise = with(density) { 72.dp.toPx() }
    Text(
        i18n.app(AppStr.EXP_GAINED),
        color = Accent,
        fontSize = 22.sp,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier
            .align(Alignment.Center)
            .offset { IntOffset(0, (-40 * density.density - rise * p.value).roundToInt()) }
            .alpha(if (p.value < 0.6f) 1f else (1f - (p.value - 0.6f) / 0.4f)),
    )
}

/** FREEZE: viền băng xanh quanh màn hình rồi tan dần, 1,2 s. */
@Composable
private fun FrostVignette(onDone: () -> Unit) {
    val p = rememberProgress(1200, onDone)
    Canvas(Modifier.fillMaxSize()) {
        val a = (1f - p.value).coerceIn(0f, 1f)
        val r = hypot(size.width, size.height) / 2f
        drawRect(
            Brush.radialGradient(
                0.45f to Color.Transparent,
                0.8f to Ice.copy(alpha = 0.35f * a),
                1f to Color.White.copy(alpha = 0.55f * a),
                center = center,
                radius = r,
            ),
        )
    }
}

/** DECOY: hai vòng sóng lan ra từ người chạy, 1 s. */
@Composable
private fun Ripple(at: Offset?, onDone: () -> Unit) {
    val p = rememberProgress(1000, onDone)
    Canvas(Modifier.fillMaxSize()) {
        val c = at ?: center
        val maxR = 160.dp.toPx()
        for (k in 0..1) {
            val t = (p.value * 1.4f - k * 0.4f).coerceIn(0f, 1f)
            if (t <= 0f || t >= 1f) continue
            drawCircle(Warning.copy(alpha = 1f - t), radius = 16.dp.toPx() + maxR * t, center = c, style = Stroke(4.dp.toPx() * (1f - t) + 1f))
        }
    }
}

/** SMITE: tia chớp nhỏ toả ra tại zombie bị tiêu diệt, 500 ms. */
@Composable
private fun Burst(at: Offset?, onDone: () -> Unit) {
    val p = rememberProgress(500, onDone)
    Canvas(Modifier.fillMaxSize()) {
        val c = at ?: center
        val t = p.value
        val a = 1f - t
        drawCircle(Bolt.copy(alpha = 0.6f * a), radius = 10.dp.toPx() + 18.dp.toPx() * t, center = c)
        val inner = 12.dp.toPx() + 14.dp.toPx() * t
        val outer = inner + 16.dp.toPx() * (1f - t * 0.5f)
        for (i in 0 until 8) {
            val ang = i * PI / 4
            val dx = cos(ang).toFloat()
            val dy = sin(ang).toFloat()
            drawLine(
                Bolt.copy(alpha = a),
                Offset(c.x + dx * inner, c.y + dy * inner),
                Offset(c.x + dx * outer, c.y + dy * outer),
                strokeWidth = 3.dp.toPx(),
            )
        }
    }
}

/** BOMB: chớp sáng + vòng sóng xung kích lan hết màn hình, 900 ms (rung màn hình do RunScreen lo). */
@Composable
private fun Shockwave(at: Offset?, onDone: () -> Unit) {
    val p = rememberProgress(900, onDone)
    Canvas(Modifier.fillMaxSize()) {
        val c = at ?: center
        val t = FastOutSlowInEasing.transform(p.value)
        val maxR = hypot(size.width, size.height) * 0.6f
        if (p.value < 0.3f) drawRect(Blast.copy(alpha = 0.35f * (1f - p.value / 0.3f)))
        drawCircle(Blast.copy(alpha = 0.25f * (1f - t)), radius = maxR * t, center = c)
        drawCircle(Blast.copy(alpha = 1f - t), radius = maxR * t, center = c, style = Stroke(22.dp.toPx() * (1f - t) + 2.dp.toPx()))
    }
}

/** Câu ngắn ("BÙM! 4 zombie bị tiêu diệt!") hiện giữa màn hình rồi mờ dần, 1,5 s. */
@Composable
private fun BoxScope.FxLabel(text: String) {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, tween(1500, easing = LinearEasing)) }
    Text(
        text,
        color = TextMain,
        fontSize = 20.sp,
        fontWeight = FontWeight.ExtraBold,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .align(Alignment.Center)
            .offset(y = 64.dp)
            .alpha(if (p.value < 0.7f) 1f else (1f - (p.value - 0.7f) / 0.3f))
            .background(PanelBg, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** Chớp màu toàn màn hình (bị bắt: đỏ), mờ trong [durationMs]. Chạy một lần khi vào composition. */
@Composable
internal fun FlashOverlay(color: Color, durationMs: Int = 700) {
    val context = LocalContext.current
    val enabled = remember { animationsEnabled(context) }
    if (!enabled) return
    val p = remember { Animatable(0f) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        p.animateTo(1f, tween(durationMs, easing = LinearEasing))
        done = true
    }
    if (done) return
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
        drawRect(color.copy(alpha = 0.5f * (1f - p.value)))
    }
}

/** Pháo giấy (sống sót): ~70 mảnh bắn lên từ đáy rồi rơi, 1,8 s, một lần. */
@Composable
internal fun Confetti() {
    val context = LocalContext.current
    val enabled = remember { animationsEnabled(context) }
    if (!enabled) return
    val p = remember { Animatable(0f) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        p.animateTo(1f, tween(1800, easing = LinearEasing))
        done = true
    }
    if (done) return
    val pieces = remember {
        val rnd = Random(7)
        val colors = listOf(Accent, Warning, Ice, Color(0xFFC084FC), Color(0xFFFF6068), Color.White)
        List(70) {
            Piece(
                x0 = rnd.nextFloat(),
                vx = (rnd.nextFloat() - 0.5f) * 0.6f,
                vy = 1.0f + rnd.nextFloat() * 0.6f,
                spin = (rnd.nextFloat() - 0.5f) * 1440f,
                color = colors[it % colors.size],
                w = 6f + rnd.nextFloat() * 6f,
            )
        }
    }
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
        val t = p.value
        val a = if (t < 0.75f) 1f else (1f - (t - 0.75f) / 0.25f)
        val d = density
        for (q in pieces) {
            // Ném xiên: y(t) = vy*t - g*t²/2 (theo chiều cao màn hình), gốc ở đáy.
            val x = (q.x0 + q.vx * t) * size.width
            val y = size.height * (1f - (q.vy * t * 1.6f - 1.6f * t * t))
            rotate(q.spin * t, Offset(x, y)) {
                drawRect(q.color.copy(alpha = a), topLeft = Offset(x - q.w * d / 2, y - q.w * d / 4), size = Size(q.w * d, q.w * d / 2))
            }
        }
    }
}

private class Piece(val x0: Float, val vx: Float, val vy: Float, val spin: Float, val color: Color, val w: Float)

// ---------------------------------------------------------------------------------------------- thanh vật phẩm

/** Màu riêng của từng vật phẩm (viền nút): băng xanh, mồi cam, sét tím, bom đỏ. */
internal fun itemTint(k: ItemKind): Color = when (k) {
    ItemKind.FREEZE -> Ice
    ItemKind.DECOY -> Blast
    ItemKind.SMITE -> Color(0xFFB48CFF)
    ItemKind.BOMB -> Color(0xFFFF5A5A)
}

internal fun itemEmoji(k: ItemKind): String = when (k) {
    ItemKind.FREEZE -> "❄️"
    ItemKind.DECOY -> "🥩"
    ItemKind.SMITE -> "⚡"
    ItemKind.BOMB -> "💣"
}

/**
 * Ví EXP + tiến độ tới EXP kế + 4 nút vật phẩm (≥ 64 dp cao, chữ lớn để bấm khi đang chạy). Nút không dùng được vẫn
 * bấm được để báo lý do (thiếu EXP / hồi chiêu / không có mục tiêu); bấm hai lần liền (< 800 ms) bị bỏ qua.
 * Bản debug: nhấn giữ nhãn EXP = +20 EXP (chụp màn hình CI). [onCollapse] != null: thêm nút ▾ thu gọn (người chạy tự mở).
 */
@Composable
internal fun ItemBar(r: RewardsView, modifier: Modifier = Modifier, onCollapse: (() -> Unit)? = null) {
    val i18n = LocalI18n.current
    val context = LocalContext.current
    var lastTap by remember { mutableLongStateOf(0L) }
    Column(
        modifier.fillMaxWidth().background(PanelBg, RoundedCornerShape(22.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ExpLabel(r.wallet, fontSize = 22)
            // Tiến độ tới EXP kế (thanh mảnh) + số mét còn lại.
            ExpProgress(r, Modifier.weight(1f).height(8.dp))
            Text(
                i18n.app(AppStr.EXP_TO_NEXT, mapOf("m" to ceil(r.toNextExpM).toInt().coerceAtLeast(0))),
                color = Muted,
                fontSize = 13.sp,
            )
            if (onCollapse != null) {
                RoundIconButton("▾", i18n.app(AppStr.ITEMS_CLOSE), Outline, onCollapse)
            }
        }
        if (r.mockExp || r.freezeLeftS > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (r.freezeLeftS > 0) {
                    Text(
                        i18n.app(AppStr.FROZEN_LEFT, mapOf("s" to ceil(r.freezeLeftS).toInt())),
                        color = Ice,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (r.mockExp) {
                    Text("+${r.runExp} EXP (${i18n.app(AppStr.EXP_MOCK_SHORT)})", color = Warning, fontSize = 13.sp)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (k in ItemKind.entries) {
                ItemButton(
                    kind = k,
                    usable = k in r.usable,
                    cooldownFrac = (r.cooldownLeftS / ITEM_COOLDOWN_S).toFloat().coerceIn(0f, 1f),
                    modifier = Modifier.weight(1f),
                    onClick = click@{
                        val now = SystemClock.uptimeMillis()
                        if (now - lastTap < 800) return@click
                        lastTap = now
                        val res = RunRepository.useItem(k)
                        if (res != ItemResult.OK) {
                            i18n.itemError(res, k, r.wallet, r.cooldownLeftS)?.let {
                                Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                )
            }
        }
    }
}

/** Nhãn "EXP n" (chữ accent). Bản debug: nhấn giữ = +20 EXP (chụp màn hình CI tìm nhãn theo chữ "EXP n"). */
@Composable
private fun ExpLabel(wallet: Int, fontSize: Int) {
    val i18n = LocalI18n.current
    val expMod = if (RunRepository.debuggable) {
        Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { RunRepository.debugGrantExp(20) }) }
    } else {
        Modifier
    }
    Text(
        "EXP $wallet",
        color = Accent,
        fontSize = fontSize.sp,
        fontWeight = FontWeight.ExtraBold,
        maxLines = 1,
        modifier = expMod.semantics { contentDescription = "${i18n.app(AppStr.EXP_WALLET)}: $wallet" },
    )
}

/** Thanh tiến độ tới EXP kế tiếp. */
@Composable
private fun ExpProgress(r: RewardsView, modifier: Modifier) {
    val frac = (1.0 - r.toNextExpM / EXP_STEP_M).toFloat().coerceIn(0f, 1f)
    Box(modifier.clip(RoundedCornerShape(3.dp)).background(SurfaceRaised)) {
        Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Accent))
    }
}

/** Nút tròn 48 dp (đủ vùng chạm) với ký hiệu [glyph]; TalkBack đọc [label]. */
@Composable
private fun RoundIconButton(glyph: String, label: String, ring: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(SurfaceRaised)
            .border(2.dp, ring, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = TextMain, fontSize = 20.sp, modifier = Modifier.clearAndSetSemantics { })
    }
}

/**
 * HUD thu gọn: viên "EXP n" + tiến độ tới EXP kế + nút 🎒 mở thanh vật phẩm. Viền nút accent khi có vật phẩm dùng được
 * ngay (liếc là biết đủ EXP).
 */
@Composable
internal fun ExpPill(r: RewardsView, onOpenItems: () -> Unit, modifier: Modifier = Modifier) {
    val i18n = LocalI18n.current
    Row(
        modifier.background(PanelBg, RoundedCornerShape(28.dp)).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ExpLabel(r.wallet, fontSize = 17)
            ExpProgress(r, Modifier.fillMaxWidth().height(4.dp))
        }
        RoundIconButton("🎒", i18n.app(AppStr.ITEMS_OPEN), if (r.usable.isNotEmpty()) Accent else Outline, onOpenItems)
    }
}

@Composable
private fun ItemButton(kind: ItemKind, usable: Boolean, cooldownFrac: Float, modifier: Modifier, onClick: () -> Unit) {
    val i18n = LocalI18n.current
    val shape = RoundedCornerShape(18.dp)
    val name = i18n.itemName(kind)
    Box(
        modifier
            .heightIn(min = 76.dp)
            .background(if (usable) SurfaceRaised else SurfaceBg, shape)
            .border(2.dp, if (usable) itemTint(kind) else Outline.copy(alpha = 0.5f), shape)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = i18n.app(AppStr.ITEM_DESC, mapOf("name" to name, "cost" to kind.cost))
            },
        contentAlignment = Alignment.Center,
    ) {
        // Hồi chiêu: lớp tối phủ từ dưới lên theo thời gian còn lại (cập nhật theo SessionView ~1 Hz, không vòng lặp).
        // Vẽ trong drawBehind của một lớp phủ đúng kích thước nút: fillMaxHeight trong Box không giới hạn chiều cao
        // làm nút giãn hết màn hình (thấy trên ảnh máy ảo khi đang hồi chiêu).
        if (cooldownFrac > 0f) {
            Box(
                Modifier
                    .matchParentSize()
                    .clip(shape)
                    .drawBehind {
                        val h = size.height * cooldownFrac
                        drawRect(Color(0x99000000), topLeft = Offset(0f, size.height - h), size = Size(size.width, h))
                    },
            )
        }
        Column(
            Modifier.padding(vertical = 6.dp).alpha(if (usable) 1f else 0.5f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(itemEmoji(kind), fontSize = 24.sp)
            Text(name, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text("⚡ ${kind.cost}", color = if (usable) Accent else Muted, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}
