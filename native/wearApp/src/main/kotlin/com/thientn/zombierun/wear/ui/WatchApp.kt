// Giao diện đồng hồ (Compose for Wear OS Material3). Một nguồn hiển thị: WatchState —
// phiên solo trên đồng hồ (WatchRepository.solo, dựng từ RunRepository.view) ưu tiên, không thì phiên trên điện thoại
// (WatchRepository.state). Chọn màn hình theo WatchState.ph:
// không có / idle → màn hình chờ (Bắt đầu + tuỳ chọn, vuốt lên: lịch sử), arming (solo) → chờ GPS + đếm ngược,
// arming / running / paused → radar + vật phẩm EXP + trang điều khiển (vuốt dọc), ended → kết quả.
// Chỉ thu thập state khi Activity RESUMED: mất tiêu điểm / ambient / màn hình tắt thì không vẽ lại gì.
package com.thientn.zombierun.wear.ui

import com.thientn.zombierun.theme.ThemePalettes
import com.thientn.zombierun.theme.ThemeStore
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.pager.VerticalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import com.thientn.zombierun.core.Difficulty
import com.thientn.zombierun.core.GpsStatus
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.PhoneReach
import com.thientn.zombierun.core.Prefs
import com.thientn.zombierun.core.PrefsConfig
import com.thientn.zombierun.core.PresetId
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.WatchCommand
import com.thientn.zombierun.core.WatchRunMode
import com.thientn.zombierun.core.WatchStartPlan
import com.thientn.zombierun.core.WatchState
import com.thientn.zombierun.core.game_settings
import com.thientn.zombierun.core.plan_watch_start
import com.thientn.zombierun.i18n.gpsMessage
import com.thientn.zombierun.run.RunRepository
import com.thientn.zombierun.wear.PhoneProximity
import com.thientn.zombierun.wear.StartPrompt
import com.thientn.zombierun.wear.WatchEventEntry
import com.thientn.zombierun.wear.WatchRepository
import com.thientn.zombierun.wear.WearSettings
import com.thientn.zombierun.wear.WearText
import com.thientn.zombierun.wear.formatClock
import com.thientn.zombierun.wear.formatDistance
import com.thientn.zombierun.wear.formatPace
import com.thientn.zombierun.wear.isActivePhase
import com.thientn.zombierun.wear.itemEnabled
import com.thientn.zombierun.wear.resultTitle
import com.thientn.zombierun.wear.shownState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private const val EVENT_BANNER_MS = 3_000L
private val TextPill = Color(0xB3080B0E)

/** Hành động từ UI (MainActivity quyết định gửi lên điện thoại hay vào RunRepository). */
class WatchActions(
    val onCommand: (WatchCommand) -> Unit,
    val onDismissResult: () -> Unit,
    val onStart: () -> Unit,
    val onResumeSaved: () -> Unit,
    /** Chip "Chế độ": Tự động → Độc lập → Ghép điện thoại. */
    val onCycleMode: () -> Unit,
    /** Nút trên thẻ chế độ Ghép: primary = hành động chính, false = Huỷ / Để sau. */
    val onPrompt: (StartPrompt, Boolean) -> Unit,
)

/**
 * [ready] = false: RunRepository chưa nạp (ngay sau khi mở app, MainActivity nạp sau khung hình đầu); phiên điện thoại
 * vẫn hiện ngay, màn hình chờ thì hiện tên app cho tới khi nạp xong.
 */
@Composable
fun WatchApp(actions: WatchActions, hasSpeaker: Boolean, ready: Boolean = true) {
    val phone by WatchRepository.state.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val solo by WatchRepository.solo.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val countdown by RunRepository.countdown.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val prefs by RunRepository.prefs.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val isSolo = solo != null
    val s = shownState(phone, solo)
    val t = if (s != null) WearText.forId(s.lang) else WearText.forLang(prefs.lang)
    Box(Modifier.fillMaxSize().background(Bg)) {
        when {
            s == null || s.ph == SessionPhase.IDLE.id -> IdleOrPrompt(prefs, hasSpeaker, ready, actions)
            s.ph == SessionPhase.ENDED.id ->
                ResultScreen(s, t, if (isSolo) WatchRepository.soloResult else null, actions.onDismissResult)
            isSolo && s.ph == SessionPhase.ARMING.id -> ArmingScreen(t, actions.onCommand)
            isActivePhase(s.ph) -> RunPager(s, t, actions.onCommand)
            else -> IdleOrPrompt(prefs, hasSpeaker, ready, actions)
        }
        val n = countdown
        if (isSolo && n != null) CountdownOverlay(n, t)
    }
}

// ---------------------------------------------------------------------------------------------- màn hình chờ

@Composable
private fun IdleOrPrompt(prefs: Prefs, hasSpeaker: Boolean, ready: Boolean, actions: WatchActions) {
    if (!ready) {
        // Khung hình đầu (trước RunRepository.init): chỉ tên app, giống màn hình khởi động.
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("ZoobieRun", color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        return
    }
    val prompt by WatchRepository.prompt.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val p = prompt
    if (p != null) PromptScreen(p, WearText.forLang(prefs.lang), actions.onPrompt) else IdlePager(prefs, hasSpeaker, actions)
}

/** Thẻ toàn màn hình của chế độ Ghép (chờ điện thoại / không thấy điện thoại / khuyên dùng Ghép). */
@Composable
private fun PromptScreen(p: StartPrompt, t: WearText, onPrompt: (StartPrompt, Boolean) -> Unit) {
    val (title, body, primary) = when (p) {
        StartPrompt.WAIT_PHONE_OPENING -> Triple(t.waitPhoneTitle, t.waitPhoneOpening, null)
        StartPrompt.WAIT_PHONE_OPENED -> Triple(t.waitPhoneTitle, t.waitPhoneOpened, null)
        StartPrompt.WAIT_PHONE_MANUAL -> Triple(t.waitPhoneTitle, t.waitPhoneManual, null)
        StartPrompt.NO_PHONE -> Triple(t.noPhoneTitle, t.noPhoneBody, t.runSolo)
        StartPrompt.SUGGEST_PAIRED -> Triple(null, t.suggestBody, t.usePaired)
    }
    val small = isSmallScreen()
    // Box căn giữa, Column cuộn được (chữ dài / tiếng Nhật trên màn hình nhỏ không bị cắt).
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .padding(horizontal = if (small) 22.dp else 28.dp, vertical = if (small) 26.dp else 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (title != null) {
                Text(title, color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
            }
            Text(body, color = TextMain, fontSize = 13.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            if (primary != null) {
                Button(
                    onClick = { onPrompt(p, true) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(primary, maxLines = 1) },
                )
                Spacer(Modifier.height(4.dp))
            }
            FilledTonalButton(
                onClick = { onPrompt(p, false) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (p == StartPrompt.SUGGEST_PAIRED) t.later else t.cancel, maxLines = 1) },
            )
        }
    }
}

/** Chip "Chế độ" (nhãn ngắn). */
private fun modeName(m: WatchRunMode, t: WearText): String = when (m) {
    WatchRunMode.AUTO -> t.modeAuto
    WatchRunMode.SOLO -> t.modeSolo
    WatchRunMode.PAIRED -> t.modePaired
}

/** Dòng nhỏ dưới nút Bắt đầu: Bắt đầu sẽ chạy ghép (tiết kiệm pin) hay không thấy điện thoại. null = không hiện. */
private fun modeStatus(m: WatchRunMode, r: PhoneReach, t: WearText): Pair<String, Color>? =
    when (plan_watch_start(m, r)) {
        WatchStartPlan.PAIRED -> t.pairedSaving to Accent
        WatchStartPlan.ASK_SOLO -> t.noPhoneShort to Warning
        WatchStartPlan.SOLO -> null
    }

/** Trang 1: Bắt đầu + tuỳ chọn nhanh; trang 2 (vuốt lên): lịch sử ngắn. */
@Composable
private fun IdlePager(prefs: Prefs, hasSpeaker: Boolean, actions: WatchActions) {
    val t = WearText.forLang(prefs.lang)
    val pager = rememberPagerState(pageCount = { 2 })
    Box(Modifier.fillMaxSize()) {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            if (page == 0) IdleStartPage(prefs, t, hasSpeaker, actions) else HistoryPage(t)
        }
        PageDots(current = pager.currentPage, count = 2, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp))
    }
}

@Composable
private fun IdleStartPage(prefs: Prefs, t: WearText, hasSpeaker: Boolean, actions: WatchActions) {
    val saved by RunRepository.saved.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val mode by WearSettings.mode.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val reach by PhoneProximity.reach.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val status = modeStatus(mode, reach, t)
    val game = game_settings(prefs)
    val small = isSmallScreen()
    Box(Modifier.fillMaxSize()) {
        TimeText()
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (saved != null) {
                Chip(t.resumeSaved, onClick = actions.onResumeSaved)
            } else if (!small) {
                Text("ZoobieRun", color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(if (small) 4.dp else 6.dp))
            Button(
                onClick = actions.onStart,
                modifier = Modifier.width(124.dp).height(if (small) 46.dp else 52.dp),
                label = {
                    Text(
                        t.start,
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                },
            )
            if (status != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    status.first,
                    color = status.second,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(if (status != null) 4.dp else 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                // Thời lượng: core RunConfig.durationOptionsMin (5/10/20/30), lưu vào preset "custom".
                Chip("${game.durationMin}'", onClick = { RunRepository.updatePrefs(::nextDuration) })
                Chip(difficultyName(prefs.difficulty, t), onClick = { RunRepository.updatePrefs(::nextDifficulty) })
                Chip(prefs.lang.id.uppercase(Locale.ROOT), onClick = { RunRepository.setLanguage(nextLang(prefs.lang)) })
            }
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                // Chế độ: Tự động / Độc lập / Ghép điện thoại (WearSettings, lưu trên đồng hồ).
                Chip(modeName(mode, t), onClick = actions.onCycleMode)
                // Bảng màu: chấm màu accent, chạm để đổi sang bảng kế tiếp (ThemeStore, lưu trên đồng hồ).
                val context = LocalContext.current
                Chip(
                    "●",
                    onClick = { ThemeStore.select(context, ThemePalettes.next(CurrentPalette).id) },
                    description = CurrentPalette.name(prefs.lang),
                )
                if (hasSpeaker) {
                    Chip(
                        t.voice,
                        onClick = { RunRepository.updatePrefs { it.copy(voice = !it.voice) } },
                        active = prefs.voice,
                    )
                }
            }
        }
    }
}

private fun nextDuration(p: Prefs): Prefs {
    val opts = RunRepository.runConfig.durationOptionsMin.ifEmpty { PrefsConfig.durationOptionsMin }
    val cur = game_settings(p).durationMin
    val next = opts[(opts.indexOf(cur) + 1).mod(opts.size)]
    // Giữ số zombie / tốc độ của preset đang chọn, chỉ đổi thời lượng.
    val base = if (p.preset == PresetId.CUSTOM) p.custom else PrefsConfig.presets.getValue(p.preset)
    return p.copy(preset = PresetId.CUSTOM, custom = base.copy(durationMin = next))
}

private fun nextDifficulty(p: Prefs): Prefs {
    val all = Difficulty.entries
    return p.copy(difficulty = all[(all.indexOf(p.difficulty) + 1) % all.size])
}

/** Thứ tự VI, JA, EN. */
private fun nextLang(l: Lang): Lang = when (l) {
    Lang.VI -> Lang.JA
    Lang.JA -> Lang.EN
    Lang.EN -> Lang.VI
}

private fun difficultyName(d: Difficulty, t: WearText): String = when (d) {
    Difficulty.EASY -> t.easy
    Difficulty.NORMAL -> t.normal
    Difficulty.HARD -> t.hard
}

/** Nút nhỏ dạng viên thuốc (chạm để đổi giá trị). active = false: chữ mờ + "✕" (tắt). */
@Composable
private fun Chip(text: String, onClick: () -> Unit, active: Boolean = true, description: String? = null) {
    val shape = RoundedCornerShape(15.dp)
    Box(
        Modifier
            .height(30.dp)
            .clip(shape)
            .background(SurfaceRaised, shape)
            .clickable(onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (active) text else "$text ✕",
            color = if (active) Accent else Muted,
            fontSize = 13.sp,
            maxLines = 1,
        )
    }
}

/** Lịch sử ngắn: tối đa 4 phiên gần nhất (ngày, quãng đường, kết quả). */
@Composable
private fun HistoryPage(t: WearText) {
    val runs by RunRepository.runs.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    Column(
        Modifier.fillMaxSize().padding(horizontal = 30.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(t.history, color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        if (runs.isEmpty()) {
            Text(t.historyEmpty, color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
        } else {
            // Màn hình nhỏ (192 dp): 3 dòng để không tràn mép tròn.
            val rows = if (isSmallScreen()) HISTORY_ROWS_SMALL else HISTORY_ROWS
            for (r in runs.take(rows)) HistoryRow(r, t)
        }
    }
}

private const val HISTORY_ROWS = 4
private const val HISTORY_ROWS_SMALL = 3

/** Đồng hồ nhỏ (~192 dp): bớt chữ / thu nút để nội dung không lấn TimeText và mép tròn. */
@Composable
private fun isSmallScreen(): Boolean = LocalConfiguration.current.screenHeightDp < SMALL_SCREEN_DP

private const val SMALL_SCREEN_DP = 210

@Composable
private fun HistoryRow(r: RunRecord, t: WearText) {
    val (label, color) = when (r.result) {
        RunResult.SURVIVED -> t.survived to Accent
        RunResult.CAUGHT -> t.caught to Danger
        RunResult.ABORTED -> t.ended to Muted
    }
    Column(Modifier.padding(vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(formatRunDate(r.startedAt), color = Muted, fontSize = 11.sp, maxLines = 1)
        Text(
            "${formatDistance(r.distanceM.roundToInt())} · $label",
            color = color,
            fontSize = 13.sp,
            maxLines = 1,
        )
    }
}

private fun formatRunDate(ms: Long): String =
    SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(ms))

// ---------------------------------------------------------------------------------------------- chờ GPS / đếm ngược

/** Phiên solo đang ARMING: chờ mẫu GPS hợp lệ (dịch vụ tự đếm ngược khi có), nút Huỷ. */
@Composable
private fun ArmingScreen(t: WearText, onCommand: (WatchCommand) -> Unit) {
    val view by RunRepository.view.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val v = view
    val acc = v?.fix?.accuracy ?: v?.rawAccuracy
    Box(Modifier.fillMaxSize()) {
        RadarDial(threat = "none", blips = emptyList(), headingUp = false, modifier = Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize().padding(horizontal = 30.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (v?.mock == true) Text(t.mock, color = Warning, fontSize = 12.sp)
            Text(t.arming, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            if (acc != null && acc.isFinite()) {
                Text(String.format(Locale.US, t.gpsAccuracy, acc.roundToInt()), color = Muted, fontSize = 13.sp)
            }
            val err = v?.takeIf { !it.mock && it.gps != GpsStatus.WAITING && it.gps != GpsStatus.OK }
                ?.let { RunRepository.i18n.gpsMessage(it.gps) }
            if (err != null) {
                Text(err, color = Warning, fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 3)
            }
            Spacer(Modifier.height(10.dp))
            FilledTonalButton(
                onClick = { onCommand(WatchCommand.END) },
                label = { Text(t.cancel) },
            )
        }
    }
}

/** 3, 2, 1, rồi "Chạy!" (RunRepository.countdown; rung mỗi giây do RunRepository). */
@Composable
private fun CountdownOverlay(n: Int, t: WearText) {
    Box(Modifier.fillMaxSize().background(Color(0xCC080B0E)), contentAlignment = Alignment.Center) {
        Text(
            if (n > 0) n.toString() else t.go,
            color = if (n > 0) TextMain else Accent,
            fontSize = if (n > 0) 80.sp else 40.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

// ---------------------------------------------------------------------------------------------- đang chạy

@Composable
private fun RunPager(s: WatchState, t: WearText, onCommand: (WatchCommand) -> Unit) {
    // Vuốt dọc (không dùng ngang để khỏi tranh cử chỉ vuốt-phải-để-thoát của Wear OS).
    // Radar → vật phẩm (EXP) → điều khiển.
    val pager = rememberPagerState(pageCount = { RUN_PAGES })
    Box(Modifier.fillMaxSize()) {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            when (page) {
                0 -> RadarPage(s, t)
                1 -> ItemsPage(s, t, onCommand)
                else -> ControlsPage(s, t, onCommand)
            }
        }
        PageDots(
            current = pager.currentPage,
            count = RUN_PAGES,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp),
        )
    }
}

@Composable
private fun PageDots(current: Int, count: Int, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(count) { i ->
            Box(
                Modifier.size(5.dp).background(if (i == current) TextMain else Outline, CircleShape),
            )
        }
    }
}

@Composable
private fun RadarPage(s: WatchState, t: WearText) {
    val hr by WatchRepository.heartRate.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val event by WatchRepository.lastEvent.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    Box(Modifier.fillMaxSize()) {
        RadarDial(
            threat = s.th,
            blips = s.zs,
            headingUp = s.hd,
            modifier = Modifier.fillMaxSize(),
            frozen = (s.fz ?: 0) > 0,
        )
        ExpPulse(s.rx ?: 0, Modifier.align(Alignment.TopCenter).padding(top = 30.dp))
        // Chữ ở trên và dưới tâm để chấm zombie gần (quanh tâm) không bị che.
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val label = when (s.ph) {
                SessionPhase.ARMING.id -> t.arming
                SessionPhase.PAUSED.id -> t.pausedLabel
                else -> if (s.ro == true) t.noRoads else null // không có dữ liệu đường: zombie đuổi thẳng
            }
            if (label != null) Text(label, color = Warning, fontSize = 12.sp, maxLines = 1)
            Text(
                formatClock(s.rem),
                color = TextMain,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(40.dp))
            // Nền tối mờ sau chữ để đọc được khi chấm zombie nằm ngay dưới.
            Column(
                Modifier
                    .background(TextPill, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "${formatDistance(s.dist)} · ${formatPace(s.pace)}",
                    color = TextMain,
                    fontSize = 13.sp,
                    maxLines = 1,
                )
                val bpm = hr
                val nearest = s.nd
                val line = buildString {
                    if (bpm != null) append("♥ ").append(bpm)
                    if (nearest != null) {
                        if (isNotEmpty()) append("  ")
                        append(t.zombie).append(' ').append(nearest).append(" m")
                    }
                }
                if (line.isNotEmpty()) {
                    Text(line, color = if (nearest != null) threatColor(s.th) else Muted, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
        EventBanner(event, Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp, start = 28.dp, end = 28.dp))
    }
}

/**
 * "+1 EXP" nổi lên rồi mờ dần (~1,4 s) mỗi lần EXP của phiên tăng. Một lần cho mỗi lần tăng, không lặp. Chỉ chạy khi
 * UI đang được vẽ: state chỉ thu thập khi RESUMED và đồng hồ khung hình của Compose dừng khi màn hình tắt; alpha /
 * dịch chuyển đọc trong graphicsLayer nên không recompose theo từng khung hình.
 */
@Composable
private fun ExpPulse(runExp: Int, modifier: Modifier) {
    var seen by remember { mutableIntStateOf(runExp) }
    var gained by remember { mutableIntStateOf(0) }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(runExp) {
        val d = runExp - seen
        seen = runExp
        if (d <= 0) return@LaunchedEffect
        gained = d
        progress.snapTo(0f)
        progress.animateTo(1f, tween(durationMillis = EXP_PULSE_MS, easing = LinearOutSlowInEasing))
        gained = 0
    }
    if (gained > 0) {
        Text(
            "+$gained EXP",
            modifier = modifier.graphicsLayer {
                val p = progress.value
                alpha = if (p < 0.6f) 1f else (1f - p) / 0.4f
                translationY = -p * 14.dp.toPx()
                val sc = 1f + 0.25f * (1f - p)
                scaleX = sc
                scaleY = sc
            },
            color = Accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

private const val EXP_PULSE_MS = 1_400
private const val RUN_PAGES = 3

/** Vật phẩm theo thứ tự hiển thị (giá tăng dần), kèm biểu tượng. */
private val ITEM_ICONS = listOf(
    ItemKind.FREEZE to "❄️",
    ItemKind.DECOY to "🎯",
    ItemKind.SMITE to "⚡",
    ItemKind.BOMB to "💣",
)

private fun itemName(k: ItemKind, t: WearText): String = when (k) {
    ItemKind.FREEZE -> t.itemFreeze
    ItemKind.DECOY -> t.itemDecoy
    ItemKind.SMITE -> t.itemSmite
    ItemKind.BOMB -> t.itemBomb
}

/**
 * Trang vật phẩm: ví EXP, 4 nút tròn (❄️5 🎯10 ⚡15 💣20) bật theo WatchState.us (core quyết định: pha, EXP, hồi chiêu,
 * bom 1 lần/phiên), dòng hồi chiêu / đóng băng còn lại. Chạm → MainActivity (solo: RunRepository.useItem; ghép: lệnh
 * lên điện thoại) rung xác nhận; lý do thất bại hiện ở đáy.
 */
@Composable
private fun ItemsPage(s: WatchState, t: WearText, onCommand: (WatchCommand) -> Unit) {
    val event by WatchRepository.lastEvent.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val small = isSmallScreen()
    val btn = if (small) 46.dp else 54.dp
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("EXP ", color = Muted, fontSize = 12.sp)
                Text((s.exp ?: 0).toString(), color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                val rx = s.rx
                if (rx != null && rx > 0) {
                    Text(
                        if (s.mock) "  +$rx ${t.mockExp}" else "  +$rx",
                        color = if (s.mock) Warning else Muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(if (small) 4.dp else 6.dp))
            for (row in ITEM_ICONS.chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(if (small) 8.dp else 12.dp)) {
                    for ((kind, icon) in row) {
                        ItemButton(
                            icon = icon,
                            cost = kind.cost,
                            name = itemName(kind, t),
                            enabled = itemEnabled(s, kind),
                            size = btn,
                            onClick = { onCommand(WatchCommand.use(kind)) },
                        )
                    }
                }
                Spacer(Modifier.height(if (small) 6.dp else 8.dp))
            }
            val fz = s.fz ?: 0
            val cd = s.cd ?: 0
            val status = when {
                fz > 0 -> String.format(Locale.US, t.frozen, fz) to Icy
                cd > 0 -> String.format(Locale.US, t.cooldown, cd) to Muted
                else -> null
            }
            Text(
                status?.first ?: t.items,
                color = status?.second ?: Muted,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
        EventBanner(event, Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp, start = 28.dp, end = 28.dp))
    }
}

/** Nút tròn: biểu tượng + giá EXP. Tắt (không đủ EXP / hồi chiêu / không chạy): mờ, không bấm được. */
@Composable
private fun ItemButton(icon: String, cost: Int, name: String, enabled: Boolean, size: Dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (enabled) SurfaceRaised else SurfaceBg, CircleShape)
            .border(2.dp, if (enabled) Accent else Outline.copy(alpha = 0.5f), CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "$name $cost EXP" },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer { alpha = if (enabled) 1f else DISABLED_ALPHA },
        ) {
            Text(icon, fontSize = 18.sp, maxLines = 1)
            Text(cost.toString(), color = if (enabled) Accent else Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private const val DISABLED_ALPHA = 0.4f

/** Câu ngắn của sự kiện (đã dịch trên điện thoại) hiện 3 s ở đáy màn hình. */
@Composable
private fun EventBanner(entry: WatchEventEntry?, modifier: Modifier) {
    var visibleSeq by remember { mutableStateOf(-1L) }
    LaunchedEffect(entry?.seq) {
        val e = entry ?: return@LaunchedEffect
        if (e.event.msg.isNullOrBlank()) return@LaunchedEffect
        val age = SystemClock.elapsedRealtime() - e.atElapsedMs
        if (age >= EVENT_BANNER_MS) return@LaunchedEffect
        visibleSeq = e.seq
        delay(EVENT_BANNER_MS - age)
        visibleSeq = -1L
    }
    val msg = entry?.event?.msg
    if (entry != null && entry.seq == visibleSeq && msg != null) {
        Text(
            msg,
            modifier = modifier.background(Color(0xCC151C22), CircleShape).padding(horizontal = 10.dp, vertical = 3.dp),
            color = TextMain,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

@Composable
private fun ControlsPage(s: WatchState, t: WearText, onCommand: (WatchCommand) -> Unit) {
    var confirmEnd by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (confirmEnd) {
            Text(t.confirmEnd, color = TextMain, fontSize = 15.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    confirmEnd = false
                    onCommand(WatchCommand.END)
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = OnSignal),
                label = { Text(t.end) },
            )
            Spacer(Modifier.height(6.dp))
            FilledTonalButton(
                onClick = { confirmEnd = false },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(t.cancel) },
            )
        } else {
            when (s.ph) {
                SessionPhase.RUNNING.id -> Button(
                    onClick = { onCommand(WatchCommand.PAUSE) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(t.pause) },
                )
                SessionPhase.PAUSED.id -> Button(
                    onClick = { onCommand(WatchCommand.RESUME) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(t.resume) },
                )
                else -> Unit // ARMING: chỉ có Kết thúc
            }
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(
                onClick = { confirmEnd = true },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(t.end) },
            )
        }
    }
}

@Composable
private fun ResultScreen(s: WatchState, t: WearText, result: RunResult?, onDismiss: () -> Unit) {
    val title = resultTitle(s, t, result)
    val titleColor = when (title) {
        t.caught -> Danger
        t.survived -> Accent
        else -> TextMain
    }
    Box(Modifier.fillMaxSize()) {
        TimeText()
        Column(
            Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = if (isSmallScreen()) 18.dp else 30.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, color = titleColor, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            StatLine(t.distance, formatDistance(s.dist))
            StatLine(t.time, formatClock(s.el))
            StatLine(t.pace, formatPace(s.pace))
            Spacer(Modifier.height(8.dp))
            Button(onClick = onDismiss, label = { Text(t.ok) })
        }
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Text("$label: $value", color = TextMain, fontSize = 13.sp, maxLines = 1)
}
