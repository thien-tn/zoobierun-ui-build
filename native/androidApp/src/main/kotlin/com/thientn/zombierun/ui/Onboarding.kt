package com.thientn.zombierun.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

private class ObStep(val icon: String, val title: StrKey, val body: StrKey)

private val STEPS = listOf(
    ObStep("🧟", StrKey.ob1Title, StrKey.ob1Body),
    ObStep("🏃", StrKey.ob2Title, StrKey.ob2Body),
    ObStep("🎧", StrKey.ob3Title, StrKey.ob3Body),
    ObStep("📍", StrKey.ob4Title, StrKey.ob4Body),
    ObStep("🔊", StrKey.ob5Title, StrKey.ob5Body),
)

/**
 * Hướng dẫn lần đầu (port src/ui/onboarding.ts): luật chơi → an toàn giao thông → giải thích quyền rồi mới hiện hộp
 * thoại hệ thống → thử âm thanh. Xong / Bỏ qua → prefs.onboarded = true (lưu bền, chỉ hiện một lần; xem lại ở Cài đặt).
 */
@Composable
fun OnboardingScreen(prefs: Prefs) {
    val i18n = LocalI18n.current
    var i by rememberSaveable { mutableIntStateOf(0) }
    val last = i == STEPS.lastIndex
    val finish = { RunRepository.updatePrefs { it.copy(onboarded = true) } }
    BackHandler(enabled = i > 0) { i-- }
    val s = STEPS[i]

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Bỏ qua ở góc phải; bước đầu thêm hàng chọn ngôn ngữ chia đều chiều ngang (để chung một hàng với "Bỏ qua" thì
        // "English" bị cắt trên máy 411 dp).
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            if (!last) TextButton(onClick = finish) { Text(i18n.t(StrKey.skip)) }
        }
        if (i == 0) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LANG_NAMES.forEach { (l, name) ->
                    Choice(name, selected = l == prefs.lang, onClick = { RunRepository.setLanguage(l) }, modifier = Modifier.weight(1f))
                }
            }
        }

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(s.icon, fontSize = 64.sp, modifier = Modifier.clearAndSetSemantics { })
            Text(
                i18n.t(s.title),
                color = Accent,
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(i18n.t(s.body), color = TextMain, fontSize = 17.sp, textAlign = TextAlign.Center)
            when (s.title) {
                StrKey.ob3Title -> Text(
                    "⚠️ " + i18n.t(StrKey.ob3Safety),
                    color = OnSignal,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().background(Warning, RoundedCornerShape(12.dp)).padding(14.dp),
                )
                StrKey.ob4Title -> PermissionBlock()
                StrKey.ob5Title -> SoundBlock(prefs)
                else -> Unit
            }
        }

        // Chấm tiến độ + Quay lại / Tiếp / Bắt đầu chơi.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            STEPS.indices.forEach { k ->
                Box(Modifier.size(8.dp).background(if (k == i) Accent else Outline, CircleShape))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (i > 0) {
                OutlinedButton(onClick = { i-- }, modifier = Modifier.height(56.dp)) { Text(i18n.t(StrKey.back), color = TextMain) }
            }
            Button(
                onClick = { if (last) finish() else i++ },
                modifier = Modifier.weight(1f).height(56.dp),
            ) { Text(i18n.t(if (last) StrKey.done else StrKey.next), fontWeight = FontWeight.Bold) }
        }
    }
}

/** Giải thích quyền trước, rồi mới hiện hộp thoại hệ thống (vị trí + thông báo + hoạt động thể chất). */
@Composable
private fun PermissionBlock() {
    val context = LocalContext.current
    val i18n = LocalI18n.current
    var granted by remember { mutableStateOf(RunPermissions.hasLocation(context)) }
    var denied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = RunPermissions.hasLocation(context)
        denied = !granted
    }
    Text(i18n.app(AppStr.OB_PERMS_NOTE), color = Muted, fontSize = 14.sp, textAlign = TextAlign.Center)
    Button(
        onClick = {
            val missing = RunPermissions.missing(context)
            if (missing.isEmpty()) granted = true else launcher.launch(missing)
        },
        enabled = !granted,
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) { Text(i18n.t(if (granted) StrKey.ob4Allowed else StrKey.ob4Allow)) }
    if (granted && !RunPermissions.hasFineLocation(context)) Text(i18n.app(AppStr.COARSE_ONLY), color = Warning, textAlign = TextAlign.Center)
    if (denied) {
        Text(i18n.app(AppStr.OB_DENIED), color = Warning, textAlign = TextAlign.Center)
        TextButton(onClick = {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }) { Text(i18n.app(AppStr.OB_SETTINGS)) }
    }
}

@Composable
private fun SoundBlock(prefs: Prefs) {
    val i18n = LocalI18n.current
    val test = rememberVoiceTester()
    Button(
        onClick = { test(prefs.lang, prefs.voicePacks[prefs.lang]) },
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) { Text("▶ " + i18n.t(StrKey.ob5Test)) }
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
