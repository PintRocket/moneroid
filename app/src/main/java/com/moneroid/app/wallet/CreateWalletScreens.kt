package com.moneroid.app.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.moneroid.app.R
import com.moneroid.app.ui.CardShape
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.PasswordStrength
import com.moneroid.core.wallet.SeedCheck
import com.moneroid.wallet.ipc.WalletCodes
import java.security.SecureRandom
import kotlinx.coroutines.launch

// Create: name/password → seed → check 3 words → saved and open.

private enum class CreateStep { FORM, SEED, CHECK }

@Composable
fun CreateWalletFlow(session: WalletSession, onCancel: () -> Unit) {
    val scope = rememberCoroutineScope()
    val form = remember { NewWalletForm() }
    // Survives rotation through the session; never in saved instance state.
    var seed by remember { mutableStateOf(session.pendingSeed) }
    var step by rememberSaveable { mutableStateOf(CreateStep.FORM) }
    if (seed == null && step != CreateStep.FORM) step = CreateStep.FORM
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var warn by remember { mutableStateOf(false) }

    fun cancel() {
        scope.launch {
            session.discardCreated()
            onCancel()
        }
    }

    fun create() {
        busy = true
        error = null
        val pw = form.password.toCharArray()
        val pp = form.passphraseChars()
        scope.launch {
            val r = try {
                session.create(form.name.trim(), pw, pp)
            } catch (e: WalletError) {
                Result.failure(e)
            }
            busy = false
            r.onSuccess { seed = it; step = CreateStep.SEED }
                .onFailure { error = (it as? WalletError)?.code ?: WalletCodes.INTERNAL }
        }
    }

    when (step) {
        CreateStep.FORM -> ScrollColumn(stringResource(R.string.create_wallet), ::cancel) {
            NameAndPassword(form)
            PassphraseFields(form, R.string.seed_passphrase_create_hint, confirm = true)
            error?.let { ErrorText(errorMessage(it)) }
            MButton(
                stringResource(R.string.next),
                onClick = {
                    form.showErrors = true
                    if (!form.nameOk || !form.matches || !form.passphraseOk) return@MButton
                    if (PasswordStrength.shouldWarn(form.level)) warn = true else create()
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            if (warn) WeakPasswordDialog(onUse = { warn = false; create() }, onChange = { warn = false })
            if (busy) LoadingDialog(stringResource(R.string.creating))
        }
        CreateStep.SEED -> SeedScreen(seed.orEmpty(), onBack = ::cancel, onNext = { step = CreateStep.CHECK })
        CreateStep.CHECK -> SeedCheckScreen(
            words = seed.orEmpty().split(' ').filter { it.isNotEmpty() },
            onShowAgain = { step = CreateStep.SEED },
            busy = busy,
            onDone = {
                busy = true
                scope.launch {
                    val st = try { session.confirmCreated() } catch (e: WalletError) { e.code }
                    busy = false
                    if (st != WalletCodes.OK) {
                        error = st
                        step = CreateStep.FORM
                    }
                    // On success the session opens the wallet and the app shows Home.
                }
            },
        )
    }
}

@Composable
private fun SeedScreen(seed: String, onBack: () -> Unit, onNext: () -> Unit) {
    val words = seed.split(' ').filter { it.isNotEmpty() }
    ScrollColumn(stringResource(R.string.seed_title), onBack) {
        WarningBox(stringResource(R.string.seed_warning))
        SeedWords(words)
        MButton(stringResource(R.string.seed_written), onNext, Modifier.fillMaxWidth())
    }
}

/** Two columns, numbered, monospaced. FLAG_SECURE (MainActivity) blocks screenshots. */
@Composable
internal fun SeedWords(words: List<String>) {
    val half = (words.size + 1) / 2
    Row(Modifier.fillMaxWidth().background(pal().surface.c(), CardShape).padding(16.dp)) {
        for (col in 0..1) {
            Column(Modifier.weight(1f)) {
                for (i in col * half until minOf(words.size, (col + 1) * half)) {
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text("${i + 1}.", color = pal().textFaint.c(), fontFamily = RobotoMono, modifier = Modifier.width(32.dp))
                        Text(words[i], fontFamily = RobotoMono, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun SeedCheckScreen(words: List<String>, busy: Boolean, onShowAgain: () -> Unit, onDone: () -> Unit) {
    val positions = remember(words) { SeedCheck.pickPositions(words.size, SecureRandom()) }
    val typed = remember(words) { List(positions.size) { mutableStateOf("") } }
    var wrong by remember { mutableStateOf(false) }
    ScrollColumn(stringResource(R.string.seed_check_title), onShowAgain) {
        positions.forEachIndexed { k, pos ->
            MField(
                typed[k].value, { typed[k].value = it; wrong = false }, stringResource(R.string.seed_check_word, pos + 1), mono = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
            )
        }
        if (wrong) ErrorText(stringResource(R.string.seed_check_wrong))
        MButton(stringResource(R.string.finish), onClick = {
            val ok = positions.indices.all { SeedCheck.matches(words[positions[it]], typed[it].value) }
            if (ok) onDone() else wrong = true
        }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
        MButton(stringResource(R.string.seed_check_back), onShowAgain, Modifier.fillMaxWidth(), primary = false)
    }
    if (busy) LoadingDialog(stringResource(R.string.creating))
}
