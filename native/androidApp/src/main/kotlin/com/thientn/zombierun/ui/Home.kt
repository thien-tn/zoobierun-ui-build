package com.thientn.zombierun.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.text
import androidx.activity.compose.BackHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thientn.zombierun.R
import com.thientn.zombierun.core.Difficulty
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.PresetId
import com.thientn.zombierun.core.Prefs
import com.thientn.zombierun.core.PrefsConfig
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.core.fmt_dist
import com.thientn.zombierun.core.fmt_time
import com.thientn.zombierun.i18n.AppStr
import com.thientn.zombierun.i18n.app
import com.thientn.zombierun.i18n.itemName
import com.thientn.zombierun.run.RunRepository
import com.thientn.zombierun.run.RunService
import kotlinx.coroutines.delay

// Trang chủ kiểu mới: thẻ chế độ lớn có tranh, vuốt ngang để chọn (thay cho lưới 2x2 thẻ chữ). Mọi tính năng của bản
// cũ vẫn còn: phiên chạy dở, thông báo tạm, thống kê, ví EXP (chạm ô EXP để xem bảng giá), 4 chế độ + tuỳ chỉnh,
// 3 độ khó kèm mô tả, GPS thật / Giả lập, xin quyền khi bắt đầu.

private fun presetArt(id: PresetId): Int = when (id) {
    PresetId.WALK -> R.drawable.preset_walk
    PresetId.JOG -> R.drawable.preset_jog
    PresetId.RUN -> R.drawable.preset_run
    PresetId.CUSTOM -> R.drawable.preset_custom
}

private fun skulls(d: Difficulty): String = when (d) {
    Difficulty.EASY -> "💀"
    Difficulty.NORMAL -> "💀💀"
    Difficulty.HARD -> "💀💀💀"
}

private val SidePad = 20.dp

@Composable
internal fun HomeScreen(prefs: Prefs, onHistory: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val i18n = LocalI18n.current
    val runs by RunRepository.runs.collectAsStateWithLifecycle()
    val saved by RunRepository.saved.collectAsStateWithLifecycle()
    val notice by RunRepository.notice.collectAsStateWithLifecycle()
    val wallet by RunRepository.wallet.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    var walletOpen by rememberSaveable { mutableStateOf(false) }
    val withPermissions = rememberWithPermissions { message = it }
    val anim = remember { animationsEnabled(context) }

    LaunchedEffect(notice) {
        if (notice != null) {
            delay(6000)
            RunRepository.clearNotice()
        }
    }

    // Thẻ đang đứng giữa = chế độ được chọn (lưu vào prefs). prefs đổi từ nơi khác (chấm chỉ trang) thì cuộn theo.
    val presetIndex = PRESETS.indexOfFirst { it.first == prefs.preset }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = presetIndex) { PRESETS.size }
    LaunchedEffect(pager.settledPage) {
        val id = PRESETS[pager.settledPage].first
        if (id != RunRepository.prefs.value.preset) RunRepository.updatePrefs { it.copy(preset = id) }
    }
    LaunchedEffect(presetIndex) {
        if (pager.currentPage != presetIndex) {
            if (anim) pager.animateScrollToPage(presetIndex) else pager.scrollToPage(presetIndex)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().screenSafeArea()) {
            // Phần giữa chia 3 cụm (đầu trang, thẻ chế độ, độ khó) dàn đều theo chiều cao màn hình: máy cao thì hình
            // minh hoạ cao hơn và khoảng trống chia đều giữa các cụm, không dồn hết xuống trên nút BẮT ĐẦU. Máy thấp
            // hoặc có thêm thẻ (phiên dở, tuỳ chỉnh) thì cuộn như cũ.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val viewport = maxHeight
                val cardWidth = maxWidth - SidePad * 2
                var reserved = 430.dp
                if (saved != null) reserved += 150.dp
                if (notice != null) reserved += 70.dp
                if (message != null) reserved += 70.dp
                val artHeight = (viewport - reserved).coerceIn(cardWidth * 0.5f, cardWidth * 0.82f)
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = viewport).padding(top = 12.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            // Đầu trang: nằm dưới vùng an toàn (thanh trạng thái, tai thỏ, camera đục lỗ) nhờ screenSafeArea (DesignKit).
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = SidePad),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    i18n.t(StrKey.appName),
                                    color = Accent,
                                    fontSize = 28.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).semantics { heading() },
                                )
                                WalletPill(wallet, i18n.app(AppStr.EXP_WALLET)) { walletOpen = true }
                                CircleIconButton(Glyph.HISTORY, i18n.t(StrKey.history), onHistory)
                                CircleIconButton(Glyph.GEAR, i18n.t(StrKey.settings), onSettings)
                            }
                            Column(Modifier.padding(horizontal = SidePad), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (runs.isEmpty()) {
                                    Text(i18n.t(StrKey.tagline), color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    Text(i18n.t(StrKey.homeNoRuns), color = Muted, fontSize = 14.sp)
                                } else {
                                    val survived = runs.count { it.result == RunResult.SURVIVED }
                                    Text(
                                        i18n.t(
                                            StrKey.homeStats,
                                            mapOf("runs" to runs.size, "dist" to fmt_dist(runs.sumOf { it.distanceM }), "survived" to survived),
                                        ),
                                        color = Muted,
                                        fontSize = 15.sp,
                                    )
                                }
                            }

                            saved?.let { snap ->
                                PanelCard(Modifier.padding(horizontal = SidePad), borderColor = Warning) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        GlyphIcon(Glyph.FLAG, Warning, 26.dp)
                                        Column(Modifier.weight(1f)) {
                                            Text(i18n.t(StrKey.resumeTitle), color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                            Text(
                                                i18n.t(
                                                    StrKey.resumeBody,
                                                    mapOf("time" to fmt_time(snap.elapsedS), "dist" to fmt_dist(snap.distanceM)),
                                                ),
                                                color = Muted,
                                                fontSize = 14.sp,
                                            )
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = { RunRepository.discardSaved() }) {
                                            Text(i18n.t(StrKey.resumeNo), color = TextMain)
                                        }
                                        Button(
                                            onClick = { withPermissions(saved?.mock != true) { RunService.resumeSaved(context) } },
                                            modifier = Modifier.weight(1f),
                                        ) { Text(i18n.t(StrKey.resumeYes), fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }
                            notice?.let { WarnCard(it, Modifier.padding(horizontal = SidePad)) }

                        }
                        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            // Chế độ: thẻ lớn vuốt ngang, thẻ kế bên ló ra hai mép.
                            HorizontalPager(
                                state = pager,
                                contentPadding = PaddingValues(horizontal = SidePad),
                                pageSpacing = 12.dp,
                            ) { page ->
                                val (id, name, desc) = PRESETS[page]
                                val vals = if (id == PresetId.CUSTOM) prefs.custom else PrefsConfig.presets.getValue(id)
                                PresetCard(
                                    art = presetArt(id),
                                    title = i18n.t(name),
                                    desc = i18n.t(desc),
                                    horde = vals.hordeSize,
                                    speedKmh = vals.zombieSpeedKmh,
                                    minutes = i18n.t(StrKey.minutes, mapOf("n" to vals.durationMin)),
                                    selected = prefs.preset == id,
                            artHeight = artHeight,
                                    onClick = { RunRepository.updatePrefs { it.copy(preset = id) } },
                                )
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PRESETS.forEach { (id, name, _) ->
                                    val on = prefs.preset == id
                                    val label = i18n.t(name)
                                    Box(
                                        Modifier
                                            .size(width = 32.dp, height = 28.dp)
                                            .selectable(selected = on, role = Role.Tab) { RunRepository.updatePrefs { it.copy(preset = id) } }
                                            .semantics { contentDescription = label },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(Modifier.size(if (on) 12.dp else 9.dp).background(if (on) Accent else Outline, CircleShape))
                                    }
                                }
                            }
                            if (prefs.preset == PresetId.CUSTOM) {
                                Box(Modifier.padding(horizontal = SidePad)) { CustomEditor(prefs) }
                            }

                        }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            // Độ khó: 3 mức kèm một dòng mô tả hướng zombie xuất hiện.
                            Segmented(
                                options = Difficulty.entries.map { it to i18n.t(diffLabel(it)) },
                                selected = prefs.difficulty,
                                onSelect = { d -> RunRepository.updatePrefs { it.copy(difficulty = d) } },
                                modifier = Modifier.padding(horizontal = SidePad),
                                prefix = ::skulls,
                                iconOnly = true,
                            )
                            Text(
                                i18n.t(diffDesc(prefs.difficulty)),
                                color = Muted,
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = SidePad + 4.dp),
                            )
                            // Thông báo ở đây luôn là về quyền vị trí: chạm vào thẻ để mở cài đặt quyền của app.
                            message?.let {
                                WarnCard(
                                    it,
                                    Modifier.padding(horizontal = SidePad).clickable(onClickLabel = i18n.app(AppStr.OB_SETTINGS)) {
                                        val intent = android.content.Intent(
                                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            android.net.Uri.fromParts("package", context.packageName, null),
                                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        runCatching { context.startActivity(intent) }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Hàng nút cố định ở đáy: BẮT ĐẦU + công tắc Giả lập (tắt = GPS thật, mặc định).
            Row(
                Modifier.fillMaxWidth().padding(horizontal = SidePad, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        val mock = prefs.mock
                        withPermissions(!mock) { RunService.start(context, mock) }
                    },
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.weight(1f).height(64.dp),
                ) {
                    Text("🏃", fontSize = 22.sp, modifier = Modifier.clearAndSetSemantics { })
                    Spacer(Modifier.width(8.dp))
                    Text(i18n.t(StrKey.start), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
                MockToggle(prefs.mock, i18n.t(StrKey.modeMock)) { on -> RunRepository.updatePrefs { it.copy(mock = on) } }
            }
        }

        if (walletOpen) WalletSheet(wallet, onClose = { walletOpen = false })
    }
}

/** Ô EXP ở đầu trang: tia sét + số EXP trong ví; chạm để mở bảng "Ví EXP". */
@Composable
private fun WalletPill(wallet: Int, label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(SurfaceBg, shape)
            .border(1.dp, Outline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "$label: $wallet" }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        GlyphIcon(Glyph.BOLT, Accent, 20.dp)
        Text(
            "$wallet",
            color = TextMain,
            fontSize = 18.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}

@Composable
private fun PresetCard(
    art: Int,
    title: String,
    desc: String,
    horde: Int,
    speedKmh: Double,
    minutes: String,
    selected: Boolean,
    artHeight: Dp,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(SurfaceBg, CardShape)
            .border(2.dp, if (selected) Accent else Outline, CardShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Image(
            painter = painterResource(art),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(artHeight),
        )
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, color = TextMain, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            Text(desc, color = Muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                PresetStat("🧟", "$horde")
                PresetStat("💨", "$speedKmh km/h")
                PresetStat(null, minutes)
            }
        }
    }
}

@Composable
private fun PresetStat(symbol: String?, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        // Không có ký hiệu = thời lượng: vẽ đồng hồ bằng nét sáng (emoji ⏱ quá tối trên nền thẻ).
        if (symbol != null) Text(symbol, fontSize = 18.sp, modifier = Modifier.clearAndSetSemantics { })
        else GlyphIcon(Glyph.HISTORY, Muted, 18.dp)
        Text(value, color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Công tắc Giả lập cạnh nút BẮT ĐẦU: bật = nền cam (thử trong nhà, chạm bản đồ để "chạy"); tắt = GPS thật. */
@Composable
private fun MockToggle(on: Boolean, label: String, onChange: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier
            .height(64.dp)
            .clip(shape)
            .background(if (on) Warning else SurfaceBg, shape)
            .border(2.dp, Warning, shape)
            .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            // Chỉ còn biểu tượng (nút hẹp, nhường chỗ cho BẮT ĐẦU); nhãn "Giả lập" giữ cho TalkBack và kiểm thử.
            .semantics {
                contentDescription = label
                text = AnnotatedString(label)
            }
            .width(64.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text("🎮", fontSize = 26.sp, modifier = Modifier.clearAndSetSemantics { })
    }
}

/** Bảng "Ví EXP" trượt từ đáy: số EXP, cách kiếm và giá 4 vật phẩm (nội dung thẻ Ví EXP của trang chủ cũ). */
@Composable
private fun WalletSheet(wallet: Int, onClose: () -> Unit) {
    val i18n = LocalI18n.current
    BackHandler(onBack = onClose)
    Box(
        Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(onClickLabel = i18n.t(StrKey.close), onClick = onClose),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .background(SurfaceBg, shape)
                .border(1.dp, Outline, shape)
                // Chạm trong bảng không đóng bảng.
                .pointerInput(Unit) { detectTapGestures { } }
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    i18n.app(AppStr.EXP_WALLET),
                    color = TextMain,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                CircleIconButton(Glyph.CLOSE, i18n.t(StrKey.close), onClose)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlyphIcon(Glyph.BOLT, Accent, 34.dp)
                Text("EXP $wallet", color = Accent, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
            }
            Text(i18n.app(AppStr.EXP_HOME_HINT), color = Muted, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ItemKind.entries.forEach { k ->
                    val shape2 = RoundedCornerShape(16.dp)
                    Column(
                        Modifier
                            .weight(1f)
                            .background(SurfaceRaised, shape2)
                            .border(1.dp, itemTint(k), shape2)
                            .padding(vertical = 10.dp, horizontal = 4.dp)
                            .semantics(mergeDescendants = true) { },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(itemEmoji(k), fontSize = 24.sp, modifier = Modifier.clearAndSetSemantics { })
                        Text(i18n.itemName(k), color = TextMain, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("⚡ ${k.cost}", color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
