package com.moneroid.app.wallet

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.unit.dp
import com.moneroid.app.R
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.PasswordStrength
import com.moneroid.wallet.ipc.WalletCodes
import kotlinx.coroutines.launch

// ---- New multisig wallet: always a fresh wallet, never a conversion

@Composable
fun CreateMultisigScreen(session: WalletSession, onCancel: () -> Unit) {
    val scope = rememberCoroutineScope()
    val form = remember { NewWalletForm() }
    var understood by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var warn by remember { mutableStateOf(false) }

    fun create() {
        busy = true
        error = null
        val pw = form.password.toCharArray()
        scope.launch {
            val st = try { session.createMultisig(form.name.trim(), pw) } catch (e: WalletError) { e.code } finally { pw.fill('\u0000') }
            busy = false
            if (st != WalletCodes.OK) error = st
        }
    }

    ScrollColumn(stringResource(R.string.create_multisig_wallet), onCancel) {
        Text(stringResource(R.string.create_multisig_intro), color = pal().textDim.c())
        WarningBox(stringResource(R.string.multisig_warning_upstream))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(understood, role = Role.Checkbox) { understood = it },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(understood, null)
            Text(stringResource(R.string.multisig_understand), modifier = Modifier.padding(start = 8.dp))
        }
        NameAndPassword(form)
        error?.let { ErrorText(errorMessage(it)) }
        MButton(
            stringResource(R.string.next),
            onClick = {
                form.showErrors = true
                if (!form.nameOk || !form.matches) return@MButton
                if (PasswordStrength.shouldWarn(form.level)) warn = true else create()
            },
            enabled = understood && !busy,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (warn) WeakPasswordDialog(onUse = { warn = false; create() }, onChange = { warn = false })
    if (busy) LoadingDialog(stringResource(R.string.creating))
}
