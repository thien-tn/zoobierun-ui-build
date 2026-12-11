package com.thientn.zombierun.ui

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
import androidx.compose.foundation.layout.safeDrawingPadding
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

/**
 * Chuỗi giao diện lấy từ core I18n theo prefs.lang (đổi trong Cài đặt). Chuỗi chưa có khoá trong core: i18n/AppText.kt.
 * Mỗi ngôn ngữ một instance riêng cho UI (RunRepository.i18n dùng cho dịch vụ/giọng nói).
 */
val LocalI18n = staticCompositionLocalOf { I18n(Lang.VI) }

/** Điều hướng khi không có phiên (IDLE). Khi có phiên, màn hình theo SessionView.phase. */
sealed interface Screen {
    data object Home : Screen
    data object History : Screen
    data object Settings : Screen
    /** Chọn giọng đọc (mở từ Cài đặt). */
    data object Voices : Screen
    /** Bản ghi lịch sử theo id (tìm trong RunRepository.runs lúc vẽ: lịch sử được nạp nền khi mở app). */
    data class Record(val id: String) : Screen
}

/**
 * Giữ màn hình đang mở qua thay đổi cấu hình (đổi ngôn ngữ/cỡ chữ/chế độ tối của máy, gập/mở máy gập...) và process
 * death: lưu thành chuỗi, bản ghi lịch sử lưu theo id rồi tìm lại trong RunRepository.runs lúc vẽ (không có thì hiện
 * Lịch sử; lịch sử nạp nền xong thì bản ghi tự hiện).
 */
private val ScreenSaver = Saver<Screen, String>(
    save = {
        when (it) {
            Screen.Home -> "home"
            Screen.History -> "history"
            Screen.Settings -> "settings"
            Screen.Voices -> "voices"
            is Screen.Record -> "rec:" + it.id
        }
    },
    restore = { s ->
        when {
            s == "history" -> Screen.History
            s == "settings" -> Screen.Settings
            s == "voices" -> Screen.Voices
            s.startsWith("rec:") -> Screen.Record(s.removePrefix("rec:"))
            else -> Screen.Home
        }
    },
)

internal val PRESETS = listOf(
    Triple(PresetId.WALK, StrKey.presetWalk, StrKey.presetWalkDesc),
    Triple(PresetId.JOG, StrKey.presetJog, StrKey.presetJogDesc),
    Triple(PresetId.RUN, StrKey.presetRun, StrKey.presetRunDesc),
    Triple(PresetId.CUSTOM, StrKey.presetCustom, StrKey.presetCustomDesc),
)

internal fun diffLabel(d: Difficulty?): StrKey = when (d) {
    Difficulty.EASY -> StrKey.diffEasy
    Difficulty.NORMAL -> StrKey.diffNormal
    Difficulty.HARD, null -> StrKey.diffHard
}

internal fun diffDesc(d: Difficulty): StrKey = when (d) {
    Difficulty.EASY -> StrKey.diffEasyDesc
    Difficulty.NORMAL -> StrKey.diffNormalDesc
    Difficulty.HARD -> StrKey.diffHardDesc
}

@Composable
fun ZoobieApp() {
    // Chỉ thu thập khi Activity ở STARTED: tắt màn hình thì không recompose / vẽ gì.
    val view by RunRepository.view.collectAsStateWithLifecycle()
    val prefs by RunRepository.prefs.collectAsStateWithLifecycle()
    val countdown by RunRepository.countdown.collectAsStateWithLifecycle()
    val i18n = remember(prefs.lang) { I18n(prefs.lang) }
    var screen by rememberSaveable(stateSaver = ScreenSaver) { mutableStateOf<Screen>(Screen.Home) }
    val v = view

    CompositionLocalProvider(LocalI18n provides i18n) {
        Box(Modifier.fillMaxSize().background(Bg)) {
            when (v?.phase ?: SessionPhase.IDLE) {
                SessionPhase.ARMING -> {
                    // Nạp MapLibre (thư viện native lớn) trong lúc chờ GPS, không ở lúc mở app.
                    EnsureMapLibre()
                    ArmingScreen(v!!)
                }
                SessionPhase.RUNNING, SessionPhase.PAUSED -> {
                    EnsureMapLibre() // phải trước MapView (RunScreen tạo MapView trong composition)
                    RunScreen(v!!)
                }
                SessionPhase.ENDED -> {
                    val rec = v!!.result
                    if (rec != null) {
                        ResultsScreen(
                            rec,
                            onHome = {
                                screen = Screen.Home
                                RunRepository.resetToIdle()
                            },
                            showAgain = true,
                        )
                    } else {
                        LaunchedEffect(Unit) { RunRepository.resetToIdle() }
                    }
                }
                SessionPhase.IDLE -> if (!prefs.onboarded) {
                    // Lần đầu mở app (hoặc "Xem lại hướng dẫn" ở Cài đặt): onboarding trước Home.
                    OnboardingScreen(prefs)
                } else when (val s = screen) {
                    Screen.Home -> HomeScreen(
                        prefs,
                        onHistory = { screen = Screen.History },
                        onSettings = { screen = Screen.Settings },
                    )
                    Screen.History -> HistoryScreen(onBack = { screen = Screen.Home }, onOpen = { screen = Screen.Record(it.id) })
                    Screen.Settings -> SettingsScreen(prefs, onBack = { screen = Screen.Home }, onVoices = { screen = Screen.Voices })
                    Screen.Voices -> VoicesScreen(prefs, onBack = { screen = Screen.Settings })
                    is Screen.Record -> RecordScreen(
                        s.id,
                        onBack = { screen = Screen.History },
                        onOpen = { screen = Screen.Record(it.id) },
                        onHome = { screen = Screen.Home },
                    )
                }
            }
            countdown?.let { CountdownOverlay(it) }
        }
    }
}

/**
 * MapLibre.getInstance (nạp libmaplibre.so, FileSource, ConnectivityReceiver) chỉ khi sắp cần bản đồ: trước đây gọi ở
 * MainActivity.onCreate nên mọi lần mở app (kể cả chỉ xem lịch sử) đều trả giá này trước khung hình đầu. Gọi trong
 * composition, trên main thread (MapLibre yêu cầu), trước khi RunScreen tạo MapView. Gọi lại không sao.
 */
@Composable
private fun EnsureMapLibre() {
    val context = LocalContext.current
    remember { MapLibre.getInstance(context.applicationContext) }
}

/** Bản ghi lịch sử [id]; chưa có trong RunRepository.runs (đang nạp nền / đã xoá) thì hiện Lịch sử. */
@Composable
private fun RecordScreen(id: String, onBack: () -> Unit, onOpen: (RunRecord) -> Unit, onHome: () -> Unit) {
    val runs by RunRepository.runs.collectAsStateWithLifecycle()
    val rec = runs.firstOrNull { it.id == id }
    if (rec != null) ResultsScreen(rec, onHome = onBack, showAgain = false) else HistoryScreen(onBack = onHome, onOpen = onOpen)
}

// ---------------------------------------------------------------------------------------------- bắt đầu / quyền

/**
 * Trả hàm chạy [action] sau khi đã có quyền vị trí (xin cùng lúc thông báo + hoạt động thể chất, thiếu hai quyền này
 * app vẫn chạy). Dịch vụ dùng loại foreground "location" nên cả Mock GPS cũng cần quyền vị trí.
 */
@Composable
internal fun rememberWithPermissions(onMessage: (String?) -> Unit): (() -> Unit) -> Unit {
    val context = LocalContext.current
    val i18n = LocalI18n.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val action = pending
        pending = null
        if (RunPermissions.hasLocation(context)) {
            onMessage(if (RunPermissions.hasFineLocation(context)) null else i18n.app(AppStr.COARSE_ONLY))
            action?.invoke()
        } else {
            onMessage(i18n.app(AppStr.LOCATION_NEEDED))
        }
    }
    return { action ->
        val missing = RunPermissions.missing(context)
        if (missing.isEmpty()) {
            action()
        } else {
            pending = action
            launcher.launch(missing)
        }
    }
}

@Composable
internal fun CustomEditor(prefs: Prefs) {
    val i18n = LocalI18n.current
    val c = prefs.custom
    val horde = PrefsConfig.limitsHordeSize
    val speed = PrefsConfig.limitsZombieSpeedKmh
    PanelCard(spacing = 6.dp) {
        Text("${i18n.t(StrKey.hordeSize)}: ${c.hordeSize}", color = TextMain)
        Slider(
            value = c.hordeSize.toFloat(),
            onValueChange = { x ->
                val n = x.roundToInt().coerceIn(horde.min, horde.max)
                RunRepository.updatePrefs { it.copy(custom = it.custom.copy(hordeSize = n)) }
            },
            valueRange = horde.min.toFloat()..horde.max.toFloat(),
            steps = ((horde.max - horde.min) / horde.step) - 1,
        )
        Text("${i18n.t(StrKey.zombieSpeed)}: ${c.zombieSpeedKmh} km/h", color = TextMain)
        Slider(
            value = c.zombieSpeedKmh.toFloat(),
            onValueChange = { x ->
                val s = (Math.round(x / speed.step.toFloat()) * speed.step).coerceIn(speed.min, speed.max)
                RunRepository.updatePrefs { it.copy(custom = it.custom.copy(zombieSpeedKmh = s)) }
            },
            valueRange = speed.min.toFloat()..speed.max.toFloat(),
            steps = ((speed.max - speed.min) / speed.step).roundToInt() - 1,
        )
        // Tiêu đề mang đơn vị ("Thời lượng: 20 phút"), ô chọn chỉ còn con số nên không bị cắt chữ trên máy hẹp.
        Text("${i18n.t(StrKey.duration)}: ${i18n.t(StrKey.minutes, mapOf("n" to c.durationMin))}", color = TextMain)
        Segmented(
            options = PrefsConfig.durationOptionsMin.map { it to "$it" },
            selected = c.durationMin,
            onSelect = { m -> RunRepository.updatePrefs { it.copy(custom = it.custom.copy(durationMin = m)) } },
        )
    }
}

// ---------------------------------------------------------------------------------------------- Arming / đếm ngược

@Composable
private fun ArmingScreen(v: SessionView) {
    val i18n = LocalI18n.current
    BackHandler { RunRepository.cancelArming() }
    val ready = v.fix != null
    val acc = v.fix?.accuracy ?: v.rawAccuracy
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (v.mock) Text(i18n.t(StrKey.modeMock), color = Warning, fontWeight = FontWeight.Bold)
        Text(
            if (ready) i18n.t(StrKey.armingStartNow) else i18n.t(StrKey.armingTitle),
            color = if (ready) Accent else TextMain,
            fontSize = 26.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
        )
        if (acc != null && acc.isFinite()) {
            Text(
                i18n.t(if (ready) StrKey.armingAccuracy else StrKey.armingAccuracyPoor, mapOf("m" to acc.roundToLong())),
                color = Muted,
            )
        }
        if (!v.mock) Text(i18n.t(StrKey.armingTip), color = Muted, textAlign = TextAlign.Center)
        val err = if (v.mock) null else i18n.gpsMessage(v.gps)
        if (err != null && v.gps != com.thientn.zombierun.core.GpsStatus.WAITING) Text(err, color = Warning, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { RunRepository.cancelArming() }, modifier = Modifier.weight(1f).height(56.dp)) {
                Text(i18n.t(StrKey.armingCancel), color = TextMain)
            }
            Button(
                onClick = { RunRepository.startCountdown() },
                enabled = ready,
                modifier = Modifier.weight(1f).height(56.dp),
            ) { Text(i18n.t(StrKey.armingStartNow)) }
        }
    }
}

@Composable
private fun CountdownOverlay(n: Int) {
    val i18n = LocalI18n.current
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xCC080B0E))
            // Chặn chạm xuyên lớp phủ: nút Hủy / Bắt đầu ngay của màn hình chờ GPS vẫn nằm bên dưới.
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (n > 0) n.toString() else i18n.t(StrKey.countdownGo),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            color = if (n > 0) TextMain else Accent,
            fontSize = if (n > 0) 120.sp else 64.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

// ---------------------------------------------------------------------------------------------- Kết quả

@Composable
private fun ResultsScreen(rec: RunRecord, onHome: () -> Unit, showAgain: Boolean) {
    BackHandler(onBack = onHome)
    val context = LocalContext.current
    val i18n = LocalI18n.current
    val runs by RunRepository.runs.collectAsStateWithLifecycle()
    val prefs by RunRepository.prefs.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    val withPermissions = rememberWithPermissions { message = it }

    val (title, sub, color) = when (rec.result) {
        RunResult.SURVIVED -> Triple(StrKey.resultSurvived, StrKey.resultSurvivedSub, Accent)
        RunResult.CAUGHT -> Triple(StrKey.resultCaught, StrKey.resultCaughtSub, Danger)
        RunResult.ABORTED -> Triple(StrKey.resultAborted, StrKey.resultAbortedSub, Warning)
    }
    // Kỷ lục (records_before của results.ts): so với các lần chạy khác.
    val others = runs.filter { it.id != rec.id }
    val bestDist = others.maxOfOrNull { it.distanceM } ?: 0.0
    val bestTime = others.filter { it.result == RunResult.SURVIVED }.maxOfOrNull { it.durationS } ?: 0.0

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(i18n.t(title), color = color, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
            Text(i18n.t(sub), color = Muted)
            if (rec.mock) Text(i18n.t(StrKey.mockTag), color = Warning, fontSize = 13.sp)
            if (rec.distanceM > bestDist && others.isNotEmpty()) Text(i18n.t(StrKey.newRecordDistance), color = Accent, fontWeight = FontWeight.Bold)
            if (rec.result == RunResult.SURVIVED && rec.durationS > bestTime && bestTime > 0) {
                Text(i18n.t(StrKey.newRecordTime), color = Accent, fontWeight = FontWeight.Bold)
            }
            Row {
                Stat(i18n.t(StrKey.statDistance), fmt_dist(rec.distanceM), Modifier.weight(1f))
                Stat(i18n.t(StrKey.statTime), fmt_time(rec.durationS), Modifier.weight(1f))
            }
            Row {
                Stat(i18n.t(StrKey.statAvg), fmt_kmh(rec.avgSpeedMps), Modifier.weight(1f))
                Stat(i18n.t(StrKey.statPace), fmt_pace(rec.avgSpeedMps), Modifier.weight(1f))
            }
            rec.stats?.let { s ->
                Row {
                    Stat(i18n.t(StrKey.statZombies), s.zombiesSeen.toString(), Modifier.weight(1f))
                    Stat(i18n.t(StrKey.statCloseCalls), s.closeCalls.toString(), Modifier.weight(1f))
                }
                Stat(i18n.t(StrKey.statMaxSpeed), fmt_kmh(s.maxSpeedMps))
            }
            // EXP + vật phẩm (bản ghi cũ không có: null → ẩn). Mock GPS: EXP chỉ để xem, không vào ví.
            if (rec.exp != null || rec.defeated != null || rec.itemsUsed != null) {
                val exp = rec.exp ?: 0
                Stat(
                    i18n.app(AppStr.RES_EXP),
                    if (rec.mock) "+$exp (${i18n.app(AppStr.EXP_MOCK_SHORT)})" else "+$exp",
                )
                if (rec.mock) Text(i18n.app(AppStr.EXP_MOCK), color = Warning, fontSize = 12.sp)
                Row {
                    Stat(i18n.app(AppStr.RES_DEFEATED), (rec.defeated ?: 0).toString(), Modifier.weight(1f))
                    Stat(i18n.app(AppStr.RES_ITEMS), (rec.itemsUsed ?: 0).toString(), Modifier.weight(1f))
                }
            }
            message?.let { Text(it, color = Warning) }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { shareRun(context, i18n, rec) }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Text("↗ " + i18n.t(StrKey.share), color = TextMain)
            }
            if (showAgain) {
                Button(
                    onClick = {
                        val mock = prefs.mock
                        withPermissions {
                            RunRepository.resetToIdle()
                            RunService.start(context, mock)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) { Text(i18n.t(StrKey.playAgain)) }
            }
            OutlinedButton(onClick = onHome, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Text(i18n.t(if (showAgain) StrKey.home else StrKey.back), color = TextMain)
            }
        }
        // Hiệu ứng một lần khi vừa kết thúc (không khi xem lại bản ghi lịch sử): sống sót = pháo giấy, bị bắt = chớp đỏ.
        if (showAgain) {
            androidx.compose.runtime.key(rec.id) {
                when (rec.result) {
                    RunResult.SURVIVED -> Confetti()
                    RunResult.CAUGHT -> FlashOverlay(Danger)
                    RunResult.ABORTED -> Unit
                }
            }
        }
    }
}

/** Chia sẻ kết quả dạng chữ (ACTION_SEND), câu như results.ts của PWA. */
private fun shareRun(context: Context, i18n: I18n, rec: RunRecord) {
    val result = i18n.t(
        when (rec.result) {
            RunResult.SURVIVED -> StrKey.shareSurvived
            RunResult.CAUGHT -> StrKey.shareCaught
            RunResult.ABORTED -> StrKey.shareAborted
        },
    )
    val text = i18n.t(StrKey.shareText, mapOf("result" to result, "dist" to fmt_dist(rec.distanceM), "time" to fmt_time(rec.durationS)))
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, i18n.t(StrKey.share))) }
}

// ---------------------------------------------------------------------------------------------- Lịch sử

@Composable
private fun HistoryScreen(onBack: () -> Unit, onOpen: (RunRecord) -> Unit) {
    BackHandler(onBack = onBack)
    val i18n = LocalI18n.current
    val runs by RunRepository.runs.collectAsStateWithLifecycle()
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val fmt = remember(i18n) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.forLanguageTag(i18n.lang_tag()))
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                i18n.t(StrKey.historyTitle),
                color = Accent,
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            TextButton(onClick = onBack) { Text(i18n.t(StrKey.close)) }
        }
        if (runs.isEmpty()) {
            Text(i18n.t(StrKey.historyEmpty), color = Muted)
        } else {
            val total = runs.sumOf { it.distanceM }
            val time = runs.sumOf { it.durationS }
            val survived = runs.count { it.result == RunResult.SURVIVED }
            Text(i18n.t(StrKey.historyTotals, mapOf("runs" to runs.size, "dist" to fmt_dist(total), "time" to fmt_time(time))), color = TextMain)
            Text(i18n.t(StrKey.historySurvivalRate, mapOf("pct" to (100.0 * survived / runs.size).roundToLong())), color = Muted)
            val best = runs.maxOf { it.distanceM }
            val longest = runs.filter { it.result == RunResult.SURVIVED }.maxOfOrNull { it.durationS }
            Text(
                if (longest != null) i18n.t(StrKey.historyBest, mapOf("dist" to fmt_dist(best), "time" to fmt_time(longest)))
                else i18n.t(StrKey.historyBestDist, mapOf("dist" to fmt_dist(best))),
                color = Muted,
            )
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(runs, key = { it.id }) { r ->
                    val (label, color) = when (r.result) {
                        RunResult.SURVIVED -> StrKey.resultSurvived to Accent
                        RunResult.CAUGHT -> StrKey.resultCaught to Danger
                        RunResult.ABORTED -> StrKey.resultAborted to Warning
                    }
                    Column(
                        Modifier.fillMaxWidth()
                            .background(SurfaceBg, RoundedCornerShape(12.dp))
                            .clickable { onOpen(r) }
                            .padding(12.dp),
                    ) {
                        Row {
                            Text(fmt.format(Date(r.startedAt)), color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Text(i18n.t(label), color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            "${fmt_dist(r.distanceM)} · ${fmt_time(r.durationS)} · ${fmt_pace(r.avgSpeedMps)}" +
                                if (r.mock) " · ${i18n.t(StrKey.mockTag)}" else "",
                            color = TextMain,
                        )
                    }
                }
            }
            OutlinedButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth()) {
                Text(i18n.t(StrKey.historyClear), color = Danger)
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            text = { Text(i18n.t(StrKey.historyClearConfirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    RunRepository.clearHistory()
                }) { Text(i18n.t(StrKey.confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(i18n.t(StrKey.cancel)) } },
        )
    }
}

// ---------------------------------------------------------------------------------------------- dùng chung

@Composable
internal fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(SurfaceBg, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(text.uppercase(Locale.ROOT), color = Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
}

@Composable
internal fun Choice(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // Báo trạng thái chọn cho TalkBack (chỉ màu nút thì trình đọc màn hình không biết).
    val m = modifier.semantics { this.selected = selected }
    if (selected) {
        Button(onClick = onClick, modifier = m) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    } else {
        OutlinedButton(onClick = onClick, modifier = m) { Text(label, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
internal fun Stat(label: String, value: String, modifier: Modifier = Modifier, valueSize: TextUnit = 26.sp) {
    // Một nút cho TalkBack: "Quãng đường, 1.2 km".
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(label, color = Muted, fontSize = 13.sp)
        Text(value, color = TextMain, fontSize = valueSize, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, maxLines = 1)
    }
}
