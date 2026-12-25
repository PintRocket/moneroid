package com.moneroid.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Settings section heading (13sp medium, accent). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, top: Int = 22) {
    Text(
        text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = pal().accentText.c(),
        modifier = modifier.padding(start = 4.dp, top = top.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** Sub-heading inside a screen (16sp medium). */
@Composable
fun SubHeading(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = modifier.semantics { heading() })
}

/** [ListRow]s that belong together: one rounded card, a hairline of background between the rows. */
@Composable
fun ListGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(CardShape), verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
}

/** A 56dp row on the card colour: an optional icon, title + dim subtitle, trailing content. */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    titleColor: Color? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val p = pal()
    Row(
        modifier.fillMaxWidth().background(p.surface.c()).heightIn(min = 58.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) AppIcon(icon, null, titleColor ?: p.accentText.c(), Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, color = titleColor ?: p.text.c())
            if (!subtitle.isNullOrEmpty()) Text(subtitle, fontSize = 13.sp, color = p.textDim.c(), modifier = Modifier.padding(top = 2.dp))
        }
        trailing?.invoke()
    }
}

/** Trailing text of a [ListRow] (13sp accent). */
@Composable
fun RowValue(text: String) {
    Text(text, fontSize = 14.sp, color = pal().textDim.c())
}

/** Dim key left, value right, a rule under it. */
@Composable
fun KvRow(key: String, value: String, mono: Boolean = false, valueColor: Color? = null, trailing: (@Composable () -> Unit)? = null) {
    val p = pal()
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = if (trailing != null) 0.dp else 8.dp),
            verticalAlignment = if (trailing != null) Alignment.CenterVertically else Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(key, fontSize = 14.sp, color = p.textDim.c())
            Text(
                value,
                fontSize = if (mono) 13.sp else 14.sp,
                fontFamily = if (mono) RobotoMono else null,
                color = valueColor ?: p.text.c(),
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke()
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.line.c()))
    }
}

/** Key and value, no rule. */
@Composable
fun KvLine(key: String, value: String, mono: Boolean = false, strong: Boolean = false, keyColor: Color? = null) {
    val p = pal()
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(key, fontSize = if (strong) 16.sp else 14.sp, fontWeight = if (strong) FontWeight.Medium else null, color = keyColor ?: if (strong) p.text.c() else p.textDim.c())
        Text(
            value, fontSize = if (strong) 16.sp else 14.sp, fontWeight = if (strong) FontWeight.Medium else null,
            fontFamily = if (mono) RobotoMono else null, textAlign = TextAlign.End, modifier = Modifier.weight(1f),
        )
    }
}

/** A rounded card on the surface colour. */
@Composable
fun MCard(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(16.dp), color: Color = pal().surface.c(), content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(CardShape).background(color).padding(padding), content = content)
}

/** Warning box: warning colours, radius 12, an icon and a title + detail. */
@Composable
fun WarningCard(title: String, detail: String? = null, icon: ImageVector = AppIcons.Warning, modifier: Modifier = Modifier) {
    val p = pal()
    Row(
        modifier.fillMaxWidth().background(p.warningContainer.c(), CardShape).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(icon, null, p.onWarningContainer.c(), Modifier.size(22.dp))
        Column {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = p.onWarningContainer.c())
            if (detail != null) Text(detail, fontSize = 13.sp, color = p.onWarningContainer.c().copy(alpha = 0.9f), modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Small print under a section (12sp, faint). */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 12.sp, color = pal().textFaint.c(), modifier = modifier)
}

/** Toast: inverse colours, radius 8, near the bottom. Shown by the caller for a few seconds. */
@Composable
fun Toast(text: String, modifier: Modifier = Modifier) {
    val p = pal()
    Text(
        text, fontSize = 14.sp, color = p.input.c(),
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp).background(p.text.c(), FieldShape)
            .padding(horizontal = 16.dp, vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Problem line: a warning icon and a short message in the error or warning colour. */
@Composable
fun ProblemLine(text: String, error: Boolean) {
    val color = (if (error) pal().error else pal().pending).c()
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
        AppIcon(AppIcons.Warning, null, color, Modifier.size(16.dp))
        Text(text, fontSize = 13.sp, color = color)
    }
}

/** Divider between two forms on one page: a rule with space around it. */
@Composable
fun SectionDivider() {
    Box(Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 20.dp).height(1.dp).background(pal().line.c()))
}
