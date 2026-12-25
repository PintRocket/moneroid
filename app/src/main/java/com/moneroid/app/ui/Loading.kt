package com.moneroid.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.moneroid.app.R
import kotlinx.coroutines.delay

/** The loading animation: an accent trail circling the Monero symbol, which breathes slowly. */
@Composable
fun LoadingMark(modifier: Modifier = Modifier, size: Int = 88) {
    val accent = pal().accent.c()
    val track = accent.copy(alpha = 0.14f)
    val motion = rememberInfiniteTransition(label = "loading")
    val turn by motion.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "turn")
    val breath by motion.animateFloat(0.92f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "breath")
    val description = stringResource(R.string.loading)
    Box(modifier.size(size.dp).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val width = this.size.minDimension * 0.055f
            val inset = Offset(width / 2, width / 2)
            val arc = Size(this.size.width - width, this.size.height - width)
            drawArc(track, 0f, 360f, false, inset, arc, style = Stroke(width))
            rotate(turn) {
                val trail = Brush.sweepGradient(0f to Color.Transparent, 0.1f to Color.Transparent, 0.75f to accent, 1f to accent)
                drawArc(trail, 40f, 230f, false, inset, arc, style = Stroke(width, cap = StrokeCap.Round))
            }
        }
        Image(painterResource(R.drawable.monero_symbol), contentDescription = null, modifier = Modifier.size((size * 0.56f).dp).scale(breath))
    }
}

/** The animation in place of content that is still being read. */
@Composable
fun LoadingBlock(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) { LoadingMark(size = 56) }
}

/** The animation as a whole page, before there is anything to show. */
@Composable
fun LoadingPage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingWithText(text, pal().text.c()) }
}

/**
 * Blocks the blurred app while something takes time: opening, locking, creating, building a
 * transaction. Appears after a moment, so quick work doesn't flash.
 */
@Composable
fun LoadingDialog(text: String) {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(SHOW_AFTER_MS); show = true }
    if (!show) return
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        BlurBackdrop()
        LoadingWithText(text, Color.White) // over the dimmed app in both themes
    }
}

@Composable
private fun LoadingWithText(text: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        LoadingMark(size = 104)
        Text(
            text, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = color, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 32.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

private const val SHOW_AFTER_MS = 150L
