package com.moneroid.app.wallet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.moneroid.app.AppGraph
import com.moneroid.app.R
import com.moneroid.app.node.SyncStatus
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.Hint
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.QrCode
import com.moneroid.app.ui.ScreenPadding
import com.moneroid.app.ui.TitleRow
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.Amount
import com.moneroid.core.wallet.Format
import com.moneroid.core.wallet.MerchantSale
import com.moneroid.wallet.ipc.WalletCodes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A sale in progress: a fresh subaddress of [account] and the amount asked for (0 = any). */
private data class Sale(val index: Int, val amount: Long, val uri: String)

/**
 * Merchant view (after Monero GUI's merchant page): for a shop counter. No balance
 * and no history, only the current sale: amount, QR code, and whether it was paid. Each sale
 * gets a fresh subaddress, so payments can't be confused with earlier ones. The screen stays
 * on; the usual sync (every 20 s while connected) brings payments in.
 */
@Composable
fun MerchantScreen(account: Int, session: WalletSession, sync: SyncStatus, onExit: () -> Unit) {
    val p = pal()
    val scope = rememberCoroutineScope()
    val revision by session.revision.collectAsState()
    var amountText by rememberSaveable { mutableStateOf("") }
    var sale by remember { mutableStateOf<Sale?>(null) }
    var state by remember { mutableStateOf<MerchantSale.State>(MerchantSale.State.Waiting) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    val connected = sync is SyncStatus.Synced || sync is SyncStatus.Syncing
    val saleLabel = stringResource(R.string.merchant_sale_label)

    // Leaving needs the wallet password, and the inactivity lock pauses meanwhile:
    // a customer can't walk off into the wallet, and the counter doesn't lock.
    val prompt = rememberPasswordPrompt(session)
    val leaveTitle = stringResource(R.string.merchant_leave_title)
    val leave = {
        prompt.ask(leaveTitle) { pw ->
            val r = session.keys(pw)
            r.text?.fill(0)
            if (r.status == WalletCodes.OK) onExit()
            r.status
        }
    }
    BackHandler(onBack = leave)
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        AppGraph.merchantOpen = true
        onDispose {
            view.keepScreenOn = false
            AppGraph.merchantOpen = false
        }
    }
    PasswordPromptDialog(prompt)

    // Payments to the sale's subaddress: re-read after each sync step, and every few seconds.
    LaunchedEffect(sale, revision) {
        val s = sale ?: return@LaunchedEffect
        while (true) {
            val h = runCatching { session.history(account) }.getOrNull()
            if (h != null) {
                val payments = h.rows.filter { it.incoming && !it.failed && s.index in it.subaddresses }
                    .map { MerchantSale.Payment(it.amount, it.pending, it.height) }
                state = MerchantSale.state(s.amount, payments, h.walletHeight)
            }
            delay(5_000)
        }
    }

    fun newSale(amount: Long) {
        busy = true
        error = null
        scope.launch {
            val label = saleLabel.format(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date()))
            val st = try { session.addSubaddress(account, label) } catch (e: WalletError) { e.code }
            val sub = if (st == WalletCodes.OK) session.open.value?.activity?.get(account)?.subaddresses?.maxByOrNull { it.index } else null
            val uri = sub?.let { runCatching { session.paymentUri(account, it.index, amount, "", "") }.getOrNull() }
            busy = false
            if (sub == null || uri == null) { error = if (st == WalletCodes.OK) WalletCodes.INTERNAL else st; return@launch }
            state = MerchantSale.State.Waiting
            sale = Sale(sub.index, amount, uri)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TitleRow(stringResource(R.string.merchant_title), leave)
        if (!connected) WarningBox(stringResource(R.string.merchant_not_connected))
        val s = sale
        if (s == null) {
            Text(stringResource(R.string.merchant_intro), color = p.textDim.c())
            val amount = if (amountText.isBlank()) 0L else Amount.parseXmr(amountText)
            MField(
                amountText, { amountText = it }, stringResource(R.string.receive_amount), mono = true, isError = amount == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            if (amount == null) ErrorText(stringResource(R.string.receive_amount_invalid)) else Hint(stringResource(R.string.merchant_amount_hint))
            MButton(
                stringResource(R.string.merchant_new_sale),
                { amount?.let { newSale(it) } },
                Modifier.fillMaxWidth(), enabled = amount != null && !busy,
            )
        } else {
            Text(
                if (s.amount > 0) stringResource(R.string.amount_xmr, Format.xmrFull(s.amount)) else stringResource(R.string.merchant_any_amount),
                style = MaterialTheme.typography.headlineMedium, modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            QrCode(s.uri, stringResource(R.string.receive_qr), Modifier.align(Alignment.CenterHorizontally))
            when (val st = state) {
                MerchantSale.State.Waiting -> Text(stringResource(R.string.merchant_waiting), color = p.textDim.c(), style = MaterialTheme.typography.titleMedium)
                is MerchantSale.State.Partial -> Text(
                    stringResource(R.string.merchant_partial, Format.xmrFull(st.received)),
                    color = p.error.c(), style = MaterialTheme.typography.titleMedium,
                )
                is MerchantSale.State.Paid -> Column {
                    Text(stringResource(R.string.merchant_paid, Format.xmrFull(st.received)), color = p.positive.c(), style = MaterialTheme.typography.headlineSmall)
                    Text(
                        if (st.confirmations == 0L) stringResource(R.string.merchant_unconfirmed)
                        else pluralStringResource(R.plurals.merchant_confirmations, st.confirmations.coerceAtMost(1000).toInt(), st.confirmations),
                        color = p.textDim.c(),
                    )
                }
            }
            MButton(stringResource(R.string.merchant_next_sale), { sale = null; amountText = "" }, Modifier.fillMaxWidth(), primary = false)
        }
        error?.let { ErrorText(stringResource(R.string.wallet_error, it)) }
        Text(stringResource(R.string.merchant_exit_hint), color = p.textDim.c(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
    }
    if (busy) LoadingDialog(stringResource(R.string.saving))
}
