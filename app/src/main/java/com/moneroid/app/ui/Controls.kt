package com.moneroid.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Every button's body: a rounded fill that gives a little under the finger; disabled fades to 38 %. */
@Composable
internal fun PressableRow(
    onClick: () -> Unit,
    background: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonShape,
    horizontalPadding: Dp = 16.dp,
    spacing: Dp = 8.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, label = "press")
    Row(
        modifier.scale(scale).alpha(if (enabled) 1f else 0.38f).clip(shape).background(background)
            .clickable(touch, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally),
        content = content,
    )
}

/** The app's button. Primary is the accent colour, [danger] red, otherwise the quiet secondary fill. */
@Composable
fun MButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = true,
    danger: Boolean = false,
    minHeight: Int = 52,
    icon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
) {
    val p = pal()
    val (bg, fg) = when {
        danger -> p.errorContainer to p.onErrorContainer
        primary -> p.accent to p.onAccent
        else -> p.secondaryButton to p.onSecondaryButton
    }
    PressableRow(onClick, bg.c(), modifier.heightIn(min = minHeight.dp), enabled) {
        if (icon != null) AppIcon(icon, null, fg.c(), Modifier.size(20.dp))
        Text(text, color = fg.c(), fontSize = 16.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 6.dp))
        if (trailingIcon != null) AppIcon(trailingIcon, null, fg.c(), Modifier.size(20.dp))
    }
}

/** A smaller secondary button for actions inside a page; [color] tints its text and icon. */
@Composable
fun TonalButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color? = null,
    minHeight: Int = 44,
    icon: ImageVector? = null,
) {
    val p = pal()
    PressableRow(onClick, p.secondaryButton.c(), modifier.heightIn(min = minHeight.dp), enabled, horizontalPadding = 14.dp, spacing = 6.dp) {
        if (icon != null) AppIcon(icon, null, color ?: p.accentText.c(), Modifier.size(18.dp))
        Text(text, color = color ?: p.onSecondaryButton.c(), fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

/** A round 44×44 icon button. */
@Composable
fun HeaderButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    Box(
        modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** A text-only action with an optional leading icon, 44dp tall. */
@Composable
fun RowButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true) {
    val fg = pal().accentText.c().copy(alpha = if (enabled) 1f else 0.38f)
    Row(
        modifier.heightIn(min = 44.dp).clip(ButtonShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) AppIcon(icon, null, fg, Modifier.size(20.dp))
        Text(text, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

/** Expandable row ("Advanced ▾", status legend): text with a turning chevron. */
@Composable
fun ExpandRow(text: String, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 44.dp).clip(ButtonShape)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = if (open) "expanded" else "collapsed" }
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        TurningChevron(if (open) 180f else 0f)
    }
}

/** A downward chevron that turns to [degrees] when what it opens changes. */
@Composable
fun TurningChevron(degrees: Float, modifier: Modifier = Modifier) {
    val turn by animateFloatAsState(degrees, label = "chevron")
    AppIcon(AppIcons.ChevronDown, null, pal().text.c(), modifier.padding(horizontal = 3.dp).size(16.dp).rotate(turn))
}
