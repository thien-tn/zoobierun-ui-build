package com.thientn.zombierun.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Bitmap
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.SessionEvent
import com.thientn.zombierun.core.GpsMockConfig
import com.thientn.zombierun.core.GpsStatus
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.NearestZombie
import com.thientn.zombierun.core.PauseReason
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.SessionView
import com.thientn.zombierun.core.SmoothedFix
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.core.ThreatLevel
import com.thientn.zombierun.core.TrackPoint
import com.thientn.zombierun.core.fmt_dist
import com.thientn.zombierun.core.fmt_kmh
import com.thientn.zombierun.core.fmt_pace
import com.thientn.zombierun.core.fmt_time
import com.thientn.zombierun.core.ZombieKind
import com.thientn.zombierun.i18n.AppStr
import com.thientn.zombierun.i18n.app
import com.thientn.zombierun.i18n.gpsMessage
import com.thientn.zombierun.i18n.itemDone
import com.thientn.zombierun.i18n.kindName
import com.thientn.zombierun.theme.ThemeStore
import com.thientn.zombierun.run.RunRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import kotlin.math.roundToLong
import org.maplibre.android.geometry.LatLng as MapLatLng

private const val FOLLOW_ZOOM = 16.0
private const val FOLLOW_EASE_MS = 800
private const val SRC_ZOMBIES = "zr-zombies"
private const val SRC_PENDING = "zr-pending"
private const val SRC_TRACK = "zr-track"
private const val SRC_TRACK_TAIL = "zr-track-tail"
private const val SRC_ME = "zr-me"
private const val LAYER_ZOMBIES = "zr-zombies-icon"
private const val LAYER_NEAREST = "zr-zombies-nearest"
private const val LAYER_PENDING = "zr-pending-icon"
private const val LAYER_TRACK = "zr-track-line"
private const val LAYER_TRACK_TAIL = "zr-track-tail-line"
private const val LAYER_ME_HALO = "zr-me-halo"
private const val LAYER_ME_DOT = "zr-me-dot"
private const val LAYER_ME_ARROW = "zr-me-arrow"
private const val IMG_ARROW = "zr-me-arrow-img"
// Chấm / mũi tên người chạy theo bảng màu đang chọn (đọc lúc dựng style bản đồ).
private val ACCENT_HEX: String get() = ThemeStore.palette.value.accentHex
private val ACCENT_ARGB: Int get() = ThemeStore.palette.value.accent.toInt()
private const val EMPTY_FC = """{"type":"FeatureCollection","features":[]}"""

/** Số điểm tối đa của phần đuôi lộ trình được dựng lại mỗi mẫu; quá thì gộp cả tuyến vào nguồn "đóng băng". */
private const val TRACK_TAIL_MAX = 256

/** Hiệu ứng "bật ra" khi zombie xuất hiện: phóng to dần icon-size trong POP_MS, cập nhật nguồn mỗi POP_FRAME_MS. */
private const val POP_MS = 400L
private const val POP_FRAME_MS = 66L

/** Chỉ "bật ra" zombie vừa xuất hiện (giây mô phỏng): mở lại màn hình sau một lúc thì không bật cả đàn. */
private const val POP_RECENT_S = 2.0

/** Style dự phòng khi không tải được style bản đồ (mất mạng, chưa có cache): chỉ nền tối, để vẫn vẽ người chạy/zombie. */
private const val FALLBACK_STYLE_JSON =
    """{"version":8,"name":"zr-offline","sources":{},"layers":[{"id":"zr-bg","type":"background","paint":{"background-color":"#080B0E"}}]}"""

private val Panel = Color(0xF00E1419)

/** Bo góc của các dòng báo nổi trên bản đồ (câu báo, cảnh báo bản đồ / dữ liệu đường, bảng tốc độ giả lập). */
private val NoteShape = RoundedCornerShape(16.dp)

/** Zombie sắp xuất hiện trong chừng này giây thì mở rộng HUD. Core báo trước warnLeadS = 10 s và cứ ~20 s lại sinh một
 * đợt: mở rộng cả 10 s thì HUD bật/tắt liên tục, che bản đồ nửa thời gian chạy. Chip mức đe doạ (thu gọn) đã báo sớm. */
private const val PENDING_EXPAND_S = 3.0

/** Giữ HUD mở thêm chừng này sau khi hết lý do (tránh bật/tắt quanh ngưỡng 100 m). */
private const val EXPAND_HOLD_MS = 5_000L

/** Câu báo (lastMessage) hiện như toast rồi tự ẩn; giọng nói đã đọc câu này. */
private const val MESSAGE_SHOW_MS = 4_000L
private const val ROAD_NOTE_SHOW_MS = 6_000L

/**
 * Màn hình chạy. [v] đến từ RunRepository.view qua collectAsStateWithLifecycle (ZoobieApp): chỉ cập nhật khi Activity
 * ở STARTED, tắt màn hình thì không vẽ gì; phiên vẫn chạy trong RunService.
 *
 * Hai chế độ HUD để thấy bản đồ:
 * - Thu gọn (mặc định): thanh trên mảnh (thời gian còn lại, quãng đường, pace, chip đe doạ nhỏ), radar nhỏ ở góc, hàng
 *   dưới gồm EXP + nút vật phẩm, Tạm dừng, Kết thúc.
 * - Mở rộng (tự động khi zombie ≤ approachM, zombie sắp xuất hiện ≤ [PENDING_EXPAND_S], hoặc vật phẩm đang hiệu lực /
 *   hồi chiêu; hoặc khi bấm nút vật phẩm): chip đe doạ lớn + zombie gần nhất + radar lớn + thanh vật phẩm đầy đủ.
 * Chuyển chế độ chỉ khi trạng thái đổi (AnimatedVisibility, tắt khi hệ thống tắt hiệu ứng động); không có hoạt ảnh lặp.
 */
@Composable
fun RunScreen(v: SessionView, mapFailedInitially: Boolean = false) {
    val i18n = LocalI18n.current
    var confirmEnd by rememberSaveable { mutableStateOf(false) }
    var mapFailed by remember { mutableStateOf(mapFailedInitially) }
    BackHandler { confirmEnd = true }
    val paused = v.phase == SessionPhase.PAUSED
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val anim = remember { animationsEnabled(context) }
    val fx = remember { FxQueue() }
    val i18nNow by rememberUpdatedState(i18n)
    val shake = remember { Animatable(0f) }
    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    // Người chạy tự mở thanh vật phẩm (nút 🎒). Đặt lại khi dùng vật phẩm: hiệu ứng / hồi chiêu giữ HUD mở, hết thì tự thu gọn.
    var userExpanded by rememberSaveable { mutableStateOf(false) }

    // Hiệu ứng theo sự kiện: chỉ thu thập khi Activity STARTED (tắt màn hình / về nền thì không vẽ, sự kiện bị bỏ qua).
    // Không có vòng lặp liên tục: mỗi hiệu ứng ≤ 1,5 s rồi tự xoá. Hệ thống tắt hiệu ứng động: chỉ hiện câu báo.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            RunRepository.events.collect { e ->
                when (e) {
                    is SessionEvent.ExpGained -> if (anim) fx.add(FxType.EXP)
                    is SessionEvent.ItemUsed -> {
                        userExpanded = false
                        val label = i18nNow.itemDone(e.kind, e.affected.size)
                        if (!anim) {
                            Toast.makeText(context, label, Toast.LENGTH_SHORT).show()
                            return@collect
                        }
                        val at = e.at?.let { p ->
                            mapRef?.projection?.toScreenLocation(MapLatLng(p.lat, p.lng))?.let { Offset(it.x, it.y) }
                        }
                        when (e.kind) {
                            ItemKind.FREEZE -> fx.add(FxType.FREEZE, label = label)
                            ItemKind.DECOY -> fx.add(FxType.DECOY, label = label)
                            ItemKind.SMITE -> fx.add(FxType.SMITE, at = at, label = label)
                            ItemKind.BOMB -> {
                                fx.add(FxType.BOMB, label = label)
                                // Rung màn hình ~300 ms (chỉ lớp HUD/hiệu ứng; bản đồ GL giữ yên).
                                launch {
                                    val amp = 14f * context.resources.displayMetrics.density
                                    for (k in listOf(1f, -0.8f, 0.6f, -0.4f, 0.2f, 0f)) {
                                        shake.animateTo(amp * k, tween(50))
                                    }
                                }
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    // Chế độ HUD. Chỉ đọc giá trị nguyên thuỷ để LaunchedEffect bên dưới chỉ chạy lại khi lý do mở rộng đổi.
    val r = v.rewards
    val threatNear = v.threat == ThreatLevel.APPROACH || v.threat == ThreatLevel.DANGER || v.threat == ThreatLevel.CAUGHT
    val spawnSoon = v.pending.any { it.spawnAtS - v.elapsedS <= PENDING_EXPAND_S }
    val itemActive = r.freezeLeftS > 0 || r.decoyIds.isNotEmpty() || r.cooldownLeftS > 0
    val autoNeed = threatNear || spawnSoon || itemActive
    var autoHold by remember { mutableStateOf(false) }
    LaunchedEffect(autoNeed) {
        if (autoNeed) {
            autoHold = true
        } else {
            delay(EXPAND_HOLD_MS)
            autoHold = false
        }
    }
    val autoExpanded = autoNeed || autoHold
    // Người chạy tự thu gọn trong lúc HUD đang mở tự động: giữ thu gọn cho tới khi hết lý do mở tự động (lần nguy hiểm
    // sau lại tự mở). Chip mức đe doạ nhỏ trên thanh trên vẫn báo nguy hiểm khi thu gọn.
    var userCollapsed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(autoExpanded) { if (!autoExpanded) userCollapsed = false }
    val expanded = (autoExpanded && !userCollapsed) || userExpanded
    val enter = if (anim) expandVertically() + fadeIn() else EnterTransition.None
    val exit = if (anim) shrinkVertically() + fadeOut() else ExitTransition.None

    // Câu báo dạng toast: hiện khi câu mới đến, tự ẩn sau MESSAGE_SHOW_MS.
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(v.lastMessage) {
        toast = v.lastMessage
        if (toast != null) {
            delay(MESSAGE_SHOW_MS)
            toast = null
        }
    }
    // "Không tải được dữ liệu đường": báo một lần (ít giây) thay vì chiếm chỗ suốt buổi chạy.
    var roadNote by remember { mutableStateOf(false) }
    LaunchedEffect(v.roadOffline) {
        roadNote = v.roadOffline
        if (roadNote) {
            delay(ROAD_NOTE_SHOW_MS)
            roadNote = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        RunMap(v, mapFailed, anim, onMapFailed = { mapFailed = true }, onMap = { mapRef = it }, modifier = Modifier.fillMaxSize())
        FxLayer(fx)

        Column(
            Modifier.fillMaxSize().graphicsLayer { translationX = shake.value }.screenSafeArea(8.dp).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TopBar(v, showThreat = !expanded)
            AnimatedVisibility(visible = expanded, enter = enter, exit = exit) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThreatChip(v.threat, v.pending.size)
                    NearestLine(v.nearest)
                }
            }
            if (mapFailed) {
                // Thẻ cảnh báo viền cam, rộng hết hàng (kiểu WarnCard, nền Panel để nổi trên bản đồ).
                Text(
                    i18n.app(AppStr.MAP_FAILED),
                    color = TextMain,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Panel, NoteShape)
                        .border(1.dp, Warning, NoteShape)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                // Không bấm được: chạm xuyên xuống bản đồ (Mock GPS: chạm bản đồ để chạy tới đó).
                Column(Modifier.align(Alignment.TopStart), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    toast?.let {
                        Text(
                            it,
                            color = TextMain,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            modifier = Modifier
                                .background(Panel, NoteShape)
                                .border(1.dp, Outline.copy(alpha = 0.6f), NoteShape)
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    if (roadNote) {
                        Text(
                            i18n.t(StrKey.roadOffline),
                            color = Warning,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .background(Panel, NoteShape)
                                .border(1.dp, Warning, NoteShape)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
                if (paused) {
                    // Thẻ tạm dừng: bo tròn có viền; mất quyền vị trí (GPS bị từ chối) thì viền màu cảnh báo.
                    val lostLocation = !v.mock && v.gps == GpsStatus.DENIED
                    Column(
                        Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 12.dp)
                            .fillMaxWidth()
                            .background(Panel, CardShape)
                            .border(if (lostLocation) 2.dp else 1.dp, if (lostLocation) Warning else Outline, CardShape)
                            .padding(horizontal = 20.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.size(52.dp).background(Warning, CircleShape), contentAlignment = Alignment.Center) {
                            GlyphIcon(Glyph.PAUSE, OnSignal, 26.dp)
                        }
                        Text(
                            i18n.t(if (v.pauseReason == PauseReason.AUTO) StrKey.autoPaused else StrKey.paused),
                            color = Warning,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            "${fmt_time(v.elapsedS)} · ${fmt_dist(v.distanceM)}",
                            color = TextMain,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        // Mất quyền vị trí giữa lúc chạy: nói rõ lý do và cho cấp lại quyền ngay trên thẻ (như nút
                        // "Cấp quyền" của thông báo). Có quyền rồi người chạy bấm Tiếp tục.
                        if (lostLocation || v.pauseReason == PauseReason.PERMISSION) {
                            Text(
                                i18n.app(AppStr.LOCATION_LOST),
                                color = TextMain,
                                fontSize = 15.sp,
                                textAlign = TextAlign.Center,
                            )
                            GrantLocationButton()
                        }
                    }
                }
                // Radar ẩn với TalkBack: thông tin đã có ở mức đe doạ + zombie gần nhất. Thu gọn: radar nhỏ ở góc.
                // Tạm dừng + khung vật phẩm mở: vùng bản đồ thấp, radar sẽ đè lên thẻ tạm dừng nên ẩn đi.
                if (!(paused && expanded)) RadarView(
                    v,
                    Modifier.align(Alignment.BottomStart).clearAndSetSemantics { },
                    size = if (expanded) 156.dp else 92.dp,
                )
                if (v.mock) MockChip(Modifier.align(Alignment.BottomEnd))
            }

            AnimatedVisibility(visible = expanded, enter = enter, exit = exit) {
                // Nút thu gọn luôn có: người chạy thu bảng vật phẩm xuống bất cứ lúc nào (kể cả khi mở tự động).
                ItemBar(
                    r,
                    onCollapse = {
                        userExpanded = false
                        userCollapsed = true
                    },
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val btnH = if (expanded) 60.dp else 56.dp
                if (!expanded) ExpPill(
                    r,
                    onOpenItems = {
                        userExpanded = true
                        userCollapsed = false
                    }, modifier = Modifier.weight(1.15f).height(btnH))
                if (paused) {
                    Button(onClick = { RunRepository.resume() }, modifier = Modifier.weight(1f).height(btnH)) {
                        if (expanded) GlyphIcon(Glyph.PLAY, OnSignal, 18.dp, Modifier.padding(end = 6.dp))
                        Text(i18n.t(StrKey.resume), fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                } else {
                    OutlinedButton(
                        onClick = { RunRepository.pause() },
                        modifier = Modifier.weight(1f).height(btnH).background(Panel, RoundedCornerShape(30.dp)),
                    ) {
                        if (expanded) GlyphIcon(Glyph.PAUSE, TextMain, 18.dp, Modifier.padding(end = 6.dp))
                        Text(i18n.t(StrKey.pause), color = TextMain, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                Button(
                    onClick = { confirmEnd = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = OnSignal),
                    modifier = Modifier.weight(1f).height(btnH),
                ) { Text(i18n.t(StrKey.end), fontWeight = FontWeight.Bold, maxLines = 1) }
            }
        }
    }

    if (confirmEnd) {
        // Hộp xác nhận kiểu thẻ bo tròn: câu hỏi lớn + thời gian · quãng đường, bên dưới là hai nút viên thuốc lớn
        // (trái: chạy tiếp, phải: kết thúc viền đỏ). Hai nút nằm dưới câu hỏi (Journeys.kt tìm nút theo vị trí đó).
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            shape = CardShape,
            containerColor = SurfaceBg,
            modifier = Modifier.border(1.dp, Outline, CardShape),
            icon = {
                Box(Modifier.size(52.dp).background(Danger, CircleShape), contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.FLAG, OnSignal, 26.dp)
                }
            },
            text = {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        i18n.t(StrKey.endConfirm),
                        color = TextMain,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        "${fmt_time(v.elapsedS)} · ${fmt_dist(v.distanceM)}",
                        color = Muted,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                }
            },
            confirmButton = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { confirmEnd = false },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 54.dp),
                    ) { Text(i18n.t(StrKey.endNo), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
                    OutlinedButton(
                        onClick = {
                            confirmEnd = false
                            RunRepository.finish()
                        },
                        border = BorderStroke(2.dp, Danger),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 54.dp),
                    ) { Text(i18n.t(StrKey.endYes), color = Danger, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
                }
            },
        )
    }
}

/**
 * Nút "Cấp quyền" trên thẻ tạm dừng do mất quyền vị trí: xin lại quyền bằng hộp thoại hệ thống; vẫn bị từ chối (hệ
 * thống không hiện hộp thoại nữa) thì mở trang thông tin ứng dụng trong Cài đặt hệ thống.
 */
@Composable
private fun GrantLocationButton() {
    val context = LocalContext.current
    val i18n = LocalI18n.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (!RunPermissions.hasLocation(context)) {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }
    }
    Button(
        onClick = { launcher.launch(RunPermissions.location) },
        colors = ButtonDefaults.buttonColors(containerColor = Warning, contentColor = OnSignal),
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
    ) {
        Text("📍", fontSize = 18.sp, modifier = Modifier.padding(end = 8.dp).clearAndSetSemantics { })
        Text(i18n.app(AppStr.LOCATION_GRANT), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

/**
 * Thanh trên mảnh (cả hai chế độ): thời gian còn lại (số lớn), quãng đường, tốc độ · pace, tiến độ, GPS / giả lập.
 * [showThreat]: chip đe doạ nhỏ (chế độ thu gọn; mở rộng thì có chip lớn bên dưới).
 */
@Composable
private fun TopBar(v: SessionView, showThreat: Boolean) {
    val i18n = LocalI18n.current
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier.fillMaxWidth().background(Panel, shape).border(1.dp, Outline.copy(alpha = 0.6f), shape).padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val time = fmt_time(v.remainingS)
            // Nhãn "Còn lại" phía trên số lớn: nhìn là biết đây là thời gian còn lại, không phải thời gian đã chạy.
            Column(Modifier.semantics(mergeDescendants = true) { contentDescription = "${i18n.t(StrKey.remaining)}: $time" }) {
                Text(i18n.t(StrKey.remaining), color = Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clearAndSetSemantics { })
                Text(
                    time,
                    color = TextMain,
                    fontSize = 40.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
            Box(Modifier.padding(horizontal = 14.dp).width(1.dp).height(46.dp).background(Outline))
            Column(Modifier.weight(1f)) {
                val dist = fmt_dist(v.distanceM)
                Text(
                    dist,
                    color = Accent,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    modifier = Modifier.semantics { contentDescription = "${i18n.t(StrKey.distance)}: $dist" },
                )
                PaceLine(v.speedMps, v.avgSpeedMps)
            }
        }
        ProgressBar(if (v.durationS > 0) (v.elapsedS / v.durationS).toFloat() else 0f)
        // Lỗi GPS (mất tín hiệu, bị thu hồi quyền...) nổi bật màu cảnh báo; bình thường chỉ hiện độ chính xác.
        val gpsErr = if (v.mock) null else i18n.gpsMessage(v.gps)
        val gps = when {
            v.mock -> i18n.t(StrKey.modeMock)
            gpsErr != null -> gpsErr
            else -> "GPS ±${(v.fix?.accuracy ?: 0.0).roundToLong()} m"
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showThreat) ThreatChip(v.threat, v.pending.size, small = true)
            Text(
                gps,
                color = if (v.mock || gpsErr != null) Warning else Muted,
                fontSize = if (gpsErr != null) 14.sp else 12.sp,
                fontWeight = if (gpsErr != null) FontWeight.Bold else FontWeight.Normal,
                modifier = if (gpsErr != null) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
            )
        }
    }
}

/**
 * Tốc độ · pace · nhịp tim (gọn, căn phải dưới quãng đường). Nhịp tim từ đồng hồ Wear OS (WearBridge) được thu thập ở
 * đây (phạm vi recompose riêng): mỗi bpm mới chỉ vẽ lại dòng này thay vì cả RunScreen. Không có đồng hồ thì không hiện.
 */
@Composable
private fun PaceLine(speedMps: Double, avgSpeedMps: Double) {
    val i18n = LocalI18n.current
    val hr by RunRepository.heartRate.collectAsStateWithLifecycle()
    val hrText = hr?.let { " · ♥ $it" } ?: ""
    val text = "${fmt_kmh(speedMps)} · ${fmt_pace(avgSpeedMps)}$hrText"
    Text(
        text,
        color = TextMain,
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier.semantics { contentDescription = "${i18n.t(StrKey.pace)}: $text" },
    )
}

@Composable
private fun ProgressBar(fraction: Float) {
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(8.dp).background(SurfaceRaised, RoundedCornerShape(4.dp))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(8.dp).background(Accent, RoundedCornerShape(4.dp)))
    }
}

/**
 * Mức đe doạ: chữ trên nền màu (liếc là biết); [small] = chip nhỏ trong thanh trên (thu gọn). Tham số kiểu nguyên thuỷ
 * để Compose bỏ qua khi không đổi (SessionView mới mỗi giây). liveRegion: TalkBack đọc khi mức đe doạ đổi.
 */
@Composable
private fun ThreatChip(threat: ThreatLevel, pendingCount: Int, small: Boolean = false) {
    val i18n = LocalI18n.current
    val (text, color) = when (threat) {
        ThreatLevel.NONE -> i18n.t(StrKey.threatNone) to Accent
        ThreatLevel.WARNING -> i18n.t(StrKey.threatWarning, mapOf("n" to pendingCount)) to Warning
        ThreatLevel.APPROACH -> i18n.t(StrKey.threatApproach) to Warning
        ThreatLevel.DANGER -> i18n.t(StrKey.threatDanger) to Danger
        ThreatLevel.CAUGHT -> i18n.t(StrKey.threatCaught) to Danger
    }
    Text(
        text,
        color = OnSignal,
        fontSize = if (small) 14.sp else 20.sp,
        fontWeight = FontWeight.ExtraBold,
        maxLines = 1,
        modifier = Modifier
            .background(color, RoundedCornerShape(if (small) 12.dp else 16.dp))
            .padding(horizontal = if (small) 10.dp else 16.dp, vertical = if (small) 3.dp else 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Zombie gần nhất: loại · khoảng cách · hướng, và mũi tên chỉ hướng tương đối (lên = hướng đang chạy). */
@Composable
private fun NearestLine(n: NearestZombie?) {
    val i18n = LocalI18n.current
    Row(
        Modifier
            .background(Panel, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) { },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (n != null) {
            Text(
                "↑",
                color = kindColor(n.kind),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                // Mũi tên chỉ là hình; câu bên cạnh đã nói hướng.
                modifier = Modifier.rotate(n.relDeg.toFloat()).clearAndSetSemantics { },
            )
            Text(
                i18n.t(StrKey.nearest, mapOf("kind" to i18n.kindName(n.kind), "m" to n.distanceM.roundToLong(), "dir" to i18n.dir_text(n.dir))),
                color = TextMain,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
            )
        } else {
            Text(i18n.t(StrKey.nearestNone), color = Muted)
        }
    }
}

/**
 * Mock GPS: một chip nhỏ (tốc độ giả lập hiện tại) ở góc; bấm để mở hàng chọn tốc độ + gợi ý "chạm bản đồ để chạy tới
 * đó", chọn xong tự đóng.
 */
@Composable
private fun MockChip(modifier: Modifier) {
    val i18n = LocalI18n.current
    val speed by RunRepository.mockSpeed.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (open) {
            Column(
                Modifier.fillMaxWidth().background(Panel, NoteShape).border(1.dp, Warning, NoteShape).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "${i18n.t(StrKey.mockHint)} · ${i18n.app(AppStr.MOCK_SPEED)}",
                    color = Warning,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GpsMockConfig.speedOptionsMps.forEach { s ->
                        // Ô chọn tốc độ (kiểu Segmented): ô đang chọn tô màu nhấn; TalkBack đọc trạng thái chọn.
                        val on = s == speed
                        val cell = RoundedCornerShape(12.dp)
                        Box(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(cell)
                                .background(if (on) Accent else SurfaceBg, cell)
                                .border(1.dp, if (on) Accent else Outline, cell)
                                .selectable(
                                    selected = on,
                                    role = Role.RadioButton,
                                    onClick = {
                                        RunRepository.setMockSpeed(s)
                                        open = false
                                    },
                                )
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                fmt_kmh(s),
                                color = if (on) OnSignal else TextMain,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
        val shape = RoundedCornerShape(24.dp)
        val label = "${i18n.app(AppStr.MOCK_SPEED)}: ${fmt_kmh(speed)}"
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .background(Panel, shape)
                .border(1.dp, Warning, shape)
                .clickable(role = Role.Button, onClick = { open = !open })
                .semantics { contentDescription = label }
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "🏃 ${fmt_kmh(speed)} ${if (open) "▾" else "▴"}",
                color = Warning,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics { },
            )
        }
    }
}

/**
 * MapLibre MapView trong Compose. Vòng đời MapView đi theo Activity: ON_STOP -> mapView.onStop() nên tắt màn hình /
 * về nền thì ngừng vẽ. Không dùng LocationComponent của MapLibre (không bật engine vị trí riêng): chấm người chạy là
 * GeoJSON source + circle layer (màu accent, viền trắng) + symbol layer mũi tên hướng chạy, vẽ trên zombie.
 * Camera theo người chạy: một lần easeCamera cho mỗi mẫu GPS (không chồng animation).
 * Zombie: symbol layer biểu tượng 🧟 theo loại / đóng băng / mồi nhử (ảnh vẽ một lần, ZombieMarkers), "bật ra" khi
 * xuất hiện; zombie sắp xuất hiện: vòng vàng + số giây; lộ trình: line layer.
 * Nguồn bản đồ theo prefs.mapSource; nhãn đường đổi sang ngôn ngữ app (localizeLabels).
 */
@Composable
private fun RunMap(
    v: SessionView,
    mapFailed: Boolean,
    anim: Boolean,
    onMapFailed: () -> Unit,
    onMap: (MapLibreMap) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val prefs by RunRepository.prefs.collectAsStateWithLifecycle()
    val lang = prefs.lang
    val styleUrl = MapSourceOpt.of(prefs.mapSource).url
    val mapView = remember {
        // Màu nền trong lúc chờ style tải xong: mặc định của MapLibre là màu be sáng (chớp sáng giữa giao diện tối).
        val options = MapLibreMapOptions.createFromAttributes(context).foregroundLoadColor(0xFF080B0E.toInt())
        MapView(context, options).apply {
            onCreate(null)
            setMaximumFps(30) // đủ mượt cho chạy bộ, tiết kiệm pin
        }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var zombieSource by remember { mutableStateOf<GeoJsonSource?>(null) }
    var pendingSource by remember { mutableStateOf<GeoJsonSource?>(null) }
    // Ảnh zombie / vòng đếm ngược: vẽ một lần, dùng lại khi đổi style. pendingAdded: ảnh đã thêm vào style hiện tại.
    val bitmaps = remember { HashMap<String, Bitmap>() }
    val pendingAdded = remember { HashSet<String>() }
    // id zombie → uptime lúc bắt đầu "bật ra" (0 = không bật: đã có từ trước / tắt hiệu ứng).
    val popStart = remember { HashMap<String, Long>() }
    var popTick by remember { mutableIntStateOf(0) }
    val density = context.resources.displayMetrics.density
    var trackSource by remember { mutableStateOf<GeoJsonSource?>(null) }
    var trackTailSource by remember { mutableStateOf<GeoJsonSource?>(null) }
    val trackRenderer = remember { TrackRenderer() }
    var meSource by remember { mutableStateOf<GeoJsonSource?>(null) }
    var centered by remember { mutableStateOf(false) }
    val mock by rememberUpdatedState(v.mock)
    val onFailed by rememberUpdatedState(onMapFailed)

    // Không tải được style (mất mạng, chưa có cache): chuyển sang style nền tối cục bộ để layer của app vẫn được thêm.
    // Chỉ khi style chưa sẵn sàng (lỗi tile lẻ sau đó không tính).
    DisposableEffect(mapView) {
        val listener = MapView.OnDidFailLoadingMapListener { _ ->
            if (style == null) onFailed()
        }
        mapView.addOnDidFailLoadingMapListener(listener)
        onDispose { mapView.removeOnDidFailLoadingMapListener(listener) }
    }

    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        // addObserver phát lại ON_START/ON_RESUME nếu Activity đã ở trạng thái đó.
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            val state = lifecycle.currentState
            if (state.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (state.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.setRotateGesturesEnabled(false)
            m.uiSettings.setCompassEnabled(false)
            // Mock GPS: chạm bản đồ = chạy tới đó.
            m.addOnMapClickListener { p ->
                if (mock) {
                    RunRepository.mockMoveTo(LatLng(p.latitude, p.longitude))
                    true
                } else {
                    false
                }
            }
            map = m
            onMap(m)
        }
    }

    // Style (đổi nguồn bản đồ = tải style mới; source/layer của app thêm lại).
    LaunchedEffect(map, styleUrl, mapFailed) {
        val m = map ?: return@LaunchedEffect
        style = null
        zombieSource = null
        pendingSource = null
        pendingAdded.clear()
        trackSource = null
        trackTailSource = null
        meSource = null
        trackRenderer.reset() // nguồn mới (rỗng): dựng lại cả tuyến
        val builder = if (mapFailed) Style.Builder().fromJson(FALLBACK_STYLE_JSON) else Style.Builder().fromUri(styleUrl)
        m.setStyle(builder) { st ->
            // Lộ trình = phần "đóng băng" (ít khi đổi) + phần đuôi (mỗi mẫu), cùng kiểu nét: xem TrackRenderer.
            val track = GeoJsonSource(SRC_TRACK, EMPTY_FC)
            val trackTail = GeoJsonSource(SRC_TRACK_TAIL, EMPTY_FC)
            st.addSource(track)
            st.addSource(trackTail)
            for ((layerId, srcId) in listOf(LAYER_TRACK to SRC_TRACK, LAYER_TRACK_TAIL to SRC_TRACK_TAIL)) {
                st.addLayer(
                    LineLayer(layerId, srcId).withProperties(
                        PropertyFactory.lineColor("#4FC3FF"),
                        PropertyFactory.lineWidth(3f),
                        PropertyFactory.lineOpacity(0.6f),
                    ),
                )
            }
            // Điểm sắp xuất hiện: vòng cảnh báo + số giây (ảnh, xem ZombieMarkers.pendingImage).
            val pending = GeoJsonSource(SRC_PENDING, EMPTY_FC)
            st.addSource(pending)
            st.addLayer(
                SymbolLayer(LAYER_PENDING, SRC_PENDING).withProperties(
                    PropertyFactory.iconImage(Expression.get("img")),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                ),
            )
            // Zombie: biểu tượng 🧟 theo loại / trạng thái (như .zmk của PWA); zombie gần nhất có vòng trắng bên dưới.
            ZombieMarkers.addTo(st, density, bitmaps)
            val zombies = GeoJsonSource(SRC_ZOMBIES, EMPTY_FC)
            st.addSource(zombies)
            st.addLayer(
                CircleLayer(LAYER_NEAREST, SRC_ZOMBIES)
                    .withProperties(
                        PropertyFactory.circleRadius(Expression.toNumber(Expression.get("hr"))),
                        PropertyFactory.circleOpacity(0f),
                        PropertyFactory.circleStrokeColor("#FFFFFF"),
                        PropertyFactory.circleStrokeWidth(2.5f),
                        PropertyFactory.circleStrokeOpacity(0.9f),
                    )
                    .withFilter(Expression.has("hr")),
            )
            st.addLayer(
                SymbolLayer(LAYER_ZOMBIES, SRC_ZOMBIES).withProperties(
                    PropertyFactory.iconImage(Expression.get("img")),
                    PropertyFactory.iconSize(Expression.toNumber(Expression.get("s"))),
                    PropertyFactory.iconOpacity(Expression.toNumber(Expression.get("op"))),
                    PropertyFactory.symbolSortKey(Expression.toNumber(Expression.get("k"))),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                ),
            )
            // Người chạy: quầng mờ + chấm accent viền trắng + mũi tên hướng (khi biết hướng), trên cùng.
            val me = GeoJsonSource(SRC_ME, EMPTY_FC)
            st.addSource(me)
            st.addImage(IMG_ARROW, userArrowBitmap(context.resources.displayMetrics.density, ACCENT_ARGB))
            st.addLayer(
                CircleLayer(LAYER_ME_HALO, SRC_ME).withProperties(
                    PropertyFactory.circleColor(ACCENT_HEX),
                    PropertyFactory.circleRadius(18f),
                    PropertyFactory.circleOpacity(0.22f),
                ),
            )
            st.addLayer(
                SymbolLayer(LAYER_ME_ARROW, SRC_ME)
                    .withProperties(
                        PropertyFactory.iconImage(IMG_ARROW),
                        PropertyFactory.iconRotate(Expression.toNumber(Expression.get("h"))),
                        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                        PropertyFactory.iconAllowOverlap(true),
                        PropertyFactory.iconIgnorePlacement(true),
                    )
                    .withFilter(Expression.has("h")),
            )
            st.addLayer(
                CircleLayer(LAYER_ME_DOT, SRC_ME).withProperties(
                    PropertyFactory.circleColor(ACCENT_HEX),
                    PropertyFactory.circleRadius(8f),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(3f),
                ),
            )
            trackSource = track
            trackTailSource = trackTail
            zombieSource = zombies
            pendingSource = pending
            meSource = me
            style = st
        }
    }

    // Nhãn đường theo ngôn ngữ app; chạy lại khi style mới tải xong hoặc đổi ngôn ngữ.
    LaunchedEffect(style, lang) {
        style?.let { localizeLabels(it, lang) }
    }

    // Chấm người chạy + camera theo dõi: mỗi mẫu GPS một lần (v.fix chỉ đổi khi có mẫu mới).
    LaunchedEffect(map, meSource, v.fix) {
        val m = map ?: return@LaunchedEffect
        val src = meSource ?: return@LaunchedEffect // style chưa sẵn sàng
        val f = v.fix ?: return@LaunchedEffect
        src.setGeoJson(meGeoJson(f))
        val target = MapLatLng(f.lat, f.lng)
        if (!centered) {
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(target, FOLLOW_ZOOM))
            centered = true
        } else {
            // Ease ngắn hơn chu kỳ GPS (~1 s) để không chồng animation; mẫu mới huỷ animation cũ.
            m.easeCamera(CameraUpdateFactory.newLatLng(target), FOLLOW_EASE_MS)
        }
    }

    // Zombie (biểu tượng theo loại / đóng băng / mồi nhử). Zombie vừa xuất hiện "bật ra" (icon-size 0,2 → 1 trong
    // POP_MS, ~6 lần cập nhật nguồn) rồi thôi: không có vòng lặp khi không có zombie mới.
    val zFrozen = v.rewards.freezeLeftS > 0
    LaunchedEffect(zombieSource, v.zombies, v.nearest?.id, zFrozen, v.rewards.decoyIds, popTick) {
        val src = zombieSource ?: return@LaunchedEffect
        val now = SystemClock.uptimeMillis()
        val ids = HashSet<String>(v.zombies.size * 2)
        for (z in v.zombies) {
            ids += z.id
            if (z.id !in popStart) popStart[z.id] = if (anim && v.elapsedS - z.spawnedAt < POP_RECENT_S) now else 0L
        }
        popStart.keys.retainAll(ids)
        val popping = src.let {
            val (json, active) = zombiesGeoJson(v, zFrozen, popStart, now)
            it.setGeoJson(json)
            active
        }
        if (popping) {
            delay(POP_FRAME_MS)
            popTick++
        }
    }

    // Điểm sắp xuất hiện: số giây đếm ngược (ảnh tạo lười theo số).
    // Không có điểm nào: khoá không đổi theo giây, nên không dựng lại nguồn rỗng mỗi giây.
    LaunchedEffect(pendingSource, style, v.pending, if (v.pending.isEmpty()) -1L else v.elapsedS.toLong()) {
        val src = pendingSource ?: return@LaunchedEffect
        val st = style ?: return@LaunchedEffect
        src.setGeoJson(pendingGeoJson(v) { secs -> ZombieMarkers.pendingImage(st, density, secs, bitmaps, pendingAdded) })
    }

    // Lộ trình: chỉ khi có điểm mới (core trả cùng ảnh chụp khi lộ trình không đổi, so sánh O(1)); mỗi mẫu chỉ dựng
    // lại phần đuôi ≤ TRACK_TAIL_MAX điểm. Khoá theo chính danh sách (không theo size: ở trần maxTrackPoints size đứng yên).
    LaunchedEffect(trackSource, trackTailSource, v.track) {
        val frozen = trackSource ?: return@LaunchedEffect
        val tail = trackTailSource ?: return@LaunchedEffect
        trackRenderer.update(v.track, frozen, tail)
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

/** Điểm người chạy; thuộc tính "h" (độ, theo chiều kim đồng hồ từ Bắc) chỉ có khi biết hướng. */
private fun meGeoJson(f: SmoothedFix): String {
    val sb = StringBuilder("""{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Point","coordinates":[""")
    sb.append(f.lng).append(',').append(f.lat).append("]},\"properties\":{")
    val h = f.headingDeg
    if (h != null && h.isFinite()) sb.append("\"h\":").append(h)
    sb.append("}}]}")
    return sb.toString()
}

/** easeOutBack: vượt nhẹ quá 1 rồi về 1 (cảm giác "bật"). */
private fun easeOutBack(t: Double): Double {
    val c1 = 1.70158
    val c3 = c1 + 1
    val u = t - 1
    return 1 + c3 * u * u * u + c1 * u * u
}

/**
 * GeoJSON zombie: img (ảnh theo loại / trạng thái), s (icon-size, gồm hệ số "bật ra"), op (mờ khi bị mồi nhử),
 * k (thứ tự vẽ: zombie gần nhất trên cùng), hr (bán kính vòng trắng, chỉ zombie gần nhất). Trả kèm "còn zombie đang
 * bật ra" để người gọi hẹn khung kế.
 */
private fun zombiesGeoJson(v: SessionView, frozen: Boolean, popStart: Map<String, Long>, now: Long): Pair<String, Boolean> {
    val sb = StringBuilder(64 + v.zombies.size * 200)
    sb.append("""{"type":"FeatureCollection","features":[""")
    var active = false
    val decoys = v.rewards.decoyIds
    for ((i, z) in v.zombies.withIndex()) {
        val nearest = v.nearest?.id == z.id
        val decoy = z.id in decoys
        var s = ZombieMarkers.baseScale(z.kind)
        val st = popStart[z.id] ?: 0L
        if (st > 0L && now - st < POP_MS) {
            active = true
            s *= 0.2 + 0.8 * easeOutBack((now - st).toDouble() / POP_MS)
        }
        if (i > 0) sb.append(',')
        sb.append("{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
        sb.append(z.pos.lng).append(',').append(z.pos.lat)
        sb.append("]},\"properties\":{\"img\":\"").append(ZombieMarkers.imageFor(z.kind, frozen, decoy))
        sb.append("\",\"s\":").append(s)
        sb.append(",\"op\":").append(if (decoy) 0.7 else 1.0)
        sb.append(",\"k\":").append(if (nearest) 1 else 0)
        if (nearest) sb.append(",\"hr\":").append(if (z.kind == ZombieKind.TANK) 25 else 21)
        sb.append("}}")
    }
    sb.append("]}")
    return sb.toString() to active
}

/** GeoJSON điểm sắp xuất hiện; img = ảnh vòng cảnh báo với số giây còn lại (làm tròn lên, như .pmk của PWA). */
private fun pendingGeoJson(v: SessionView, image: (Int) -> String): String {
    if (v.pending.isEmpty()) return EMPTY_FC
    val sb = StringBuilder("""{"type":"FeatureCollection","features":[""")
    for ((i, p) in v.pending.withIndex()) {
        val left = kotlin.math.ceil(p.spawnAtS - v.elapsedS).toInt().coerceAtLeast(0)
        if (i > 0) sb.append(',')
        sb.append("{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
        sb.append(p.pos.lng).append(',').append(p.pos.lat)
        sb.append("]},\"properties\":{\"img\":\"").append(image(left)).append("\"}}")
    }
    sb.append("]}")
    return sb.toString()
}

/** GeoJSON LineString của track[from, to); dưới 2 điểm → rỗng. */
private fun trackGeoJson(track: List<TrackPoint>, from: Int, to: Int): String {
    if (to - from < 2) return EMPTY_FC
    val sb = StringBuilder(96 + (to - from) * 40)
    sb.append("""{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[""")
    for (i in from until to) {
        val p = track[i]
        if (i > from) sb.append(',')
        sb.append('[').append(p.lng).append(',').append(p.lat).append(']')
    }
    sb.append("]}}]}")
    return sb.toString()
}

/**
 * Vẽ lộ trình tăng dần. Trước đây mỗi điểm mới dựng lại GeoJSON cả tuyến (tới 5000 điểm ≈ 200 KB chuỗi trên main
 * thread, rồi MapLibre parse lại và chia tile cả tuyến) mỗi giây. Giờ: nguồn "đóng băng" chứa tuyến tới điểm neo
 * [anchor], chỉ dựng lại khi phần đuôi vượt [TRACK_TAIL_MAX] điểm (vài phút một lần); nguồn đuôi chứa từ điểm neo tới
 * cuối (nối liền nét), dựng lại mỗi điểm mới. Lộ trình mới / bị cắt đầu ở trần maxTrackPoints / nguồn mới: dựng lại cả
 * tuyến (không tìm thấy điểm neo trong cửa sổ đuôi).
 */
private class TrackRenderer {
    private var anchor: TrackPoint? = null
    private var shown = false

    fun reset() {
        anchor = null
        shown = false
    }

    fun update(track: List<TrackPoint>, frozen: GeoJsonSource, tail: GeoJsonSource) {
        val n = track.size
        if (n < 2) {
            if (shown) {
                frozen.setGeoJson(EMPTY_FC)
                tail.setGeoJson(EMPTY_FC)
            }
            reset()
            return
        }
        val a = anchor
        var k = -1
        if (a != null) {
            var i = n - 1
            val lo = maxOf(0, n - 1 - TRACK_TAIL_MAX)
            while (i >= lo) {
                if (track[i] == a) {
                    k = i
                    break
                }
                i--
            }
        }
        if (k < 0) {
            frozen.setGeoJson(trackGeoJson(track, 0, n))
            if (shown) tail.setGeoJson(EMPTY_FC)
            anchor = track[n - 1]
        } else {
            tail.setGeoJson(trackGeoJson(track, k, n))
        }
        shown = true
    }
}
