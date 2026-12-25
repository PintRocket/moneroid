package com.moneroid.app.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.MDialog
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.PasswordField
import com.moneroid.app.ui.StrengthLine
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.app.ui.rememberAutoFocus
import com.moneroid.app.wallet.OutputBox
import com.moneroid.app.wallet.SeedWords
import com.moneroid.app.wallet.WalletError
import com.moneroid.app.wallet.WalletSession
import com.moneroid.core.wallet.PasswordStrength
import com.moneroid.wallet.ipc.WalletCodes
import kotlinx.coroutines.launch

/** Longer multisig seeds go to a file (same limit as setup messages' QR codes). */
private const val MULTISIG_SEED_TEXT_MAX = 1500

/** A shown secret, under the group of the row that opened it. */
@Composable
internal fun Secret(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
internal fun SeedSecret(words: List<String>, isMultisig: Boolean, onSaveFile: () -> Unit) = Secret {
    WarningBox(stringResource(R.string.seed_warning))
    // A multisig seed is one long hex string, not 25 words.
    val hex = words.joinToString("")
    when {
        !isMultisig -> SeedWords(words)
        hex.length <= MULTISIG_SEED_TEXT_MAX -> OutputBox(stringResource(R.string.wallet_multisig_seed), hex)
        else -> {
            // Large groups: a plain file, after a strong warning.
            Text(stringResource(R.string.wallet_multisig_seed_long, (hex.length + 1023) / 1024), color = pal().textDim.c())
            MButton(stringResource(R.string.wallet_multisig_seed_save), onSaveFile, Modifier.fillMaxWidth())
        }
    }
}

/** [keys]: the lines of WalletSession.keys, in the order of the labels here. */
@Composable
internal fun KeysSecret(keys: List<String>) = Secret {
    val labels = listOf(R.string.keys_address, R.string.keys_view_secret, R.string.keys_view_public, R.string.keys_spend_secret, R.string.keys_spend_public)
    WarningBox(stringResource(R.string.keys_warning))
    keys.zip(labels).forEach { (key, label) -> if (key.isNotEmpty()) OutputBox(stringResource(label), key) }
}

@Composable
internal fun TextDialog(
    title: String,
    initial: String,
    valid: (String) -> Boolean,
    onDismiss: () -> Unit,
    number: Boolean = false,
    text: String? = null,
    onSave: (String) -> Unit,
) {
    var v by remember { mutableStateOf(initial) }
    MDialog(title, stringResource(R.string.save), onDismiss, onConfirm = { onSave(v) }, confirmEnabled = valid(v)) {
        text?.let { Text(it, fontSize = 15.sp, color = pal().textDim.c()) }
        MField(
            v, { v = it.replace('\n', ' ') }, label = null, placeholder = title, isError = v.isNotEmpty() && !valid(v), focus = rememberAutoFocus(),
            keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        )
    }
}

@Composable
internal fun ConfirmDialog(title: String, text: String, confirm: String, danger: Boolean = false, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    MDialog(title, confirm, onDismiss, onConfirm, danger = danger) {
        if (danger) WarningBox(text) else Text(text, fontSize = 15.sp, color = pal().textDim.c())
    }
}

/** Optional seed passphrase first; the password prompt follows. */
@Composable
internal fun SeedDialog(onDismiss: () -> Unit, onNext: (CharArray) -> Unit) {
    var use by remember { mutableStateOf(false) }
    var pp by remember { mutableStateOf("") }
    MDialog(
        stringResource(R.string.wallet_show_seed), stringResource(R.string.next), onDismiss,
        onConfirm = { onNext((if (use) pp else "").toCharArray()); pp = "" },
    ) {
        Text(stringResource(R.string.wallet_seed_passphrase_hint), fontSize = 15.sp, color = pal().textDim.c())
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(use, role = Role.Checkbox) { use = it }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(use, null)
            Text(stringResource(R.string.seed_passphrase_use), Modifier.padding(start = 12.dp))
        }
        if (use) PasswordField(pp, { pp = it }, label = null, placeholder = stringResource(R.string.seed_passphrase), focus = rememberAutoFocus())
    }
}

/** Current password, then the new one twice, with the strength meter (weak: warn, don't block). */
@Composable
internal fun ChangePasswordDialog(session: WalletSession, onDismiss: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val level = PasswordStrength.assess(new.toCharArray())
    val wrong = stringResource(R.string.password_wrong)
    val wait = stringResource(R.string.password_wait)
    val mismatch = stringResource(R.string.password_mismatch)
    val failed = stringResource(R.string.wallet_error)

    fun save() {
        if (new != confirm) { error = mismatch; return }
        busy = true
        val a = old.toCharArray()
        val b = new.toCharArray()
        scope.launch {
            val st = try { session.changePassword(a, b) } catch (e: WalletError) { e.code } finally { a.fill('\u0000'); b.fill('\u0000') }
            busy = false
            when (st) {
                WalletCodes.OK -> { old = ""; new = ""; confirm = ""; onDone() }
                WalletCodes.WRONG_PASSWORD -> { val w = session.passwordWait(); error = if (w > 0) wait.format(w) else wrong }
                else -> error = failed.format(st)
            }
        }
    }
    MDialog(stringResource(R.string.wallet_change_password), stringResource(R.string.save), onDismiss, ::save, confirmEnabled = old.isNotEmpty(), busy = busy) {
        PasswordField(old, { old = it }, stringResource(R.string.password_current), focus = rememberAutoFocus())
        PasswordField(new, { new = it }, stringResource(R.string.password_new))
        StrengthLine(level)
        PasswordField(confirm, { confirm = it }, stringResource(R.string.password_confirm))
        error?.let { ErrorText(it) }
    }
}
