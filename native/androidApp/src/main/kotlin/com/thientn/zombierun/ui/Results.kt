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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString

// Màn kết quả sau phiên chạy (và xem lại phiên cũ từ Lịch sử). Tách khỏi App.kt.
// Kiểu mới (12/2026): huy hiệu + dòng kết quả lớn ở giữa, lưới ô chỉ số bo tròn có viền, nút bầu dục lớn ghim đáy.

@Composable
internal fun ResultsScreen(rec: RunRecord, onHome: () -> Unit, showAgain: Boolean) {
    BackHandler(onBack = onHome)
    val context = LocalContext.current
    val i18n = LocalI18n.current
    val runs by RunRepository.runs.collectAsStateWithLifecycle()
    val prefs by RunRepository.prefs.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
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

    // Các ô chỉ số theo đúng thứ tự cũ (nhãn, giá trị).
    val hasExp = rec.exp != null || rec.defeated != null || rec.itemsUsed != null
    val tiles = ArrayList<Pair<String, String>>()
    tiles.add(i18n.t(StrKey.statDistance) to fmt_dist(rec.distanceM))
    tiles.add(i18n.t(StrKey.statTime) to fmt_time(rec.durationS))
    tiles.add(i18n.t(StrKey.statAvg) to fmt_kmh(rec.avgSpeedMps))
    tiles.add(i18n.t(StrKey.statPace) to fmt_pace(rec.avgSpeedMps))
    rec.stats?.let { s ->
        tiles.add(i18n.t(StrKey.statZombies) to s.zombiesSeen.toString())
        tiles.add(i18n.t(StrKey.statCloseCalls) to s.closeCalls.toString())
        tiles.add(i18n.t(StrKey.statMaxSpeed) to fmt_kmh(s.maxSpeedMps))
    }
    // EXP + vật phẩm (bản ghi cũ không có: null → ẩn). Mock GPS: EXP chỉ để xem, không vào ví.
    if (hasExp) {
        val exp = rec.exp ?: 0
        tiles.add(i18n.app(AppStr.RES_EXP) to (if (rec.mock) "+$exp (${i18n.app(AppStr.EXP_MOCK_SHORT)})" else "+$exp"))
        tiles.add(i18n.app(AppStr.RES_DEFEATED) to (rec.defeated ?: 0).toString())
        tiles.add(i18n.app(AppStr.RES_ITEMS) to (rec.itemsUsed ?: 0).toString())
    }

    val pill = RoundedCornerShape(28.dp)
    // Ba nút hành động: ghim đáy khi màn đủ cao, màn thấp (máy nhỏ / xoay ngang) thì nằm cuối phần cuộn.
    val actions: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = { shareRun(context, i18n, rec) },
                shape = pill,
                border = BorderStroke(1.dp, Outline),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) {
                Text("↗", color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clearAndSetSemantics { })
                Spacer(Modifier.width(8.dp))
                Text(i18n.t(StrKey.share), color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            if (showAgain) {
                Button(
                    onClick = {
                        val mock = prefs.mock
                        withPermissions(!mock) {
                            RunRepository.resetToIdle()
                            RunService.start(context, mock)
                        }
                    },
                    shape = pill,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                ) { Text(i18n.t(StrKey.playAgain), fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1) }
            }
            OutlinedButton(
                onClick = onHome,
                shape = pill,
                border = BorderStroke(1.dp, Outline),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) {
                if (!showAgain) {
                    GlyphIcon(Glyph.BACK, TextMain, 20.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    i18n.t(if (showAgain) StrKey.home else StrKey.back),
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            // Xem lại từ Lịch sử: cho xoá riêng lần chạy này (đã đăng nhập thì xoá cả trên cloud).
            if (!showAgain) {
                TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(SyncMsg.DELETE_RUN.text(i18n.get_lang()), color = Danger, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = {
                Text(
                    SyncMsg.DELETE_RUN_CONFIRM.text(i18n.get_lang()),
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    RunRepository.deleteRun(rec.id) // RecordScreen thấy bản ghi biến mất và quay về Lịch sử
                }) { Text(i18n.t(StrKey.confirm), color = Danger, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(i18n.t(StrKey.cancel), color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            },
            shape = CardShape,
            containerColor = SurfaceBg,
        )
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pinned = maxHeight >= 600.dp
        val cols = if (maxWidth >= 400.dp) 3 else 2
        Column(Modifier.fillMaxSize().screenSafeArea().padding(horizontal = 20.dp)) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ResultEmblem(rec.result, color)
                Text(
                    i18n.t(title),
                    color = color,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().semantics { heading() },
                )
                Text(i18n.t(sub), color = Muted, fontSize = 16.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                if (rec.mock) {
                    Text(
                        i18n.t(StrKey.mockTag),
                        color = OnSignal,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.background(Warning, CircleShape).padding(horizontal = 14.dp, vertical = 5.dp),
                    )
                }
                if (rec.distanceM > bestDist && others.isNotEmpty()) RecordBadge(i18n.t(StrKey.newRecordDistance))
                if (rec.result == RunResult.SURVIVED && rec.durationS > bestTime && bestTime > 0) {
                    RecordBadge(i18n.t(StrKey.newRecordTime))
                }
                Spacer(Modifier.height(2.dp))
                tiles.chunked(cols).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.forEach { (label, value) -> StatTile(label, value, Modifier.weight(1f).fillMaxHeight()) }
                    }
                }
                if (hasExp && rec.mock) {
                    Text(
                        i18n.app(AppStr.EXP_MOCK),
                        color = Warning,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                message?.let { WarnCard(it) }
                if (!pinned) actions()
            }
            if (pinned) actions()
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

/** Ký hiệu của từng kết quả (dùng chung cho huy hiệu ở màn kết quả và chấm màu ở Lịch sử). */
internal fun resultGlyph(result: RunResult): Glyph = when (result) {
    RunResult.SURVIVED -> Glyph.CHECK
    RunResult.CAUGHT -> Glyph.CLOSE
    RunResult.ABORTED -> Glyph.FLAG
}

/** Huy hiệu tròn lớn đầu màn: vòng màu kết quả + ký hiệu (trang trí, TalkBack bỏ qua). */
@Composable
private fun ResultEmblem(result: RunResult, color: Color) {
    Box(
        Modifier
            .size(92.dp)
            .background(color.copy(alpha = 0.14f), CircleShape)
            .border(2.dp, color, CircleShape)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(resultGlyph(result), color, 46.dp)
    }
}

/** Nhãn "kỷ lục mới": viên bầu dục viền màu nhấn. */
@Composable
private fun RecordBadge(text: String) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.background(SurfaceBg, shape).border(2.dp, Accent, shape).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("🏆", fontSize = 16.sp, modifier = Modifier.clearAndSetSemantics { })
        Text(text, color = Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** Ô chỉ số: số lớn ở trên, nhãn mờ ở dưới. Một nút cho TalkBack (gộp hai dòng). */
@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .background(SurfaceBg, shape)
            .border(1.dp, Outline, shape)
            .padding(horizontal = 6.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            value,
            color = TextMain,
            // Giá trị dài (ví dụ "+3 (giả lập)") dùng cỡ nhỏ hơn để ít phải xuống dòng.
            fontSize = if (value.length > 10) 16.sp else 20.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(label, color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
