package com.moneroid.app.wallet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.moneroid.app.R
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.MDialog
import com.moneroid.app.ui.PasswordField
import com.moneroid.app.ui.rememberAutoFocus
import com.moneroid.wallet.ipc.WalletCodes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The wallet password, asked before every proof, signature, transaction key, seed or key
 * display. The wallet process checks it; wrong ones share the
 * session's growing delays ([WalletSession.passwordWait]).
 */
@Stable
class PasswordPrompt internal constructor(private val scope: CoroutineScope, private val session: WalletSession) {
    internal var title by mutableStateOf<String?>(null)
    internal var error by mutableStateOf<String?>(null)
    internal var busy by mutableStateOf(false)
    private var action: (suspend (CharArray) -> Int)? = null

    /** Shows the dialog; [action] gets the password (zeroed afterwards) and returns a WalletCodes status. */
    fun ask(title: String, action: suspend (CharArray) -> Int) {
        this.title = title
        this.error = null
        this.action = action
    }

    internal fun dismiss() {
        if (busy) return
        title = null
        action = null
    }

    internal fun submit(pw: CharArray, wrong: String, wait: String) {
        val a = action ?: return
        busy = true
        scope.launch {
            val st = try {
                a(pw)
            } catch (e: WalletError) {
                e.code
            } finally {
                pw.fill('\u0000')
                busy = false
            }
            if (st == WalletCodes.WRONG_PASSWORD) {
                val w = session.passwordWait()
                error = if (w > 0) wait.format(w) else wrong
            } else {
                title = null
                action = null
            }
        }
    }
}

@Composable
fun rememberPasswordPrompt(session: WalletSession): PasswordPrompt {
    val scope = rememberCoroutineScope()
    return remember(session) { PasswordPrompt(scope, session) }
}

/** The app's one password pop-up. Shows the loading animation while the wallet works. */
@Composable
fun PasswordPromptDialog(prompt: PasswordPrompt) {
    val title = prompt.title ?: return
    var text by remember { mutableStateOf("") }
    val wrong = stringResource(R.string.password_wrong)
    val wait = stringResource(R.string.password_wait)
    fun submit() {
        if (prompt.busy) return
        prompt.submit(text.toCharArray(), wrong, wait)
        text = ""
    }
    MDialog(title, stringResource(R.string.ok), onDismiss = prompt::dismiss, onConfirm = ::submit, busy = prompt.busy) {
        PasswordField(
            text, { text = it; prompt.error = null }, label = null, placeholder = stringResource(R.string.password),
            isError = prompt.error != null, focus = rememberAutoFocus(), onDone = ::submit,
        )
        prompt.error?.let { ErrorText(it) }
    }
}
