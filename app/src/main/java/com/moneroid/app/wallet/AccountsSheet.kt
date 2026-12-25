package com.moneroid.app.wallet

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ButtonShape
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.HeaderButton
import com.moneroid.app.ui.KvLine
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.MCard
import com.moneroid.app.ui.MDialog
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.MSheet
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.SheetTitle
import com.moneroid.app.ui.Toast
import com.moneroid.app.ui.TonalButton
import com.moneroid.app.ui.c
import com.moneroid.app.ui.copySensitive
import com.moneroid.app.ui.pal
import com.moneroid.app.ui.rememberAutoFocus
import com.moneroid.core.wallet.Format
import com.moneroid.wallet.ipc.WalletAccount
import com.moneroid.wallet.ipc.WalletCodes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The accounts, sliding up from the bottom: pick one, rename, add, copy an address, and the sum of all. */
@Composable
fun AccountsSheet(
    accounts: List<WalletAccount>,
    selected: Int,
    session: WalletSession,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    hideBalances: Boolean = false,
) {
    val p = pal()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf<WalletAccount?>(null) }
    var creating by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var copied by remember { mutableStateOf<WalletAccount?>(null) }
    LaunchedEffect(copied) { if (copied != null) { delay(4000); copied = null } }

    fun money(v: Long) = if (hideBalances) "•••••" else Format.xmrGrouped(v, 2)
    fun run(call: suspend () -> Int) {
        busy = true
        scope.launch {
            val st = try { call() } catch (e: WalletError) { e.code }
            busy = false
            error = st.takeIf { it != WalletCodes.OK }
        }
    }

    MSheet(onDismiss) { close ->
        SheetTitle(stringResource(R.string.accounts)) { TonalButton(stringResource(R.string.create_new), { creating = true }, icon = AppIcons.Plus) }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (a in accounts) {
                val copyLabel = stringResource(R.string.copy_address_of, accountTitle(a))
                AccountRow(
                    a, a.index == selected, money(a.balance), copyLabel,
                    onSelect = { close { onSelect(a.index) } },
                    onRename = { renaming = a },
                    onCopy = { copySensitive(context, copyLabel, a.address); copied = a },
                )
            }
            error?.let { ErrorText(stringResource(R.string.wallet_error, it)) }
        }
        copied?.let { Toast(stringResource(R.string.address_copied_of, accountTitle(it)), Modifier.padding(top = 8.dp)) }
        MCard(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp), color = p.background.c()) {
            KvLine(stringResource(R.string.balance_all), stringResource(R.string.amount_xmr, money(accounts.sumOf { it.balance })), mono = true, strong = true)
            KvLine(stringResource(R.string.balance_unlocked), stringResource(R.string.amount_xmr, money(accounts.sumOf { it.unlocked })), mono = true)
        }
    }

    renaming?.let { a ->
        LabelDialog(stringResource(R.string.label_for_account, accountTitle(a)), a.label, onDismiss = { renaming = null }) { label ->
            renaming = null
            run { session.setAccountLabel(a.index, label) }
        }
    }
    if (creating) {
        LabelDialog(stringResource(R.string.account_new_title), "", onDismiss = { creating = false }) { label ->
            creating = false
            run { session.addAccount(label) }
        }
    }
    if (busy) LoadingDialog(stringResource(R.string.saving))
}

/** Name and short address on the left, the balance on the right. The address copies itself. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AccountRow(a: WalletAccount, isSelected: Boolean, balance: String, copyLabel: String, onSelect: () -> Unit, onRename: () -> Unit, onCopy: () -> Unit) {
    val p = pal()
    val fg = (if (isSelected) p.onSelected else p.text).c()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).clip(ButtonShape).background(if (isSelected) p.selected.c() else p.surface.c())
            .combinedClickable(role = Role.Button, onClick = onSelect, onLongClick = onRename)
            .semantics { selected = isSelected }
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(accountTitle(a), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                Format.shortAddress(a.address), fontFamily = RobotoMono, fontSize = 13.sp, color = if (isSelected) fg else p.textDim.c(), maxLines = 1,
                modifier = Modifier.clip(ButtonShape).clickable(role = Role.Button, onClick = onCopy).semantics { contentDescription = copyLabel }.padding(vertical = 4.dp),
            )
        }
        Text(balance, fontFamily = RobotoMono, fontSize = 15.sp, color = fg, maxLines = 1)
        HeaderButton(onRename) { AppIcon(AppIcons.Edit, stringResource(R.string.label_for_account, accountTitle(a)), if (isSelected) fg else p.textDim.c(), Modifier.size(20.dp)) }
    }
}

/** Names an account or an address. Empty removes the label. */
@Composable
internal fun LabelDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val ok = text.toByteArray(Charsets.UTF_8).size <= WalletCodes.MAX_LABEL_BYTES && text.none { it == '\n' }
    MDialog(title, stringResource(R.string.save), onDismiss, onConfirm = { onSave(text.trim()) }, confirmEnabled = ok) {
        MField(text, { text = it }, label = null, placeholder = stringResource(R.string.label), isError = !ok, focus = rememberAutoFocus())
    }
}
