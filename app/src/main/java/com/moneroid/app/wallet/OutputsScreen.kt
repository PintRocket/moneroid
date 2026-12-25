package com.moneroid.app.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.Hint
import com.moneroid.app.ui.LoadingBlock
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.TitleRow
import com.moneroid.app.ui.WarningCard
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.Format
import com.moneroid.wallet.ipc.WalletCodes
import com.moneroid.wallet.ipc.WalletOutput

/** Locked or frozen outputs can't be spent now, so they can't be chosen either. */
private val WalletOutput.selectable get() = unlocked && !frozen

/**
 * Send › Advanced › Outputs: which of the account's unspent outputs the transaction may
 * spend (coin control). [chosen] holds output public keys; Done hands back the new choice,
 * an empty one meaning "the wallet picks", as without coin control.
 */
@Composable
internal fun OutputsScreen(session: WalletSession, account: Int, chosen: List<String>, onDone: (List<String>) -> Unit, onBack: () -> Unit) {
    val p = pal()
    var outputs by remember { mutableStateOf<List<WalletOutput>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val picked = rememberSaveable(saver = stringListSaver) { mutableStateListOf<String>().apply { addAll(chosen) } }
    LaunchedEffect(account) {
        val list = runCatching { session.outputs(account) }.getOrNull()
        if (list == null) { failed = true; return@LaunchedEffect }
        outputs = list
        // Spent since it was chosen, or frozen elsewhere: no longer a choice.
        picked.retainAll(list.filter { it.selectable }.map { it.publicKey }.toSet())
    }
    val list = outputs
    val pickedKeys = picked.toSet()
    val full = pickedKeys.size >= WalletCodes.MAX_INPUTS

    Column(Modifier.fillMaxSize()) {
        TitleRow(stringResource(R.string.send_adv_outputs), onBack = onBack)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp)) {
            item {
                Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Hint(stringResource(R.string.outputs_hint))
                    when {
                        failed -> ErrorText(stringResource(R.string.wallet_error, WalletCodes.INTERNAL))
                        list == null -> LoadingBlock()
                        list.isEmpty() -> Text(stringResource(R.string.outputs_empty), color = p.textDim.c())
                        else -> ChoiceSummary(list.filter { it.publicKey in pickedKeys }, full)
                    }
                }
            }
            items(list.orEmpty(), key = { it.publicKey }) { o ->
                val checked = o.publicKey in pickedKeys
                OutputRow(o, checked, enabled = o.selectable && (checked || !full)) { on ->
                    if (on) picked.add(o.publicKey) else picked.remove(o.publicKey)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MButton(stringResource(R.string.outputs_clear), { picked.clear() }, Modifier.weight(1f), primary = false, enabled = picked.isNotEmpty())
            MButton(stringResource(R.string.done), { onDone(picked.toList()) }, Modifier.weight(1.4f), enabled = list != null)
        }
    }
}

/** Number and sum of the chosen outputs, the limit once reached, and the address-linking warning. */
@Composable
private fun ChoiceSummary(chosen: List<WalletOutput>, full: Boolean) {
    Text(
        pluralStringResource(R.plurals.outputs_chosen, chosen.size, chosen.size, Format.xmrFullGrouped(chosen.sumOf { it.amount })),
        fontSize = 15.sp, fontWeight = FontWeight.Medium,
    )
    if (full) Hint(stringResource(R.string.outputs_limit, WalletCodes.MAX_INPUTS))
    // Spending outputs of several subaddresses together links those addresses on chain.
    if (chosen.distinctBy { it.subaddress }.size > 1) {
        WarningCard(stringResource(R.string.outputs_linked_title), stringResource(R.string.outputs_linked_detail))
    }
}

@Composable
private fun OutputRow(o: WalletOutput, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val p = pal()
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked, onCheckedChange = null, enabled = enabled)
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(
                    Format.xmrFullGrouped(o.amount) + " XMR", fontFamily = RobotoMono, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    color = p.text.c().copy(alpha = if (enabled) 1f else 0.38f),
                )
                Text(stringResource(R.string.outputs_row, o.subaddress, o.height), fontSize = 12.sp, color = p.textDim.c())
                Text(o.txid.take(8) + "…" + o.txid.takeLast(8), fontFamily = RobotoMono, fontSize = 12.sp, color = p.textFaint.c())
            }
            when {
                o.frozen -> Text(stringResource(R.string.outputs_frozen), fontSize = 12.sp, color = p.textDim.c())
                !o.unlocked -> Text(stringResource(R.string.tx_locked), fontSize = 12.sp, color = p.pending.c())
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.line.c()))
    }
}
