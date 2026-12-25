package com.moneroid.app.wallet

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.HeaderButton
import com.moneroid.app.ui.Hint
import com.moneroid.app.ui.MDialog
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.PressableRow
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.app.ui.rememberAutoFocus
import com.moneroid.core.wallet.Format
import com.moneroid.core.wallet.TxStatus
import com.moneroid.wallet.ipc.WalletCodes
import com.moneroid.wallet.ipc.WalletContact
import com.moneroid.wallet.ipc.WalletSubaddress
import com.moneroid.wallet.ipc.WalletTx
import java.text.DateFormat
import java.util.Date

/** What can be done from an unfolded row. */
internal class TransactionActions(
    val copy: (String) -> Unit,
    val revealKey: () -> Unit,
    val editNote: () -> Unit,
    val showAll: () -> Unit,
    /** Null if the recipient isn't known: a payment proof needs an address. */
    val prove: (() -> Unit)?,
)

/**
 * The unfolded part of a transaction row: the fields of Monero GUI's Transactions page
 * (pages/History.qml), in its order; tapping a value copies it. [txKey]: null until revealed,
 * empty if none is stored. Only the unlock time warning is ours: it delays spending.
 */
@Composable
internal fun TransactionDetails(
    t: WalletTx, walletHeight: Long, subs: List<WalletSubaddress>, contacts: List<WalletContact>, txKey: String?, actions: TransactionActions, modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (t.unlockTime != 0L) WarningBox(unlockWarning(t.unlockTime))
        TwoFields(
            { Field(directionTitle(t), amountText(t), actions.copy, it) },
            { Counterparty(t, subs, contacts, actions.copy, it) },
        )
        TwoFields(
            {
                if (t.coinbase) Field(stringResource(R.string.tx_mined), stringResource(R.string.tx_mined_yes), null, it)
                else Field(stringResource(R.string.tx_fee), if (t.incoming) NONE else stringResource(R.string.amount_xmr, Format.xmrFull(t.fee)), actions.copy, it)
            },
            { Field(stringResource(R.string.tx_confirmations), confirmationsText(t, walletHeight), actions.copy, it) },
        )
        TwoFields(
            { Field(stringResource(R.string.tx_date), dateText(t), actions.copy, it) },
            {
                Row(it, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconAction(AppIcons.Info, stringResource(R.string.tx_details), actions.showAll)
                    if (!t.incoming) IconAction(AppIcons.Proof, stringResource(R.string.tx_create_payment_proof), actions.prove)
                }
            },
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Field(stringResource(R.string.tx_description), t.note.ifBlank { NONE }, actions.copy, Modifier.weight(1f))
            HeaderButton(actions.editNote) { AppIcon(AppIcons.Edit, stringResource(R.string.tx_description_edit), pal().textDim.c(), Modifier.size(20.dp)) }
        }
        Field(stringResource(R.string.tx_id), t.txid, actions.copy, mono = true)
        KeyField(R.string.tx_key, t, txKey, actions)
        Field(stringResource(R.string.tx_height), if (t.height > 0) t.height.toString() else stringResource(R.string.tx_pending), actions.copy)
    }
}

/** Monero GUI's "Transaction details" window: everything written out; tapping a value copies it. */
@Composable
internal fun TransactionDetailsDialog(t: WalletTx, subs: List<WalletSubaddress>, txKey: String?, actions: TransactionActions, onDismiss: () -> Unit) {
    MDialog(stringResource(R.string.tx_details), stringResource(R.string.ok), onDismiss, onConfirm = onDismiss, cancel = null) {
        Field(stringResource(R.string.tx_id), t.txid, actions.copy, mono = true)
        Field(stringResource(R.string.tx_date), dateText(t), actions.copy)
        Field(stringResource(R.string.tx_amount), amountText(t), actions.copy)
        val own = ownAddresses(t, subs)
        if (own.isNotEmpty()) Field(stringResource(R.string.tx_address), own.joinToString("\n"), actions.copy, mono = true)
        if (t.paymentId.any { it != '0' }) Field(stringResource(R.string.tx_payment_id), t.paymentId, actions.copy, mono = true)
        if (!t.incoming) KeyField(R.string.tx_key, t, txKey, actions)
        if (t.note.isNotBlank()) Field(stringResource(R.string.tx_description), t.note, actions.copy)
        if (t.destinationAddresses.isNotEmpty()) {
            val lines = t.destinationAddresses.indices.map { i -> stringResource(R.string.amount_xmr, Format.xmrFull(t.destinationAmounts[i])) + ": " + t.destinationAddresses[i] }
            Field(stringResource(R.string.tx_destinations), lines.joinToString("\n"), actions.copy, mono = true)
        }
    }
}

/** Kept in the wallet file only; empty removes it. */
@Composable
internal fun DescriptionDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val ok = text.toByteArray(Charsets.UTF_8).size <= WalletCodes.MAX_NOTE_BYTES
    MDialog(stringResource(R.string.tx_description), stringResource(R.string.save), onDismiss, onConfirm = { onSave(text.trim()) }, confirmEnabled = ok) {
        MField(text, { text = it }, label = null, singleLine = false, minLines = 2, isError = !ok, focus = rememberAutoFocus())
        Hint(stringResource(R.string.tx_note_hint))
    }
}

/** The addresses that were paid, each once (a payment can be split). */
internal fun WalletTx.recipients(): List<String> = destinationAddresses.distinct()

/** Two fields side by side. */
@Composable
private fun TwoFields(left: @Composable (Modifier) -> Unit, right: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        left(Modifier.weight(1f))
        right(Modifier.weight(1f))
    }
}

/** A small title over its value. [copied]: what a tap copies, if not the value itself. */
@Composable
private fun Field(
    title: String, value: String, onCopy: ((String) -> Unit)?, modifier: Modifier = Modifier, mono: Boolean = false, copied: String = value, icon: ImageVector? = null,
) {
    val p = pal()
    val tap = if (onCopy == null || value == NONE) Modifier else Modifier.clickable(onClickLabel = stringResource(R.string.copy)) { onCopy(copied) }
    Column(modifier.then(tap).semantics(mergeDescendants = true) {}) {
        Text(title, fontSize = 13.sp, color = p.textDim.c())
        Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) AppIcon(icon, null, p.text.c(), Modifier.size(16.dp))
            Text(value, fontSize = if (mono) 13.sp else 14.sp, fontFamily = if (mono) RobotoMono else null, lineHeight = 19.sp)
        }
    }
}

/** Hidden until tapped, then behind the wallet password. */
@Composable
private fun KeyField(@StringRes title: Int, t: WalletTx, txKey: String?, actions: TransactionActions) {
    if (t.incoming || txKey != null) return Field(stringResource(title), txKey.orEmpty().ifEmpty { NONE }, actions.copy, mono = true)
    Column(Modifier.clickable(role = Role.Button, onClick = actions.revealKey)) {
        Text(stringResource(title), fontSize = 13.sp, color = pal().textDim.c())
        Text(stringResource(R.string.tx_key_reveal), fontSize = 14.sp, color = pal().accentText.c(), modifier = Modifier.padding(top = 2.dp))
    }
}

/** "To": the contact, the address or how many there are. "In": the own address that got it. */
@Composable
private fun Counterparty(t: WalletTx, subs: List<WalletSubaddress>, contacts: List<WalletContact>, onCopy: (String) -> Unit, modifier: Modifier) {
    if (t.incoming) {
        val names = t.subaddresses.map { i ->
            val sub = subs.firstOrNull { it.index == i }
            val name = sub?.label?.ifBlank { Format.shortAddress(sub.address) }
            if (name == null) "#$i" else stringResource(R.string.tx_address_number, i, name)
        }
        return Field(stringResource(R.string.tx_in), names.joinToString("\n"), onCopy, modifier, copied = ownAddresses(t, subs).joinToString("\n"))
    }
    val to = t.recipients()
    val contact = to.singleOrNull()?.let { contacts.nameFor(it) }
    val text = when {
        to.isEmpty() -> stringResource(if (t.amount != 0L) R.string.tx_recipient_unknown else R.string.tx_my_wallet)
        to.size > 1 -> pluralStringResource(R.plurals.tx_recipients, to.size, to.size)
        else -> contact ?: Format.shortAddress(to.first())
    }
    Field(stringResource(R.string.tx_to_title), text, onCopy.takeIf { to.isNotEmpty() }, modifier, copied = to.joinToString("\n"), icon = AppIcons.Contacts.takeIf { contact != null })
}

@Composable
private fun IconAction(icon: ImageVector, description: String, onClick: (() -> Unit)?) {
    val p = pal()
    PressableRow({ onClick?.invoke() }, p.secondaryButton.c(), Modifier.size(44.dp).semantics { contentDescription = description }, enabled = onClick != null, horizontalPadding = 0.dp) {
        AppIcon(icon, null, p.onSecondaryButton.c(), Modifier.size(20.dp))
    }
}

/** "Received", "Sent (Pending)", "Sent (Failed)". */
@Composable
private fun directionTitle(t: WalletTx): String {
    val state = when {
        t.failed -> R.string.tx_failed
        t.pending -> R.string.tx_pending
        else -> null
    }
    return stringResource(if (t.incoming) R.string.tx_received else R.string.tx_sent) + state?.let { " (" + stringResource(it) + ")" }.orEmpty()
}

@Composable
private fun amountText(t: WalletTx): String =
    if (t.amount == 0L) stringResource(R.string.tx_amount_unknown) else stringResource(R.string.amount_xmr, Format.xmrFull(t.amount))

/** "3/10" until it can be spent, then the number. */
private fun confirmationsText(t: WalletTx, walletHeight: Long): String {
    val needed = if (t.coinbase) MINED_AGE else TxStatus.SPENDABLE_AGE
    val now = TxStatus.confirmations(walletHeight, t.height)
    return if (now < needed) "$now/$needed" else "$now"
}

private fun ownAddresses(t: WalletTx, subs: List<WalletSubaddress>): List<String> =
    t.subaddresses.toList().mapNotNull { i -> subs.firstOrNull { it.index == i }?.address }

private fun dateText(t: WalletTx): String =
    if (t.timestamp <= 0) NONE else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t.timestamp * 1000))

/** unlock_time below 500000000 is a block height, otherwise a Unix time (CRYPTONOTE_MAX_BLOCK_NUMBER). */
@Composable
private fun unlockWarning(unlockTime: Long): String =
    if (unlockTime in 1 until 500_000_000L) stringResource(R.string.tx_unlock_height, unlockTime)
    else stringResource(R.string.tx_unlock_time, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(unlockTime * 1000)))

/** As Monero GUI: nothing there, or not known. */
private const val NONE = "-"

/** CRYPTONOTE_MINED_MONEY_UNLOCK_WINDOW. */
private const val MINED_AGE = 60L
