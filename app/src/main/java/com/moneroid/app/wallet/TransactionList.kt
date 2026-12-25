package com.moneroid.app.wallet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ButtonShape
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.HeaderButton
import com.moneroid.app.ui.LoadingBlock
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.Toast
import com.moneroid.app.ui.TonalButton
import com.moneroid.app.ui.TurningChevron
import com.moneroid.app.ui.c
import com.moneroid.app.ui.copySensitive
import com.moneroid.app.ui.pal
import com.moneroid.app.ui.rememberAutoFocus
import com.moneroid.core.wallet.Format
import com.moneroid.core.wallet.Pages
import com.moneroid.core.wallet.TxStatus
import com.moneroid.wallet.ipc.WalletCodes
import com.moneroid.wallet.ipc.WalletSubaddress
import com.moneroid.wallet.ipc.WalletTx
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Identifies a row: the same transaction can be in the list once as received and once as sent. */
internal fun WalletTx.key(): String = "$txid/$incoming"

internal fun WalletTx.status(walletHeight: Long): TxStatus =
    TxStatus.of(incoming, pending, failed, unlocked, height, walletHeight)

/**
 * Home's foldable list, [PAGE_ROWS] rows a page, with a search and a filter. What is filtered by
 * always shows: as a number on the filter button and, unfolded, as chips. [open] is remembered by the caller.
 * A tapped row unfolds its details in place, as in Monero GUI; several can be open.
 */
@Composable
internal fun TransactionList(
    account: Int, session: WalletSession, open: Boolean, onToggle: (Boolean) -> Unit, onProve: (ProveRequest) -> Unit, modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wallet by session.open.collectAsState()
    val history = wallet?.activity?.get(account)?.history
    val subs = wallet?.activity?.get(account)?.subaddresses.orEmpty()
    val contacts = wallet?.contacts.orEmpty()
    var searching by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(TransactionFilter()) }
    val all = history?.rows.orEmpty()
    val shown = remember(history, filter) { filter.apply(all, history?.walletHeight ?: 0) }
    var page by rememberSaveable(account, filter) { mutableIntStateOf(0) }
    val pages = Pages(shown, PAGE_ROWS)
    val current = pages.nearest(page)

    var unfolded by rememberSaveable(account) { mutableStateOf(emptyList<String>()) }
    var detailsOf by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<WalletTx?>(null) }
    val txKeys = remember { mutableStateMapOf<String, String>() } // revealed ones, until the row is folded; memory only
    var error by remember { mutableStateOf<Int?>(null) }
    var copied by remember { mutableIntStateOf(0) }
    LaunchedEffect(copied) { if (copied > 0) { delay(2_500); copied = 0 } }
    val prompt = rememberPasswordPrompt(session)
    val showKey = stringResource(R.string.tx_show_key)
    val copyLabel = stringResource(R.string.transactions)

    fun toggle(t: WalletTx) {
        val key = t.key()
        if (key in unfolded) { unfolded -= key; txKeys -= t.txid } else unfolded += key
    }
    fun actions(t: WalletTx) = TransactionActions(
        copy = { copySensitive(context, copyLabel, it); copied++ },
        revealKey = {
            prompt.ask(showKey) { pw ->
                val r = session.txKey(pw, t.txid)
                val text = r.text
                when {
                    r.status == WalletCodes.OK && text != null -> { txKeys[t.txid] = String(text, Charsets.UTF_8); text.fill(0) }
                    r.status == WalletCodes.NOT_FOUND -> txKeys[t.txid] = ""
                    r.status != WalletCodes.WRONG_PASSWORD -> error = r.status
                }
                r.status
            }
        },
        editNote = { editing = t },
        showAll = { detailsOf = t.key() },
        prove = t.recipients().firstOrNull()?.let { to -> { onProve(ProveRequest(ProofKind.PAYMENT, t.txid, to)) } },
    )

    Column(modifier.fillMaxWidth()) {
        ListHeader(
            open, searching, filter.active.size, onToggle = { onToggle(!open) },
            onSearch = {
                searching = !searching || !open
                if (!searching) filter = filter.copy(query = "")
                onToggle(true)
            },
            onFilter = { choosing = true; onToggle(true) },
        )
        if (open) {
            if (searching) SearchField(filter.query) { filter = filter.copy(query = it) }
            ActiveFilters(filter, { filter = it }, Modifier.padding(top = 4.dp, bottom = 8.dp))
            val list = key(current) { rememberLazyListState() } // each page starts at its top
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), list) {
                when {
                    history == null -> item { LoadingBlock() }
                    all.isEmpty() -> item { EmptyLine(stringResource(R.string.transactions_empty)) }
                    shown.isEmpty() -> item { NoMatch { filter = TransactionFilter(); searching = false } }
                    else -> items(pages.rows(current), key = { it.key() }) { t ->
                        val isOpen = t.key() in unfolded
                        TxRow(t, history.walletHeight, subs, isOpen, { toggle(t) }) {
                            TransactionDetails(t, history.walletHeight, subs, contacts, txKeys[t.txid], actions(t))
                        }
                    }
                }
                if (history?.truncated == true && current == pages.count - 1) item {
                    Text(stringResource(R.string.tx_truncated), color = pal().textFaint.c(), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                }
            }
            error?.let { Box(Modifier.padding(horizontal = 20.dp)) { ErrorText(stringResource(R.string.wallet_error, it)) } }
            if (copied > 0) Toast(stringResource(R.string.copied), Modifier.padding(vertical = 8.dp))
            if (pages.count > 1) Pager(current, pages.count) { page = it }
        }
    }
    if (choosing) TransactionFilterSheet(filter, shown.size, { filter = it }) { choosing = false }
    all.firstOrNull { it.key() == detailsOf }?.let { t -> TransactionDetailsDialog(t, subs, txKeys[t.txid], actions(t)) { detailsOf = null } }
    editing?.let { t ->
        DescriptionDialog(t.note, onDismiss = { editing = null }) { note ->
            editing = null
            scope.launch {
                val st = try { session.setTxNote(t.txid, note) } catch (e: WalletError) { e.code }
                error = st.takeIf { it != WalletCodes.OK }
            }
        }
    }
    PasswordPromptDialog(prompt)
}

@Composable
private fun ListHeader(open: Boolean, searching: Boolean, filters: Int, onToggle: () -> Unit, onSearch: () -> Unit, onFilter: () -> Unit) {
    val p = pal()
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.heightIn(min = 44.dp).clip(ButtonShape).clickable(role = Role.Button, onClick = onToggle).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.transactions), fontSize = 15.sp, fontWeight = FontWeight.Medium)
            TurningChevron(if (open) 0f else -90f)
        }
        Spacer(Modifier.weight(1f))
        HeaderButton(onSearch) {
            AppIcon(AppIcons.Search, stringResource(R.string.tx_search_open), (if (searching && open) p.accentText else p.text).c(), Modifier.size(20.dp))
        }
        val description = if (filters == 0) stringResource(R.string.tx_filter) else pluralStringResource(R.plurals.filter_active, filters, filters)
        HeaderButton(onFilter, Modifier.semantics { contentDescription = description }) {
            AppIcon(AppIcons.Filter, null, (if (filters > 0) p.accentText else p.text).c(), Modifier.size(20.dp))
            if (filters > 0) {
                Box(Modifier.offset(x = 9.dp, y = (-9).dp).size(17.dp).background(p.accent.c(), CircleShape), contentAlignment = Alignment.Center) {
                    Text("$filters", fontSize = 11.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = p.onAccent.c())
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    MField(
        query, onChange, label = null, Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp), placeholder = stringResource(R.string.tx_search),
        focus = rememberAutoFocus(), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        trailing = if (query.isEmpty()) null else ({
            HeaderButton({ onChange("") }) { AppIcon(AppIcons.Close, stringResource(R.string.tx_search_clear), pal().textDim.c(), Modifier.size(18.dp)) }
        }),
    )
}

/** Filters or a search that leave nothing: says so and offers the way back. */
@Composable
private fun NoMatch(onClear: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        EmptyLine(stringResource(R.string.tx_no_match))
        TonalButton(stringResource(R.string.filter_show_all), onClear)
    }
}

/** "‹ 2 / 7 ›" under a paged list. */
@Composable
private fun Pager(page: Int, count: Int, onPage: (Int) -> Unit) {
    val p = pal()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
        HeaderButton({ onPage(page - 1) }, enabled = page > 0) {
            AppIcon(AppIcons.ChevronLeft, stringResource(R.string.page_previous), (if (page > 0) p.text else p.textFaint).c().copy(alpha = if (page > 0) 1f else 0.5f))
        }
        Text("${page + 1} / $count", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = p.textDim.c(), textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 64.dp))
        HeaderButton({ onPage(page + 1) }, enabled = page < count - 1) {
            AppIcon(AppIcons.ChevronRight, stringResource(R.string.page_next), (if (page < count - 1) p.text else p.textFaint).c().copy(alpha = if (page < count - 1) 1f else 0.5f))
        }
    }
}

private const val PAGE_ROWS = 10

@Composable
private fun EmptyLine(text: String) {
    Text(text, fontSize = 14.sp, color = pal().textDim.c(), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp))
}

@Composable
private fun TxRow(t: WalletTx, walletHeight: Long, subs: List<WalletSubaddress>, isOpen: Boolean, onToggle: () -> Unit, details: @Composable () -> Unit) {
    val p = pal()
    val color = (if (t.incoming) p.positive else p.text).c()
    val background by animateColorAsState(if (isOpen) p.surface.c() else p.surface.c().copy(alpha = 0f), label = "row")
    Column(Modifier.fillMaxWidth().background(background)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.tx_details), role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = if (isOpen) "expanded" else "collapsed" }
                .padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(36.dp).background(p.line.c(), CircleShape), contentAlignment = Alignment.Center) {
                AppIcon(
                    if (t.incoming) AppIcons.TxIn else AppIcons.TxOut,
                    stringResource(if (t.incoming) R.string.tx_received else R.string.tx_sent),
                    color, Modifier.size(18.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(signedAmount(t), fontFamily = RobotoMono, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = color, modifier = Modifier.weight(1f), maxLines = 1)
                    Text(date(t), fontSize = 12.sp, color = p.textDim.c())
                }
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(detailLine(t, subs), color = p.textDim.c(), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    StatusBadge(t.status(walletHeight), TxStatus.confirmations(walletHeight, t.height))
                }
            }
            TurningChevron(if (isOpen) 180f else 0f, Modifier.align(Alignment.CenterVertically))
        }
        AnimatedVisibility(isOpen) { Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 18.dp)) { details() } }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.line.c()))
    }
}

@Composable
private fun signedAmount(t: WalletTx) = (if (t.incoming) "+" else "−") + Format.xmrGrouped(t.amount)

@Composable
private fun detailLine(t: WalletTx, subs: List<WalletSubaddress>): String = when {
    t.note.isNotBlank() -> t.note
    t.pending -> stringResource(R.string.tx_pending)
    t.incoming -> t.subaddresses.joinToString(", ") { i -> subs.firstOrNull { it.index == i }?.let { subaddressCaption(it) } ?: "#$i" }
    t.destinationAddresses.isNotEmpty() -> stringResource(R.string.tx_to, Format.shortAddress(t.destinationAddresses.first()))
    else -> "" // sent before a restore: the recipient isn't known
}

/** "Today 11:52", otherwise "Dec 18, 09:41" (the year only when it isn't this year). */
@Composable
private fun date(t: WalletTx): String {
    if (t.timestamp <= 0) return ""
    val locale = LocalConfiguration.current.locales[0]
    val then = Calendar.getInstance().apply { timeInMillis = t.timestamp * 1000 }
    val now = Calendar.getInstance()
    val sameYear = then.get(Calendar.YEAR) == now.get(Calendar.YEAR)
    val time = android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(then.time)
    return if (sameYear && then.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)) {
        stringResource(R.string.tx_today, time)
    } else {
        val skeleton = if (sameYear) "MMMd" else "yMMMd"
        SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(then.time) + ", " + time
    }
}

@Composable
private fun StatusBadge(s: TxStatus, confirmations: Long) {
    val p = pal()
    val (text, color) = when (s) {
        TxStatus.Pending -> stringResource(R.string.tx_pending) to p.pending
        TxStatus.Failed -> stringResource(R.string.tx_failed) to p.error
        TxStatus.TimeLocked -> stringResource(R.string.tx_locked) to p.pending
        is TxStatus.Locked -> TxStatus.shortConfirmations(confirmations) to p.pending
        is TxStatus.Confirmed, TxStatus.Unlocked -> TxStatus.shortConfirmations(confirmations) to p.textFaint
    }
    if (text != null) Text(text, color = color.c(), fontSize = 12.sp)
}
