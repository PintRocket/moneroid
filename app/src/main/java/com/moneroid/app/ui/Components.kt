package com.moneroid.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.node.SyncStatus

/** Buttons and fields 14, the selected part inside them 10, cards 18, sheets and pop-ups 26 (docs/UI.md "Look"). */
val ButtonShape = RoundedCornerShape(14.dp)
val SegmentShape = RoundedCornerShape(10.dp)
val FieldShape = ButtonShape
val CardShape = RoundedCornerShape(18.dp)
val SheetShape = RoundedCornerShape(26.dp)
val SheetTopShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)

@Composable
internal fun pal(): Palette = LocalPalette.current

internal fun Long.c() = Color(this)

@Composable
fun AppIcon(icon: ImageVector, description: String?, tint: Color, modifier: Modifier = Modifier) {
    Icon(icon, description, tint = tint, modifier = modifier)
}

/** Header that stays on every wallet screen: account ▾, sync, Lock, Exit. */
@Composable
fun WalletHeader(
    accountTitle: String,
    accountsOpen: Boolean,
    sync: SyncStatus,
    onAccounts: () -> Unit,
    onSync: () -> Unit,
    onLock: () -> Unit,
    onExit: () -> Unit,
) {
    val p = pal()
    Row(
        Modifier.fillMaxWidth().background(p.background.c()).padding(start = 8.dp, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val accountsLabel = stringResource(R.string.account_menu)
        Row(
            Modifier.weight(1f).heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.heightIn(min = 44.dp).clip(ButtonShape)
                    .clickable(role = Role.Button, onClick = onAccounts)
                    .semantics(mergeDescendants = true) { contentDescription = "$accountsLabel: $accountTitle" }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(accountTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f, fill = false))
                TurningChevron(if (accountsOpen) 180f else 0f)
            }
        }
        HeaderButton(onSync) { SyncIcon(sync) }
        HeaderButton(onLock) { AppIcon(AppIcons.Lock, stringResource(R.string.lock), p.text.c(), Modifier.size(22.dp)) }
        HeaderButton(onExit) { AppIcon(AppIcons.Exit, stringResource(R.string.exit_wallet), p.text.c(), Modifier.size(22.dp)) }
    }
}

/**
 * docs/UI.md: arrows with the percentage while syncing (purple through Tor, yellow over
 * clearnet), a check when synced (purple / green), a red cross when not syncing.
 */
@Composable
fun SyncIcon(status: SyncStatus, modifier: Modifier = Modifier) {
    val p = pal()
    val description = syncDescription(status)
    when (status) {
        SyncStatus.NotConnected, is SyncStatus.NodeError -> AppIcon(AppIcons.SyncCross, description, p.error.c(), modifier)
        is SyncStatus.Synced -> AppIcon(AppIcons.SyncCheck, description, (if (status.tor) p.tor else p.positive).c(), modifier)
        is SyncStatus.Connecting -> AppIcon(AppIcons.SyncArrows, description, (if (status.tor) p.tor else p.pending).c(), modifier)
        is SyncStatus.Syncing -> {
            val tint = (if (status.tor) p.tor else p.pending).c()
            Box(modifier.semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
                AppIcon(AppIcons.SyncArrows, null, tint, Modifier.size(34.dp)) // room for two digits
                Text(
                    "${status.percent}",
                    color = tint,
                    fontSize = 8.sp,
                    lineHeight = 8.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
fun syncDescription(s: SyncStatus): String = when (s) {
    SyncStatus.NotConnected -> stringResource(R.string.sync_not_connected)
    is SyncStatus.NodeError -> stringResource(R.string.sync_node_error)
    is SyncStatus.Connecting -> stringResource(if (s.tor) R.string.sync_connecting_tor else R.string.sync_connecting_clearnet)
    is SyncStatus.Syncing -> stringResource(if (s.tor) R.string.sync_syncing_tor else R.string.sync_syncing_clearnet, s.percent)
    is SyncStatus.Synced -> stringResource(if (s.tor) R.string.sync_synced_tor else R.string.sync_synced_clearnet)
}

enum class NavItem { HOME, ADVANCED, SETTINGS }

/** Icons only; a pill marks the selected one. */
@Composable
fun BottomNav(selected: NavItem, onSelect: (NavItem) -> Unit) {
    val p = pal()
    Row(Modifier.fillMaxWidth().background(p.background.c()).padding(horizontal = 8.dp)) {
        NavButton(AppIcons.Home, stringResource(R.string.nav_home), selected == NavItem.HOME) { onSelect(NavItem.HOME) }
        NavButton(AppIcons.Advanced, stringResource(R.string.nav_advanced), selected == NavItem.ADVANCED) { onSelect(NavItem.ADVANCED) }
        NavButton(AppIcons.Settings, stringResource(R.string.settings), selected == NavItem.SETTINGS) { onSelect(NavItem.SETTINGS) }
    }
}

@Composable
private fun RowScope.NavButton(icon: ImageVector, label: String, isSelected: Boolean, onClick: () -> Unit) {
    val p = pal()
    val pill by animateColorAsState(if (isSelected) p.selected.c() else p.selected.c().copy(alpha = 0f), label = "nav pill")
    Box(
        Modifier.weight(1f).heightIn(min = 60.dp).clip(ButtonShape)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = label; selected = isSelected },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 64.dp, height = 36.dp).background(pill, CircleShape), contentAlignment = Alignment.Center) {
            AppIcon(icon, null, (if (isSelected) p.onSelected else p.textDim).c())
        }
    }
}

/** Sub-screen title with Back (22sp medium), an optional action on the right. */
@Composable
fun TitleRow(title: String, onBack: () -> Unit, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        HeaderButton(onBack) { AppIcon(AppIcons.Back, stringResource(R.string.back), pal().text.c()) }
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).semantics { heading() })
        action?.invoke()
    }
}

/** Top-level screen title without Back (Advanced, Settings). */
@Composable
fun ScreenTitle(title: String) {
    Text(
        title, fontSize = 22.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp).semantics { heading() },
    )
}

@Composable
fun ErrorText(text: String) {
    Text(text, color = pal().error.c(), style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun WarningBox(text: String, modifier: Modifier = Modifier) {
    val p = pal()
    Text(
        text,
        color = p.onWarningContainer.c(),
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier.fillMaxWidth().background(p.warningContainer.c(), ButtonShape).padding(14.dp),
    )
}

/** Standard padding for screen content. */
val ScreenPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp)

@Composable
fun VGap(h: Int = 8) = Spacer(Modifier.height(h.dp))
