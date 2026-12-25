package com.moneroid.app.wallet

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.CardShape
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.ListGroup
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.QrCode
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.Segmented
import com.moneroid.app.ui.SubHeading
import com.moneroid.app.ui.TitleRow
import com.moneroid.app.ui.Toast
import com.moneroid.app.ui.TonalButton
import com.moneroid.app.ui.c
import com.moneroid.app.ui.copySensitive
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.Amount
import com.moneroid.core.wallet.Format
import com.moneroid.wallet.ipc.WalletCodes
import com.moneroid.wallet.ipc.WalletSubaddress
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Receive (docs/UI.md). Nothing here touches the network. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReceiveScreen(account: Int, session: WalletSession, onBack: () -> Unit) {
    val p = pal()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wallet by session.open.collectAsState()
    var selected by rememberSaveable(account) { mutableIntStateOf(0) }
    var request by rememberSaveable { mutableStateOf(false) }
    var amountText by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var uri by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<WalletSubaddress?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    var copied by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(3000); copied = false } }

    val list = wallet?.activity?.get(account)?.subaddresses.orEmpty()
    val current = list.firstOrNull { it.index == selected } ?: list.firstOrNull()
    val amount = if (amountText.isBlank()) 0L else Amount.parseXmr(amountText)
    val labelOk = { s: String -> s.toByteArray(Charsets.UTF_8).size <= WalletCodes.MAX_LABEL_BYTES }
    val requestValid = amount != null && labelOk(description) && labelOk(name)
    LaunchedEffect(current?.address, request, amount, description, name) {
        uri = if (current != null && request && requestValid) {
            runCatching { session.paymentUri(account, current.index, amount!!, description.trim(), name.trim()) }.getOrNull()
        } else null
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TitleRow(stringResource(R.string.receive), onBack)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Segmented(
                    listOf(stringResource(R.string.receive_tab_address), stringResource(R.string.receive_tab_request)),
                    if (request) 1 else 0, { request = it == 1 },
                )
                if (current == null) {
                    Text(stringResource(R.string.receive_unavailable), color = p.textDim.c())
                    return@Column
                }

                Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val shown = if (request) uri else current.address
                    if (shown != null) QrCode(shown, stringResource(R.string.receive_qr))
                    else Box(Modifier.size(220.dp).background(p.surface.c(), CardShape)) // keeps the fields below in place
                    Text(subaddressCaption(current), fontSize = 18.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                    if (shown != null) {
                        val label = stringResource(if (request) R.string.receive_copy_request else R.string.receive_copy_address)
                        CopyableText(shown, label) { copySensitive(context, label, shown); copied = true }
                    }
                }
                if (request) {
                    MField(
                        amountText, { amountText = it }, label = stringResource(R.string.receive_amount), mono = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), isError = amount == null,
                    )
                    if (amount == null) ErrorText(stringResource(R.string.receive_amount_invalid))
                    MField(description, { description = it.replace('\n', ' ') }, label = stringResource(R.string.receive_description), isError = !labelOk(description))
                    MField(name, { name = it.replace('\n', ' ') }, label = stringResource(R.string.receive_name), isError = !labelOk(name))
                }

                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SubHeading(stringResource(R.string.receive_addresses), Modifier.weight(1f))
                    TonalButton(stringResource(R.string.receive_new), { creating = true }, icon = AppIcons.Plus)
                }
                ListGroup {
                    for (s in list.asReversed()) { // newest first: the one to hand out next is on top
                        val isSel = s.index == current.index
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 60.dp)
                                .background((if (isSel) p.selected else p.surface).c())
                                .combinedClickable(onClick = { selected = s.index }, onLongClick = { if (s.index != 0) renaming = s }) // #0's label is the account's: renamed in Accounts
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(subaddressCaption(s), fontSize = 15.sp, color = (if (isSel) p.onSelected else p.text).c(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(Format.shortAddress(s.address), fontFamily = RobotoMono, color = (if (isSel) p.onSelected else p.textDim).c(), fontSize = 13.sp)
                            }
                            Text(
                                stringResource(if (s.used) R.string.receive_used else R.string.receive_unused),
                                color = (if (isSel) p.onSelected else if (s.used) p.textDim else p.positive).c(), fontSize = 12.sp,
                            )
                        }
                    }
                }
                error?.let { ErrorText(stringResource(R.string.wallet_error, it)) }
            }
        }
        if (copied) Toast(stringResource(R.string.copied), Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
    }

    fun run(call: suspend () -> Int) {
        busy = true
        scope.launch {
            val st = try { call() } catch (e: WalletError) { e.code }
            busy = false
            error = st.takeIf { it != WalletCodes.OK }
        }
    }
    if (creating) {
        LabelDialog(stringResource(R.string.receive_new_title), "", onDismiss = { creating = false }) { label ->
            creating = false
            selected = list.size // the new one
            run { session.addSubaddress(account, label) }
        }
    }
    renaming?.let { s ->
        LabelDialog(stringResource(R.string.receive_rename), s.label, onDismiss = { renaming = null }) { label ->
            renaming = null
            run { session.setSubaddressLabel(account, s.index, label) }
        }
    }
    if (busy) LoadingDialog(stringResource(R.string.saving))
}

/**
 * An address or link: a tap copies all of it, touch and hold selects a part. Not [clickable],
 * which would also count the end of a touch and hold as a tap.
 */
@Composable
private fun CopyableText(text: String, label: String, onCopy: () -> Unit) {
    val copy by rememberUpdatedState(onCopy)
    SelectionContainer {
        Text(
            text, fontFamily = RobotoMono, fontSize = 14.sp, lineHeight = 21.sp, textAlign = TextAlign.Center,
            modifier = Modifier
                .semantics { onClick(label) { copy(); true } }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        if (withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() } != null) copy()
                    }
                }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

/** "#3 Shop" or "#3"; #0 is the account's main address. */
internal fun subaddressCaption(s: WalletSubaddress): String =
    if (s.label.isBlank()) "#${s.index}" else "#${s.index} ${s.label}"
