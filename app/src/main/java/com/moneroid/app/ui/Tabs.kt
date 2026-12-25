package com.moneroid.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One track with equal parts, the selected one filled (Receive, Advanced). */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    SegmentTrack(options.size, selected, onSelect, modifier) { i ->
        Text(options[i], fontSize = 14.sp, fontWeight = FontWeight.Medium, color = LocalContentColor.current, textAlign = TextAlign.Center)
    }
}

/** [Segmented] with icons only; the names are for screen readers. */
@Composable
fun IconSegmented(options: List<Pair<ImageVector, String>>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    SegmentTrack(options.size, selected, onSelect, modifier, describe = { options[it].second }) { i ->
        AppIcon(options[i].first, null, LocalContentColor.current, Modifier.size(24.dp))
    }
}

/**
 * Up to five fixed tabs, icon over name (Settings). All stay visible and in the same place;
 * a long name shrinks a little instead of being cut.
 */
@Composable
fun IconTabs(options: List<Pair<ImageVector, String>>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    SegmentTrack(options.size, selected, onSelect, modifier, minHeight = 58.dp) { i ->
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            AppIcon(options[i].first, null, LocalContentColor.current, Modifier.size(22.dp))
            Text(
                options[i].second, fontWeight = FontWeight.Medium, color = LocalContentColor.current, textAlign = TextAlign.Center,
                maxLines = 1, softWrap = false, lineHeight = 16.sp, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 12.sp, stepSize = 0.5.sp),
            )
        }
    }
}

/** The track all of these share. The highlight slides to the part that was tapped. */
@Composable
private fun SegmentTrack(
    count: Int, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier, minHeight: Dp = 44.dp,
    describe: ((Int) -> String)? = null, content: @Composable (Int) -> Unit,
) {
    val p = pal()
    val position by animateFloatAsState(selected.toFloat(), spring(0.85f, Spring.StiffnessMediumLow), label = "segment")
    Row(
        modifier.fillMaxWidth().background(p.surface.c(), ButtonShape).padding(4.dp).selectableGroup()
            .drawBehind {
                val gap = SEGMENT_GAP.toPx()
                val part = (size.width - gap * (count - 1)) / count
                translate(left = position * (part + gap)) {
                    drawOutline(SegmentShape.createOutline(Size(part, size.height), layoutDirection, this), p.selected.c())
                }
            },
        horizontalArrangement = Arrangement.spacedBy(SEGMENT_GAP),
    ) {
        repeat(count) { i ->
            val on = i == selected
            val color by animateColorAsState((if (on) p.onSelected else p.textDim).c(), label = "segment text")
            Box(
                Modifier.weight(1f).heightIn(min = minHeight).clip(SegmentShape)
                    .selectable(on, role = Role.Tab) { onSelect(i) }
                    .semantics { if (describe != null) contentDescription = describe(i) }
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalContentColor provides color) { content(i) }
            }
        }
    }
}

private val SEGMENT_GAP = 2.dp

/** Pills that wrap, outlined, the selected one filled (transaction filter, ways to restore). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChipTabs(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, minHeight: Int = 38, fontSize: Int = 14, role: Role = Role.Tab) {
    val p = pal()
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEachIndexed { i, name ->
            val on = i == selected
            val bg by animateColorAsState(if (on) p.selected.c() else p.selected.c().copy(alpha = 0f), label = "chip")
            Box(
                Modifier.heightIn(min = minHeight.dp).clip(CircleShape).background(bg)
                    .border(1.dp, if (on) p.onSelected.c().copy(alpha = 0.4f) else p.textFaint.c().copy(alpha = 0.5f), CircleShape)
                    .selectable(on, role = role) { onSelect(i) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(name, fontSize = fontSize.sp, fontWeight = FontWeight.Medium, color = (if (on) p.onSelected else p.text).c())
            }
        }
    }
}
