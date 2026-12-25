package com.moneroid.app.wallet

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.node.SyncStatus
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.HeaderButton
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.QrCode
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.wallet.ipc.MultisigStatus
import com.moneroid.wallet.ipc.MultisigTxSummary
import com.moneroid.wallet.ipc.TxProposal
import com.moneroid.wallet.ipc.WalletCodes
import java.io.IOException
import kotlinx.coroutines.launch

/** Longest message shown as a QR code (larger groups' messages are copied instead). */
private const val MAX_QR_CHARS = 1500

/**
 * Advanced › Multisig: the key exchange, then sync info and co-signing. Messages move
 * as text (copy/paste or QR), sync info and transaction sets as files in the CLI's formats.
 * [scan] opens the QR scanner full-screen and hands back what it read.
 */
@Composable
internal fun MultisigTab(session: WalletSession, sync: SyncStatus, prompt: PasswordPrompt, scan: ((String) -> Unit) -> Unit) {
    val p = pal()
    val revision by session.revision.collectAsState()
    var status by remember { mutableStateOf<MultisigStatus?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(revision, reload) { status = runCatching { session.multisigStatus() }.getOrNull() }
    val s = status ?: return
    when {
        !s.enabled -> {
            Text(stringResource(R.string.multisig_off), color = p.textDim.c())
        }
        s.multisig && s.ready -> MultisigReady(session, sync, prompt, s) { reload++ }
        s.multisig || s.canSetup -> MultisigSetup(session, prompt, s, scan) { reload++ }
        else -> Text(stringResource(R.string.multisig_not_new), color = p.textDim.c())
    }
}

// ---- Key exchange

@Composable
private fun MultisigSetup(
    session: WalletSession,
    prompt: PasswordPrompt,
    s: MultisigStatus,
    scan: ((String) -> Unit) -> Unit,
    onRound: () -> Unit,
) {
    val p = pal()
    val errors = coldErrors()
    val first = !s.multisig
    var members by remember { mutableStateOf("3") }
    var threshold by remember { mutableStateOf("2") }
    val total = if (first) members.toIntOrNull() ?: 0 else s.total
    val others = remember { mutableStateListOf<String>() }
    // Messages loaded from files stay out of the text fields (large groups).
    val fromFile = remember { mutableStateListOf<Boolean>() }
    // One field per other member; resized when the group size changes (first round only).
    val wanted = (total - 1).coerceIn(0, 15)
    while (others.size < wanted) { others.add(""); fromFile.add(false) }
    while (others.size > wanted) { others.removeAt(others.lastIndex); fromFile.removeAt(fromFile.lastIndex) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fileErr = stringResource(R.string.multisig_message_file_bad)

    var myMessage by remember { mutableStateOf<String?>(null) }
    var previous by remember { mutableStateOf<String?>(null) }
    var showQr by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showErrors by remember { mutableStateOf(false) }
    val titleMessage = stringResource(R.string.multisig_my_message)
    val titleRound = stringResource(R.string.multisig_continue)

    WarningBox(stringResource(R.string.multisig_setup_warning))
    Text(
        if (first) stringResource(R.string.multisig_round_first)
        else stringResource(R.string.multisig_round_n, s.roundsPassed + 1, s.roundsRequired),
        style = MaterialTheme.typography.titleSmall,
    )

    Step(1, R.string.multisig_my_message, R.string.multisig_my_message_hint) {
        val m = myMessage
        if (m == null) {
            MButton(stringResource(R.string.multisig_show_message), {
                prompt.ask(titleMessage) { pw ->
                    val r = session.multisigKexMessage(pw)
                    val t = r.text
                    if (r.status == WalletCodes.OK && t != null) {
                        val (now, before) = MultisigText.splitKexReply(String(t, Charsets.US_ASCII)); t.fill(0)
                        myMessage = now; previous = before
                    } else if (r.status != WalletCodes.WRONG_PASSWORD) error = errors(r.status, r.error ?: "")
                    r.status
                }
            }, Modifier.fillMaxWidth(), primary = false)
        } else {
            MessageOut(titleMessage, m, MultisigFiles.message(s.roundsPassed + 1), showQr) { showQr = !showQr }
            MButton(stringResource(R.string.wallet_hide), { myMessage = null; previous = null; showQr = false }, Modifier.fillMaxWidth(), primary = false)
        }
        previous?.let { PreviousMessage(it) }
    }

    if (first) {
        Step(2, R.string.multisig_group, R.string.multisig_group_hint) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val digits = KeyboardOptions(keyboardType = KeyboardType.Number)
                MField(threshold, { threshold = it.filter(Char::isDigit).take(2) }, stringResource(R.string.multisig_threshold), Modifier.weight(1f), keyboardOptions = digits)
                MField(members, { members = it.filter(Char::isDigit).take(2) }, stringResource(R.string.multisig_members), Modifier.weight(1f), keyboardOptions = digits)
            }
            val m = threshold.toIntOrNull() ?: 0
            if (total !in 2..16 || m !in 2..total) ErrorText(stringResource(R.string.multisig_group_invalid))
        }
    }

    val loadFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        error = null
        scope.launch {
            val texts = readMessageFiles(context, uris)
            if (texts == null) { error = fileErr; return@launch }
            // Fill the empty fields in order.
            var k = 0
            for (i in others.indices) {
                if (k < texts.size && others[i].isBlank()) { others[i] = texts[k++]; fromFile[i] = true }
            }
        }
    }
    Step(if (first) 3 else 2, R.string.multisig_others, R.string.multisig_others_hint) {
        others.forEachIndexed { i, text ->
            val bad = showErrors && !MultisigText.looksLikeKexMessage(text)
            if (fromFile[i]) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.multisig_other_from_file, i + 1, (text.length + 1023) / 1024),
                        color = if (bad) p.error.c() else p.text.c(), modifier = Modifier.weight(1f),
                    )
                    MButton(stringResource(R.string.multisig_remove), { others[i] = ""; fromFile[i] = false }, primary = false)
                }
                return@forEachIndexed
            }
            MField(
                text, { others[i] = it; error = null }, stringResource(R.string.multisig_other_n, i + 1), mono = true,
                singleLine = false, minLines = 2, maxLines = 4, isError = bad, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                trailing = {
                    HeaderButton({ scan { others[i] = MultisigText.clean(it) } }) {
                        AppIcon(AppIcons.Scan, stringResource(R.string.scan_qr), p.accentText.c(), Modifier.size(22.dp))
                    }
                },
            )
        }
        MButton(stringResource(R.string.multisig_load_files), { loadFiles.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), primary = false)
        MButton(titleRound, {
            showErrors = true
            error = null
            val m = threshold.toIntOrNull() ?: 0
            val cleaned = others.map(MultisigText::clean)
            val groupOk = !first || (total in 2..16 && m in 2..total)
            if (!groupOk || cleaned.isEmpty() || !cleaned.all(MultisigText::looksLikeKexMessage)) return@MButton
            if (cleaned.toSet().size != cleaned.size) { error = errors(WalletCodes.INVALID_INPUT, ""); return@MButton }
            prompt.ask(titleRound) { pw ->
                val r = session.multisigRound(pw, if (first) m else 0, cleaned)
                when (r.status) {
                    WalletCodes.OK -> {
                        val t = r.text
                        previous = myMessage
                        myMessage = t?.takeIf { it.isNotEmpty() }?.let { String(it, Charsets.US_ASCII) }
                        t?.fill(0)
                        showQr = false
                        showErrors = false
                        for (i in others.indices) { others[i] = ""; fromFile[i] = false }
                        onRound()
                    }
                    WalletCodes.WRONG_PASSWORD -> Unit
                    else -> error = errors(r.status, r.error ?: "")
                }
                r.status
            }
        }, Modifier.fillMaxWidth())
        error?.let { ErrorText(it) }
    }
}

/** The message of the round just finished: a member who is slower still needs it. */
@Composable
private fun PreviousMessage(text: String) {
    var open by remember { mutableStateOf(false) }
    MButton(stringResource(if (open) R.string.multisig_hide_previous else R.string.multisig_show_previous), { open = !open }, Modifier.fillMaxWidth(), primary = false)
    if (open) {
        Text(stringResource(R.string.multisig_previous_hint), color = pal().textDim.c(), style = MaterialTheme.typography.bodySmall)
        MessageOut(stringResource(R.string.multisig_previous), text, MultisigFiles.PREVIOUS, qrShown = true)
    }
}

/**
 * One of this member's setup messages: text with Copy and a QR code while short; a file once
 * too long for a QR code (large groups).
 */
@Composable
private fun MessageOut(label: String, text: String, fileName: String, qrShown: Boolean, onToggleQr: (() -> Unit)? = null) {
    val p = pal()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saved by remember(text) { mutableStateOf<Boolean?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch { saved = writeDocument(context, uri, text.toByteArray(Charsets.US_ASCII)) }
    }
    if (text.length <= MAX_QR_CHARS) {
        OutputBox(label, text)
        if (qrShown) QrCode(text, label, Modifier.fillMaxWidth())
        onToggleQr?.let {
            MButton(stringResource(if (qrShown) R.string.multisig_hide_qr else R.string.multisig_show_qr), it, Modifier.fillMaxWidth(), primary = false)
        }
    } else {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(stringResource(R.string.multisig_too_long, (text.length + 1023) / 1024), color = p.textDim.c(), style = MaterialTheme.typography.bodySmall)
        MButton(stringResource(R.string.multisig_save_message), { save.launch(fileName) }, Modifier.fillMaxWidth(), primary = false)
        when (saved) {
            true -> Text(stringResource(R.string.multisig_message_saved), color = p.positive.c())
            false -> ErrorText(stringResource(R.string.cold_error_file))
            null -> Unit
        }
    }
}

/** Setup messages from files: each cleaned, checked and at most [WalletCodes.MAX_MULTISIG_TEXT]; null if any isn't. */
private suspend fun readMessageFiles(context: android.content.Context, uris: List<Uri>): List<String>? =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            uris.map { uri ->
                val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > WalletCodes.MAX_MULTISIG_TEXT) return@withContext null
                    }
                    out.toByteArray()
                } ?: return@withContext null
                val text = MultisigText.clean(String(bytes, Charsets.US_ASCII))
                if (!MultisigText.looksLikeKexMessage(text)) return@withContext null
                text
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

// ---- Ready: sync info, co-signing, sending

@Composable
private fun MultisigReady(session: WalletSession, sync: SyncStatus, prompt: PasswordPrompt, s: MultisigStatus, onChanged: () -> Unit) {
    val p = pal()
    val errors = coldErrors()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wallet by session.open.collectAsState()
    val contacts = wallet?.contacts.orEmpty()
    val connected = sync is SyncStatus.Synced || sync is SyncStatus.Syncing

    Text(stringResource(R.string.multisig_ready, s.threshold, s.total), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.multisig_seed_hint), color = p.textDim.c(), style = MaterialTheme.typography.bodySmall)
    if (s.partialKeyImages) WarningBox(stringResource(R.string.multisig_needs_sync))
    var last by remember { mutableStateOf<String?>(null) }
    val lastTitle = stringResource(R.string.multisig_show_previous)
    val l0 = last
    if (!s.setupMessageKept) {
        // Cleared (automatically once every member's sync info was imported, or by hand).
    } else if (l0 == null) {
        MButton(lastTitle, {
            prompt.ask(lastTitle) { pw ->
                val r = session.multisigKexMessage(pw)
                val t = r.text
                if (r.status == WalletCodes.OK && t != null) {
                    last = MultisigText.splitKexReply(String(t, Charsets.US_ASCII)).second; t.fill(0)
                }
                r.status
            }
        }, Modifier.fillMaxWidth(), primary = false)
    } else {
        Text(stringResource(R.string.multisig_previous_hint), color = p.textDim.c(), style = MaterialTheme.typography.bodySmall)
        MessageOut(stringResource(R.string.multisig_previous), l0, MultisigFiles.PREVIOUS, qrShown = true)
        MButton(stringResource(R.string.wallet_hide), { last = null }, Modifier.fillMaxWidth(), primary = false)
    }
    if (s.setupMessageKept) {
        MButton(stringResource(R.string.multisig_clear_previous), {
            scope.launch {
                runCatching { session.clearMultisigKexMessage() }
                last = null
                onChanged()
            }
        }, Modifier.fillMaxWidth(), primary = false)
    }

    // 1. Sync info
    var syncMsg by remember { mutableStateOf<String?>(null) }
    var syncErr by remember { mutableStateOf<String?>(null) }
    val exported = stringResource(R.string.multisig_info_saved)
    val exportInfo = rememberExport(MultisigFiles.INFO) { sink ->
        syncMsg = null; syncErr = null
        val r = guard { session.exportMultisigInfo(sink) }
        if (r.status == WalletCodes.OK) syncMsg = exported else syncErr = errors(r.status, r.error)
        r.status
    }
    val importedPlural = remember { mutableStateOf<Long?>(null) }
    val importInfo = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        syncMsg = null; syncErr = null; importedPlural.value = null
        scope.launch {
            val opens = uris.map { uri -> { context.contentResolver.openInputStream(uri) ?: throw IOException("open") } }
            val r = guard { session.importMultisigInfo(opens) }
            if (r.status == WalletCodes.OK) { importedPlural.value = r.a; onChanged() } else syncErr = errors(r.status, r.error)
        }
    }
    Step(1, R.string.multisig_sync, R.string.multisig_sync_hint) {
        MButton(stringResource(R.string.multisig_export_info), exportInfo, Modifier.fillMaxWidth(), primary = false)
        MButton(stringResource(R.string.multisig_import_info), { importInfo.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), primary = false)
        syncMsg?.let { Text(it, color = p.positive.c()) }
        importedPlural.value?.let {
            Text(pluralStringResource(R.plurals.multisig_info_imported, it.toQuantity(), it), color = p.positive.c())
        }
        syncErr?.let { ErrorText(it) }
    }

    // 2. Create
    Step(2, R.string.multisig_create, R.string.multisig_create_hint) {}

    // 3. Sign or send a transaction from another member
    var loaded by remember { mutableStateOf<MultisigTxSummary?>(null) }
    var review by remember { mutableStateOf<TxProposal?>(null) }
    var txErr by remember { mutableStateOf<String?>(null) }
    var savedPartly by remember { mutableStateOf(false) }
    var savedFull by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf<List<String>?>(null) }
    var signedFile by remember { mutableStateOf<ByteArray?>(null) }
    val signTitle = stringResource(R.string.multisig_sign)
    val sendTitle = stringResource(R.string.send_password_title)
    val sendFailed = stringResource(R.string.send_failed)
    val maybeSent = stringResource(R.string.send_maybe_sent)
    val msgFile = stringResource(R.string.cold_error_file)

    fun discard() {
        loaded = null; review = null; signedFile = null; savedFull = false
        scope.launch { runCatching { session.discardMultisigTx() }; runCatching { session.discardTx() } }
    }
    suspend fun toReview() {
        val r = try { session.multisigTxToProposal() } catch (e: WalletError) { txErr = errors(e.code, ""); return }
        if (r.status == WalletCodes.OK) { review = r.proposal; loaded = null; signedFile = null; savedFull = false } else txErr = errors(r.status, r.error)
    }
    val load = rememberImport { open ->
        txErr = null; sent = null; savedPartly = false; savedFull = false
        val r = try { session.loadMultisigTx(open) } catch (e: WalletError) { null.also { txErr = errors(e.code, "") } } ?: return@rememberImport
        if (r.status == WalletCodes.OK) loaded = r else txErr = errors(r.status, r.summary.error)
    }
    // Password first, then save-as (as offline signing): a cancelled picker keeps the file.
    val saveSigned = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        val bytes = signedFile
        if (uri == null || bytes == null) return@rememberLauncherForActivityResult
        scope.launch {
            if (!writeDocument(context, uri, bytes)) { txErr = msgFile; return@launch }
            signedFile = null
            // A fully signed set stays loaded: it can still be sent from here.
            val complete = loaded?.let { it.signers >= it.threshold } == true
            if (complete) savedFull = true else { savedPartly = true; discard() }
        }
    }
    Step(3, R.string.multisig_cosign, R.string.multisig_cosign_hint) {
        val l = loaded
        val rv = review
        when {
            rv != null -> Review(
                rv, matches = true, contacts = contacts,
                onCancel = { discard() },
                onSend = {
                    prompt.ask(sendTitle) { pw ->
                        val r = session.commitTx(pw, "")
                        when {
                            r.status == WalletCodes.OK -> { sent = rv.txs.map { it.txid }; review = null }
                            r.status != WalletCodes.WRONG_PASSWORD -> { txErr = if (r.maybeSent) maybeSent else sendFailed.format(errors(r.status, "")); review = null }
                        }
                        r.status
                    }
                },
            )
            l == null -> MButton(stringResource(R.string.multisig_choose_tx), load, Modifier.fillMaxWidth(), primary = false)
            else -> {
                UnsignedSummaryView(l.summary)
                Text(stringResource(R.string.multisig_signatures, l.signers, l.threshold), style = MaterialTheme.typography.titleSmall)
                when {
                    l.signers >= l.threshold -> {
                        // Fully signed: send from here (Review + password, as any send), or save the
                        // file so another member sends it.
                        if (!connected) WarningBox(stringResource(R.string.cold_online_needs_node))
                        MButton(stringResource(R.string.multisig_review_send), { scope.launch { toReview() } }, Modifier.fillMaxWidth(), enabled = connected)
                        if (signedFile != null) {
                            MButton(stringResource(R.string.multisig_save_signed), { saveSigned.launch(MultisigFiles.TX) }, Modifier.fillMaxWidth(), primary = false)
                        }
                        if (savedFull) Text(stringResource(R.string.multisig_saved_full), color = p.positive.c())
                    }
                    signedFile != null ->
                        MButton(stringResource(R.string.multisig_save_signed), { saveSigned.launch(MultisigFiles.TX) }, Modifier.fillMaxWidth())
                    l.signedByMe -> Text(stringResource(R.string.multisig_already_signed), color = p.textDim.c())
                    else -> MButton(signTitle, {
                        txErr = null
                        prompt.ask(signTitle) { pw ->
                            val buf = ColdBuffer()
                            val r = session.signMultisigTx(pw) { buf }
                            when {
                                // Fully signed now: offer both sending and saving the file.
                                r.status == WalletCodes.OK && r.txids.isNotEmpty() -> {
                                    signedFile = buf.toByteArray()
                                    loaded = MultisigTxSummary().apply { status = l.status; signers = r.a.toInt(); threshold = l.threshold; signedByMe = true; summary = l.summary }
                                }
                                r.status == WalletCodes.OK -> { signedFile = buf.toByteArray(); saveSigned.launch(MultisigFiles.TX) }
                                r.status != WalletCodes.WRONG_PASSWORD -> { txErr = errors(r.status, r.error); discard() }
                            }
                            r.status
                        }
                    }, Modifier.fillMaxWidth())
                }
                MButton(stringResource(R.string.cancel), { discard() }, Modifier.fillMaxWidth(), primary = false)
            }
        }
        if (savedPartly) Text(stringResource(R.string.multisig_saved_partly), color = p.positive.c())
        sent?.let { ids ->
            Text(stringResource(R.string.cold_submitted), color = p.positive.c(), style = MaterialTheme.typography.titleMedium)
            ids.forEach { Text(it, fontFamily = RobotoMono, fontSize = 12.sp, color = p.textDim.c()) }
        }
        txErr?.let { ErrorText(it) }
    }
}

/** Suggested file names: the CLI's where it has one. */
internal object MultisigFiles {
    const val INFO = "moneroid_multisig_info"
    const val TX = "multisig_monero_tx"
    const val PREVIOUS = "moneroid_multisig_setup_previous.txt"
    fun message(round: Int) = "moneroid_multisig_setup_round$round.txt"
}
