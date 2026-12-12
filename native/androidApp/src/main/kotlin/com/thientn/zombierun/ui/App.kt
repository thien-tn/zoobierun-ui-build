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
    /** Tài khoản & đồng bộ (mở từ Cài đặt › Khác). */
    data object Account : Screen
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
            Screen.Account -> "account"
            is Screen.Record -> "rec:" + it.id
        }
    },
    restore = { s ->
        when {
            s == "history" -> Screen.History
            s == "settings" -> Screen.Settings
            s == "voices" -> Screen.Voices
            s == "account" -> Screen.Account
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
                    Screen.Settings -> SettingsScreen(
                        prefs,
                        onBack = { screen = Screen.Home },
                        onVoices = { screen = Screen.Voices },
                        onAccount = { screen = Screen.Account },
                    )
                    Screen.Account -> AccountRoute(onBack = { screen = Screen.Settings })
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
 * Tham số đầu (needFine) = phiên GPS thật: chỉ có vị trí gần đúng (COARSE, không FINE) thì KHÔNG chạy [action] mà báo
 * COARSE_BLOCKED (core bỏ mọi mẫu GPS kém hơn 35 m nên phiên sẽ kẹt mãi ở màn hình chờ GPS). Mock GPS (false) vẫn chạy.
 */
@Composable
internal fun rememberWithPermissions(onMessage: (String?) -> Unit): (Boolean, () -> Unit) -> Unit {
    val context = LocalContext.current
    val i18n = LocalI18n.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingNeedFine by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val action = pending
        pending = null
        if (!RunPermissions.hasLocation(context)) {
            onMessage(i18n.app(AppStr.LOCATION_NEEDED))
        } else if (pendingNeedFine && !RunPermissions.hasFineLocation(context)) {
            onMessage(i18n.app(AppStr.COARSE_BLOCKED))
        } else {
            onMessage(if (RunPermissions.hasFineLocation(context)) null else i18n.app(AppStr.COARSE_ONLY))
            action?.invoke()
        }
    }
    return { needFine, action ->
        val missing = RunPermissions.missing(context)
        if (missing.isEmpty()) {
            action()
        } else {
            pending = action
            pendingNeedFine = needFine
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
