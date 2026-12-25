package com.moneroid.app.wallet

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.HeaderButton
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.PasswordField
import com.moneroid.app.ui.ScreenPadding
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.app.ui.rememberAutoFocus
import com.moneroid.wallet.ipc.WalletCodes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The chosen wallet's password, with the keyboard already open. Also the Lock screen. */
@Composable
fun UnlockScreen(entry: WalletEntry, session: WalletSession, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // A WalletCodes value; WRONG_PASSWORD shows "Wrong password."
    var error by remember { mutableStateOf<Int?>(null) }
    var waitSeconds by remember { mutableIntStateOf(0) }

    LaunchedEffect(waitSeconds) {
        if (waitSeconds > 0) {
            delay(1000)
            waitSeconds -= 1
        }
    }

    fun open() {
        if (busy || waitSeconds > 0) return
        busy = true
        error = null
        val pw = password.toCharArray()
        scope.launch {
            val r = try {
                session.unlock(entry, pw)
            } catch (e: WalletError) {
                UnlockResult.Failed(e.code)
            } finally {
                pw.fill('\u0000')
            }
            password = ""
            busy = false
            when (r) {
                UnlockResult.Ok -> Unit
                is UnlockResult.WrongPassword -> {
                    error = WalletCodes.WRONG_PASSWORD
                    waitSeconds = r.delaySeconds.toInt()
                }
                is UnlockResult.Wait -> waitSeconds = r.remainingSeconds.toInt()
                is UnlockResult.Failed -> error = r.code
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ScreenPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        HeaderButton(onBack, Modifier.align(Alignment.Start)) { AppIcon(AppIcons.Back, stringResource(R.string.back), pal().text.c()) }
        Image(painterResource(R.drawable.monero_symbol), contentDescription = null, modifier = Modifier.padding(top = 8.dp).size(72.dp))
        Text(
            entry.name, fontSize = 24.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
        )
        PasswordField(
            password, { password = it; error = null }, label = null, placeholder = stringResource(R.string.password),
            isError = error == WalletCodes.WRONG_PASSWORD, focus = rememberAutoFocus(), onDone = ::open,
        )
        error?.let { ErrorText(if (it == WalletCodes.WRONG_PASSWORD) stringResource(R.string.password_wrong) else errorMessage(it)) }
        if (waitSeconds > 0) ErrorText(stringResource(R.string.password_wait, waitSeconds))
        MButton(stringResource(R.string.open_wallet), ::open, Modifier.fillMaxWidth(), enabled = !busy && waitSeconds == 0)
    }
    if (busy) LoadingDialog(stringResource(R.string.opening))
}
