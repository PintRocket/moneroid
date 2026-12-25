package com.moneroid.app.wallet

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import com.moneroid.app.R
import com.moneroid.app.settings.SettingsStore
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ButtonShape
import com.moneroid.app.ui.FieldShape
import com.moneroid.app.ui.PressableRow
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.Format
import com.moneroid.wallet.ipc.WalletAccount

/** Header title: the selected account's label, or "Account #N" (numbered from 0). */
@Composable
fun accountTitle(a: WalletAccount?): String =
    a?.label?.takeIf { it.isNotBlank() } ?: stringResource(R.string.account_number, a?.index ?: 0)

// ---- Home

@Composable
fun HomeScreen(account: WalletAccount?, session: WalletSession, settings: SettingsStore, onSend: () -> Unit, onReceive: () -> Unit, onContacts: () -> Unit, onProve: (ProveRequest) -> Unit) {
    val p = pal()
    val hideBalances by settings.hideBalances.collectAsState()
    val transactionsOpen by settings.transactionsOpen.collectAsState()
    var tip by remember { mutableStateOf(false) }
    // Hide balances: masked until tapped; shown again only for this visit to Home.
    var revealed by remember(hideBalances) { mutableStateOf(!hideBalances) }
    val balance = account?.balance ?: 0
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(painterResource(R.drawable.monero_symbol), stringResource(R.string.monero), Modifier.size(36.dp))
                val showFull = stringResource(R.string.show_full_balance)
                Text(
                    if (!revealed) stringResource(R.string.balance_hidden).removeSuffix(" XMR") else Format.xmrGrouped(balance),
                    fontSize = 34.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.5).sp,
                    style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.clip(ButtonShape)
                        .clickable(role = Role.Button) { if (!revealed) revealed = true else tip = !tip }
                        .semantics { contentDescription = showFull },
                )
            }
            if (tip && revealed) {
                Popup(offset = IntOffset(0, 0), alignment = Alignment.TopStart, onDismissRequest = { tip = false }) {
                    Text(
                        stringResource(R.string.amount_xmr, Format.xmrFullGrouped(balance)),
                        fontFamily = RobotoMono, fontSize = 14.sp, color = p.input.c(),
                        modifier = Modifier.padding(start = 60.dp, top = 68.dp).background(p.text.c(), FieldShape)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
        // Send / Receive / Contacts, icons only, 2 : 2 : 1.
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(AppIcons.Send, stringResource(R.string.send), Modifier.weight(2f), primary = true, onClick = onSend)
            ActionButton(AppIcons.Receive, stringResource(R.string.receive), Modifier.weight(2f), onClick = onReceive)
            ActionButton(AppIcons.Contacts, stringResource(R.string.contacts), Modifier.weight(1f), iconSize = 26, onClick = onContacts)
        }

        // View-only wallet before key images are imported: the balance still counts spent
        // outputs (wallet2 has_unknown_key_images).
        val revision by session.revision.collectAsState()
        var missingKeyImages by remember { mutableStateOf(false) }
        // A multisig wallet whose balance waits on the others' sync info.
        var multisigSync by remember { mutableStateOf(false) }
        LaunchedEffect(revision) {
            missingKeyImages = runCatching { session.details()?.missingKeyImages }.getOrNull() == true
            multisigSync = runCatching { session.multisigStatus()?.partialKeyImages }.getOrNull() == true
        }
        if (missingKeyImages) WarningBox(stringResource(R.string.home_missing_key_images), Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (multisigSync) WarningBox(stringResource(R.string.home_multisig_sync), Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

        if (account != null) TransactionList(account.index, session, transactionsOpen, settings::setTransactionsOpen, onProve, Modifier.weight(1f))
    }
}

@Composable
private fun ActionButton(icon: ImageVector, label: String, modifier: Modifier, primary: Boolean = false, iconSize: Int = 28, onClick: () -> Unit) {
    val p = pal()
    PressableRow(onClick, (if (primary) p.accent else p.secondaryButton).c(), modifier.height(60.dp).semantics { contentDescription = label }) {
        AppIcon(icon, null, (if (primary) p.onAccent else p.onSecondaryButton).c(), Modifier.size(iconSize.dp))
    }
}
