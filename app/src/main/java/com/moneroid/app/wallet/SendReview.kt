package com.moneroid.app.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.Hint
import com.moneroid.app.ui.KvLine
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.MCard
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.SwipeButton
import com.moneroid.app.ui.TitleRow
import com.moneroid.app.ui.WarningCard
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.Format
import com.moneroid.core.wallet.SendRules
import com.moneroid.wallet.ipc.TxProposal
import com.moneroid.wallet.ipc.WalletContact

/** Fee and split warnings, From/Priority/Node, a card per transaction, totals, and a swipe to send. Back cancels. */
@Composable
internal fun Review(
    proposal: TxProposal,
    matches: Boolean,
    contacts: List<WalletContact>,
    onCancel: () -> Unit,
    onSend: () -> Unit,
    viewOnly: Boolean = false,
    multisig: Boolean = false,
    from: String = "",
    priority: Int? = null, // unknown for a transaction loaded from a file
    node: String = "",
    outputs: String = "",
) {
    val p = pal()
    val n = proposal.txs.size
    val totalFee = proposal.txs.sumOf { it.fee }
    val totalAmount = proposal.txs.sumOf { it.amount }
    TitleRow(stringResource(R.string.send_review), onCancel)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        if (!matches) {
            // The wallet process built something other than what was asked: never offer to send it.
            ErrorText(stringResource(R.string.send_mismatch))
            MButton(stringResource(R.string.cancel), onCancel, Modifier.fillMaxWidth().padding(top = 12.dp), primary = false)
            return@Column
        }
        if (proposal.txs.any { SendRules.feeIsHigh(it.fee, it.weight, priority) }) {
            WarningCard(
                stringResource(R.string.send_fee_high),
                stringResource(R.string.send_fee_high_detail, SendRules.HIGH_FEE_FACTOR),
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
        if (n > 1) {
            WarningCard(
                pluralStringResource(R.plurals.send_split, n, n, Format.xmrFull(totalFee)),
                stringResource(R.string.send_split_detail),
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
        if (from.isNotEmpty()) KvLine(stringResource(R.string.send_from), from)
        if (priority != null) KvLine(stringResource(R.string.send_priority), stringResource(priorityNames[priority]))
        if (node.isNotEmpty()) KvLine(stringResource(R.string.send_node), node)
        if (outputs.isNotEmpty()) KvLine(stringResource(R.string.send_outputs_line), outputs)
        Spacer(Modifier.height(8.dp))
        proposal.txs.forEachIndexed { i, t ->
            MCard(Modifier.padding(bottom = 8.dp), padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                if (n > 1) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                        Text(stringResource(R.string.send_tx_n, i + 1, n), fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text(
                            pluralStringResource(R.plurals.send_tx_summary, t.destinationAddresses.size, t.destinationAddresses.size, Format.xmrFull(t.fee)),
                            fontSize = 12.sp, color = p.textDim.c(),
                        )
                    }
                }
                for (j in t.destinationAddresses.indices) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        // Full address always shown: the name is only a hint from the address book.
                        contacts.nameFor(t.destinationAddresses[j])?.let { Text(it, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                        Text(t.destinationAddresses[j], fontFamily = RobotoMono, fontSize = 12.sp, color = p.textDim.c())
                        Text(
                            stringResource(R.string.amount_xmr, Format.xmrFull(t.destinationAmounts[j])), fontFamily = RobotoMono, fontSize = 15.sp,
                            fontWeight = FontWeight.Medium, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (n == 1) Text(stringResource(R.string.send_fee, Format.xmrFull(t.fee)), fontSize = 12.sp, color = p.textDim.c())
            }
        }
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(1.dp).background(p.line.c()))
        KvLine(stringResource(R.string.send_amount), stringResource(R.string.amount_xmr, Format.xmrFull(totalAmount)), mono = true)
        KvLine(pluralStringResource(R.plurals.send_fees_n, n, n), stringResource(R.string.amount_xmr, Format.xmrFull(totalFee)), mono = true)
        KvLine(stringResource(R.string.send_total_label), stringResource(R.string.amount_xmr, Format.xmrFull(totalAmount + totalFee)), mono = true, strong = true)
        Hint(
            stringResource(if (multisig) R.string.multisig_unsigned_hint else if (viewOnly) R.string.cold_unsigned_hint else R.string.send_final),
            Modifier.padding(top = 8.dp),
        )
    }
    if (!matches) return
    val action = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 24.dp)
    when {
        // Saving a file moves no money: a plain button.
        multisig -> MButton(stringResource(R.string.multisig_save_for_cosign), onSend, action.fillMaxWidth())
        viewOnly -> MButton(stringResource(R.string.cold_save_unsigned), onSend, action.fillMaxWidth())
        else -> SwipeButton(if (n > 1) pluralStringResource(R.plurals.send_swipe_n, n, n) else stringResource(R.string.send_swipe), onSend, action)
    }
}
