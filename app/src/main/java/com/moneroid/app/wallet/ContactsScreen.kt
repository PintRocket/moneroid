package com.moneroid.app.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.CardShape
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.HeaderButton
import com.moneroid.app.ui.Hint
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.MDialog
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.QrScanner
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.TitleRow
import com.moneroid.app.ui.TonalButton
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.Format
import com.moneroid.wallet.ipc.WalletCodes
import com.moneroid.wallet.ipc.WalletContact
import kotlinx.coroutines.launch

/** The contact's name for [address], if any (Send review, transaction details). */
internal fun List<WalletContact>.nameFor(address: String): String? =
    firstOrNull { it.address == address && it.name.isNotBlank() }?.name

/**
 * Contacts (docs/UI.md): the wallet's address book, so they travel with the wallet file and
 * show up in Monero GUI and CLI too. Tap a contact to send to it ([onPick]); long-press to
 * change or delete it.
 */
@Composable
fun ContactsScreen(session: WalletSession, onPick: (WalletContact) -> Unit, onBack: () -> Unit) {
    val p = pal()
    val wallet by session.open.collectAsState()
    val contacts = wallet?.contacts.orEmpty()
    var editing by remember { mutableStateOf<WalletContact?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }

    editing?.let { c ->
        Column(Modifier.fillMaxSize()) {
            TitleRow(stringResource(R.string.contacts_edit_title), { editing = null })
            ContactEditor(session, c, onDone = { editing = null }, Modifier.padding(horizontal = 16.dp))
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        TitleRow(stringResource(R.string.contacts), onBack) {
            TonalButton(
                stringResource(R.string.contacts_add), { adding = !adding }, icon = AppIcons.Plus,
                enabled = contacts.size < MAX_CONTACTS,
            )
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (adding) {
                // The add form opens inline, in a card above the list.
                ContactEditor(
                    session, null, onDone = { adding = false },
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp).background(p.surface.c(), CardShape).padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
            when {
                contacts.isEmpty() -> Text(stringResource(R.string.contacts_empty), fontSize = 14.sp, color = p.textDim.c(), modifier = Modifier.padding(20.dp))
                else -> {
                    if (contacts.size > 8) {
                        MField(filter, { filter = it }, label = null, placeholder = stringResource(R.string.search), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                    val q = filter.trim()
                    val shown = contacts
                        .filter { q.isEmpty() || it.name.contains(q, ignoreCase = true) || it.address.startsWith(q) }
                        .sortedWith(compareBy({ it.name.isBlank() }, { it.name.lowercase() }))
                    for (c in shown) ContactRow(c, onPick = { onPick(c) }, onEdit = { editing = c })
                }
            }
            Hint(stringResource(R.string.contacts_hint), Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        }
    }
}

@Composable
private fun ContactRow(c: WalletContact, onPick: () -> Unit, onEdit: () -> Unit) {
    val p = pal()
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onPick)
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Avatar: the name's first letter.
            Box(Modifier.size(40.dp).background(p.selected.c(), CircleShape), contentAlignment = Alignment.Center) {
                Text(c.name.trim().take(1).uppercase().ifEmpty { "?" }, color = p.onSelected.c(), fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    c.name.ifBlank { stringResource(R.string.contacts_no_name) }, fontSize = 15.sp,
                    color = (if (c.name.isBlank()) p.textDim else p.text).c(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(Format.shortAddress(c.address), fontFamily = RobotoMono, color = p.textDim.c(), fontSize = 13.sp)
            }
            HeaderButton(onEdit) { AppIcon(AppIcons.Edit, stringResource(R.string.contacts_edit_title), p.textDim.c(), Modifier.size(20.dp)) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.line.c()))
    }
}

/** Add ([existing] null) or change/delete one contact. Address by typing, pasting or scanning. */
@Composable
private fun ContactEditor(session: WalletSession, existing: WalletContact?, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val p = pal()
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var address by rememberSaveable { mutableStateOf(existing?.address ?: "") }
    var info by remember { mutableIntStateOf(0) }
    var scanning by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(address) {
        info = if (address.isBlank()) 0 else runCatching { session.addressInfo(address) }.getOrDefault(0)
    }
    fun applyInput(text: String) {
        val v = text.trim()
        address = v
        if (!v.startsWith("monero:", ignoreCase = true)) return
        scope.launch {
            val req = runCatching { session.parseUri(v) }.getOrNull() ?: return@launch
            address = req.address
            if (name.isBlank()) name = req.recipientName.take(64)
        }
    }
    fun run(call: suspend () -> Int) {
        busy = true
        scope.launch {
            val st = try { call() } catch (e: WalletError) { e.code }
            busy = false
            if (st == WalletCodes.OK) onDone() else error = st
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (scanning) {
            QrScanner(onResult = { scanning = false; applyInput(it) }, onCancel = { scanning = false })
            return@Column
        }
        val nameOk = name.toByteArray(Charsets.UTF_8).size <= WalletCodes.MAX_LABEL_BYTES
        MField(name, { name = it.replace('\n', ' ') }, label = stringResource(R.string.contacts_name), isError = !nameOk)
        val valid = info and WalletCodes.ADDRESS_VALID != 0
        MField(
            address, { applyInput(it) }, label = stringResource(R.string.send_address), mono = true, singleLine = false,
            isError = address.isNotBlank() && !valid,
            trailing = { HeaderButton({ scanning = true }) { AppIcon(AppIcons.Scan, stringResource(R.string.scan_qr), p.accentText.c(), Modifier.size(22.dp)) } },
        )
        if (address.isNotBlank() && !valid) ErrorText(stringResource(R.string.send_address_invalid))
        if (info and WalletCodes.ADDRESS_INTEGRATED != 0) Hint(stringResource(R.string.contacts_integrated))
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (existing != null) TonalButton(stringResource(R.string.contacts_delete), { confirmDelete = true }, minHeight = 44, color = p.error.c())
            Spacer(Modifier.weight(1f))
            MButton(
                stringResource(R.string.save),
                onClick = {
                    val n = name.trim()
                    run { if (existing == null) session.addContact(address, n) else session.setContact(existing, address, n) }
                },
                enabled = valid && nameOk, minHeight = 44,
            )
        }
        error?.let {
            ErrorText(
                if (it == WalletCodes.INVALID_INPUT && existing != null) stringResource(R.string.contacts_changed)
                else stringResource(R.string.wallet_error, it),
            )
        }
    }
    if (confirmDelete && existing != null) {
        MDialog(
            stringResource(R.string.contacts_delete_title), stringResource(R.string.contacts_delete), danger = true,
            onDismiss = { confirmDelete = false }, onConfirm = { confirmDelete = false; run { session.deleteContact(existing) } },
        ) { Text(existing.name.ifBlank { Format.shortAddress(existing.address) }, fontSize = 16.sp) }
    }
    if (busy) LoadingDialog(stringResource(R.string.saving))
}

/** Matches the wallet process's limit (wallet_session.h kMaxContacts). */
private const val MAX_CONTACTS = 1000
