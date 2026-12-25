package com.moneroid.app.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.unit.dp

/** How many dialogs, sheets and loading screens lie over the app's content. */
@Stable
class Backdrop {
    internal var layers by mutableIntStateOf(0)
}

private val LocalBackdrop = staticCompositionLocalOf { Backdrop() }

/**
 * The app's content, blurred while [BlurBackdrop] is in use. The content is blurred, not the
 * window behind the dialog: that needs no system setting and works in battery saver. Android
 * 10 and 11 can't blur; there the dialogs only dim what is behind them.
 */
@Composable
fun BackdropHost(content: @Composable () -> Unit) {
    val backdrop = remember { Backdrop() }
    val radius by animateDpAsState(if (backdrop.layers > 0) 14.dp else 0.dp, label = "backdrop blur")
    CompositionLocalProvider(LocalBackdrop provides backdrop) {
        Box(Modifier.fillMaxSize().then(if (radius > 0.dp) Modifier.blur(radius) else Modifier)) { content() }
    }
}

/** Blurs the app's content for as long as the caller is shown. */
@Composable
internal fun BlurBackdrop() {
    val backdrop = LocalBackdrop.current
    DisposableEffect(backdrop) {
        backdrop.layers++
        onDispose { backdrop.layers-- }
    }
}
