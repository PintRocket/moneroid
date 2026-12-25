package com.moneroid.app.wallet

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.node.SyncStatus
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.QrScanner
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.TitleRow
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.Format
import com.moneroid.core.wallet.SendRules
import com.moneroid.wallet.ipc.TxProposal
import com.moneroid.wallet.ipc.WalletCodes
import kotlinx.coroutines.launch

private sealed interface Stage {
    data object Form : Stage
    data object Building : Stage
    /** [priority] and [chosenOutputs]: what the proposal was built with. */
    data class Review(val proposal: TxProposal, val matches: Boolean, val priority: Int, val chosenOutputs: Int) : Stage
    data class Done(val result: WalletSession.CommitResult, val proposal: TxProposal) : Stage
    /** View-only wallet: the unsigned file was saved. */
    data object Saved : Stage
}

internal val stringListSaver = listSaver<SnapshotStateList<String>, String>({ it.toList() }, { it.toMutableStateList() })

private fun List<String>.toMutableStateList() = mutableStateListOf<String>().also { it.addAll(this) }

/**
 * Send (docs/UI.md "Send" and "Send rules"): form → Review → password → sent, or a file for
 * signing elsewhere (view-only, multisig). Building and sending reach the tapped node.
 */
@Composable
fun SendScreen(
    account: Int,
    session: WalletSession,
    sync: SyncStatus,
    initialAddress: String? = null,
    fromLabel: String = "",
    node: String = "",
    onOffline: (() -> Unit)? = null,
    onBack: () -> Unit,
) {
    val p = pal()
    val scope = rememberCoroutineScope()
    val form = rememberSaveable(saver = SendFormState.Saver) { SendFormState(initialAddress ?: "") }
    val addresses = form.addresses
    var maxRecipients by remember { mutableIntStateOf(1) }
    var infos by remember { mutableStateOf(listOf<Int>()) }
    var stage by remember { mutableStateOf<Stage>(Stage.Form) }
    var error by remember { mutableStateOf<String?>(null) }
    var scanning by rememberSaveable { mutableStateOf<Int?>(null) }
    var pickingContact by rememberSaveable { mutableStateOf(false) }
    // Coin control: output public keys this send may spend; empty = wallet2 picks. Per account.
    val inputs = rememberSaveable(account, saver = stringListSaver) { mutableStateListOf<String>() }
    var choosingOutputs by rememberSaveable { mutableStateOf(false) }
    val wallet by session.open.collectAsState()
    val contacts = wallet?.contacts.orEmpty()
    val context = LocalContext.current
    var viewOnly by remember { mutableStateOf(false) }
    val prompt = rememberPasswordPrompt(session)
    val saveTitle = stringResource(R.string.cold_save_unsigned)
    val sendTitle = stringResource(R.string.send_password_title)
    val msgFile = stringResource(R.string.cold_error_file)
    val msgWalletError = stringResource(R.string.wallet_error)
    // Multisig: the proposal is only partly signed; it goes to a file for the others.
    var multisig by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        multisig = runCatching { session.multisigStatus()?.multisig }.getOrNull() == true
        viewOnly = multisig || runCatching { session.details()?.watchOnly }.getOrNull() == true
    }
    val fileName = if (multisig) MultisigFiles.TX else ColdFiles.UNSIGNED_TX
    // View-only: the proposal goes to a file for the offline phone instead of the node.
    // Password first, then save-as: a cancelled picker keeps the file for another try.
    var unsignedFile by remember { mutableStateOf<ByteArray?>(null) }
    val saveUnsigned = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = unsignedFile
        if (uri == null || bytes == null) return@rememberLauncherForActivityResult
        scope.launch {
            if (writeDocument(context, uri, bytes)) { unsignedFile = null; stage = Stage.Saved } else error = msgFile
        }
    }
    val saveForSigning = {
        error = null
        if (unsignedFile != null) saveUnsigned.launch(fileName)
        else prompt.ask(saveTitle) { pw ->
            val buf = ColdBuffer()
            val st = session.exportUnsignedTx(pw) { buf }
            if (st == WalletCodes.OK) { unsignedFile = buf.toByteArray(); saveUnsigned.launch(fileName) }
            else if (st != WalletCodes.WRONG_PASSWORD) error = if (st == WalletCodes.IO_ERROR) msgFile else msgWalletError.format(st)
            st
        }
    }

    LaunchedEffect(Unit) { maxRecipients = runCatching { session.maxRecipients() }.getOrDefault(1).coerceAtLeast(1) }
    LaunchedEffect(addresses.toList()) {
        infos = addresses.map { a -> if (a.isBlank()) 0 else runCatching { session.addressInfo(a.trim()) }.getOrDefault(0) }
    }
    // An unsent proposal never outlives this screen. Queued behind a createTx still
    // running, so a proposal that lands after leaving is dropped too.
    DisposableEffect(Unit) { onDispose { session.discardTxLater() } }

    val synced = sync is SyncStatus.Synced
    val msgNotEnough = stringResource(R.string.send_not_enough)
    val msgNotUnlocked = stringResource(R.string.send_not_unlocked)
    val msgNotPossible = stringResource(R.string.send_not_possible)
    val msgNetwork = stringResource(R.string.send_network)
    val msgRejected = stringResource(R.string.send_rejected)
    val msgMaybeSent = stringResource(R.string.send_maybe_sent)
    val msgMultisigSync = stringResource(R.string.multisig_error_sync)
    val msgMultisigOff = stringResource(R.string.multisig_error_disabled)
    val msgOutputsGone = stringResource(R.string.send_outputs_gone)
    fun message(status: Int, available: Long = 0, needed: Long = 0): String = when (status) {
        WalletCodes.NOT_ENOUGH_MONEY -> msgNotEnough.format(Format.xmrFull(available), Format.xmrFull(needed))
        WalletCodes.NOT_ENOUGH_UNLOCKED -> msgNotUnlocked.format(Format.xmrFull(available), Format.xmrFull(needed))
        WalletCodes.TX_NOT_POSSIBLE -> msgNotPossible
        WalletCodes.NETWORK -> msgNetwork
        WalletCodes.TX_REJECTED -> msgRejected
        WalletCodes.MULTISIG_SYNC_NEEDED -> msgMultisigSync
        WalletCodes.MULTISIG_DISABLED -> msgMultisigOff
        // The form is checked first, so with chosen outputs this means one is spent or frozen now.
        WalletCodes.INVALID_INPUT -> if (inputs.isNotEmpty()) msgOutputsGone else msgWalletError.format(status)
        else -> msgWalletError.format(status)
    }

    /** Typed, pasted or scanned text: an address, or a monero: link filling the row. */
    fun applyInput(i: Int, text: String) {
        val v = text.trim()
        if (i !in addresses.indices) return
        addresses[i] = v
        if (!v.startsWith("monero:", ignoreCase = true)) return
        scope.launch {
            val req = runCatching { session.parseUri(v) }.getOrNull() ?: return@launch
            if (i !in addresses.indices) return@launch
            addresses[i] = req.address
            if (req.amount > 0 && !form.sweepAll) form.amounts[i] = Format.xmrFull(req.amount)
            if (req.description.isNotBlank() && form.description.isBlank()) {
                form.description = req.description
                form.descriptionOpen = true
            }
        }
    }

    fun build() {
        // Read once: Review must describe this request, whatever the form holds by then.
        val dests = form.dests()
        val sweepAll = form.sweepAll
        val priority = form.priority
        val chosen = inputs.toList()
        stage = Stage.Building
        error = null
        scope.launch {
            val prop = try { session.createTx(account, dests, sweepAll, priority, chosen) } catch (e: WalletError) { null }
            if (prop == null || prop.status != WalletCodes.OK) {
                error = prop?.let { message(it.status, it.available, it.needed) } ?: message(WalletCodes.INTERNAL)
                stage = Stage.Form
                return@launch
            }
            val proposed = prop.txs.flatMap { t -> t.destinationAddresses.indices.map { SendRules.Dest(t.destinationAddresses[it], t.destinationAmounts[it]) } }
            stage = Stage.Review(prop, SendRules.proposalMatches(dests, proposed, sweepAll), priority, chosen.size)
        }
    }

    /** The wallet password is asked every time before sending. */
    fun send(proposal: TxProposal) = prompt.ask(sendTitle) { pw ->
        val r = try { session.commitTx(pw, form.description.trim()) } catch (e: WalletError) { WalletSession.CommitResult(e.code, 0) }
        if (r.status != WalletCodes.WRONG_PASSWORD) {
            if (r.sent > 0) inputs.clear() // spent now
            stage = Stage.Done(r, proposal)
        }
        r.status
    }

    val scroll = rememberScrollState()
    if (choosingOutputs && stage == Stage.Form) {
        // Outside the scrolling column: it has its own lazy list.
        OutputsScreen(session, account, inputs.toList(), onDone = { chosen ->
            inputs.clear()
            inputs.addAll(chosen)
            choosingOutputs = false
        }, onBack = { choosingOutputs = false })
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
        if (pickingContact && stage == Stage.Form) {
            ContactsScreen(session, onPick = { c ->
                pickingContact = false
                // The first empty row, else the last one.
                val row = addresses.indexOfFirst { it.isBlank() }.takeIf { it >= 0 } ?: addresses.lastIndex
                applyInput(row, c.address)
            }, onBack = { pickingContact = false })
            return@Column
        }
        val scanRow = scanning
        if (scanRow != null && stage == Stage.Form) {
            TitleRow(stringResource(R.string.scan_qr), onBack = { scanning = null })
            QrScanner(onResult = { scanning = null; applyInput(scanRow, it) }, onCancel = { scanning = null })
            return@Column
        }
        when (val st = stage) {
            Stage.Form, Stage.Building -> SendForm(
                form, infos, maxRecipients, synced, building = st == Stage.Building, error = error, chosenOutputs = inputs.size,
                onInput = ::applyInput,
                onPickContact = { pickingContact = true },
                onScan = { scanning = it },
                onBuild = ::build,
                onChooseOutputs = { choosingOutputs = true },
                onOffline = onOffline,
                onBack = onBack,
            )

            is Stage.Review -> {
                Review(
                    st.proposal, st.matches, contacts,
                    onCancel = { stage = Stage.Form; scope.launch { runCatching { session.discardTx() } } },
                    onSend = { if (viewOnly) saveForSigning() else send(st.proposal) },
                    viewOnly = viewOnly,
                    multisig = multisig,
                    from = fromLabel,
                    priority = st.priority,
                    node = node,
                    outputs = if (st.chosenOutputs == 0) "" else pluralStringResource(R.plurals.outputs_n_chosen, st.chosenOutputs, st.chosenOutputs),
                )
                error?.let { Box(Modifier.padding(horizontal = 16.dp)) { ErrorText(it) } }
            }

            Stage.Saved -> {
                TitleRow(stringResource(R.string.send), onBack)
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.cold_unsigned_saved), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = p.positive.c())
                    Text(stringResource(if (multisig) R.string.multisig_unsigned_saved_hint else R.string.cold_unsigned_saved_hint), color = p.textDim.c())
                    MButton(stringResource(R.string.done), onClick = onBack, modifier = Modifier.fillMaxWidth())
                }
            }

            is Stage.Done -> {
                val n = st.proposal.txs.size
                TitleRow(stringResource(R.string.send), onBack)
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when {
                        st.result.status == WalletCodes.OK -> {
                            Text(pluralStringResource(R.plurals.send_sent, n, n), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = p.positive.c())
                            for (t in st.proposal.txs) Text(t.txid, fontFamily = RobotoMono, fontSize = 12.sp, color = p.textDim.c())
                        }
                        st.result.sent > 0 -> ErrorText(
                            pluralStringResource(
                                R.plurals.send_partial, n, st.result.sent, n,
                                if (st.result.maybeSent) msgMaybeSent else message(st.result.status),
                            ),
                        )
                        st.result.maybeSent -> ErrorText(msgMaybeSent)
                        else -> ErrorText(stringResource(R.string.send_failed, message(st.result.status)))
                    }
                    MButton(stringResource(R.string.done), onClick = onBack, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
    PasswordPromptDialog(prompt)
    if (stage == Stage.Building) LoadingDialog(stringResource(R.string.send_preparing))
}
