package com.thientn.zombierun.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.Prefs
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.core.VOICE_PACKS
import com.thientn.zombierun.i18n.AppStr
import com.thientn.zombierun.i18n.LANG_NAMES
import com.thientn.zombierun.i18n.app
import com.thientn.zombierun.run.RunRepository
import com.thientn.zombierun.theme.ThemePalettes
import com.thientn.zombierun.theme.ThemeStore
import com.thientn.zombierun.voice.VoicePack

// Cài đặt kiểu mới: đầu màn có mũi tên quay lại, mỗi nhóm là một thẻ bo tròn. Tính năng giữ nguyên bản cũ: ngôn ngữ,
// tự tạm dừng, ghi chú đơn vị, giọng đọc / bíp / rung, 7 bảng màu, 3 nguồn bản đồ, hướng dẫn pin, xem lại hướng dẫn,
// đoạn giới thiệu. Danh sách giọng chuyển sang màn riêng (VoicesScreen), mở từ hàng "Chọn giọng".

@Composable
internal fun SettingsScreen(prefs: Prefs, onBack: () -> Unit, onVoices: () -> Unit, onAccount: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    val i18n = LocalI18n.current
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().screenSafeArea().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScreenHeader(i18n.t(StrKey.settingsTitle), i18n.t(StrKey.back), onBack)

        // Ngôn ngữ: lưu vào prefs (core Store), đổi cả giao diện, giọng đọc và nhãn bản đồ.
        GroupLabel(i18n.t(StrKey.language))
        Segmented(options = LANG_NAMES, selected = prefs.lang, onSelect = { RunRepository.setLanguage(it) })

        GroupLabel(i18n.t(StrKey.secGame))
        PanelCard {
            ToggleRow(Glyph.PAUSE, i18n.t(StrKey.autoPause), i18n.t(StrKey.autoPauseDesc), prefs.autoPause) { on ->
                RunRepository.updatePrefs { it.copy(autoPause = on) }
            }
        }
        Text(i18n.app(AppStr.UNITS_METRIC), color = Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))

        GroupLabel(i18n.t(StrKey.secAudio))
        PanelCard(spacing = 4.dp) {
            ToggleRow(Glyph.SPEAKER, i18n.t(StrKey.voice), null, prefs.voice) { on -> RunRepository.updatePrefs { it.copy(voice = on) } }
            if (prefs.voice) {
                RowDivider()
                val lang = prefs.lang
                val current = remember(lang, prefs.voicePacks) { currentVoiceName(context, prefs) }
                NavRow(Glyph.MIC, i18n.t(StrKey.voicePick), current, onVoices)
            }
            RowDivider()
            ToggleRow(Glyph.RADAR, i18n.t(StrKey.beep), null, prefs.beep) { on -> RunRepository.updatePrefs { it.copy(beep = on) } }
            RowDivider()
            ToggleRow(Glyph.VIBRATE, i18n.t(StrKey.vibrate), null, prefs.vibrate) { on -> RunRepository.updatePrefs { it.copy(vibrate = on) } }
        }

        GroupLabel(i18n.t(StrKey.secDisplay))
        ThemePicker(prefs.lang)
        MapSourcePicker(prefs)
        // Hướng dẫn tắt tối ưu pin theo hãng máy (Xiaomi, Samsung, Oppo...), để không bị tắt giữa buổi chạy.
        BatteryGuide(prefs.lang)

        GroupLabel(i18n.t(StrKey.secOther))
        PanelCard(spacing = 4.dp) {
            NavRow(Glyph.USER, SyncStr.TITLE.text(prefs.lang), null, onAccount)
            RowDivider()
            NavRow(Glyph.BOOK, i18n.t(StrKey.replayOnboarding), null) {
                RunRepository.updatePrefs { it.copy(onboarded = false) }
                onBack()
            }
        }
        Text(i18n.t(StrKey.about), color = Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
    }
}

/** Gói giọng đang dùng của ngôn ngữ hiện tại (đã chọn và có trong APK, không thì gói mặc định). */
private fun selectedVoiceId(context: android.content.Context, prefs: Prefs): String? {
    val lang = prefs.lang
    val bundled = VoicePack.bundledIds(context, lang.id)
    return prefs.voicePacks[lang]?.takeIf { it in bundled }
        ?: VoicePack.defaultId(context, lang.id)
        ?: VOICE_PACKS[lang].orEmpty().firstOrNull()?.id
}

private fun currentVoiceName(context: android.content.Context, prefs: Prefs): String? {
    val id = selectedVoiceId(context, prefs)
    return VOICE_PACKS[prefs.lang].orEmpty().firstOrNull { it.id == id }?.name
}

/**
 * Chọn giọng đọc (mở từ Cài đặt). Gói giọng AI của ngôn ngữ đang chọn (core VOICE_PACKS). Chỉ gói có trong APK
 * chọn / nghe thử được; gói khác hiện mờ kèm "sắp có". Lưu vào prefs.voicePacks[lang].
 */
@Composable
internal fun VoicesScreen(prefs: Prefs, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val i18n = LocalI18n.current
    val lang = prefs.lang
    val packs = VOICE_PACKS[lang].orEmpty()
    val bundled = remember(lang) { VoicePack.bundledIds(context, lang.id) }
    val selected = remember(lang, prefs.voicePacks) { selectedVoiceId(context, prefs) }
    val test = rememberVoiceTester()
    Column(
        Modifier.fillMaxSize().screenSafeArea().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScreenHeader(i18n.t(StrKey.voicePick), i18n.t(StrKey.back), onBack)
        Text(
            "${LANG_NAMES.firstOrNull { it.first == lang }?.second.orEmpty()} · ${i18n.t(StrKey.voiceAi)}",
            color = Muted,
            fontSize = 14.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        packs.forEach { pk ->
            val available = pk.id in bundled
            val on = pk.id == selected
            val gender = i18n.t(if (pk.gender == "m") StrKey.voiceMale else StrKey.voiceFemale)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(if (on) SurfaceRaised else SurfaceBg, CardShape)
                    .border(if (on) 2.dp else 1.dp, if (on) Accent else Outline, CardShape)
                    .selectable(selected = on, enabled = available, role = Role.RadioButton) {
                        RunRepository.updatePrefs { it.copy(voicePacks = it.voicePacks + (lang to pk.id)) }
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Vòng tròn chữ cái đầu thay cho ảnh đại diện (chưa có ảnh chính thức cho từng giọng).
                Box(
                    Modifier.size(46.dp).background(if (on) Accent else SurfaceRaised, CircleShape).border(1.dp, Outline, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        pk.name.take(1),
                        color = if (on) OnSignal else TextMain,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        pk.name,
                        color = when {
                            !available -> Outline
                            on -> Accent
                            else -> TextMain
                        },
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (available) gender else "$gender · ${i18n.app(AppStr.COMING_SOON)}",
                        color = if (available) Muted else Outline,
                        fontSize = 13.sp,
                    )
                }
                if (available) {
                    // Nút gọn (lề ngang nhỏ, chữ 13 sp) để tên giọng dài ("Ngọc Huyền") không bị cắt trên máy hẹp.
                    OutlinedButton(
                        onClick = { test(lang, pk.id) },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("▶ " + i18n.t(StrKey.ob5Test), color = TextMain, fontSize = 13.sp, maxLines = 1)
                    }
                }
                if (on) GlyphIcon(Glyph.CHECK, Accent, 24.dp)
            }
        }
        Text(i18n.app(AppStr.VOICE_PACK_NOTE), color = Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

/** Bảng màu giao diện (runtime ThemePalettes), lưu trên máy qua ThemeStore; đổi ngay, không cần khởi động lại. */
@Composable
private fun ThemePicker(lang: Lang) {
    val context = LocalContext.current
    val i18n = LocalI18n.current
    val current = CurrentPalette
    PanelCard {
        Text(i18n.app(AppStr.THEME_TITLE), color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ThemePalettes.ALL.forEach { p ->
                val on = p.id == current.id
                val name = p.name(lang)
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .selectable(selected = on, role = Role.RadioButton) { ThemeStore.select(context, p.id) }
                        .semantics { contentDescription = name },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .widthIn(max = 44.dp)
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .background(Color(p.accent), CircleShape)
                            .border(if (on) 3.dp else 1.dp, if (on) TextMain else Outline, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (on) GlyphIcon(Glyph.CHECK, Color(p.onAccent), 22.dp)
                    }
                }
            }
        }
        Text(current.name(lang), color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clearAndSetSemantics { })
        Text(i18n.app(AppStr.THEME_NOTE), color = Muted, fontSize = 12.sp)
    }
}

/** Màu ô xem trước của từng nguồn bản đồ: nền, đường, nước, công viên (minh hoạ, không phải ảnh bản đồ thật). */
private fun mapPreviewColors(opt: MapSourceOpt): List<Color> = when (opt) {
    MapSourceOpt.OFM_DARK -> listOf(Color(0xFF1B2026), Color(0xFF3C444E), Color(0xFF2B4D6B), Color(0xFF22382A))
    MapSourceOpt.OFM_LIBERTY -> listOf(Color(0xFFF2EFE9), Color(0xFFFFFFFF), Color(0xFFA3CCEF), Color(0xFFCFE8B5))
    MapSourceOpt.CARTO_DARK -> listOf(Color(0xFF0F0F0F), Color(0xFF2C2C2C), Color(0xFF1C1C1C), Color(0xFF151515))
}

/** Nguồn bản đồ (prefs.mapSource): OpenFreeMap liberty (sáng, mặc định), OpenFreeMap dark, CARTO dark-matter. */
@Composable
private fun MapSourcePicker(prefs: Prefs) {
    val i18n = LocalI18n.current
    val current = MapSourceOpt.of(prefs.mapSource)
    PanelCard {
        Text(i18n.t(StrKey.mapStyle), color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MapSourceOpt.entries.forEach { opt ->
                val on = opt == current
                val shape = RoundedCornerShape(14.dp)
                val colors = mapPreviewColors(opt)
                Column(
                    Modifier
                        .weight(1f)
                        .selectable(selected = on, role = Role.RadioButton) { RunRepository.updatePrefs { it.copy(mapSource = opt.id) } },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(shape)
                            .background(colors[0], shape)
                            .border(if (on) 3.dp else 1.dp, if (on) Accent else Outline, shape),
                    ) {
                        Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
                            val w = size.width
                            val h = size.height
                            drawCircle(colors[3], radius = w * 0.16f, center = Offset(w * 0.74f, h * 0.3f))
                            drawLine(colors[2], Offset(w * 0.05f, h * 0.95f), Offset(w * 0.55f, h * 0.45f), w * 0.1f, StrokeCap.Round)
                            drawLine(colors[2], Offset(w * 0.55f, h * 0.45f), Offset(w * 0.95f, h * 0.7f), w * 0.1f, StrokeCap.Round)
                            for (f in listOf(0.25f, 0.6f, 0.85f)) {
                                drawLine(colors[1], Offset(0f, h * f), Offset(w, h * (f - 0.12f)), w * 0.03f)
                                drawLine(colors[1], Offset(w * f, 0f), Offset(w * (f - 0.1f), h), w * 0.03f)
                            }
                        }
                        if (on) {
                            Box(
                                Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).background(Accent, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) { GlyphIcon(Glyph.CHECK, OnSignal, 16.dp) }
                        }
                    }
                    Text(
                        i18n.app(opt.label),
                        color = if (on) Accent else TextMain,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Text(i18n.app(AppStr.MAP_NOTE), color = Muted, fontSize = 12.sp)
    }
}
