// Giao diện đồng hồ (Compose for Wear OS Material3). Một nguồn hiển thị: WatchState —
// phiên solo trên đồng hồ (WatchRepository.solo, dựng từ RunRepository.view) ưu tiên, không thì phiên trên điện thoại
// (WatchRepository.state). Chọn màn hình theo WatchState.ph:
// không có / idle → màn hình chờ (Bắt đầu, vuốt lên: tuỳ chọn, rồi lịch sử), arming (solo) → chờ GPS + đếm ngược,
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import com.thientn.zombierun.R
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.pager.VerticalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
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
import com.thientn.zombierun.core.ThreatLevel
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
private const val APP_NAME = "Run or Rot"
private val TextPill = Color(0xEB080B0E)

/** Hành động từ UI (MainActivity quyết định gửi lên điện thoại hay vào RunRepository). */
class WatchActions(
    val onCommand: (WatchCommand) -> Unit,
    val onDismissResult: () -> Unit,
    val onStart: () -> Unit,
    val onResumeSaved: () -> Unit,
    /** Ô "Chế độ": Tự động → Độc lập → Ghép điện thoại. */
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
            Label(APP_NAME, Accent, 18.sp, weight = FontWeight.ExtraBold)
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
    val warn = p == StartPrompt.NO_PHONE
    val small = isSmallScreen()
    // Box căn giữa, Column cuộn được (chữ dài / tiếng Nhật trên màn hình nhỏ không bị cắt).
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .padding(horizontal = if (small) 22.dp else 28.dp, vertical = if (small) 22.dp else 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Biểu tượng điện thoại: vàng cảnh báo khi không thấy điện thoại, accent cho các thẻ còn lại.
            Box(
                Modifier.size(30.dp).card(CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(Glyph.PHONE, if (warn) Warning else Accent, 17.dp)
            }
            Spacer(Modifier.height(4.dp))
            if (title != null) {
                Label(
                    title,
                    if (warn) Warning else Accent,
                    14.sp,
                    weight = FontWeight.Bold,
                    align = TextAlign.Center,
                )
                Spacer(Modifier.height(3.dp))
            }
            Label(body, TextMain, 12.sp, align = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            if (primary != null) {
                CapsuleButton(primary, onClick = { onPrompt(p, true) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(5.dp))
            }
            CapsuleButton(
                if (p == StartPrompt.SUGGEST_PAIRED) t.later else t.cancel,
                onClick = { onPrompt(p, false) },
                modifier = Modifier.fillMaxWidth(),
                filled = false,
                height = 36.dp,
                weight = FontWeight.Medium,
            )
        }
    }
}

/** Ô "Chế độ" (nhãn ngắn). */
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

/** Trang 1: Bắt đầu + thời lượng / độ khó; trang 2 (vuốt lên): tuỳ chọn; trang 3: lịch sử ngắn. */
@Composable
private fun IdlePager(prefs: Prefs, hasSpeaker: Boolean, actions: WatchActions) {
    val t = WearText.forLang(prefs.lang)
    val pager = rememberPagerState(pageCount = { IDLE_PAGES })
    Box(Modifier.fillMaxSize()) {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            when (page) {
                0 -> IdleStartPage(prefs, t, actions)
                1 -> OptionsPage(prefs, t, hasSpeaker, actions)
                else -> HistoryPage(t)
            }
        }
        PageDots(
            current = pager.currentPage,
            count = IDLE_PAGES,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp),
        )
    }
}

private const val IDLE_PAGES = 3

/**
 * Tranh minh hoạ (cùng bộ với thẻ chế độ của điện thoại) ở nửa trên. Độ mờ dần xuống nền nằm sẵn trong kênh alpha của
 * ảnh: không phủ lớp gradient (Brush) lên trên, vì lớp đó làm máy ảo Wear OS của CI tắt đột ngột.
 */
@Composable
private fun HeroArt(modifier: Modifier) {
    Image(
        painter = painterResource(R.drawable.wear_hero),
        contentDescription = null,
        modifier = modifier.fillMaxWidth(),
        alignment = Alignment.TopCenter,
        contentScale = ContentScale.FillWidth,
    )
}

@Composable
private fun IdleStartPage(prefs: Prefs, t: WearText, actions: WatchActions) {
    val saved by RunRepository.saved.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val mode by WearSettings.mode.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val reach by PhoneProximity.reach.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val status = modeStatus(mode, reach, t)
    val game = game_settings(prefs)
    val small = isSmallScreen()
    Box(Modifier.fillMaxSize()) {
        HeroArt(Modifier.align(Alignment.TopCenter))
        TimeText()
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Đẩy cụm nút xuống dưới phần tranh.
            Spacer(Modifier.height(if (small) 26.dp else 36.dp))
            if (saved != null) {
                CapsuleButton(
                    t.resumeSaved,
                    onClick = actions.onResumeSaved,
                    filled = false,
                    glyph = Glyph.PLAY,
                    height = 28.dp,
                    fontSize = 12.sp,
                )
            } else {
                Label(APP_NAME, Accent, if (small) 16.sp else 18.sp, weight = FontWeight.ExtraBold, maxLines = 1)
            }
            Spacer(Modifier.height(if (small) 4.dp else 6.dp))
            CapsuleButton(
                t.start.uppercase(Locale.ROOT),
                onClick = actions.onStart,
                modifier = Modifier.width(if (small) 124.dp else 136.dp),
                glyph = Glyph.PLAY,
                height = if (small) 44.dp else 48.dp,
                fontSize = 16.sp,
                weight = FontWeight.ExtraBold,
            )
            if (status != null) {
                Spacer(Modifier.height(3.dp))
                Label(status.first, status.second, 10.sp, weight = FontWeight.Medium, align = TextAlign.Center, maxLines = 2)
            }
            Spacer(Modifier.height(if (status != null) 4.dp else 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // Thời lượng: core RunConfig.durationOptionsMin (5/10/20/30), lưu vào preset "custom".
                Chip(onClick = { RunRepository.updatePrefs(::nextDuration) }) {
                    GlyphIcon(Glyph.CLOCK, Accent, 13.dp)
                    Spacer(Modifier.width(4.dp))
                    Label("${game.durationMin}'", TextMain, 13.sp, weight = FontWeight.Bold, maxLines = 1)
                }
                // Độ khó: số đầu lâu như app điện thoại (1 = Dễ, 2 = Vừa, 3 = Khó).
                Chip(
                    onClick = { RunRepository.updatePrefs(::nextDifficulty) },
                    description = difficultyName(prefs.difficulty, t),
                ) {
                    Label("💀".repeat(difficultyLevel(prefs.difficulty)), TextMain, 12.sp, maxLines = 1)
                    Spacer(Modifier.width(4.dp))
                    Label(difficultyName(prefs.difficulty, t), TextMain, 12.sp, weight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}

/** Trang tuỳ chọn: các ô tròn (chế độ, ngôn ngữ, màu giao diện, giọng đọc); chạm để đổi sang giá trị kế tiếp. */
@Composable
private fun OptionsPage(prefs: Prefs, t: WearText, hasSpeaker: Boolean, actions: WatchActions) {
    val mode by WearSettings.mode.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val context = LocalContext.current
    val small = isSmallScreen()
    val tile = if (small) 42.dp else 48.dp
    val cell = if (small) 72.dp else 82.dp
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row {
            // Chế độ: Tự động / Độc lập / Ghép điện thoại (WearSettings, lưu trên đồng hồ).
            OptionTile(modeName(mode, t), tile, cell, onClick = actions.onCycleMode) {
                when (mode) {
                    WatchRunMode.AUTO -> Label("A", Accent, 20.sp, weight = FontWeight.ExtraBold)
                    WatchRunMode.SOLO -> GlyphIcon(Glyph.WATCH, Accent, tile * 0.5f)
                    WatchRunMode.PAIRED -> GlyphIcon(Glyph.PHONE, Accent, tile * 0.5f)
                }
            }
            // Ngôn ngữ: VI → JA → EN.
            OptionTile(langName(prefs.lang), tile, cell, onClick = { RunRepository.setLanguage(nextLang(prefs.lang)) }) {
                Label(prefs.lang.id.uppercase(Locale.ROOT), Accent, 15.sp, weight = FontWeight.ExtraBold)
            }
        }
        Spacer(Modifier.height(if (small) 5.dp else 8.dp))
        Row {
            // Bảng màu: chấm màu accent, chạm để đổi sang bảng kế tiếp (ThemeStore, lưu trên đồng hồ).
            OptionTile(
                CurrentPalette.name(prefs.lang),
                tile,
                cell,
                onClick = { ThemeStore.select(context, ThemePalettes.next(CurrentPalette).id) },
            ) {
                Box(Modifier.size(tile * 0.42f).background(Accent, CircleShape))
            }
            if (hasSpeaker) {
                OptionTile(
                    t.voice,
                    tile,
                    cell,
                    onClick = { RunRepository.updatePrefs { it.copy(voice = !it.voice) } },
                    active = prefs.voice,
                ) {
                    GlyphIcon(Glyph.SPEAKER, if (prefs.voice) Accent else Muted, tile * 0.5f)
                }
            }
        }
    }
}

/** Ô tuỳ chọn tròn + tên giá trị đang chọn ở dưới. active = false (tắt): mờ, gạch chéo. */
@Composable
private fun OptionTile(
    caption: String,
    size: Dp,
    cellWidth: Dp,
    onClick: () -> Unit,
    active: Boolean = true,
    content: @Composable () -> Unit,
) {
    Column(Modifier.width(cellWidth), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .card(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = caption },
            contentAlignment = Alignment.Center,
        ) {
            content()
            if (!active) GlyphIcon(Glyph.CLOSE, Muted, size * 0.8f)
        }
        Spacer(Modifier.height(2.dp))
        Label(
            caption,
            if (active) TextMain else Muted,
            10.sp,
            weight = FontWeight.Medium,
            align = TextAlign.Center,
            maxLines = 1,
        )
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

/** Tên ngôn ngữ viết bằng chính ngôn ngữ đó. */
private fun langName(l: Lang): String = when (l) {
    Lang.VI -> "Tiếng Việt"
    Lang.JA -> "日本語"
    Lang.EN -> "English"
}

private fun difficultyName(d: Difficulty, t: WearText): String = when (d) {
    Difficulty.EASY -> t.easy
    Difficulty.NORMAL -> t.normal
    Difficulty.HARD -> t.hard
}

private fun difficultyLevel(d: Difficulty): Int = when (d) {
    Difficulty.EASY -> 1
    Difficulty.NORMAL -> 2
    Difficulty.HARD -> 3
}

/** Nút nhỏ dạng viên thuốc có viền (chạm để đổi giá trị). */
@Composable
private fun Chip(onClick: () -> Unit, description: String? = null, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier
            .height(30.dp)
            .clip(PillShape)
            .card(PillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Lịch sử ngắn: tối đa 4 phiên gần nhất (kết quả, quãng đường, ngày). */
@Composable
private fun HistoryPage(t: WearText) {
    val runs by RunRepository.runs.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val small = isSmallScreen()
    Column(
        Modifier.fillMaxSize().padding(horizontal = if (small) 26.dp else 30.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(Glyph.CLOCK, Accent, 14.dp)
            Spacer(Modifier.width(5.dp))
            Label(t.history, Accent, 15.sp, weight = FontWeight.ExtraBold, maxLines = 1)
        }
        Spacer(Modifier.height(5.dp))
        if (runs.isEmpty()) {
            Label(t.historyEmpty, Muted, 12.sp, align = TextAlign.Center)
        } else {
            // Màn hình nhỏ (192 dp): 3 dòng để không tràn mép tròn.
            val rows = if (small) HISTORY_ROWS_SMALL else HISTORY_ROWS
            for (r in runs.take(rows)) {
                HistoryRow(r, t)
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

private const val HISTORY_ROWS = 4
private const val HISTORY_ROWS_SMALL = 3

/** Đồng hồ nhỏ (~192 dp): bớt chữ / thu nút để nội dung không lấn TimeText và mép tròn. */
@Composable
private fun isSmallScreen(): Boolean = LocalConfiguration.current.screenHeightDp < SMALL_SCREEN_DP

private const val SMALL_SCREEN_DP = 210

/** Màu + biểu tượng theo kết quả phiên (giống app điện thoại: sống sót = accent, bị bắt = đỏ, dừng = vàng cờ). */
private fun resultBadge(r: RunResult): Pair<Glyph, Color> = when (r) {
    RunResult.SURVIVED -> Glyph.CHECK to Accent
    RunResult.CAUGHT -> Glyph.CLOSE to Danger
    RunResult.ABORTED -> Glyph.FLAG to Warning
}

@Composable
private fun HistoryRow(r: RunRecord, t: WearText) {
    val (glyph, color) = resultBadge(r.result)
    val label = when (r.result) {
        RunResult.SURVIVED -> t.survived
        RunResult.CAUGHT -> t.caught
        RunResult.ABORTED -> t.ended
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(30.dp)
            .card(PillShape)
            .semantics { contentDescription = label }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Badge(glyph, color, OnSignal, 18.dp)
        Spacer(Modifier.width(6.dp))
        Label(formatDistance(r.distanceM.roundToInt()), TextMain, 12.sp, weight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.weight(1f))
        Label(formatRunDate(r.startedAt), Muted, 10.sp, maxLines = 1)
        Spacer(Modifier.width(4.dp))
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
            if (v?.mock == true) {
                WarnPill(t.mock)
                Spacer(Modifier.height(3.dp))
            }
            GlyphIcon(Glyph.PIN, Accent, 20.dp)
            Spacer(Modifier.height(2.dp))
            // Đã có GPS nhưng chưa có dữ liệu đường: không vào ván; tải lỗi thì báo + nút thử lại (dịch vụ cũng tự thử lại).
            val roadWait = v != null && v.fix != null && !v.roadReady
            val roadFailed = roadWait && v?.roadOffline == true
            Label(
                if (roadFailed) t.roadFailed else if (roadWait) t.roadLoading else t.arming,
                if (roadFailed) Warning else TextMain,
                if (roadWait) 13.sp else 15.sp,
                weight = FontWeight.Bold,
                align = TextAlign.Center,
                maxLines = 3,
            )
            if (roadFailed) {
                Spacer(Modifier.height(4.dp))
                Label(
                    t.retry,
                    OnSignal,
                    13.sp,
                    modifier = Modifier
                        .background(Accent, PillShape)
                        .clickable { RunRepository.retryRoads() }
                        .padding(horizontal = 14.dp, vertical = 5.dp),
                    weight = FontWeight.Bold,
                    maxLines = 1,
                )
            } else if (acc != null && acc.isFinite()) {
                Label(String.format(Locale.US, t.gpsAccuracy, acc.roundToInt()), Muted, 12.sp, maxLines = 1)
            }
            val err = v?.takeIf { !it.mock && it.gps != GpsStatus.WAITING && it.gps != GpsStatus.OK }
                ?.let { RunRepository.i18n.gpsMessage(it.gps) }
            if (err != null) {
                Label(err, Warning, 11.sp, align = TextAlign.Center, maxLines = 3)
            }
            Spacer(Modifier.height(8.dp))
            RoundIconButton(
                Glyph.CLOSE,
                t.cancel,
                onClick = { onCommand(WatchCommand.END) },
                style = RoundStyle.OUTLINE,
                size = 44.dp,
            )
        }
    }
}

/** Nhãn trạng thái dạng viên thuốc vàng (GPS giả, Tạm dừng, Đang chờ GPS). */
@Composable
private fun WarnPill(text: String) {
    Label(
        text,
        OnSignal,
        11.sp,
        modifier = Modifier.background(Warning, PillShape).padding(horizontal = 8.dp, vertical = 1.dp),
        weight = FontWeight.Bold,
        maxLines = 1,
    )
}

/** 3, 2, 1, rồi "Chạy!" trong vòng tròn accent (RunRepository.countdown; rung mỗi giây do RunRepository). */
@Composable
private fun CountdownOverlay(n: Int, t: WearText) {
    Box(Modifier.fillMaxSize().background(Color(0xE6080B0E)), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize(0.66f).border(7.dp, Accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (n > 0) {
                Label(n.toString(), TextMain, 72.sp, weight = FontWeight.ExtraBold, maxLines = 1)
            } else {
                Label(t.go, Accent, 30.sp, weight = FontWeight.ExtraBold, maxLines = 1)
            }
        }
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
                Modifier.size(5.dp).background(if (i == current) Accent else Outline, CircleShape),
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
            if (label != null) WarnPill(label)
            Label(formatClock(s.rem), TextMain, 32.sp, weight = FontWeight.ExtraBold, maxLines = 1)
            Spacer(Modifier.height(36.dp))
            // Nền tối mờ + viền mảnh sau chữ để đọc được khi chấm zombie nằm ngay dưới.
            Column(
                Modifier
                    .background(TextPill, CardShape)
                    .border(1.dp, Outline, CardShape)
                    .padding(horizontal = 11.dp, vertical = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Label(
                    "${formatDistance(s.dist)} · ${formatPace(s.pace)}",
                    TextMain,
                    13.sp,
                    weight = FontWeight.Bold,
                    maxLines = 1,
                )
                val bpm = hr
                val nearest = s.nd
                if (bpm != null || nearest != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (bpm != null) {
                            GlyphIcon(Glyph.HEART, Danger, 10.dp)
                            Spacer(Modifier.width(3.dp))
                            Label(bpm.toString(), TextMain, 12.sp, weight = FontWeight.Medium, maxLines = 1)
                        }
                        if (nearest != null) {
                            if (bpm != null) Spacer(Modifier.width(8.dp))
                            // TalkBack vẫn đọc "Zombie 38 m".
                            Label(
                                "🧟 $nearest m",
                                // Chưa có mức nguy hiểm: chữ trắng (màu vòng "an toàn" quá tối để đọc).
                                if (s.th == ThreatLevel.NONE.id) TextMain else threatColor(s.th),
                                12.sp,
                                modifier = Modifier.semantics { contentDescription = "${t.zombie} $nearest m" },
                                weight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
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
        Label(
            "+$gained EXP",
            Accent,
            14.sp,
            modifier = modifier.graphicsLayer {
                val p = progress.value
                alpha = if (p < 0.6f) 1f else (1f - p) / 0.4f
                translationY = -p * 14.dp.toPx()
                val sc = 1f + 0.25f * (1f - p)
                scaleX = sc
                scaleY = sc
            },
            weight = FontWeight.ExtraBold,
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("EXP ", Accent, 13.sp, weight = FontWeight.Bold)
                Label((s.exp ?: 0).toString(), Accent, 20.sp, weight = FontWeight.ExtraBold)
                val rx = s.rx
                if (rx != null && rx > 0) {
                    Label(
                        if (s.mock) "  +$rx ${t.mockExp}" else "  +$rx",
                        if (s.mock) Warning else Muted,
                        12.sp,
                        weight = FontWeight.Medium,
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
            Label(status?.first ?: t.items, status?.second ?: Muted, 11.sp, weight = FontWeight.Medium, maxLines = 1)
        }
        EventBanner(event, Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp, start = 28.dp, end = 28.dp))
    }
}

/** Nút tròn: biểu tượng + giá EXP (tia sét). Tắt (không đủ EXP / hồi chiêu / không chạy): mờ, không bấm được. */
@Composable
private fun ItemButton(icon: String, cost: Int, name: String, enabled: Boolean, size: Dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(SurfaceBg, CircleShape)
            .border(if (enabled) 1.5.dp else 1.dp, if (enabled) Accent else Outline, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "$name $cost EXP" },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.dimmed(!enabled)) {
            Label(icon, TextMain, 17.sp, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.BOLT, if (enabled) Accent else Muted, 9.dp)
                Spacer(Modifier.width(1.dp))
                Label(cost.toString(), if (enabled) Accent else Muted, 11.sp, weight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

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
        Label(
            msg,
            TextMain,
            11.sp,
            modifier = modifier
                .background(Color(0xE6151C22), CardShape)
                .border(1.dp, Outline, CardShape)
                .padding(horizontal = 10.dp, vertical = 3.dp),
            weight = FontWeight.Medium,
            align = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/** Trang điều khiển: nút tròn biểu tượng (Tạm dừng / Tiếp tục màu accent, Kết thúc màu đỏ) + chữ nhỏ dưới nút. */
@Composable
private fun ControlsPage(s: WatchState, t: WearText, onCommand: (WatchCommand) -> Unit) {
    var confirmEnd by remember { mutableStateOf(false) }
    val small = isSmallScreen()
    val btn = if (small) 52.dp else 60.dp
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (confirmEnd) {
            Badge(Glyph.FLAG, Danger, OnSignal, 28.dp)
            Spacer(Modifier.height(4.dp))
            Label(t.confirmEnd, TextMain, 14.sp, weight = FontWeight.Bold, align = TextAlign.Center, maxLines = 2)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                RoundIconButton(
                    Glyph.CLOSE,
                    t.cancel,
                    onClick = { confirmEnd = false },
                    style = RoundStyle.OUTLINE,
                    size = btn - 8.dp,
                    caption = true,
                )
                RoundIconButton(
                    Glyph.CHECK,
                    t.end,
                    onClick = {
                        confirmEnd = false
                        onCommand(WatchCommand.END)
                    },
                    style = RoundStyle.DANGER,
                    size = btn - 8.dp,
                    caption = true,
                )
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                when (s.ph) {
                    SessionPhase.RUNNING.id -> RoundIconButton(
                        Glyph.PAUSE,
                        t.pause,
                        onClick = { onCommand(WatchCommand.PAUSE) },
                        size = btn,
                        caption = true,
                    )
                    SessionPhase.PAUSED.id -> RoundIconButton(
                        Glyph.PLAY,
                        t.resume,
                        onClick = { onCommand(WatchCommand.RESUME) },
                        size = btn,
                        caption = true,
                    )
                    else -> Unit // ARMING: chỉ có Kết thúc
                }
                RoundIconButton(
                    Glyph.FLAG,
                    t.end,
                    onClick = { confirmEnd = true },
                    style = RoundStyle.DANGER,
                    size = btn,
                    caption = true,
                )
            }
        }
    }
}

/** Kết quả: huy hiệu tròn + tiêu đề in hoa theo màu kết quả + 3 ô số liệu + nút tròn OK. */
@Composable
private fun ResultScreen(s: WatchState, t: WearText, result: RunResult?, onDismiss: () -> Unit) {
    val title = resultTitle(s, t, result)
    val (glyph, color) = when (title) {
        t.caught -> resultBadge(RunResult.CAUGHT)
        t.survived -> resultBadge(RunResult.SURVIVED)
        else -> resultBadge(RunResult.ABORTED)
    }
    val small = isSmallScreen()
    Box(Modifier.fillMaxSize()) {
        TimeText()
        Column(
            Modifier.fillMaxSize().padding(horizontal = if (small) 14.dp else 18.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(if (small) 12.dp else 14.dp))
            Badge(glyph, color, OnSignal, if (small) 24.dp else 28.dp)
            Spacer(Modifier.height(3.dp))
            Label(
                title.uppercase(Locale.ROOT),
                color,
                if (small) 15.sp else 17.sp,
                weight = FontWeight.ExtraBold,
                align = TextAlign.Center,
                maxLines = 1,
            )
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StatTile(t.distance, formatDistance(s.dist), Modifier.weight(1f))
                StatTile(t.time, formatClock(s.el), Modifier.weight(1f))
                StatTile(t.pace, formatPace(s.pace), Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            RoundIconButton(Glyph.CHECK, t.ok, onClick = onDismiss, size = if (small) 40.dp else 44.dp)
        }
    }
}

/** Ô số liệu: giá trị đậm ở trên, nhãn mờ ở dưới. */
@Composable
private fun StatTile(label: String, value: String, modifier: Modifier) {
    Column(
        modifier.card(RoundedCornerShape(12.dp)).padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Label(value, TextMain, 13.sp, weight = FontWeight.Bold, maxLines = 1)
        Label(label, Muted, 8.sp, weight = FontWeight.Medium, maxLines = 1)
    }
}
