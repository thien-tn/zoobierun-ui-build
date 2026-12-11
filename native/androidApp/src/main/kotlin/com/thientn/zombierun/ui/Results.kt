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

// Màn kết quả sau phiên chạy (và xem lại phiên cũ từ Lịch sử). Tách khỏi App.kt.

@Composable
internal fun ResultsScreen(rec: RunRecord, onHome: () -> Unit, showAgain: Boolean) {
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
internal fun shareRun(context: Context, i18n: I18n, rec: RunRecord) {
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
