package com.moneroid.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// A fixed palette, not Android 12+ wallpaper colors: security-critical screens (send
// confirmation, seed display) should always look the same, so a spoofed
// overlay is easier to spot.
//
// Based on Monero GUI's components/Style.qml (monero-gui 22d82174): neutral greys, #FA6800
// buttons, #2EB358 green. Secondary buttons are quieter than the GUI's #707070 / #D9D9D9, so
// one button per screen stands out. Dark text on the orange button (white on #FA6800 is 2.98:1, below WCAG AA), and a
// real red for errors (the GUI uses its button orange). Every text/background pair meets 4.5:1;
// PaletteContrastTest checks it.

/** Every colour of one theme (docs/UI.md). */
@Immutable
data class Palette(
    val background: Long,
    val surface: Long,
    val input: Long,
    val line: Long,
    val text: Long,
    val textDim: Long,
    val textFaint: Long,
    val accent: Long,
    val onAccent: Long,
    /** Orange used as text or an indicator on [background]. */
    val accentText: Long,
    val secondaryButton: Long,
    val onSecondaryButton: Long,
    val selected: Long,
    val onSelected: Long,
    val positive: Long,
    val positiveContainer: Long,
    val onPositiveContainer: Long,
    val error: Long,
    val errorContainer: Long,
    val onErrorContainer: Long,
    val warningContainer: Long,
    val onWarningContainer: Long,
    /** Sync-in-progress and pending confirmations. */
    val pending: Long,
    /** Sync status check when connected through Tor (Tor's purple); clearnet uses [positive]. */
    val tor: Long,
)

val DarkPalette = Palette(
    background = 0xFF181818, surface = 0xFF222222, input = 0xFF101010, line = 0xFF2F2F2F,
    text = 0xFFFFFFFF, textDim = 0xFFBBBBBB, textFaint = 0xFF8C8C8C,
    accent = 0xFFFA6800, onAccent = 0xFF1A0A00, accentText = 0xFFFA6800,
    secondaryButton = 0xFF333333, onSecondaryButton = 0xFFFFFFFF,
    selected = 0xFF3D2410, onSelected = 0xFFFFC9A3,
    positive = 0xFF2EB358, positiveContainer = 0xFF1F3D25, onPositiveContainer = 0xFF8FE3A0,
    error = 0xFFFF8A80, errorContainer = 0xFF93000A, onErrorContainer = 0xFFFFDAD6,
    warningContainer = 0xFF4A3B00, onWarningContainer = 0xFFFFE08A,
    pending = 0xFFF5C400,
    tor = 0xFFB57EDC,
)

val LightPalette = Palette(
    background = 0xFFF5F5F5, surface = 0xFFFFFFFF, input = 0xFFFFFFFF, line = 0xFFDDDDDD,
    text = 0xFF000000, textDim = 0xFF3F3F3F, textFaint = 0xFF666666,
    accent = 0xFFFA6800, onAccent = 0xFF1A0A00, accentText = 0xFFB84D00,
    secondaryButton = 0xFFE7E7E7, onSecondaryButton = 0xFF000000,
    selected = 0xFFFFE0CC, onSelected = 0xFF6B2B00,
    positive = 0xFF1E7D3C, positiveContainer = 0xFFD7F2DF, onPositiveContainer = 0xFF135C2A,
    error = 0xFFC62828, errorContainer = 0xFFC62828, onErrorContainer = 0xFFFFFFFF,
    warningContainer = 0xFFFFF1C2, onWarningContainer = 0xFF4D3B00,
    pending = 0xFF8A6D00,
    tor = 0xFF7D4698,
)

fun palette(dark: Boolean): Palette = if (dark) DarkPalette else LightPalette

/** ARGB window background, for code outside Compose. Must match window_background in res/values and res/values-night. */
fun windowBackground(dark: Boolean): Int = palette(dark).background.toInt()

private fun Palette.toColorScheme(dark: Boolean): ColorScheme {
    fun c(v: Long) = Color(v)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = c(accent), onPrimary = c(onAccent),
        primaryContainer = c(selected), onPrimaryContainer = c(onSelected),
        secondary = c(accentText), onSecondary = c(onAccent),
        secondaryContainer = c(secondaryButton), onSecondaryContainer = c(onSecondaryButton),
        tertiary = c(positive), tertiaryContainer = c(positiveContainer), onTertiaryContainer = c(onPositiveContainer),
        background = c(background), onBackground = c(text),
        surface = c(background), onSurface = c(text),
        surfaceVariant = c(surface), onSurfaceVariant = c(textDim),
        surfaceContainerLowest = c(input), surfaceContainerLow = c(surface), surfaceContainer = c(surface),
        surfaceContainerHigh = c(surface), surfaceContainerHighest = c(surface),
        outline = c(textFaint), outlineVariant = c(line),
        error = c(error), onError = c(if (dark) background else 0xFFFFFFFF),
        errorContainer = c(errorContainer), onErrorContainer = c(onErrorContainer),
        inverseSurface = c(text), inverseOnSurface = c(input), inversePrimary = c(accent),
        surfaceTint = c(background),
    )
}

private val DarkScheme = DarkPalette.toColorScheme(dark = true)
private val LightScheme = LightPalette.toColorScheme(dark = false)

/** Colours Material 3 has no slot for (warning, pending, positive amounts). */
val LocalPalette = staticCompositionLocalOf { DarkPalette }

/** [dark] comes from the user's setting; the default (ThemeSetting.SYSTEM) follows the system. */
@Composable
fun MoneroidTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalPalette provides palette(dark)) {
        MaterialTheme(
            colorScheme = if (dark) DarkScheme else LightScheme,
            typography = MoneroidTypography,
            content = content,
        )
    }
}
