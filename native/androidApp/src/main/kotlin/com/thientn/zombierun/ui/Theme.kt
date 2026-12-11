package com.thientn.zombierun.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.thientn.zombierun.R
import com.thientn.zombierun.theme.ThemePalette
import com.thientn.zombierun.theme.ThemeStore

// Màu theo bảng màu người dùng chọn (runtime ThemeStore / ThemePalettes; mặc định "neon" = màu gốc của PWA).
// Đọc từ snapshot state nên mọi composable / lệnh vẽ dùng các màu này tự vẽ lại khi đổi bảng màu.
private val paletteState = mutableStateOf(ThemeStore.palette.value)

/** Bảng màu đang dùng (đọc trong composition thì được theo dõi thay đổi). */
val CurrentPalette: ThemePalette get() = paletteState.value

val Accent: Color get() = Color(paletteState.value.accent)
val Bg: Color get() = Color(paletteState.value.bg)
val SurfaceBg: Color get() = Color(paletteState.value.surface)
val SurfaceRaised: Color get() = Color(paletteState.value.surfaceRaised)
val Outline: Color get() = Color(paletteState.value.outline)
val TextMain: Color get() = Color(paletteState.value.text)
val Muted: Color get() = Color(paletteState.value.muted)
val Warning: Color get() = Color(paletteState.value.warning)
val Danger: Color get() = Color(paletteState.value.danger)
val OnSignal: Color get() = Color(paletteState.value.onAccent)

private fun scheme() = darkColorScheme(
    primary = Accent,
    onPrimary = OnSignal,
    secondary = Warning,
    onSecondary = OnSignal,
    background = Bg,
    onBackground = TextMain,
    surface = SurfaceBg,
    onSurface = TextMain,
    surfaceVariant = SurfaceRaised,
    onSurfaceVariant = Muted,
    outline = Outline,
    error = Danger,
    onError = OnSignal,
)

@Composable
fun ZoobieTheme(content: @Composable () -> Unit) {
    ThemeSync()
    val p = paletteState.value
    val scheme = remember(p) { scheme() }
    MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
}

/** Theo dõi ThemeStore (đổi trong Cài đặt) và chép sang snapshot state. */
@Composable
private fun ThemeSync() {
    LaunchedEffect(Unit) { ThemeStore.palette.collect { paletteState.value = it } }
}

// Phông chữ của bản thiết kế mới: Be Vietnam Pro (SIL OFL 1.1, đóng gói trong res/font), nét tròn đậm và đủ dấu tiếng
// Việt. Chữ Nhật không có trong phông nên hệ thống tự dùng phông dự phòng. Giãn chữ đặt về 0 (mặc định Material giãn
// 0.5sp làm chữ thưa); kiểu mặc định (bodyLarge) bỏ chiều cao dòng cố định 24sp để dòng mô tả cỡ nhỏ không bị hở.
val AppFont = FontFamily(
    Font(R.font.be_vietnam_pro_regular, FontWeight.Normal),
    Font(R.font.be_vietnam_pro_medium, FontWeight.Medium),
    Font(R.font.be_vietnam_pro_semibold, FontWeight.SemiBold),
    Font(R.font.be_vietnam_pro_bold, FontWeight.Bold),
    Font(R.font.be_vietnam_pro_extrabold, FontWeight.ExtraBold),
)

private fun TextStyle.app(): TextStyle = copy(fontFamily = AppFont, letterSpacing = 0.sp)

private val AppTypography: Typography = Typography().let { t ->
    Typography(
        displayLarge = t.displayLarge.app(),
        displayMedium = t.displayMedium.app(),
        displaySmall = t.displaySmall.app(),
        headlineLarge = t.headlineLarge.app(),
        headlineMedium = t.headlineMedium.app(),
        headlineSmall = t.headlineSmall.app(),
        titleLarge = t.titleLarge.app(),
        titleMedium = t.titleMedium.app(),
        titleSmall = t.titleSmall.app(),
        bodyLarge = t.bodyLarge.app().copy(lineHeight = TextUnit.Unspecified),
        bodyMedium = t.bodyMedium.app(),
        bodySmall = t.bodySmall.app(),
        labelLarge = t.labelLarge.app(),
        labelMedium = t.labelMedium.app(),
        labelSmall = t.labelSmall.app(),
    )
}
