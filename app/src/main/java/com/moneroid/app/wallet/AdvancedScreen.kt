package com.moneroid.app.wallet

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.node.SyncStatus
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.FieldShape
import com.moneroid.app.ui.Hint
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.MSwitch
import com.moneroid.app.ui.QrScanner
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.ScreenTitle
import com.moneroid.app.ui.SectionDivider
import com.moneroid.app.ui.Segmented
import com.moneroid.app.ui.SubHeading
import com.moneroid.app.ui.TonalButton
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.borderColor
import com.moneroid.app.ui.c
import com.moneroid.app.ui.copySensitive
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.Amount
import com.moneroid.core.wallet.Format
import com.moneroid.core.wallet.ProofFormat
import com.moneroid.wallet.ipc.ProofCheck
import com.moneroid.wallet.ipc.SecretResult
import com.moneroid.wallet.ipc.WalletCodes
import kotlinx.coroutines.launch

/** What transaction details hand to Prove ("Create payment proof"). */
enum class ProofKind { PAYMENT, SPEND }

data class ProveRequest(val kind: ProofKind, val txid: String, val address: String = "")

/** Advanced: Prove | Sign | Offline | Multisig. */
@Composable
fun AdvancedScreen(
    session: WalletSession,
    sync: SyncStatus,
    account: Int,
    request: ProveRequest?,
    initialTab: Int = 0,
) {
    var tab by rememberSaveable { mutableIntStateOf(initialTab) }
    val prompt = rememberPasswordPrompt(session)
    // The QR scanner needs the whole screen (not inside the scrolling column).
    var scanTarget by remember { mutableStateOf<((String) -> Unit)?>(null) }
    scanTarget?.let { target ->
        QrScanner(onResult = { scanTarget = null; target(it) }, onCancel = { scanTarget = null })
        return
    }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(stringResource(R.string.nav_advanced))
        Segmented(
            listOf(R.string.advanced_prove, R.string.advanced_sign, R.string.advanced_offline, R.string.advanced_multisig).map { stringResource(it) },
            tab, { tab = it }, Modifier.padding(horizontal = 16.dp),
        )
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (tab) {
                0 -> ProveTab(session, sync, account, request, prompt)
                1 -> SignTab(session, prompt)
                2 -> OfflineTab(session, sync, prompt)
                else -> MultisigTab(session, sync, prompt) { target -> scanTarget = target }
            }
        }
    }
    PasswordPromptDialog(prompt)
}

// ---- Prove

@Composable
private fun ProveTab(session: WalletSession, sync: SyncStatus, account: Int, request: ProveRequest?, prompt: PasswordPrompt) {
    val connected = sync is SyncStatus.Synced || sync is SyncStatus.Syncing
    if (!connected) WarningBox(stringResource(R.string.proof_needs_node))
    PaymentProof(session, request, prompt)
    SectionDivider()
    ReserveProof(session, account, prompt)
    SectionDivider()
    CheckProof(session)
}

private fun isTxid(t: String) = t.length == 64 && t.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }

/** "Prove a payment": with a recipient a payment proof, without one a spend proof. */
@Composable
private fun PaymentProof(session: WalletSession, request: ProveRequest?, prompt: PasswordPrompt) {
    var txid by rememberSaveable { mutableStateOf(request?.txid ?: "") }
    var address by rememberSaveable { mutableStateOf(if (request?.kind == ProofKind.PAYMENT) request.address else "") }
    var message by rememberSaveable { mutableStateOf("") }
    var output by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val errors = proofErrors()
    fun reset() { output = null; error = null }

    SubHeading(stringResource(R.string.prove_payment_title))
    Hint(stringResource(R.string.prove_payment_hint))
    val t = txid.trim()
    MField(txid, { txid = it.trim(); reset() }, stringResource(R.string.proof_txid), mono = true, isError = t.isNotEmpty() && !isTxid(t))
    MField(address, { address = it.trim(); reset() }, stringResource(R.string.prove_recipient), mono = true, singleLine = false)
    MField(message, { message = it; reset() }, stringResource(R.string.proof_message), singleLine = false)
    val title = stringResource(R.string.prove_generate)
    val ready = isTxid(t) && message.toByteArray(Charsets.UTF_8).size <= WalletCodes.MAX_PROOF_MESSAGE_BYTES
    MButton(title, enabled = ready, minHeight = 44, modifier = Modifier.padding(top = 8.dp), onClick = {
        reset()
        prompt.ask(title) { pw ->
            val r = if (address.isBlank()) session.spendProof(pw, t, message) else session.txProof(pw, t, address, message)
            val text = r.text
            if (r.status == WalletCodes.OK && text != null) { output = String(text, Charsets.UTF_8); text.fill(0) }
            else if (r.status != WalletCodes.WRONG_PASSWORD) error = errors(r.status, r.error)
            r.status
        }
    })
    error?.let { ErrorText(it) }
    output?.let { OutputBox(stringResource(R.string.proof_signature), it) }
}

/** This app's extra: a reserve proof (wallet2 get_reserve_proof). */
@Composable
private fun ReserveProof(session: WalletSession, account: Int, prompt: PasswordPrompt) {
    val p = pal()
    var all by rememberSaveable { mutableStateOf(true) }
    var amountText by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf("") }
    var output by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val errors = proofErrors()
    fun reset() { output = null; error = null }

    SubHeading(stringResource(R.string.prove_reserve_title))
    Hint(stringResource(R.string.proof_reserve_hint))
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.proof_reserve_all), fontSize = 15.sp, modifier = Modifier.weight(1f))
        MSwitch(all, { all = it; reset() }, stringResource(R.string.proof_reserve_all))
    }
    val amount = if (amountText.isBlank()) null else Amount.parseXmr(amountText)
    if (!all) {
        MField(
            amountText, { amountText = it; reset() }, stringResource(R.string.proof_reserve_amount), mono = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), isError = amountText.isNotBlank() && (amount == null || amount <= 0),
        )
        Text(stringResource(R.string.proof_reserve_account, account), fontSize = 12.sp, color = p.textDim.c())
    }
    MField(message, { message = it; reset() }, stringResource(R.string.proof_message), singleLine = false)
    val title = stringResource(R.string.prove_generate)
    val ready = (all || (amount != null && amount > 0)) && message.toByteArray(Charsets.UTF_8).size <= WalletCodes.MAX_PROOF_MESSAGE_BYTES
    MButton(title, enabled = ready, minHeight = 44, modifier = Modifier.padding(top = 8.dp), onClick = {
        reset()
        prompt.ask(title) { pw ->
            val r = session.reserveProof(pw, all, account, amount ?: 0, message)
            val text = r.text
            if (r.status == WalletCodes.OK && text != null) { output = String(text, Charsets.UTF_8); text.fill(0) }
            else if (r.status != WalletCodes.WRONG_PASSWORD) error = errors(r.status, r.error)
            r.status
        }
    })
    error?.let { ErrorText(it) }
    output?.let { OutputBox(stringResource(R.string.proof_signature), it) }
}

/** "Check a proof": the proof's header picks the check (payment, spend, reserve, tx key). */
@Composable
private fun CheckProof(session: WalletSession) {
    val scope = rememberCoroutineScope()
    var txid by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf("") }
    var proof by rememberSaveable { mutableStateOf("") }
    var result by remember { mutableStateOf<Pair<ProofFormat.Kind, ProofCheck>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val errors = proofErrors()
    val unknown = stringResource(R.string.prove_check_unknown)
    fun reset() { result = null; error = null }

    SubHeading(stringResource(R.string.prove_check_title))
    val t = txid.trim()
    val kind = ProofFormat.kind(proof)
    MField(txid, { txid = it.trim(); reset() }, stringResource(R.string.proof_txid), mono = true, isError = t.isNotEmpty() && !isTxid(t))
    MField(address, { address = it.trim(); reset() }, stringResource(R.string.send_address), mono = true, singleLine = false)
    MField(message, { message = it; reset() }, stringResource(R.string.proof_message), singleLine = false)
    MField(proof, { proof = it.trim(); reset() }, stringResource(R.string.proof_signature), mono = true, singleLine = false, minLines = 3)
    val ready = when (kind) {
        null -> proof.isNotBlank()
        ProofFormat.Kind.RESERVE -> address.isNotBlank()
        ProofFormat.Kind.SPEND -> isTxid(t)
        ProofFormat.Kind.PAYMENT, ProofFormat.Kind.TX_KEY -> isTxid(t) && address.isNotBlank()
    }
    TonalButton(stringResource(R.string.proof_check), enabled = ready && !busy, minHeight = 44, modifier = Modifier.padding(top = 8.dp), onClick = {
        reset()
        if (kind == null) { error = unknown; return@TonalButton }
        busy = true
        scope.launch {
            val r = try {
                when (kind) {
                    ProofFormat.Kind.PAYMENT -> session.checkTxProof(t, address, message, proof)
                    ProofFormat.Kind.SPEND -> session.checkSpendProof(t, message, proof)
                    ProofFormat.Kind.RESERVE -> session.checkReserveProof(address, message, proof)
                    ProofFormat.Kind.TX_KEY -> session.checkTxKey(t, proof, address)
                }
            } catch (e: WalletError) {
                ProofCheck().apply { status = e.code; this.error = "" }
            }
            busy = false
            if (r.status == WalletCodes.OK) result = kind to r else error = errors(r.status, r.error)
        }
    })
    error?.let { ErrorText(it) }
    result?.let { (k, r) -> CheckText(k, r) }
    if (busy) LoadingDialog(stringResource(R.string.checking))
}

@Composable
private fun CheckText(kind: ProofFormat.Kind, r: ProofCheck) {
    val p = pal()
    if (!r.good) {
        Text(stringResource(R.string.proof_invalid), color = p.error.c(), fontSize = 16.sp, fontWeight = FontWeight.Medium)
        return
    }
    Text(stringResource(R.string.proof_valid), color = p.positive.c(), fontSize = 16.sp, fontWeight = FontWeight.Medium)
    val details = when (kind) {
        ProofFormat.Kind.PAYMENT, ProofFormat.Kind.TX_KEY -> {
            val where = if (r.inPool) stringResource(R.string.proof_in_pool)
            else pluralStringResource(R.plurals.proof_confirmations, r.confirmations.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), r.confirmations)
            stringResource(R.string.proof_received, Format.xmrFull(r.received)) + " · " + where
        }
        ProofFormat.Kind.RESERVE -> stringResource(R.string.proof_reserve_result, Format.xmrFull(r.total), Format.xmrFull(r.spent))
        ProofFormat.Kind.SPEND -> null
    }
    details?.let { Text(it, fontFamily = RobotoMono, fontSize = 13.sp) }
    if (kind == ProofFormat.Kind.RESERVE && r.spent > 0) WarningBox(stringResource(R.string.proof_reserve_spent_warning))
}

@Composable
private fun proofErrors(): (Int, String) -> String {
    val network = stringResource(R.string.proof_error_network)
    val notFound = stringResource(R.string.proof_error_not_found)
    val invalid = stringResource(R.string.proof_error_input)
    val refused = stringResource(R.string.proof_error_refused)
    val tooLarge = stringResource(R.string.sign_error_too_large)
    val other = stringResource(R.string.wallet_error)
    return { status, detail ->
        when (status) {
            WalletCodes.NETWORK -> network
            WalletCodes.NOT_FOUND -> notFound
            WalletCodes.INVALID_INPUT -> invalid
            WalletCodes.TOO_LARGE -> tooLarge
            WalletCodes.PROOF_FAILED -> refused.format(detail)
            else -> other.format(status)
        }
    }
}

// ---- Sign

/** Sign tab: "Sign a message" (or a file), then "Verify a signature" (or a file). */
@Composable
private fun SignTab(session: WalletSession, prompt: PasswordPrompt) {
    val p = pal()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by rememberSaveable { mutableStateOf("") }
    var viewKey by rememberSaveable { mutableStateOf(false) }
    var output by remember { mutableStateOf<String?>(null) }
    var signedFile by remember { mutableStateOf<String?>(null) }
    var signError by remember { mutableStateOf<String?>(null) }
    var vMessage by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var signature by rememberSaveable { mutableStateOf("") }
    var verified by remember { mutableStateOf<ProofCheck?>(null) }
    var verifiedFile by remember { mutableStateOf<String?>(null) }
    var verifyError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var primary by remember { mutableStateOf<String?>(null) }
    val errors = proofErrors()
    val unreadable = stringResource(R.string.sign_error_file)
    val signTitle = stringResource(R.string.sign_sign)

    LaunchedEffect(Unit) { primary = runCatching { session.details()?.primaryAddress }.getOrNull() }

    fun sign(src: () -> java.io.InputStream, fileName: String?) {
        output = null; signError = null; signedFile = fileName
        prompt.ask(signTitle) { pw ->
            val r = try { session.signData(pw, viewKey, src) } catch (e: WalletError) { SecretResult().apply { status = e.code; error = "" } }
            val text = r.text
            if (r.status == WalletCodes.OK && text != null) { output = String(text, Charsets.UTF_8); text.fill(0) }
            else if (r.status != WalletCodes.WRONG_PASSWORD) signError = if (r.status == WalletCodes.IO_ERROR) unreadable else errors(r.status, r.error)
            r.status
        }
    }
    fun verify(src: () -> java.io.InputStream, fileName: String?) {
        verified = null; verifyError = null; verifiedFile = fileName; busy = true
        scope.launch {
            val r = try { session.verifyData(address, signature, src) } catch (e: WalletError) { ProofCheck().apply { status = e.code; error = "" } }
            busy = false
            if (r.status == WalletCodes.OK) verified = r
            else verifyError = if (r.status == WalletCodes.IO_ERROR) unreadable else errors(r.status, r.error)
        }
    }
    // System file picker (SAF): no storage permission; only the chosen file's bytes are read.
    var pickForVerify by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = fileLabel(context, uri)
        val src = { context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("open") }
        if (pickForVerify) verify(src, name) else sign(src, name)
    }

    SubHeading(stringResource(R.string.sign_title))
    Hint(stringResource(R.string.sign_with, primary?.let { Format.shortAddress(it) } ?: "…"))
    MField(message, { message = it; output = null; signError = null }, stringResource(R.string.sign_message), singleLine = false, minLines = 3)
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.sign_view_key), fontSize = 14.sp, modifier = Modifier.weight(1f))
        MSwitch(viewKey, { viewKey = it; output = null }, stringResource(R.string.sign_view_key))
    }
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MButton(signTitle, { sign({ message.toByteArray(Charsets.UTF_8).inputStream() }, null) }, minHeight = 44)
        TonalButton(stringResource(R.string.sign_file_button), { pickForVerify = false; picker.launch(arrayOf("*/*")) }, minHeight = 44)
    }
    Hint(stringResource(R.string.sign_file_hint))
    signError?.let { ErrorText(it) }
    output?.let {
        signedFile?.let { f -> Text(f, fontSize = 13.sp, color = p.textDim.c()) }
        OutputBox(stringResource(R.string.proof_signature), it)
    }

    SectionDivider()
    SubHeading(stringResource(R.string.verify_title))
    MField(vMessage, { vMessage = it; verified = null; verifyError = null }, stringResource(R.string.sign_message), singleLine = false, minLines = 3)
    MField(address, { address = it.trim(); verified = null }, stringResource(R.string.send_address), mono = true, singleLine = false)
    MField(signature, { signature = it.trim(); verified = null }, stringResource(R.string.verify_signature), mono = true, singleLine = false)
    val canVerify = address.isNotBlank() && signature.isNotBlank() && !busy
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MButton(stringResource(R.string.sign_verify), { verify({ vMessage.toByteArray(Charsets.UTF_8).inputStream() }, null) }, enabled = canVerify, minHeight = 44)
        TonalButton(stringResource(R.string.verify_file_button), { pickForVerify = true; picker.launch(arrayOf("*/*")) }, enabled = canVerify, minHeight = 44)
    }
    verifyError?.let { ErrorText(it) }
    verified?.let { r ->
        verifiedFile?.let { f -> Text(f, fontSize = 13.sp, color = p.textDim.c()) }
        if (r.good) {
            Text(stringResource(if (r.signatureType == 2) R.string.sign_valid_view else R.string.sign_valid_spend), color = p.positive.c(), fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (r.oldSignature) Hint(stringResource(R.string.sign_old_format))
        } else {
            Text(stringResource(R.string.sign_invalid), color = p.error.c(), fontSize = 16.sp, fontWeight = FontWeight.Medium)
        }
    }
    if (busy) LoadingDialog(stringResource(R.string.checking))
}

private fun fileLabel(context: android.content.Context, uri: Uri): String =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
        ?.use { c -> if (c.moveToFirst()) "${c.getString(0)} (${android.text.format.Formatter.formatShortFileSize(context, c.getLong(1))})" else null }
        ?: uri.lastPathSegment.orEmpty()

// ---- Shared

/** A proof, signature or key, selectable, with a copy button (clip marked sensitive). */
@Composable
internal fun OutputBox(label: String, text: String) {
    val p = pal()
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).background(p.input.c(), FieldShape).border(1.dp, borderColor(), FieldShape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, fontSize = 13.sp, color = p.textDim.c())
        SelectionContainer { Text(text, fontFamily = RobotoMono, fontSize = 12.sp, lineHeight = 16.sp) }
        TonalButton(stringResource(R.string.copy), { copySensitive(context, label, text) }, icon = AppIcons.Copy)
    }
}
