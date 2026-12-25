package com.moneroid.app.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.moneroid.app.R

// Bundled, as in Monero GUI (fonts/, monero-gui 22d82174), so the app looks the same on every
// phone, including those whose makers replace the system font.
// Regular and Medium only: Material 3's type scale uses no other weight. The phone's font
// size setting still applies (sizes are in sp).

/** Text. */
val Roboto = FontFamily(
    Font(R.font.roboto_regular, FontWeight.Normal),
    Font(R.font.roboto_medium, FontWeight.Medium),
)

/** Addresses, amounts, keys, transaction IDs. */
val RobotoMono = FontFamily(
    Font(R.font.roboto_mono_regular, FontWeight.Normal),
    Font(R.font.roboto_mono_medium, FontWeight.Medium),
)

private fun TextStyle.roboto() = copy(fontFamily = Roboto)

internal val MoneroidTypography: Typography = Typography().run {
    copy(
        displayLarge = displayLarge.roboto(), displayMedium = displayMedium.roboto(), displaySmall = displaySmall.roboto(),
        headlineLarge = headlineLarge.roboto(), headlineMedium = headlineMedium.roboto(), headlineSmall = headlineSmall.roboto(),
        titleLarge = titleLarge.roboto(), titleMedium = titleMedium.roboto(), titleSmall = titleSmall.roboto(),
        bodyLarge = bodyLarge.roboto(), bodyMedium = bodyMedium.roboto(), bodySmall = bodySmall.roboto(),
        labelLarge = labelLarge.roboto(), labelMedium = labelMedium.roboto(), labelSmall = labelSmall.roboto(),
    )
}
