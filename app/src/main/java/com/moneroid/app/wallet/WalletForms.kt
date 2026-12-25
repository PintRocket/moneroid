package com.moneroid.app.wallet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.MDialog
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.PasswordField
import com.moneroid.app.ui.StrengthLine
import com.moneroid.app.ui.TitleRow
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.PasswordStrength
import com.moneroid.wallet.ipc.WalletCodes

// Pieces shared by the wallet list's screens: create, restore, import, unlock.

@Composable
internal fun ScrollColumn(title: String, onBack: () -> Unit, action: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TitleRow(title, onBack, action)
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

@Composable
internal fun errorMessage(code: Int): String = when (code) {
    WalletCodes.CORRUPT -> stringResource(R.string.wallet_corrupt)
    WalletCodes.INVALID_SEED -> stringResource(R.string.restore_seed_invalid)
    WalletCodes.KEY_MISMATCH -> stringResource(R.string.restore_view_key_mismatch)
    WalletCodes.INVALID_INPUT -> stringResource(R.string.restore_view_invalid)
    else -> stringResource(R.string.wallet_error, code)
}

// ---- Shared: name + password with the strength meter and the weak-password warning

internal class NewWalletForm {
    var name by mutableStateOf("")
    var password by mutableStateOf("")
    var confirm by mutableStateOf("")
    var showErrors by mutableStateOf(false)

    val level get() = PasswordStrength.assess(password.toCharArray())
    val nameOk get() = WalletSession.validName(name)
    val matches get() = password == confirm

    // Optional seed passphrase ("seed offset" in Monero GUI), behind a toggle.
    var usePassphrase by mutableStateOf(false)
    var passphrase by mutableStateOf("")
    var passphraseConfirm by mutableStateOf("")
    val passphraseOk get() = !usePassphrase || (passphrase.isNotEmpty() && passphrase == passphraseConfirm)
    fun passphraseChars(): CharArray = if (usePassphrase) passphrase.toCharArray() else CharArray(0)
}

/** [confirm]: ask twice (create). Restore asks once: a typo there shows as a wrong address. */
@Composable
internal fun PassphraseFields(f: NewWalletForm, explanation: Int, confirm: Boolean) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = f.usePassphrase, role = Role.Checkbox, onValueChange = { f.usePassphrase = it }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = f.usePassphrase, onCheckedChange = null)
        Text(stringResource(R.string.seed_passphrase_use), modifier = Modifier.padding(start = 12.dp))
    }
    if (!f.usePassphrase) return
    Text(stringResource(explanation), color = pal().textDim.c(), style = MaterialTheme.typography.bodySmall)
    PasswordField(f.passphrase, { f.passphrase = it }, stringResource(R.string.seed_passphrase))
    if (confirm) {
        PasswordField(f.passphraseConfirm, { f.passphraseConfirm = it }, stringResource(R.string.seed_passphrase_confirm))
        if (f.showErrors && !f.passphraseOk) ErrorText(stringResource(R.string.seed_passphrase_mismatch))
    }
}

@Composable
internal fun NameAndPassword(f: NewWalletForm) {
    MField(f.name, { f.name = it }, stringResource(R.string.wallet_name), isError = f.showErrors && !f.nameOk)
    if (f.showErrors && !f.nameOk) ErrorText(stringResource(R.string.wallet_name_invalid))
    Text(stringResource(R.string.password_hint), color = pal().textDim.c(), style = MaterialTheme.typography.bodySmall)
    PasswordField(f.password, { f.password = it }, stringResource(R.string.password))
    StrengthLine(f.level)
    PasswordField(f.confirm, { f.confirm = it }, stringResource(R.string.password_confirm))
    if (f.showErrors && !f.matches) ErrorText(stringResource(R.string.password_mismatch))
}

/** Weak passwords are warned about, not blocked. */
@Composable
internal fun WeakPasswordDialog(onUse: () -> Unit, onChange: () -> Unit) {
    MDialog(
        stringResource(R.string.password_warning_title), stringResource(R.string.use_anyway),
        onDismiss = onChange, onConfirm = onUse, cancel = stringResource(R.string.change_password), danger = true,
    ) { Text(stringResource(R.string.password_warning), fontSize = 15.sp) }
}
