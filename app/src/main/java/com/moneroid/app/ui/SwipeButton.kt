package com.moneroid.app.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Sending money takes a swipe, not a tap. The drag may start anywhere on the track; past
 * [SwipeRule.ARMED_AT] the track fills, the phone ticks and the text says to let go. A flick
 * is enough too. Letting go earlier sends the thumb back. Screen readers get a normal button.
 */
@Composable
fun SwipeButton(text: String, onSwiped: () -> Unit, modifier: Modifier = Modifier) {
    val p = pal()
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var settling by remember { mutableStateOf<Job?>(null) }
    BoxWithConstraints(
        modifier.fillMaxWidth().height(TRACK.dp).clip(CircleShape).background(p.secondaryButton.c())
            .clearAndSetSemantics {
                contentDescription = text
                role = Role.Button
                onClick { onSwiped(); true }
            },
    ) {
        val end = with(density) { (maxWidth - TRACK.dp).toPx() }
        var x by remember(end) { mutableFloatStateOf(0f) }
        var held by remember { mutableStateOf(false) }
        val progress = if (end > 0) x / end else 0f
        val armed = progress >= SwipeRule.ARMED_AT
        LaunchedEffect(armed) { if (armed && held) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }

        val fill by animateColorAsState(p.accent.c().copy(alpha = if (armed) 1f else 0.28f), label = "swipe fill")
        val thumb by animateColorAsState((if (armed) p.onAccent else p.accent).c(), label = "swipe thumb")
        val grip by animateFloatAsState(if (held) 1.06f else 1f, label = "swipe grip")

        Text(
            text, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = p.onSecondaryButton.c(), textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = TRACK.dp).alpha((1f - progress * 2.2f).coerceIn(0f, 1f)),
        )
        Row(Modifier.align(Alignment.CenterEnd).padding(end = 18.dp).alpha((1f - progress * 2f).coerceIn(0f, 1f))) { Chevrons() }

        // The accent follows the thumb and carries the "let go" text once that is enough.
        Box(
            Modifier.fillMaxHeight().width(with(density) { x.toDp() } + TRACK.dp).background(fill, CircleShape),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (armed) {
                Text(
                    stringResource(R.string.swipe_release), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = p.onAccent.c(),
                    textAlign = TextAlign.Center, maxLines = 1, softWrap = false,
                    modifier = Modifier.padding(start = 12.dp).width(with(density) { x.toDp() } - 12.dp),
                )
            }
        }
        Box(
            Modifier.offset { IntOffset(x.roundToInt(), 0) }.size(TRACK.dp).padding(6.dp).scale(grip).background(thumb, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(armed, label = "swipe icon") { done ->
                AppIcon(if (done) AppIcons.SyncCheck else AppIcons.ArrowRight, null, (if (done) p.accent else p.onAccent).c(), Modifier.size(26.dp))
            }
        }

        // On top, over the whole track: easier to catch than the thumb alone.
        Box(
            Modifier.matchParentSize().draggable(
                rememberDraggableState { d -> x = (x + d).coerceIn(0f, end) },
                Orientation.Horizontal,
                onDragStarted = {
                    settling?.cancel() // caught on its way back
                    held = true
                },
                onDragStopped = { velocity ->
                    held = false
                    settling = scope.launch {
                        if (end > 0 && SwipeRule.confirms(x / end, velocity / density.density)) {
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            animate(x, end, velocity, spring(stiffness = Spring.StiffnessMedium)) { v, _ -> x = v.coerceIn(0f, end) }
                            onSwiped()
                            delay(RESET_AFTER_MS) // the pop-up covers it by now
                        }
                        animate(x, 0f, animationSpec = spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow)) { v, _ -> x = v.coerceIn(0f, end) }
                    }
                },
            ),
        )
    }
}

/** When letting go counts as a yes. */
internal object SwipeRule {
    /** This far along the track is enough, at any speed. */
    const val ARMED_AT = 0.55f
    private const val FLICK_AT = 0.2f
    private const val FLICK_DP_PER_S = 500f

    /** [progress] 0..1 along the track; [velocity] in dp/s, to the right is positive. Pulling back means no. */
    fun confirms(progress: Float, velocity: Float): Boolean = when {
        velocity <= -FLICK_DP_PER_S -> false
        progress >= ARMED_AT -> true
        else -> progress >= FLICK_AT && velocity >= FLICK_DP_PER_S
    }
}

/** Three chevrons lighting up one after the other, pointing where to swipe. */
@Composable
private fun Chevrons() {
    val tint = pal().onSecondaryButton.c()
    val motion = rememberInfiniteTransition(label = "swipe hint")
    val t by motion.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "wave")
    for (i in 0..2) {
        val away = abs(t * 1.6f - 0.3f - i * 0.3f)
        AppIcon(AppIcons.ChevronRight, null, tint, Modifier.width(12.dp).size(20.dp).alpha((1f - away * 2f).coerceIn(0.25f, 1f)))
    }
}

private const val TRACK = 64
private const val RESET_AFTER_MS = 500L
