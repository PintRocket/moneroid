package com.moneroid.app.wallet

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.node.SyncStatus
import com.moneroid.app.ui.CardShape
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.Format
import com.moneroid.wallet.ipc.ColdResult
import com.moneroid.wallet.ipc.TxProposal
import com.moneroid.wallet.ipc.UnsignedTxSummary
import com.moneroid.wallet.ipc.WalletCodes
import java.io.IOException
import kotlinx.coroutines.launch

/**
 * Advanced › Offline: the online phone holds a view-only wallet, the offline phone
 * the full one. Files move between them by hand, in the
 * formats Monero GUI/CLI use.
 */
@Composable
internal fun OfflineTab(session: WalletSession, sync: SyncStatus, prompt: PasswordPrompt) {
    var watchOnly by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { watchOnly = runCatching { session.details()?.watchOnly }.getOrNull() }
    when (watchOnly) {
        true -> OnlineSide(session, sync, prompt)
        false -> OfflineSide(session, sync, prompt)
        null -> Unit
    }
}

@Composable
internal fun Step(number: Int, title: Int, hint: Int, content: @Composable () -> Unit) {
    val p = pal()
    Column(
        Modifier.fillMaxWidth().background(p.surface.c(), CardShape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("$number. " + stringResource(title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(hint), color = p.textDim.c(), style = MaterialTheme.typography.bodySmall)
        content()
    }
}

@Composable
internal fun coldErrors(): (Int, String) -> String {
    val file = stringResource(R.string.cold_error_file)
    val rejected = stringResource(R.string.cold_error_rejected)
    val tooLarge = stringResource(R.string.cold_error_too_large)
    val trusted = stringResource(R.string.cold_error_trusted)
    val network = stringResource(R.string.proof_error_network)
    val type = stringResource(R.string.cold_error_type)
    val msDisabled = stringResource(R.string.multisig_error_disabled)
    val msSync = stringResource(R.string.multisig_error_sync)
    val invalid = stringResource(R.string.multisig_error_invalid)
    val other = stringResource(R.string.wallet_error)
    return { st, detail ->
        when (st) {
            WalletCodes.IO_ERROR -> file
            WalletCodes.FILE_REJECTED -> rejected.format(detail)
            WalletCodes.TOO_LARGE -> tooLarge
            WalletCodes.NEEDS_TRUSTED -> trusted
            WalletCodes.NETWORK -> network
            WalletCodes.WRONG_WALLET_TYPE -> type
            WalletCodes.MULTISIG_DISABLED -> msDisabled
            WalletCodes.MULTISIG_SYNC_NEEDED -> msSync
            WalletCodes.INVALID_INPUT -> invalid
            else -> other.format(st)
        }
    }
}

/** A save-as picker that runs [write] into the chosen document and deletes it again on failure. */
@Composable
internal fun rememberExport(name: String, write: suspend (sink: () -> java.io.OutputStream) -> Int): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val st = write { context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("open") }
            if (st != WalletCodes.OK) deleteDocument(context, uri)
        }.invokeOnCompletion { busy = false }
    }
    if (busy) LoadingDialog(stringResource(R.string.saving))
    return { launcher.launch(name) }
}

@Composable
internal fun rememberImport(read: suspend (open: () -> java.io.InputStream) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch { read { context.contentResolver.openInputStream(uri) ?: throw IOException("open") } }.invokeOnCompletion { busy = false }
    }
    if (busy) LoadingDialog(stringResource(R.string.loading))
    return { launcher.launch(arrayOf("*/*")) }
}

internal suspend fun guard(call: suspend () -> ColdResult): ColdResult = try {
    call()
} catch (e: WalletError) {
    ColdResult().apply { status = e.code; txids = emptyArray(); error = "" }
}

// ---- Online phone: view-only wallet

@Composable
private fun OnlineSide(session: WalletSession, sync: SyncStatus, prompt: PasswordPrompt) {
    val p = pal()
    val errors = coldErrors()
    val wallet by session.open.collectAsState()
    val contacts = wallet?.contacts.orEmpty()
    val connected = sync is SyncStatus.Synced || sync is SyncStatus.Syncing
    var outputsCount by remember { mutableStateOf<Long?>(null) }
    var outputsErr by remember { mutableStateOf<String?>(null) }
    var kiMsg by remember { mutableStateOf<String?>(null) }
    var kiErr by remember { mutableStateOf<String?>(null) }
    var signed by remember { mutableStateOf<TxProposal?>(null) }
    var submitErr by remember { mutableStateOf<String?>(null) }
    var submitted by remember { mutableStateOf<List<String>?>(null) }
    val scope = rememberCoroutineScope()

    val importedKi = stringResource(R.string.cold_key_images_imported)
    val sendFailed = stringResource(R.string.send_failed)
    val maybeSent = stringResource(R.string.send_maybe_sent)
    val sendTitle = stringResource(R.string.send_password_title)

    Text(stringResource(R.string.cold_online_intro), color = p.textDim.c())
    if (!connected) WarningBox(stringResource(R.string.cold_online_needs_node))

    val exportOutputs = rememberExport(ColdFiles.OUTPUTS) { sink ->
        outputsCount = null; outputsErr = null
        val r = guard { session.exportOutputs(sink) }
        if (r.status == WalletCodes.OK) outputsCount = r.a else outputsErr = errors(r.status, r.error)
        r.status
    }
    Step(1, R.string.cold_export_outputs, R.string.cold_export_outputs_hint) {
        MButton(stringResource(R.string.cold_export_outputs), exportOutputs, Modifier.fillMaxWidth(), primary = false)
        outputsCount?.let { Text(pluralStringResource(R.plurals.cold_outputs_saved, it.toQuantity(), it), color = p.positive.c()) }
        outputsErr?.let { ErrorText(it) }
    }

    val importKi = rememberImport { open ->
        kiMsg = null; kiErr = null
        val r = guard { session.importKeyImages(open) }
        if (r.status == WalletCodes.OK) kiMsg = importedKi.format(Format.xmrFull(r.b), Format.xmrFull(r.c)) else kiErr = errors(r.status, r.error)
    }
    Step(2, R.string.cold_import_key_images, R.string.cold_import_key_images_hint) {
        MButton(stringResource(R.string.cold_import_key_images), importKi, Modifier.fillMaxWidth(), primary = false, enabled = connected)
        kiMsg?.let { Text(it, color = p.positive.c()) }
        kiErr?.let { ErrorText(it) }
    }

    Step(3, R.string.cold_create_unsigned, R.string.cold_create_unsigned_hint) {}

    val loadSigned = rememberImport { open ->
        submitErr = null; submitted = null
        val r = try { session.loadSignedTx(open) } catch (e: WalletError) { null.also { submitErr = errors(e.code, "") } } ?: return@rememberImport
        if (r.status == WalletCodes.OK) signed = r.proposal else submitErr = errors(r.status, r.error)
    }
    Step(4, R.string.cold_submit_signed, R.string.cold_submit_signed_hint) {
        val s = signed
        if (s == null) {
            MButton(stringResource(R.string.cold_choose_signed), loadSigned, Modifier.fillMaxWidth(), primary = false, enabled = connected)
        } else {
            Review(
                s, matches = true, contacts = contacts,
                onCancel = { signed = null; scope.launch { runCatching { session.discardTx() } } },
                onSend = {
                    prompt.ask(sendTitle) { pw ->
                        val r = session.commitTx(pw, "")
                        when {
                            r.status == WalletCodes.OK -> { submitted = s.txs.map { it.txid }; signed = null }
                            r.status != WalletCodes.WRONG_PASSWORD -> { submitErr = if (r.maybeSent) maybeSent else sendFailed.format(errors(r.status, "")); signed = null }
                        }
                        r.status
                    }
                },
            )
        }
        submitted?.let { ids ->
            Text(stringResource(R.string.cold_submitted), color = p.positive.c(), style = MaterialTheme.typography.titleMedium)
            ids.forEach { Text(it, fontFamily = RobotoMono, fontSize = 12.sp, color = p.textDim.c()) }
        }
        submitErr?.let { ErrorText(it) }
    }
}

// ---- Offline phone: full wallet

@Composable
private fun OfflineSide(session: WalletSession, sync: SyncStatus, prompt: PasswordPrompt) {
    val p = pal()
    val errors = coldErrors()
    val scope = rememberCoroutineScope()
    var outputsCount by remember { mutableStateOf<Long?>(null) }
    var outputsErr by remember { mutableStateOf<String?>(null) }
    var kiCount by remember { mutableStateOf<Long?>(null) }
    var kiErr by remember { mutableStateOf<String?>(null) }
    var summary by remember { mutableStateOf<UnsignedTxSummary?>(null) }
    var signErr by remember { mutableStateOf<String?>(null) }
    var signedIds by remember { mutableStateOf<List<String>?>(null) }

    val signTitle = stringResource(R.string.cold_sign)

    Text(stringResource(R.string.cold_offline_intro), color = p.textDim.c())
    // A hint when this wallet is online now.
    if (sync is SyncStatus.Synced || sync is SyncStatus.Syncing) WarningBox(stringResource(R.string.cold_offline_connected))

    val importOutputs = rememberImport { open ->
        outputsCount = null; outputsErr = null
        val r = guard { session.importOutputs(open) }
        if (r.status == WalletCodes.OK) outputsCount = r.a else outputsErr = errors(r.status, r.error)
    }
    Step(1, R.string.cold_import_outputs, R.string.cold_import_outputs_hint) {
        MButton(stringResource(R.string.cold_import_outputs), importOutputs, Modifier.fillMaxWidth(), primary = false)
        outputsCount?.let { Text(pluralStringResource(R.plurals.cold_outputs_imported, it.toQuantity(), it), color = p.positive.c()) }
        outputsErr?.let { ErrorText(it) }
    }

    val exportKi = rememberExport(ColdFiles.KEY_IMAGES) { sink ->
        kiCount = null; kiErr = null
        val r = guard { session.exportKeyImages(sink) }
        if (r.status == WalletCodes.OK) kiCount = r.a else kiErr = errors(r.status, r.error)
        r.status
    }
    Step(2, R.string.cold_export_key_images, R.string.cold_export_key_images_hint) {
        MButton(stringResource(R.string.cold_export_key_images), exportKi, Modifier.fillMaxWidth(), primary = false)
        kiCount?.let { Text(pluralStringResource(R.plurals.cold_key_images_saved, it.toQuantity(), it), color = p.positive.c()) }
        kiErr?.let { ErrorText(it) }
    }

    val loadUnsigned = rememberImport { open ->
        signErr = null; signedIds = null
        val r = try { session.loadUnsignedTx(open) } catch (e: WalletError) { null.also { signErr = errors(e.code, "") } } ?: return@rememberImport
        if (r.status == WalletCodes.OK) summary = r else signErr = errors(r.status, r.error)
    }
    // Password first, then save-as, as Send does: a cancelled picker keeps the signed file
    // for another try; nothing is written before the user picks a place.
    val context = LocalContext.current
    val msgFile = stringResource(R.string.cold_error_file)
    var signedFile by remember { mutableStateOf<ByteArray?>(null) }
    var pendingIds by remember { mutableStateOf<List<String>>(emptyList()) }
    val saveSigned = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        val bytes = signedFile
        if (uri == null || bytes == null) return@rememberLauncherForActivityResult
        scope.launch {
            if (writeDocument(context, uri, bytes)) { signedFile = null; signedIds = pendingIds; summary = null } else signErr = msgFile
        }
    }
    val signAndSave = {
        signErr = null
        if (signedFile != null) saveSigned.launch(ColdFiles.SIGNED_TX)
        else prompt.ask(signTitle) { pw ->
            val buf = ColdBuffer()
            val r = session.signUnsignedTx(pw) { buf }
            when {
                r.status == WalletCodes.OK -> { signedFile = buf.toByteArray(); pendingIds = r.txids.toList(); saveSigned.launch(ColdFiles.SIGNED_TX) }
                r.status != WalletCodes.WRONG_PASSWORD -> { signErr = errors(r.status, r.error); summary = null }
            }
            r.status
        }
    }
    Step(3, R.string.cold_sign, R.string.cold_sign_hint) {
        val s = summary
        if (s == null) {
            MButton(stringResource(R.string.cold_choose_unsigned), loadUnsigned, Modifier.fillMaxWidth(), primary = false)
        } else {
            UnsignedSummaryView(s)
            MButton(stringResource(R.string.cold_sign_and_save), { signAndSave() }, Modifier.fillMaxWidth())
            MButton(stringResource(R.string.cancel), {
                summary = null; signedFile = null
                scope.launch { runCatching { session.discardUnsignedTx() } }
            }, Modifier.fillMaxWidth(), primary = false)
        }
        signedIds?.let { ids ->
            Text(stringResource(R.string.cold_signed), color = p.positive.c(), style = MaterialTheme.typography.titleMedium)
            ids.forEach { Text(it, fontFamily = RobotoMono, fontSize = 12.sp, color = p.textDim.c()) }
        }
        signErr?.let { ErrorText(it) }
    }
}

/** What simplewallet asks before signing: who gets what, the fee, the change, ring size. */
@Composable
internal fun UnsignedSummaryView(s: UnsignedTxSummary) {
    val p = pal()
    if (s.txCount > 1) Text(pluralStringResource(R.plurals.cold_summary_txs, s.txCount, s.txCount), style = MaterialTheme.typography.titleSmall)
    for (i in s.destinationAddresses.indices) {
        Column(Modifier.fillMaxWidth()) {
            Text(s.destinationAddresses[i], fontFamily = RobotoMono, fontSize = 13.sp)
            Text(stringResource(R.string.amount_xmr, Format.xmrFull(s.destinationAmounts[i])), fontFamily = RobotoMono, style = MaterialTheme.typography.titleMedium)
        }
    }
    if (s.destinationAddresses.isEmpty()) WarningBox(stringResource(R.string.cold_summary_no_destinations))
    Text(stringResource(R.string.send_fee, Format.xmrFull(s.fee)), color = p.textDim.c())
    Text(
        if (s.change > 0) stringResource(R.string.cold_summary_change, Format.xmrFull(s.change), Format.shortAddress(s.changeAddress))
        else stringResource(R.string.cold_summary_no_change),
        color = p.textDim.c(),
    )
    Text(stringResource(R.string.cold_summary_ring, s.minRing), color = p.textDim.c(), style = MaterialTheme.typography.bodySmall)
    if (s.paymentId.isNotEmpty()) Text(stringResource(R.string.cold_summary_payment_id, s.paymentId), color = p.textDim.c(), style = MaterialTheme.typography.bodySmall)
    if (s.dummyOutputs > 0) Text(stringResource(R.string.cold_summary_dummy, s.dummyOutputs), color = p.textDim.c(), style = MaterialTheme.typography.bodySmall)
    if (s.outputsToImport > 0) Text(stringResource(R.string.cold_summary_import, s.outputsToImport), color = p.textDim.c(), style = MaterialTheme.typography.bodySmall)
}

internal fun Long.toQuantity(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
