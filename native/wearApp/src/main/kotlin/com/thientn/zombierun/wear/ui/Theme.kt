package com.thientn.zombierun.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.thientn.zombierun.theme.ThemePalette
import com.thientn.zombierun.theme.ThemeStore
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme
import com.thientn.zombierun.core.ThreatLevel
import com.thientn.zombierun.core.ZombieKind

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

// ColorScheme(...) có từ Wear Compose Material3 1.5.0 (copy() chỉ có từ 1.6.0 nên không dùng).
private fun scheme() = ColorScheme(
    primary = Accent,
    primaryDim = Accent.copy(alpha = 0.8f),
    primaryContainer = SurfaceRaised,
    onPrimary = OnSignal,
    onPrimaryContainer = Accent,
    secondary = Warning,
    onSecondary = OnSignal,
    surfaceContainerLow = SurfaceBg,
    surfaceContainer = SurfaceBg,
    surfaceContainerHigh = SurfaceRaised,
    onSurface = TextMain,
    onSurfaceVariant = Muted,
    outline = Outline,
    background = Bg,
    onBackground = TextMain,
    error = Danger,
    onError = OnSignal,
)

@Composable
fun ZrTheme(content: @Composable () -> Unit) {
    ThemeSync()
    val p = paletteState.value
    val scheme = remember(p) { scheme() }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Màu chấm zombie theo loại (giống radar điện thoại). */
fun kindColor(kindId: String): Color = when (ZombieKind.from_id(kindId)) {
    ZombieKind.RUNNER -> Color(0xFFFF5A4E)
    ZombieKind.TANK -> Color(0xFFC084FC)
    else -> Color(0xFF7CFC6A)
}

/** Màu vòng mức nguy hiểm quanh mép màn hình. */
fun threatColor(threatId: String): Color = when (threatId) {
    ThreatLevel.WARNING.id -> Warning
    ThreatLevel.APPROACH.id -> Color(0xFFFF9A3C)
    ThreatLevel.DANGER.id, ThreatLevel.CAUGHT.id -> Danger
    else -> Accent.copy(alpha = 0.45f)
}

/** Theo dõi ThemeStore (đổi trong Cài đặt) và chép sang snapshot state. */
@Composable
private fun ThemeSync() {
    LaunchedEffect(Unit) { ThemeStore.palette.collect { paletteState.value = it } }
}
