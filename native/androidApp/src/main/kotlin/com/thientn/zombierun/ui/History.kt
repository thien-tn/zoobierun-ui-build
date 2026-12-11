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

// Màn lịch sử các phiên chạy. Tách khỏi App.kt.

@Composable
internal fun HistoryScreen(onBack: () -> Unit, onOpen: (RunRecord) -> Unit) {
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
