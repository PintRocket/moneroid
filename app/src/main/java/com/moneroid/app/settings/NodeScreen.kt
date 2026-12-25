package com.moneroid.app.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.node.NodeConfig
import com.moneroid.app.node.NodeManager
import com.moneroid.app.node.SyncStatus
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.ExpandRow
import com.moneroid.app.ui.HeaderButton
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.MCard
import com.moneroid.app.ui.MDialog
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.PasswordField
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.SectionLabel
import com.moneroid.app.ui.SyncIcon
import com.moneroid.app.ui.TonalButton
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.app.ui.syncDescription
import com.moneroid.core.net.NodeLink
import com.moneroid.core.net.ProxyConfig
import com.moneroid.core.net.Transport
import com.moneroid.wallet.ipc.WALLET_NETWORK
import kotlinx.coroutines.launch

/**
 * Settings › Node (docs/UI.md). Tapping a saved node connects to it; that tap is the
 * consent (docs/CONSENT.md), so there is no other prompt.
 */
@Composable
fun NodeSettings(nodes: NodeManager, status: SyncStatus) {
    val settings by nodes.settings.collectAsState()
    val active by nodes.activeId.collectAsState()
    val s = settings ?: return
    var editing by remember { mutableStateOf<NodeConfig?>(null) }
    var deleting by remember { mutableStateOf<NodeConfig?>(null) }
    var needsProxy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    editing?.let { draft ->
        NodeEditor(draft, isNew = s.nodes.none { it.id == draft.id }, onCancel = { editing = null }) { saved ->
            scope.launch { nodes.save(saved); editing = null }
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.node_connection), top = 8)
        ConnectionCard(status, connectedButIdle = active != null && status == SyncStatus.NotConnected)
        StatusLegend()

        Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(stringResource(R.string.node_list), Modifier.weight(1f), top = 0)
            TonalButton(stringResource(R.string.node_add), {
                editing = NodeConfig(nodes.newId(), "", WALLET_NETWORK.rpcPort, Transport.CLEARNET, tls = true)
            }, icon = AppIcons.Plus)
        }
        if (s.nodes.isEmpty()) Text(stringResource(R.string.node_empty), fontSize = 14.sp, color = pal().textDim.c())
        if (needsProxy && s.proxy == null) ErrorText(stringResource(R.string.node_tor_needs_proxy))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { // square corners
            s.nodes.forEach { n ->
                NodeRow(
                    n, n.id == active,
                    onTap = {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        needsProxy = !nodes.connect(n.id)
                    },
                    onEdit = { editing = n },
                    onDelete = { deleting = n },
                )
            }
        }

        ProxySettings(s.proxy) { p -> scope.launch { nodes.setProxy(p) } }

        SectionLabel(stringResource(R.string.node_kill_switch))
        MButton(stringResource(R.string.go_offline), nodes::goOffline, Modifier.fillMaxWidth(), enabled = active != null, danger = true)
    }

    deleting?.let { n ->
        MDialog(
            stringResource(R.string.node_delete_title), stringResource(R.string.node_delete), danger = true,
            onDismiss = { deleting = null }, onConfirm = { scope.launch { nodes.delete(n.id) }; deleting = null },
        ) { Text(n.label(), fontFamily = RobotoMono, fontSize = 14.sp) }
    }
}

/** "Connection" card: status icon and text, a thin progress bar, the block count. */
@Composable
private fun ConnectionCard(status: SyncStatus, connectedButIdle: Boolean) {
    val p = pal()
    MCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SyncIcon(status)
            Text(
                if (connectedButIdle) stringResource(R.string.sync_no_wallet) else syncDescription(status),
                fontSize = 15.sp, fontWeight = FontWeight.Medium,
            )
        }
        val (fraction, tor) = when (status) {
            is SyncStatus.Syncing -> status.percent / 100f to status.tor
            is SyncStatus.Synced -> 1f to status.tor
            else -> 0f to false
        }
        Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(p.line.c())) {
            Box(Modifier.fillMaxWidth(fraction).height(6.dp).background((if (tor) p.tor else p.pending).c()))
        }
        // Node height / blocks scanned, e.g. 5000/4500.
        when (status) {
            is SyncStatus.Syncing -> BlockCount(status.wallet, status.daemon)
            is SyncStatus.Synced -> BlockCount(status.height, status.height)
            else -> Unit
        }
    }
}

/** "What the status icons mean ▾": all five states. */
@Composable
private fun StatusLegend() {
    var open by rememberSaveable { mutableStateOf(false) }
    ExpandRow(stringResource(R.string.node_icons_help), open, { open = !open })
    if (!open) return
    val rows = listOf(
        SyncStatus.Syncing(tor = true, percent = 87, wallet = 0, daemon = 0) to R.string.legend_syncing_tor,
        SyncStatus.Syncing(tor = false, percent = 87, wallet = 0, daemon = 0) to R.string.legend_syncing_clearnet,
        SyncStatus.Synced(tor = true, height = 0) to R.string.legend_synced_tor,
        SyncStatus.Synced(tor = false, height = 0) to R.string.legend_synced_clearnet,
        SyncStatus.NotConnected to R.string.legend_not_connected,
    )
    rows.forEach { (status, text) ->
        Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SyncIcon(status)
            Text(stringResource(text), fontSize = 14.sp)
        }
    }
}

/** Node row: surface, `host:port` in mono, edit and delete; the connected node has an accent left edge. */
@Composable
private fun NodeRow(n: NodeConfig, active: Boolean, onTap: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val p = pal()
    val edge = p.accent.c()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .background(p.surface.c())
            .drawBehind { if (active) drawRect(edge, Offset.Zero, size.copy(width = 4.dp.toPx())) }
            .selectable(selected = active, role = Role.Button, onClick = onTap)
            .padding(start = 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(n.label(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontFamily = RobotoMono, fontSize = 14.sp)
        HeaderButton(onEdit) { AppIcon(AppIcons.Edit, stringResource(R.string.node_edit), p.textDim.c(), Modifier.size(20.dp)) }
        HeaderButton(onDelete) { AppIcon(AppIcons.Delete, stringResource(R.string.node_delete), p.error.c(), Modifier.size(20.dp)) }
    }
}

/**
 * With a proxy every node is reached through it. Both fields empty: no
 * proxy, the default.
 */
@Composable
private fun ProxySettings(current: ProxyConfig?, onSave: (ProxyConfig?) -> Unit) {
    var host by rememberSaveable(current?.host) { mutableStateOf(current?.host.orEmpty()) }
    var port by rememberSaveable(current?.port) { mutableStateOf(current?.port?.toString().orEmpty()) }
    val empty = host.isBlank() && port.isBlank()
    val parsed = if (empty) null else runCatching { ProxyConfig(host.trim(), port.trim().toInt()) }.getOrNull()
    val valid = empty || parsed != null
    SectionLabel(stringResource(R.string.proxy_title))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MField(host, { host = it }, stringResource(R.string.proxy_host), Modifier.weight(2f), mono = true, placeholder = "127.0.0.1")
        MField(
            port, { port = it.filter(Char::isDigit).take(5) }, stringResource(R.string.node_port), Modifier.weight(1f), mono = true,
            placeholder = "9050", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
    if (!valid) ErrorText(stringResource(R.string.proxy_invalid))
    if (parsed != current) TonalButton(stringResource(R.string.save), { onSave(parsed) }, enabled = valid, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun NodeEditor(draft: NodeConfig, isNew: Boolean, onCancel: () -> Unit, onSave: (NodeConfig) -> Unit) {
    var address by rememberSaveable { mutableStateOf(if (isNew) "" else draft.endpoint().url) }
    var proxyOnly by rememberSaveable { mutableStateOf(draft.transport == Transport.TOR) }
    var user by rememberSaveable { mutableStateOf(draft.user) }
    var password by remember { mutableStateOf(draft.password) }
    var trusted by rememberSaveable { mutableStateOf(draft.trusted) }

    val link = NodeLink.parse(address, WALLET_NETWORK.rpcPort)
    val onion = link?.host?.endsWith(".onion", ignoreCase = true) == true
    val node = link?.let {
        draft.copy(
            host = it.host, port = it.port, tls = it.tls,
            transport = if (proxyOnly || onion) Transport.TOR else Transport.CLEARNET,
            user = user.trim(), password = password, trusted = trusted,
        )
    }?.takeIf { runCatching { it.target() }.isSuccess }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(if (isNew) R.string.node_new else R.string.node_edit_title), top = 8)
        MField(
            address, { address = it.take(300) }, stringResource(R.string.node_address), mono = true, placeholder = "https://node.example.org:${WALLET_NETWORK.rpcPort}",
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
        )
        when {
            address.isBlank() -> Unit
            // Plain HTTP only for .onion (network_security_config.xml, NodeTarget).
            link != null && !link.tls && !onion -> ErrorText(stringResource(R.string.node_http))
            node == null -> ErrorText(stringResource(R.string.node_invalid))
            // What was left out and filled in, e.g. the port.
            node.endpoint().url != address.trim() -> Text(node.endpoint().url, fontFamily = RobotoMono, fontSize = 13.sp, color = pal().textDim.c())
        }
        // An .onion address needs the proxy anyway.
        if (!onion) CheckRow(stringResource(R.string.node_proxy_only), proxyOnly) { proxyOnly = it }
        MField(user, { user = it.take(256) }, stringResource(R.string.node_login))
        if (user.isNotBlank()) PasswordField(password, { password = it.take(256) }, stringResource(R.string.node_password), Modifier.fillMaxWidth())
        CheckRow(stringResource(R.string.node_trusted), trusted) { trusted = it }
        if (trusted) WarningBox(stringResource(R.string.node_trusted_warning))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MButton(stringResource(R.string.cancel), onCancel, Modifier.weight(1f), primary = false)
            MButton(stringResource(R.string.save), { node?.let(onSave) }, Modifier.weight(1f), enabled = node != null)
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null)
        Text(label, Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun BlockCount(wallet: Long, daemon: Long) {
    Text(
        stringResource(R.string.sync_blocks, daemon, wallet),
        fontFamily = RobotoMono, fontSize = 12.sp, color = pal().textDim.c(),
        modifier = Modifier.padding(top = 6.dp),
    )
}
