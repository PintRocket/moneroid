package com.moneroid.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.security.CheckLevel
import com.moneroid.app.security.DeviceCheck
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.Hint
import com.moneroid.app.ui.MDialog
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal

/** A small traffic light, green to red. The place of the lit lamp tells the same as its colour. */
@Composable
internal fun TrafficLight(level: CheckLevel) {
    val p = pal()
    val description = stringResource(
        when (level) {
            CheckLevel.GOOD -> R.string.device_security_good
            CheckLevel.WARNING -> R.string.device_security_warning
            CheckLevel.BAD -> R.string.device_security_bad
        },
    )
    Row(
        Modifier.background(p.line.c(), CircleShape).padding(horizontal = 8.dp, vertical = 6.dp).semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (lamp in CheckLevel.entries) {
            Box(Modifier.size(14.dp).background(if (lamp == level) color(lamp) else p.textFaint.c().copy(alpha = 0.25f), CircleShape))
        }
    }
}

/** Every check with its result. */
@Composable
internal fun DeviceSecurityDialog(checks: List<DeviceCheck>, onDismiss: () -> Unit) {
    val p = pal()
    MDialog(stringResource(R.string.info_device_security), stringResource(R.string.ok), onDismiss, onConfirm = onDismiss, cancel = null) {
        for (check in checks) {
            Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                val icon = when (check.level) {
                    CheckLevel.GOOD -> AppIcons.SyncCheck
                    CheckLevel.WARNING -> AppIcons.Warning
                    CheckLevel.BAD -> AppIcons.SyncCross
                }
                AppIcon(icon, null, color(check.level), Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(check.title), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(stringResource(check.result), fontSize = 13.sp, color = p.textDim.c())
                }
            }
        }
        Hint(stringResource(R.string.device_security_limits))
    }
}

@Composable
private fun color(level: CheckLevel): Color {
    val p = pal()
    return when (level) {
        CheckLevel.GOOD -> p.positive.c()
        CheckLevel.WARNING -> p.pending.c()
        CheckLevel.BAD -> LAMP_RED
    }
}

/** Only for lamps and icons: the palette's red for text is too pale for a traffic light. */
private val LAMP_RED = Color(0xFFE53935)
