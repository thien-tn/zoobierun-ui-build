package com.thientn.zombierun.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thientn.zombierun.R
import com.thientn.zombierun.core.I18n
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.Prefs
import com.thientn.zombierun.core.SpeechUtteranceLike
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.i18n.AppStr
import com.thientn.zombierun.i18n.LANG_NAMES
import com.thientn.zombierun.i18n.app
import com.thientn.zombierun.run.RunRepository
import com.thientn.zombierun.voice.ClipSpeechBackend
import com.thientn.zombierun.voice.VoicePlayer

/** Một bước giới thiệu. [art]: tranh minh hoạ (tạm dùng lại tranh các chế độ ở Trang chủ cho tới khi có tranh riêng). */
private class ObStep(val icon: String, val title: StrKey, val body: StrKey, val art: Int)

private val STEPS = listOf(
    ObStep("🧟", StrKey.ob1Title, StrKey.ob1Body, R.drawable.preset_jog),
    ObStep("🏃", StrKey.ob2Title, StrKey.ob2Body, R.drawable.preset_run),
    ObStep("🎧", StrKey.ob3Title, StrKey.ob3Body, R.drawable.preset_walk),
    ObStep("📍", StrKey.ob4Title, StrKey.ob4Body, R.drawable.preset_custom),
    ObStep("🔊", StrKey.ob5Title, StrKey.ob5Body, R.drawable.preset_jog),
)

private val PillShape = RoundedCornerShape(30.dp)

/**
 * Hướng dẫn lần đầu (port src/ui/onboarding.ts): luật chơi → an toàn giao thông → giải thích quyền rồi mới hiện hộp
 * thoại hệ thống → thử âm thanh. Xong / Bỏ qua → prefs.onboarded = true (lưu bền, chỉ hiện một lần; xem lại ở Cài đặt).
 *
 * Giao diện kiểu mới: thẻ tranh lớn bo tròn, tiêu đề màu nhấn, chấm tiến độ và nút chính dạng viên thuốc ghim ở đáy.
 */
@Composable
fun OnboardingScreen(prefs: Prefs) {
    val i18n = LocalI18n.current
    val context = LocalContext.current
    var i by rememberSaveable { mutableIntStateOf(0) }
    val last = i == STEPS.lastIndex
    val finish = { RunRepository.updatePrefs { it.copy(onboarded = true) } }
    BackHandler(enabled = i > 0) { i-- }
    val s = STEPS[i]
    // Chỉ để chọn kiểu nút "Tiếp" ở bước xin quyền: chưa có quyền thì nút "Cho phép" là nút chính, "Tiếp" là nút viền.
    var locationGranted by remember { mutableStateOf(RunPermissions.hasLocation(context)) }
    val nextPrimary = s.title != StrKey.ob4Title || locationGranted

    Column(
        Modifier.fillMaxSize().screenSafeArea().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Bỏ qua ở góc phải; bước đầu thêm hàng chọn ngôn ngữ chia đều chiều ngang (để chung một hàng với "Bỏ qua" thì
        // "English" bị cắt trên máy 411 dp).
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            if (!last) {
                TextButton(onClick = finish, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(i18n.t(StrKey.skip), color = Accent, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (i == 0) {
            Segmented(options = LANG_NAMES, selected = prefs.lang, onSelect = { RunRepository.setLanguage(it) })
        }

        // Nội dung căn giữa theo chiều dọc khi còn chỗ trống (máy cao), cuộn khi không đủ chỗ (máy thấp).
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Hai bước đầu chỉ có tranh + chữ nên tranh cao hơn; các bước sau còn thẻ / nút bên dưới nên tranh thấp lại.
            // Bước xin quyền dài nhất (giải thích + cảnh báo từ chối + nút): tranh thấp hơn nữa để nút không bị khuất.
            HeroCard(s.art, s.icon, if (i < 2) 4f / 3f else if (s.title == StrKey.ob4Title) 2.3f else 16f / 9f)
            Text(
                i18n.t(s.title),
                color = Accent,
                fontSize = 30.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().semantics { heading() },
            )
            Text(
                i18n.t(s.body),
                color = TextMain,
                fontSize = 16.sp,
                lineHeight = 23.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            when (s.title) {
                StrKey.ob3Title -> SafetyCard("⚠️ " + i18n.t(StrKey.ob3Safety))
                StrKey.ob4Title -> PermissionBlock(onGrantedChange = { locationGranted = it })
                StrKey.ob5Title -> SoundBlock(prefs)
                else -> Unit
            }
        }
        }

        // Chấm tiến độ + Quay lại / Tiếp / Bắt đầu chơi.
        Row(
            Modifier.fillMaxWidth().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        ) {
            STEPS.indices.forEach { k ->
                Box(Modifier.size(10.dp).background(if (k == i) Accent else Outline, CircleShape))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (i > 0) {
                OutlinedButton(
                    onClick = { i-- },
                    shape = PillShape,
                    contentPadding = PaddingValues(horizontal = 18.dp),
                    modifier = Modifier.height(60.dp),
                ) {
                    GlyphIcon(Glyph.BACK, TextMain, 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(i18n.t(StrKey.back), color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            val nextLabel = i18n.t(if (last) StrKey.done else StrKey.next)
            val onNext: () -> Unit = { if (last) finish() else i++ }
            if (nextPrimary) {
                Button(onClick = onNext, shape = PillShape, modifier = Modifier.weight(1f).height(60.dp)) {
                    Text(nextLabel, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    if (!last) {
                        Spacer(Modifier.width(8.dp))
                        GlyphIcon(Glyph.BACK, OnSignal, 22.dp, Modifier.rotate(180f))
                    }
                }
            } else {
                OutlinedButton(onClick = onNext, shape = PillShape, modifier = Modifier.weight(1f).height(60.dp)) {
                    Text(nextLabel, color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                    GlyphIcon(Glyph.BACK, TextMain, 22.dp, Modifier.rotate(180f))
                }
            }
        }
    }
}

/** Thẻ tranh lớn bo tròn, góc dưới trái có huy hiệu tròn mang biểu tượng của bước. Chỉ để trang trí (TalkBack bỏ qua). */
@Composable
private fun HeroCard(art: Int, icon: String, ratio: Float) {
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .clip(CardShape)
            .background(SurfaceBg)
            .border(1.dp, Outline, CardShape)
            .clearAndSetSemantics { },
    ) {
        Image(
            painter = painterResource(art),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .padding(12.dp)
                .size(56.dp)
                .background(SurfaceBg, CircleShape)
                .border(2.dp, Accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(icon, fontSize = 28.sp)
        }
    }
}

/** Thẻ nhắc an toàn giao thông: viền cam, chữ đậm. */
@Composable
private fun SafetyCard(text: String) {
    Text(
        text,
        color = TextMain,
        fontSize = 16.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().background(SurfaceBg, CardShape).border(2.dp, Warning, CardShape).padding(16.dp),
    )
}

/**
 * Giải thích quyền trước, rồi mới hiện hộp thoại hệ thống (vị trí + thông báo + hoạt động thể chất).
 * [onGrantedChange] chỉ báo cho màn ngoài biết đã có quyền vị trí hay chưa (để chọn kiểu nút "Tiếp").
 */
@Composable
private fun PermissionBlock(onGrantedChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val i18n = LocalI18n.current
    var granted by remember { mutableStateOf(RunPermissions.hasLocation(context)) }
    var denied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = RunPermissions.hasLocation(context)
        denied = !granted
        onGrantedChange(granted)
    }
    Text(
        i18n.app(AppStr.OB_PERMS_NOTE),
        color = Muted,
        fontSize = 14.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    )
    if (denied) {
        WarnCard(i18n.app(AppStr.OB_DENIED))
        TextButton(
            onClick = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
            },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(i18n.app(AppStr.OB_SETTINGS), color = Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
    }
    Button(
        onClick = {
            val missing = RunPermissions.missing(context)
            if (missing.isEmpty()) {
                granted = true
                onGrantedChange(true)
            } else {
                launcher.launch(missing)
            }
        },
        enabled = !granted,
        shape = PillShape,
        modifier = Modifier.fillMaxWidth().height(60.dp),
    ) {
        if (granted) {
            GlyphIcon(Glyph.CHECK, Muted, 22.dp)
        } else {
            Text("📍", fontSize = 20.sp, modifier = Modifier.clearAndSetSemantics { })
        }
        Spacer(Modifier.width(8.dp))
        Text(i18n.t(if (granted) StrKey.ob4Allowed else StrKey.ob4Allow), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
    if (granted && !RunPermissions.hasFineLocation(context)) WarnCard(i18n.app(AppStr.COARSE_ONLY))
}

/** Nút tròn lớn "Nghe thử": phát câu mẫu bằng gói giọng đang chọn của ngôn ngữ hiện tại. */
@Composable
private fun SoundBlock(prefs: Prefs) {
    val i18n = LocalI18n.current
    val test = rememberVoiceTester()
    Column(
        Modifier
            .clip(CardShape)
            .clickable(role = Role.Button, onClick = { test(prefs.lang, prefs.voicePacks[prefs.lang]) })
            .padding(horizontal = 28.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(96.dp).background(SurfaceBg, CircleShape).border(4.dp, Accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(Glyph.PLAY, Accent, 44.dp)
        }
        Text("▶ " + i18n.t(StrKey.ob5Test), color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Nghe thử câu mẫu (vTest) bằng gói giọng [packId] của [lang] (clip AI; không dùng giọng máy).
 * VoicePlayer (ExoPlayer) chỉ tạo khi bấm lần đầu và được giải phóng khi màn hình rời khỏi composition.
 */
@Composable
internal fun rememberVoiceTester(): (Lang, String?) -> Unit {
    val context = LocalContext.current
    val holder = remember { arrayOfNulls<VoicePlayer>(1) }
    DisposableEffect(Unit) {
        onDispose {
            holder[0]?.release()
            holder[0] = null
        }
    }
    return remember {
        { lang: Lang, packId: String? ->
            val p = holder[0] ?: VoicePlayer(context, lang.id, packId).also { holder[0] = it }
            p.setVoice(lang.id, packId)
            ClipSpeechBackend(p).speak(SpeechUtteranceLike(I18n(lang).t(StrKey.vTest)))
        }
    }
}
