package com.thientn.zombierun.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import com.thientn.zombierun.R
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import com.thientn.zombierun.theme.ThemeStore
import com.thientn.zombierun.theme.ThemePalettes
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thientn.zombierun.core.Difficulty
import com.thientn.zombierun.core.I18n
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.PresetId
import com.thientn.zombierun.core.Prefs
import com.thientn.zombierun.core.PrefsConfig
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.SessionView
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.core.VOICE_PACKS
import com.thientn.zombierun.core.fmt_dist
import com.thientn.zombierun.core.fmt_kmh
import com.thientn.zombierun.core.fmt_pace
import com.thientn.zombierun.core.fmt_time
import com.thientn.zombierun.core.game_settings
import com.thientn.zombierun.i18n.AppStr
import com.thientn.zombierun.i18n.LANG_NAMES
import com.thientn.zombierun.i18n.app
import com.thientn.zombierun.i18n.gpsMessage
import com.thientn.zombierun.run.RunRepository
import com.thientn.zombierun.run.RunService
import com.thientn.zombierun.voice.VoicePack
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// Màn chờ GPS (arming) và lớp đếm ngược. Tách khỏi App.kt.
// Kiểu mới (12/2026): vòng tròn trạng thái lớn ở giữa (cam = đang dò, màu nhấn = sẵn sàng), dòng tín hiệu có cột sóng,
// thẻ tóm tắt ván chạy, hai nút viên thuốc lớn ở đáy. Đếm ngược: số / chữ lớn trong vòng tròn màu nhấn.

private val ArmingPillShape = RoundedCornerShape(24.dp)

private fun armingArt(id: PresetId): Int = when (id) {
    PresetId.WALK -> R.drawable.preset_walk
    PresetId.JOG -> R.drawable.preset_jog
    PresetId.RUN -> R.drawable.preset_run
    PresetId.CUSTOM -> R.drawable.preset_custom
}

private fun armingSkulls(d: Difficulty): String = when (d) {
    Difficulty.EASY -> "💀"
    Difficulty.NORMAL -> "💀💀"
    Difficulty.HARD -> "💀💀💀"
}

@Composable
internal fun ArmingScreen(v: SessionView) {
    val i18n = LocalI18n.current
    val context = LocalContext.current
    BackHandler { RunRepository.cancelArming() }
    // Chỉ cho bắt đầu khi đã có GPS VÀ dữ liệu đường: tải đường lỗi thì báo lỗi + nút thử lại, không vào ván.
    val roadWait = v.fix != null && !v.roadReady
    val roadFailed = roadWait && v.roadOffline
    val gpsOk = v.fix != null
    val ready = gpsOk && v.roadReady
    val acc = v.fix?.accuracy ?: v.rawAccuracy
    val anim = remember { animationsEnabled(context) }
    val tone = if (gpsOk) Accent else Warning
    BoxWithConstraints(Modifier.fillMaxSize().screenSafeArea().padding(horizontal = 20.dp, vertical = 16.dp)) {
        // Vòng tròn trạng thái co theo màn hình: không lấn chữ và hàng nút trên máy thấp / xoay ngang.
        val heroW = maxWidth * 0.68f
        val heroH = maxHeight * 0.36f
        val hero = (if (heroW < heroH) heroW else heroH).coerceIn(96.dp, 300.dp)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (v.mock) {
                    Text(
                        i18n.t(StrKey.modeMock),
                        color = OnSignal,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        modifier = Modifier.background(Warning, ArmingPillShape).padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }
                ArmingHero(armingArt(v.game.preset), gpsOk, tone, hero, anim)
                if (!roadWait) {
                    Text(
                        if (ready) i18n.t(StrKey.armingStartNow) else i18n.t(StrKey.armingTitle),
                        color = if (ready) Accent else TextMain,
                        fontSize = if (ready) 34.sp else 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                    )
                }
                if (acc != null && acc.isFinite()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ArmingSignalBars(level = armingSignalLevel(gpsOk, acc), color = tone)
                        Box(Modifier.width(1.dp).height(26.dp).background(Outline))
                        Text(
                            i18n.t(if (gpsOk) StrKey.armingAccuracy else StrKey.armingAccuracyPoor, mapOf("m" to acc.roundToLong())),
                            color = if (gpsOk) TextMain else Warning,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
                if (!v.mock) Text(i18n.t(StrKey.armingTip), color = Muted, fontSize = 15.sp, textAlign = TextAlign.Center)
                val err = if (v.mock) null else i18n.gpsMessage(v.gps)
                if (err != null && v.gps != com.thientn.zombierun.core.GpsStatus.WAITING) {
                    Text(
                        err,
                        color = Warning,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SurfaceBg, RoundedCornerShape(14.dp))
                            .border(1.dp, Warning, RoundedCornerShape(14.dp))
                            .padding(12.dp),
                    )
                }
                if (roadWait) {
                    Text(
                        i18n.app(if (roadFailed) AppStr.ROAD_FAILED else AppStr.ROAD_LOADING),
                        color = if (roadFailed) Warning else TextMain,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SurfaceBg, RoundedCornerShape(14.dp))
                            .border(1.dp, if (roadFailed) Warning else Outline, RoundedCornerShape(14.dp))
                            .padding(12.dp),
                    )
                }
                ArmingRunSummary(v)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = { RunRepository.cancelArming() },
                    shape = ArmingPillShape,
                    border = BorderStroke(2.dp, TextMain),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.weight(1f).height(64.dp),
                ) {
                    Text(i18n.t(StrKey.armingCancel), color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
                Button(
                    onClick = { if (roadFailed) RunRepository.retryRoads() else RunRepository.startCountdown() },
                    enabled = ready || roadFailed,
                    shape = ArmingPillShape,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.weight(1.5f).height(64.dp),
                ) {
                    if (!roadFailed) {
                        GlyphIcon(Glyph.PLAY, if (ready) OnSignal else Muted, 18.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        i18n.t(if (roadFailed) StrKey.mapRetry else StrKey.armingStartNow),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Số cột sóng (0..4): chưa đạt chuẩn = 1 cột; đạt chuẩn thì theo sai số (m). */
private fun armingSignalLevel(ready: Boolean, acc: Double): Int = when {
    !ready -> 1
    acc <= 10.0 -> 4
    acc <= 20.0 -> 3
    else -> 2
}

/** Vòng tròn trạng thái: ba vòng đồng tâm màu [tone], tranh chế độ ở giữa, ghim vị trí (có dấu tích khi sẵn sàng). */
@Composable
private fun ArmingHero(art: Int, ready: Boolean, tone: Color, size: Dp, anim: Boolean) {
    // Đang dò: vòng ngoài "thở" nhẹ. Hệ thống tắt hiệu ứng động hoặc đã sẵn sàng: đứng yên.
    val pulse: State<Float>? = if (anim && !ready) {
        val t = rememberInfiniteTransition(label = "arming")
        t.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
            label = "pulse",
        )
    } else {
        null
    }
    Box(Modifier.size(size).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f
            val outer = r * 0.045f
            drawCircle(tone.copy(alpha = pulse?.value ?: 1f), radius = r - outer, style = Stroke(width = outer * 2f))
            drawCircle(tone.copy(alpha = 0.45f), radius = r * 0.82f, style = Stroke(width = r * 0.02f))
            drawCircle(tone.copy(alpha = 0.3f), radius = r * 0.68f, style = Stroke(width = r * 0.02f))
        }
        Image(
            painter = painterResource(art),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size * 0.6f).clip(CircleShape),
        )
        // Ghim vị trí ở đáy vòng tròn: xám khi đang dò, màu nhấn + dấu tích khi đã có vị trí.
        Box(Modifier.align(Alignment.BottomCenter).size(size * 0.3f)) {
            val pin = if (ready) Accent else Muted
            Canvas(Modifier.fillMaxSize()) {
                val w = this.size.minDimension
                // Viền nền quanh ghim để tách khỏi tranh.
                drawCircle(Bg, radius = w * 0.4f, center = Offset(w * 0.5f, w * 0.38f))
                val tip = Path().apply {
                    moveTo(w * 0.2f, w * 0.5f)
                    lineTo(w * 0.8f, w * 0.5f)
                    lineTo(w * 0.5f, w * 0.98f)
                    close()
                }
                drawPath(tip, pin)
                drawCircle(pin, radius = w * 0.33f, center = Offset(w * 0.5f, w * 0.38f))
                drawCircle(Bg, radius = w * 0.13f, center = Offset(w * 0.5f, w * 0.38f))
            }
            if (ready) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(size * 0.13f)
                        .background(Accent, CircleShape)
                        .border(2.dp, Bg, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphIcon(Glyph.CHECK, OnSignal, size * 0.08f)
                }
            }
        }
    }
}

/** Bốn cột sóng; [level] cột đầu tô [color], còn lại màu viền. */
@Composable
private fun ArmingSignalBars(level: Int, color: Color) {
    val off = Outline
    Canvas(Modifier.size(width = 34.dp, height = 24.dp).clearAndSetSemantics { }) {
        val gap = this.size.width * 0.1f
        val barW = (this.size.width - gap * 3f) / 4f
        for (i in 0 until 4) {
            val h = this.size.height * (0.34f + 0.22f * i)
            drawRoundRect(
                color = if (i < level) color else off,
                topLeft = Offset(i * (barW + gap), this.size.height - h),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW * 0.3f, barW * 0.3f),
            )
        }
    }
}

/** Thẻ tóm tắt ván sắp chạy: chế độ, số zombie, thời lượng, độ khó (cùng chữ / ký hiệu với Trang chủ). */
@Composable
private fun ArmingRunSummary(v: SessionView) {
    val i18n = LocalI18n.current
    val g = v.game
    val name = PRESETS.firstOrNull { it.first == g.preset }?.second
    val diff = g.difficulty
    Column(
        Modifier
            .fillMaxWidth()
            .background(SurfaceBg, CardShape)
            .border(1.dp, Outline, CardShape)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Tên chế độ nằm riêng một dòng để không bị cắt chữ trên máy hẹp.
        if (name != null) {
            Text(i18n.t(name), color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    ) {
        Text("🧟", fontSize = 17.sp, modifier = Modifier.clearAndSetSemantics { })
        Text("${g.hordeSize}", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        ArmingSummaryDivider()
        GlyphIcon(Glyph.HISTORY, Accent, 18.dp)
        Text(
            i18n.t(StrKey.minutes, mapOf("n" to g.durationMin)),
            color = TextMain,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        if (diff != null) {
            ArmingSummaryDivider()
            Text(armingSkulls(diff), fontSize = 14.sp, maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
            Text(i18n.t(diffLabel(diff)), color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
    }
}

@Composable
private fun ArmingSummaryDivider() {
    Box(Modifier.width(1.dp).height(22.dp).background(Outline))
}

@Composable
internal fun CountdownOverlay(n: Int) {
    val i18n = LocalI18n.current
    val context = LocalContext.current
    val anim = remember { animationsEnabled(context) }
    // Vòng cung chạy hết trong một giây cho mỗi số; tắt hiệu ứng động thì vòng đứng yên.
    val sweep = remember { Animatable(1f) }
    LaunchedEffect(n) {
        sweep.snapTo(1f)
        if (anim && n > 0) sweep.animateTo(0f, tween(1000, easing = LinearEasing))
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xE6080B0E))
            // Chặn chạm xuyên lớp phủ: nút Hủy / Bắt đầu ngay của màn hình chờ GPS vẫn nằm bên dưới.
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(280.dp), contentAlignment = Alignment.Center) {
            val ring = Accent
            Canvas(Modifier.fillMaxSize()) {
                val sw = this.size.minDimension * 0.06f
                val arcSize = Size(this.size.minDimension - sw, this.size.minDimension - sw)
                val topLeft = Offset(sw / 2f, sw / 2f)
                // Nền đặc trong vòng tròn: chữ của màn chờ GPS bên dưới không lộ xuyên qua con số.
                drawCircle(Color(0xFF080B0E), radius = this.size.minDimension / 2f)
                if (n > 0) {
                    drawArc(ring.copy(alpha = 0.25f), 0f, 360f, false, topLeft = topLeft, size = arcSize, style = Stroke(width = sw))
                    drawArc(
                        ring,
                        -90f,
                        360f * sweep.value,
                        false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = sw, cap = StrokeCap.Round),
                    )
                } else {
                    drawArc(ring, 0f, 360f, false, topLeft = topLeft, size = arcSize, style = Stroke(width = sw * 1.4f))
                }
            }
            Text(
                if (n > 0) n.toString() else i18n.t(StrKey.countdownGo),
                modifier = Modifier.padding(horizontal = 30.dp).semantics { liveRegion = LiveRegionMode.Assertive },
                color = if (n > 0) TextMain else Accent,
                fontSize = if (n > 0) 130.sp else 56.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                maxLines = if (n > 0) 1 else 2,
            )
        }
    }
}
