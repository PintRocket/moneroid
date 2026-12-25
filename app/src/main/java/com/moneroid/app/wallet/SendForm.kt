package com.moneroid.app.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.ExpandRow
import com.moneroid.app.ui.FieldInput
import com.moneroid.app.ui.HeaderButton
import com.moneroid.app.ui.Hint
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.MCard
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.MSelect
import com.moneroid.app.ui.ProblemLine
import com.moneroid.app.ui.RowButton
import com.moneroid.app.ui.TitleRow
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.borderColor
import com.moneroid.app.ui.c
import com.moneroid.app.ui.fieldBox
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.Amount
import com.moneroid.core.wallet.SendRules
import com.moneroid.wallet.ipc.WalletCodes

/** wallet2 priorities in WalletCodes order (PRIORITY_AUTO … PRIORITY_MAX). */
internal val priorityNames = listOf(
    R.string.priority_auto, R.string.priority_slow, R.string.priority_normal, R.string.priority_fast, R.string.priority_fastest,
)

/** What is typed on Send: one row per recipient. Survives configuration changes ([Saver]). */
internal class SendFormState(initialAddress: String) {
    val addresses = mutableStateListOf(initialAddress)
    val amounts = mutableStateListOf("")
    var sweepAll by mutableStateOf(false)
    var priority by mutableIntStateOf(WalletCodes.PRIORITY_AUTO)
    var description by mutableStateOf("")
    var descriptionOpen by mutableStateOf(false)
    var advancedOpen by mutableStateOf(false)

    /** Atomic units per row; null where the text isn't an amount (0 for every row with All). */
    val parsed: List<Long?> get() = amounts.map { if (sweepAll) 0L else Amount.parseXmr(it) }
    val descriptionOk: Boolean get() = description.toByteArray(Charsets.UTF_8).size <= WalletCodes.MAX_NOTE_BYTES

    /** [infos]: WalletSession.addressInfo flags per row. */
    fun ok(infos: List<Int>): Boolean {
        val integrated = infos.map { it and WalletCodes.ADDRESS_INTEGRATED != 0 }
        return infos.size == addresses.size && infos.all { it and WalletCodes.ADDRESS_VALID != 0 } &&
            parsed.all { it != null && (sweepAll || it > 0) } && !SendRules.tooManyIntegrated(integrated) && descriptionOk
    }

    fun dests(): List<SendRules.Dest> = parsed.let { p -> addresses.indices.map { SendRules.Dest(addresses[it].trim(), p[it] ?: 0L) } }

    fun addRow() { addresses.add(""); amounts.add("") }

    fun removeLastRow() {
        addresses.removeAt(addresses.lastIndex)
        amounts.removeAt(amounts.lastIndex)
    }

    companion object {
        val Saver = listSaver<SendFormState, Any>(
            save = { listOf(ArrayList(it.addresses), ArrayList(it.amounts), it.sweepAll, it.priority, it.description, it.descriptionOpen, it.advancedOpen) },
            restore = { v ->
                SendFormState("").apply {
                    @Suppress("UNCHECKED_CAST")
                    addresses.apply { clear(); addAll(v[0] as List<String>) }
                    @Suppress("UNCHECKED_CAST")
                    amounts.apply { clear(); addAll(v[1] as List<String>) }
                    sweepAll = v[2] as Boolean
                    priority = v[3] as Int
                    description = v[4] as String
                    descriptionOpen = v[5] as Boolean
                    advancedOpen = v[6] as Boolean
                }
            },
        )
    }
}

/**
 * Recipient rows in one box, problems by row number, priority, description, Send, Advanced.
 * Nothing can be changed while [building], so Review shows what was asked for.
 */
@Composable
internal fun SendForm(
    form: SendFormState,
    infos: List<Int>,
    maxRecipients: Int,
    synced: Boolean,
    building: Boolean,
    error: String?,
    chosenOutputs: Int,
    onInput: (row: Int, text: String) -> Unit,
    onPickContact: () -> Unit,
    onScan: (row: Int) -> Unit,
    onBuild: () -> Unit,
    onChooseOutputs: () -> Unit,
    onOffline: (() -> Unit)?,
    onBack: () -> Unit,
) {
    val p = pal()
    val editable = !building
    val parsed = form.parsed
    val integrated = infos.map { it and WalletCodes.ADDRESS_INTEGRATED != 0 }
    val duplicates = SendRules.duplicates(form.addresses)
    TitleRow(stringResource(R.string.send), onBack)
    Column(Modifier.padding(horizontal = 16.dp)) {
        if (!synced) WarningBox(stringResource(R.string.send_needs_sync), Modifier.padding(bottom = 8.dp))
        // Address + contacts | Amount + All, over the two columns of the box.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(ADDRESS_WEIGHT), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.send_address), fontSize = 14.sp, color = p.textDim.c(), modifier = Modifier.weight(1f))
                HeaderButton(onPickContact, enabled = editable) { AppIcon(AppIcons.Contacts, stringResource(R.string.send_choose_contact), p.accentText.c(), Modifier.size(22.dp)) }
            }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.send_amount), fontSize = 14.sp, color = p.textDim.c(), modifier = Modifier.weight(1f))
                val allEnabled = editable && form.addresses.size == 1
                HeaderButton(
                    { form.sweepAll = !form.sweepAll }, enabled = allEnabled,
                    modifier = Modifier.background(if (form.sweepAll) p.accent.c() else Color.Transparent, CircleShape)
                        .semantics { selected = form.sweepAll },
                ) {
                    AppIcon(
                        AppIcons.All, stringResource(R.string.send_all_label),
                        (if (form.sweepAll) p.onAccent else if (allEnabled) p.accentText else p.textFaint).c(), Modifier.size(22.dp),
                    )
                }
            }
        }
        RecipientBox(form, infos, parsed, editable, onInput, onScan)
        // Problems, by row number.
        val integratedRows = integrated.indices.filter { integrated[it] }.map { it + 1 }
        if (SendRules.tooManyIntegrated(integrated)) ProblemLine(stringResource(R.string.send_problem_integrated, integratedRows.joinToString(", ")), error = true)
        for (d in duplicates) {
            val rows = form.addresses.indices.filter { form.addresses[it] == d }.map { it + 1 }
            if (rows.size >= 2) ProblemLine(stringResource(R.string.send_problem_duplicate, rows.dropLast(1).joinToString(", "), rows.last()), error = false)
        }
        val canAdd = editable && !form.sweepAll && form.addresses.size < maxRecipients
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RowButton(stringResource(R.string.send_add), form::addRow, icon = AppIcons.Plus, enabled = canAdd)
            Hint(
                when {
                    form.sweepAll -> stringResource(R.string.send_all_one_recipient)
                    form.addresses.size > 1 -> stringResource(R.string.send_n_of_max, form.addresses.size, maxRecipients)
                    else -> pluralStringResource(R.plurals.send_max_recipients, maxRecipients, maxRecipients)
                },
                Modifier.weight(1f),
            )
            if (form.addresses.size > 1) {
                HeaderButton(form::removeLastRow, enabled = editable) {
                    AppIcon(AppIcons.Delete, stringResource(R.string.send_remove), p.textDim.c(), Modifier.size(20.dp))
                }
            }
        }

        MSelect(stringResource(R.string.send_priority), priorityNames.map { stringResource(it) }, form.priority, { form.priority = it }, enabled = editable)
        if (form.descriptionOpen) {
            MField(
                form.description, { form.description = it }, label = stringResource(R.string.send_description_label),
                singleLine = false, minLines = 2, enabled = editable, isError = !form.descriptionOk,
            )
        } else {
            RowButton(stringResource(R.string.send_add_description), { form.descriptionOpen = true }, icon = AppIcons.Plus, enabled = editable, modifier = Modifier.padding(top = 4.dp))
        }
        error?.let { Box(Modifier.padding(top = 8.dp)) { ErrorText(it) } }
        MButton(
            stringResource(R.string.send_review),
            onClick = onBuild,
            enabled = synced && form.ok(infos) && editable,
            trailingIcon = AppIcons.ArrowRight,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        )
        ExpandRow(stringResource(R.string.send_advanced), form.advancedOpen, { form.advancedOpen = !form.advancedOpen }, Modifier.padding(top = 12.dp))
        if (form.advancedOpen) {
            MCard(padding = PaddingValues(vertical = 4.dp)) {
                AdvancedItem(
                    stringResource(R.string.send_adv_outputs),
                    if (chosenOutputs == 0) stringResource(R.string.send_adv_outputs_sub)
                    else pluralStringResource(R.plurals.outputs_n_chosen, chosenOutputs, chosenOutputs),
                    onChooseOutputs.takeIf { editable },
                )
                AdvancedItem(stringResource(R.string.send_adv_key_images), stringResource(R.string.send_adv_key_images_sub), onOffline.takeIf { editable })
                AdvancedItem(stringResource(R.string.send_adv_offline), stringResource(R.string.send_adv_offline_sub), onOffline.takeIf { editable }, last = true)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * Address and amount as one field (as Monero GUI's Transfer page): one box, a thin line between
 * the two, further recipients below in the same box. A value that isn't valid turns red.
 */
@Composable
private fun RecipientBox(
    form: SendFormState, infos: List<Int>, parsed: List<Long?>, editable: Boolean,
    onInput: (row: Int, text: String) -> Unit, onScan: (row: Int) -> Unit,
) {
    val p = pal()
    val line = borderColor()
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).fieldBox(focused).onFocusChanged { focused = it.hasFocus }) {
        for (i in form.addresses.indices) {
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(line))
            val info = infos.getOrElse(i) { 0 }
            Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                FieldInput(
                    form.addresses[i], { v -> onInput(i, v) }, Modifier.weight(ADDRESS_WEIGHT), description = stringResource(R.string.send_address),
                    mono = true, singleLine = false, placeholder = stringResource(R.string.send_address), enabled = editable,
                    isError = form.addresses[i].isNotBlank() && info and WalletCodes.ADDRESS_VALID == 0,
                    trailing = {
                        HeaderButton({ onScan(i) }, enabled = editable) { AppIcon(AppIcons.Scan, stringResource(R.string.scan_qr), p.accentText.c(), Modifier.size(22.dp)) }
                    },
                )
                Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 10.dp).background(line))
                FieldInput(
                    if (form.sweepAll) "" else form.amounts[i], { form.amounts[i] = it }, Modifier.weight(1f), description = stringResource(R.string.send_amount),
                    mono = true, placeholder = if (form.sweepAll) stringResource(R.string.send_all) else "0.00",
                    enabled = editable && !form.sweepAll, textAlign = TextAlign.End,
                    isError = !form.sweepAll && form.amounts[i].isNotBlank() && (parsed[i] ?: 0L) <= 0L,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        }
    }
}

/** The address column is this much wider than the amount column. */
private const val ADDRESS_WEIGHT = 1.7f

@Composable
private fun AdvancedItem(title: String, sub: String, onClick: (() -> Unit)?, last: Boolean = false) {
    val p = pal()
    val enabled = onClick != null
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .clickable(enabled = enabled, role = Role.Button) { onClick?.invoke() }
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(title, fontSize = 15.sp, color = p.text.c().copy(alpha = if (enabled) 1f else 0.38f))
            Text(sub, fontSize = 12.sp, color = p.textDim.c().copy(alpha = if (enabled) 1f else 0.6f))
        }
        if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(p.line.c()))
    }
}
