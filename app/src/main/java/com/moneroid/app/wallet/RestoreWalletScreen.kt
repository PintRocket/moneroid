package com.moneroid.app.wallet

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.moneroid.app.R
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ChipTabs
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.HeaderButton
import com.moneroid.app.ui.Hint
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.PasswordField
import com.moneroid.app.ui.QrScanner
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.PasswordStrength
import com.moneroid.core.wallet.RestoreHeight
import com.moneroid.wallet.ipc.WALLET_NETWORK
import com.moneroid.wallet.ipc.WalletCodes
import kotlinx.coroutines.launch

// Restore from a seed, keys, a view-only key or a multisig seed.

@Composable
fun RestoreWalletScreen(session: WalletSession, onCancel: () -> Unit) {
    val scope = rememberCoroutineScope()
    val form = remember { NewWalletForm() }
    var seed by remember { mutableStateOf("") }
    var height by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var warn by remember { mutableStateOf(false) }
    // A view-only wallet for the online phone (address + secret view key).
    // 0 seed, 1 view-only, 2 multisig seed, 3 keys.
    var mode by remember { mutableIntStateOf(0) }
    // A long multisig seed loaded from a file stays out of the text field.
    var seedFromFile by remember { mutableStateOf(false) }
    val restoreContext = LocalContext.current
    val pickSeed = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    restoreContext.contentResolver.openInputStream(uri)?.use { WalletSession.readUpTo(it, WalletCodes.MAX_MULTISIG_TEXT) }
                }.getOrNull()
            }
            if (text == null) { error = WalletCodes.INVALID_SEED; return@launch }
            seed = MultisigText.clean(String(text, Charsets.US_ASCII)); text.fill(0)
            seedFromFile = true; error = null
        }
    }
    val fromKeys = mode == 3
    val viewOnly = mode == 1 || fromKeys // the address and view key fields
    val multisigSeed = mode == 2
    var address by remember { mutableStateOf("") }
    var viewKey by remember { mutableStateOf("") }
    var spendKey by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    val words = seed.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val heightValue = RestoreHeight.parse(height, WALLET_NETWORK)

    fun restore() {
        busy = true
        error = null
        val pw = form.password.toCharArray()
        val s = words.joinToString(" ").lowercase().toCharArray()
        val pp = form.passphraseChars()
        val vk = viewKey.trim().lowercase().toCharArray()
        val sk = spendKey.trim().lowercase().toCharArray()
        val ms = MultisigText.clean(seed).lowercase().toCharArray()
        scope.launch {
            val st = try {
                when (mode) {
                    1 -> session.restoreViewOnly(form.name.trim(), address.trim(), vk, heightValue ?: 0, pw)
                    3 -> session.restoreFromKeys(form.name.trim(), address.trim(), vk, sk, heightValue ?: 0, pw)
                    2 -> session.restoreMultisig(form.name.trim(), ms, pp, heightValue ?: 0, pw)
                    else -> session.restore(form.name.trim(), s, pp, heightValue ?: 0, pw)
                }
            } catch (e: WalletError) {
                e.code
            } finally {
                sk.fill('\u0000')
            }
            busy = false
            if (st != WalletCodes.OK) error = st
        }
    }

    if (scanning) {
        QrScanner(onResult = { text ->
            scanning = false
            val v = ViewOnlyUri.parse(text)
            if (v != null) {
                address = v.address
                viewKey = v.viewKey
                v.height?.let { height = it.toString() }
            } else {
                address = text.trim()
            }
            error = null
        }, onCancel = { scanning = false })
        return
    }

    ScrollColumn(stringResource(R.string.restore_wallet), onCancel) {
        val modes = listOf(0 to R.string.restore_from_seed, 3 to R.string.restore_from_keys, 1 to R.string.restore_view_only, 2 to R.string.restore_multisig)
        ChipTabs(modes.map { stringResource(it.second) }, modes.indexOfFirst { it.first == mode }, {
            mode = modes[it].first; error = null
            if (seedFromFile) { seed = ""; seedFromFile = false }
        })
        if (multisigSeed) WarningBox(stringResource(R.string.multisig_setup_warning))
        if (multisigSeed && seedFromFile) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.restore_multisig_from_file, (seed.length + 1023) / 1024), modifier = Modifier.weight(1f))
                MButton(stringResource(R.string.multisig_remove), { seed = ""; seedFromFile = false }, primary = false)
            }
        } else if (multisigSeed) {
            MButton(stringResource(R.string.restore_multisig_load_file), { pickSeed.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), primary = false)
        }
        val secret = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password)
        if (viewOnly) {
            Hint(stringResource(if (fromKeys) R.string.restore_keys_hint else R.string.restore_view_only_hint))
            MField(
                address, { address = it.trim(); error = null }, stringResource(R.string.restore_view_address), mono = true, singleLine = false, minLines = 2,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                trailing = {
                    HeaderButton({ scanning = true }) { AppIcon(AppIcons.Scan, stringResource(R.string.scan_qr), pal().accentText.c(), Modifier.size(22.dp)) }
                },
            )
            PasswordField(viewKey, { viewKey = it.trim(); error = null }, stringResource(R.string.restore_view_key))
            if (fromKeys) PasswordField(spendKey, { spendKey = it.trim(); error = null }, stringResource(R.string.restore_spend_key))
        } else if (!(multisigSeed && seedFromFile)) {
            MField(
                seed, { seed = it; error = null }, stringResource(if (multisigSeed) R.string.restore_multisig_seed else R.string.restore_seed),
                singleLine = false, minLines = 3, maxLines = if (multisigSeed) 8 else Int.MAX_VALUE, keyboardOptions = secret,
            )
        }
        MField(
            height, { height = it.filter { c -> c.isDigit() || c == '-' }.take(10) }, stringResource(R.string.restore_height),
            isError = heightValue == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Hint(stringResource(R.string.restore_height_hint))
        if (heightValue == null) ErrorText(stringResource(R.string.restore_height_invalid))
        else if (height.contains('-') || height.trim().length == 8) {
            Hint(stringResource(R.string.restore_height_from_date, heightValue))
        }
        if (!viewOnly) PassphraseFields(form, R.string.seed_passphrase_restore_hint, confirm = false)
        NameAndPassword(form)
        error?.let {
            ErrorText(
                when {
                    multisigSeed && it == WalletCodes.INVALID_SEED -> stringResource(R.string.restore_multisig_invalid)
                    fromKeys && it == WalletCodes.KEY_MISMATCH -> stringResource(R.string.restore_keys_mismatch)
                    else -> errorMessage(it)
                },
            )
        }
        MButton(
            stringResource(R.string.restore),
            onClick = {
                form.showErrors = true
                if (viewOnly) {
                    val k = viewKey.trim()
                    val hex64 = { x: String -> x.length == 64 && x.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } }
                    if (address.isBlank() || !hex64(k) || (fromKeys && !hex64(spendKey.trim()))) {
                        error = WalletCodes.INVALID_INPUT; return@MButton
                    }
                } else if (multisigSeed) {
                    val h = MultisigText.clean(seed)
                    if (h.length < 64 || h.length % 2 != 0 || !h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                        error = WalletCodes.INVALID_SEED; return@MButton
                    }
                } else if (words.size != 25) { error = WalletCodes.INVALID_SEED; return@MButton }
                if (!form.nameOk || !form.matches || heightValue == null) return@MButton
                if (PasswordStrength.shouldWarn(form.level)) warn = true else restore()
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (warn) WeakPasswordDialog(onUse = { warn = false; restore() }, onChange = { warn = false })
    if (busy) LoadingDialog(stringResource(R.string.restoring))
}
