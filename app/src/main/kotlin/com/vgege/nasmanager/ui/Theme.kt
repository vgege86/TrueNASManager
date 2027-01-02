package com.vgege.nasmanager.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Dark = darkColorScheme(
    primary = Color(0xFF6CC8F0),
    onPrimary = Color(0xFF00344A),
    primaryContainer = Color(0xFF0F4C68),
    onPrimaryContainer = Color(0xFFC3E8FF),
    secondaryContainer = Color(0xFF243B48),
    onSecondaryContainer = Color(0xFFD0E6F3),
    background = Color(0xFF0D1418),
    surface = Color(0xFF0D1418),
    onSurface = Color(0xFFE0E6EA),
    onSurfaceVariant = Color(0xFFA5B3BC),
    surfaceContainer = Color(0xFF141E24),
    surfaceContainerHigh = Color(0xFF1C2830),
    surfaceContainerHighest = Color(0xFF26343D),
    surfaceContainerLow = Color(0xFF151F25),
    outlineVariant = Color(0xFF33424B),
)

private val Light = lightColorScheme(
    primary = Color(0xFF00658A),
    primaryContainer = Color(0xFFC3E8FF),
    onPrimaryContainer = Color(0xFF001E2C),
    secondaryContainer = Color(0xFFD3E5F0),
    background = Color(0xFFF5F9FC),
    surface = Color(0xFFF5F9FC),
    surfaceContainer = Color(0xFFE9F0F4),
    surfaceContainerLow = Color(0xFFFFFFFF),
)

private val LocalDark = staticCompositionLocalOf { true }

/** @param phone whether to use the colours Android takes from the wallpaper, where it does. */
@Composable
fun NasTheme(dark: Boolean = isSystemInDarkTheme(), phone: Boolean = false, content: @Composable () -> Unit) {
    val colours = when {
        phone && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            LocalContext.current.let { if (dark) dynamicDarkColorScheme(it) else dynamicLightColorScheme(it) }
        dark -> Dark
        else -> Light
    }
    CompositionLocalProvider(LocalDark provides dark) { MaterialTheme(colours, content = content) }
}

/** What each of these means does not change with the colours of the rest. */
object Status {
    val good: Color @Composable @ReadOnlyComposable get() = pick(Color(0xFF5BD18B), Color(0xFF15803D))
    val warning: Color @Composable @ReadOnlyComposable get() = pick(Color(0xFFF2B84B), Color(0xFF9A5B00))
    val bad: Color @Composable @ReadOnlyComposable get() = pick(Color(0xFFFF8A80), Color(0xFFBA1A1A))

    /** For telling two lines of a graph apart, also by those who do not see every colour. */
    val first: Color @Composable @ReadOnlyComposable get() = pick(Color(0xFF338CED), Color(0xFF257DE0))
    val second: Color @Composable @ReadOnlyComposable get() = pick(Color(0xFFE76624), Color(0xFFF47230))

    @Composable
    @ReadOnlyComposable
    private fun pick(dark: Color, light: Color) =
        if (LocalDark.current) dark else light
}
