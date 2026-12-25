package com.moneroid.app.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.moneroid.app.R
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ChoiceSheet
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.KvLine
import com.moneroid.app.ui.ListGroup
import com.moneroid.app.ui.ListRow
import com.moneroid.app.ui.MCard
import com.moneroid.app.ui.MSwitch
import com.moneroid.app.ui.QrCode
import com.moneroid.app.ui.RowValue
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.app.wallet.PasswordPromptDialog
import com.moneroid.app.wallet.ViewOnlyUri
import com.moneroid.app.wallet.WalletError
import com.moneroid.app.wallet.WalletEntry
import com.moneroid.app.wallet.WalletSession
import com.moneroid.app.wallet.exportCache
import com.moneroid.app.wallet.exportKeys
import com.moneroid.app.wallet.prepareExport
import com.moneroid.app.wallet.keys
import com.moneroid.app.wallet.multisigStatus
import com.moneroid.app.wallet.rememberPasswordPrompt
import com.moneroid.app.wallet.seed
import com.moneroid.app.wallet.setMultisigEnabled
import com.moneroid.app.wallet.writeDocument
import com.moneroid.core.wallet.Format
import com.moneroid.core.wallet.PasswordStrength
import com.moneroid.wallet.ipc.MultisigStatus
import com.moneroid.wallet.ipc.WalletCodes
import com.moneroid.wallet.ipc.WalletDetails
import kotlinx.coroutines.launch

/**
 * Settings › Wallet (docs/UI.md): grouped rows with an icon each, as Monero GUI's page. Secrets
 * need the password each time and open under their row's group.
 */
@Composable
internal fun WalletSettings(session: WalletSession, settings: SettingsStore, onMerchant: () -> Unit, onClosed: () -> Unit) {
    val p = pal()
    val scope = rememberCoroutineScope()
    val open by session.open.collectAsState()
    val revision by session.revision.collectAsState()
    val autoLock by settings.autoLockMinutes.collectAsState()
    var details by remember { mutableStateOf<WalletDetails?>(null) }
    var multisig by remember { mutableStateOf<MultisigStatus?>(null) }
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    var seed by remember { mutableStateOf<List<String>?>(null) }
    var keys by remember { mutableStateOf<List<String>?>(null) }
    var viewOnlyQr by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    var exporting by remember { mutableStateOf<WalletEntry?>(null) }
    var exportWeak by remember { mutableStateOf(false) }
    var exportNote by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val savedBoth = stringResource(R.string.wallet_export_done)
    val savedKeysOnly = stringResource(R.string.wallet_export_keys_only)
    val seedSaved = stringResource(R.string.wallet_multisig_seed_saved)
    val saveSeed = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val hex = seed?.joinToString("") ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = hex.toByteArray(Charsets.US_ASCII)
            val ok = writeDocument(context, uri, bytes)
            bytes.fill(0)
            if (ok) message = seedSaved else error = WalletCodes.IO_ERROR
        }
    }
    // Password first, then two save-as dialogs: name.keys, then the cache file (name).
    val saveCache = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val entry = exporting ?: return@rememberLauncherForActivityResult
        exporting = null
        if (uri == null) { exportNote = savedKeysOnly; return@rememberLauncherForActivityResult }
        scope.launch {
            val ok = writeDocument(context, uri) { session.exportCache(entry, it) }
            if (ok) exportNote = savedBoth else error = WalletCodes.IO_ERROR
        }
    }
    val saveKeys = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val entry = exporting ?: return@rememberLauncherForActivityResult
        if (uri == null) { exporting = null; return@rememberLauncherForActivityResult }
        scope.launch {
            if (writeDocument(context, uri) { session.exportKeys(entry, it) }) saveCache.launch(open?.entry?.name.orEmpty().ifBlank { "wallet" })
            else { exporting = null; error = WalletCodes.IO_ERROR }
        }
    }
    val prompt = rememberPasswordPrompt(session)
    val o = open ?: return

    LaunchedEffect(revision) {
        details = runCatching { session.details() }.getOrNull()
        multisig = runCatching { session.multisigStatus() }.getOrNull()
    }
    val isMultisig = multisig?.multisig == true
    val multisigTitle = stringResource(R.string.wallet_multisig_enable)
    fun setMultisig(on: Boolean) = prompt.ask(multisigTitle) { pw ->
        val st = session.setMultisigEnabled(pw, on)
        if (st == WalletCodes.OK) multisig = runCatching { session.multisigStatus() }.getOrNull()
        else if (st != WalletCodes.WRONG_PASSWORD) error = st
        st
    }
    fun run(done: String? = null, call: suspend () -> Int) {
        scope.launch {
            val st = try { call() } catch (e: WalletError) { e.code }
            error = st.takeIf { it != WalletCodes.OK }
            message = done.takeIf { st == WalletCodes.OK }
        }
    }

    val seedEnabled = details?.deterministic != false || (isMultisig && multisig?.ready == true)
    val keysTitle = stringResource(R.string.wallet_show_keys)
    val qrTitle = stringResource(R.string.wallet_view_only_qr)
    val exportTitle = stringResource(R.string.wallet_export)
    val hide: @Composable () -> Unit = { RowValue(stringResource(R.string.wallet_hide)) }

    fun showKeys() = prompt.ask(keysTitle) { pw ->
        val r = session.keys(pw)
        val t = r.text
        if (r.status == WalletCodes.OK && t != null) {
            keys = String(t, Charsets.UTF_8).split('\n')
            t.fill(0)
        } else if (r.status != WalletCodes.WRONG_PASSWORD) error = r.status
        r.status
    }
    // What the online phone scans to restore a view-only copy (full wallets only).
    fun showViewOnlyQr() = prompt.ask(qrTitle) { pw ->
        val r = session.keys(pw)
        val t = r.text
        if (r.status == WalletCodes.OK && t != null) {
            val lines = String(t, Charsets.UTF_8).split('\n')
            t.fill(0)
            if (lines.size >= 2) viewOnlyQr = ViewOnlyUri.build(lines[0], lines[1], details?.restoreHeight ?: 0)
        } else if (r.status != WalletCodes.WRONG_PASSWORD) error = r.status
        r.status
    }
    // Backup: both wallet2 files, protected by the wallet password only.
    fun export() {
        exportNote = null
        prompt.ask(exportTitle) { pw ->
            // Strength of the password just typed: the warning is repeated before export.
            exportWeak = PasswordStrength.shouldWarn(PasswordStrength.assess(pw))
            val r = session.prepareExport(pw)
            if (r.entry != null) { exporting = r.entry; dialog = Dialog.EXPORT }
            else if (r.status != WalletCodes.WRONG_PASSWORD) error = r.status
            r.status
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ListGroup {
            ListRow(o.entry.name, icon = AppIcons.Wallet, onClick = { dialog = Dialog.RENAME }) { RowValue(stringResource(R.string.wallet_rename)) }
            ListRow(stringResource(R.string.wallet_change_password), icon = AppIcons.Password, onClick = { dialog = Dialog.PASSWORD })
            ListRow(stringResource(R.string.wallet_auto_lock), icon = AppIcons.Timer, onClick = { dialog = Dialog.AUTO_LOCK }) {
                RowValue(stringResource(R.string.minutes_short, autoLock))
            }
        }

        ListGroup {
            ListRow(
                stringResource(R.string.wallet_show_seed), icon = AppIcons.Seed, titleColor = if (seedEnabled) null else p.textFaint.c(),
                onClick = { if (seed != null) seed = null else if (seedEnabled) dialog = Dialog.SEED },
                trailing = hide.takeIf { seed != null },
            )
            ListRow(keysTitle, icon = AppIcons.Keys, onClick = { if (keys != null) keys = null else showKeys() }, trailing = hide.takeIf { keys != null })
            if (details?.watchOnly == false) {
                ListRow(qrTitle, icon = AppIcons.Scan, onClick = { if (viewOnlyQr != null) viewOnlyQr = null else showViewOnlyQr() }, trailing = hide.takeIf { viewOnlyQr != null })
            }
            ListRow(exportTitle, icon = AppIcons.Export, subtitle = exportNote, onClick = ::export)
        }
        seed?.let { words -> SeedSecret(words, isMultisig) { dialog = Dialog.SEED_FILE } }
        keys?.let { KeysSecret(it) }
        viewOnlyQr?.let { qr ->
            Secret {
                WarningBox(stringResource(R.string.wallet_view_only_qr_warning))
                QrCode(qr, qrTitle, Modifier.align(Alignment.CenterHorizontally))
            }
        }

        ListGroup {
            ListRow(stringResource(R.string.wallet_restore_height), icon = AppIcons.Height, onClick = { dialog = Dialog.HEIGHT }) {
                RowValue(details?.restoreHeight?.toString() ?: "…")
            }
            ListRow(stringResource(R.string.wallet_rescan), icon = AppIcons.Rescan, onClick = { dialog = Dialog.RESCAN })
            ListRow(stringResource(R.string.merchant_title), icon = AppIcons.Merchant, onClick = onMerchant)
            // Per-wallet opt-in, stored in the wallet file like the CLI's enable-multisig-experimental.
            val ms = multisig
            if (details?.watchOnly == false && ms != null) {
                val title = stringResource(R.string.wallet_multisig_enable)
                val change = { on: Boolean -> if (on) dialog = Dialog.MULTISIG else setMultisig(false) }
                ListRow(title, icon = AppIcons.Multisig, onClick = { change(!ms.enabled) }) { MSwitch(ms.enabled, change, title) }
            }
        }

        details?.let { d ->
            MCard {
                KvLine(stringResource(R.string.wallet_info_network), networkName())
                KvLine(stringResource(R.string.wallet_info_type), stringResource(if (d.watchOnly) R.string.wallet_type_view_only else R.string.wallet_type_full))
                KvLine(stringResource(R.string.keys_address), Format.shortAddress(d.primaryAddress), mono = true)
            }
        }

        ListGroup {
            ListRow(stringResource(R.string.wallet_close), icon = AppIcons.Exit, onClick = { onClosed(); scope.launch { session.close(exit = true) } })
            ListRow(stringResource(R.string.wallet_delete), icon = AppIcons.Delete, titleColor = p.error.c(), onClick = { dialog = Dialog.DELETE })
        }

        message?.let { Text(it, color = p.positive.c()) }
        error?.let { ErrorText(stringResource(R.string.wallet_error, it)) }
    }

    val doneRescan = stringResource(R.string.wallet_rescan_started)
    val seedTitle = stringResource(R.string.wallet_show_seed)
    val deleteTitle = stringResource(R.string.wallet_delete)
    val donePassword = stringResource(R.string.wallet_password_changed)
    when (dialog) {
        Dialog.RENAME -> TextDialog(stringResource(R.string.wallet_name), o.entry.name,
            valid = { WalletSession.validName(it.trim()) }, onDismiss = { dialog = null }) { name ->
            dialog = null
            run { session.renameOpen(name) }
        }
        Dialog.HEIGHT -> TextDialog(stringResource(R.string.wallet_restore_height), details?.restoreHeight?.toString().orEmpty(),
            number = true, text = stringResource(R.string.wallet_height_hint),
            valid = { it.trim().toLongOrNull()?.let { h -> h >= 0 } == true }, onDismiss = { dialog = null }) { h ->
            dialog = null
            run(doneRescan) { session.rescan(h.trim().toLong()) }
        }
        Dialog.RESCAN -> ConfirmDialog(stringResource(R.string.wallet_rescan), stringResource(R.string.wallet_rescan_confirm), stringResource(R.string.wallet_rescan), onDismiss = { dialog = null }) {
            dialog = null
            run(doneRescan) { session.rescan(null) }
        }
        Dialog.PASSWORD -> ChangePasswordDialog(session, onDismiss = { dialog = null }) { dialog = null; message = donePassword }
        Dialog.SEED -> SeedDialog(onDismiss = { dialog = null }) { passphrase ->
            dialog = null
            prompt.ask(seedTitle) { pw ->
                val r = session.seed(pw, passphrase)
                passphrase.fill('\u0000')
                val t = r.text
                if (r.status == WalletCodes.OK && t != null) {
                    seed = String(t, Charsets.UTF_8).split(' ').filter { it.isNotEmpty() }
                    t.fill(0)
                } else if (r.status != WalletCodes.WRONG_PASSWORD) error = r.status
                r.status
            }
        }
        Dialog.SEED_FILE -> ConfirmDialog(
            stringResource(R.string.wallet_multisig_seed_save),
            stringResource(R.string.wallet_multisig_seed_file_warning),
            stringResource(R.string.save),
            danger = true,
            onDismiss = { dialog = null },
        ) {
            dialog = null
            saveSeed.launch("multisig_seed_" + o.entry.name.ifBlank { "wallet" } + ".txt")
        }
        Dialog.EXPORT -> ConfirmDialog(
            stringResource(R.string.wallet_export),
            stringResource(R.string.wallet_export_warning) +
                (if (exportWeak) "\n\n" + stringResource(R.string.wallet_export_weak) else ""),
            stringResource(R.string.log_export),
            danger = true,
            onDismiss = { dialog = null; exporting = null },
        ) {
            dialog = null
            saveKeys.launch(o.entry.name.ifBlank { "wallet" } + ".keys")
        }
        Dialog.DELETE -> ConfirmDialog(stringResource(R.string.wallet_delete), stringResource(R.string.wallet_delete_confirm, o.entry.name), stringResource(R.string.node_delete),
            danger = true, onDismiss = { dialog = null }) {
            dialog = null
            prompt.ask(deleteTitle) { pw ->
                val st = session.deleteOpen(pw)
                if (st == WalletCodes.OK) onClosed() else if (st != WalletCodes.WRONG_PASSWORD) error = st
                st
            }
        }
        Dialog.MULTISIG -> ConfirmDialog(stringResource(R.string.wallet_multisig_enable), stringResource(R.string.multisig_warning_upstream), stringResource(R.string.multisig_turn_on),
            danger = true, onDismiss = { dialog = null }) {
            dialog = null
            setMultisig(true)
        }
        Dialog.AUTO_LOCK -> ChoiceSheet(
            stringResource(R.string.wallet_auto_lock), SettingsStore.AUTO_LOCK_CHOICES.map { stringResource(R.string.minutes_short, it) },
            SettingsStore.AUTO_LOCK_CHOICES.indexOf(autoLock), onDismiss = { dialog = null },
        ) { settings.setAutoLockMinutes(SettingsStore.AUTO_LOCK_CHOICES[it]) }
        null -> Unit
    }
    PasswordPromptDialog(prompt)
}

private enum class Dialog { RENAME, PASSWORD, SEED, HEIGHT, RESCAN, DELETE, MULTISIG, EXPORT, SEED_FILE, AUTO_LOCK }
