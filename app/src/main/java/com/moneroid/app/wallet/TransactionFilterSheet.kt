package com.moneroid.app.wallet

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ChipTabs
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.MSheet
import com.moneroid.app.ui.PressableRow
import com.moneroid.app.ui.RowButton
import com.moneroid.app.ui.SheetTitle
import com.moneroid.app.ui.TonalButton
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.Format
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Everything the list can be filtered by. It filters at once; the button says how many are left and closes. */
@Composable
internal fun TransactionFilterSheet(filter: TransactionFilter, matches: Int, onChange: (TransactionFilter) -> Unit, onDismiss: () -> Unit) {
    MSheet(onDismiss) { close ->
        SheetTitle(stringResource(R.string.tx_filter)) {
            RowButton(stringResource(R.string.filter_clear), { onChange(filter.cleared()) }, enabled = filter != filter.cleared())
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Choice(R.string.filter_type, TxDirection.entries, filter.direction, { directionName(it) }) { onChange(filter.copy(direction = it)) }
            Choice(R.string.filter_status, TxState.entries, filter.state, { stateName(it) }) { onChange(filter.copy(state = it)) }
            Choice(R.string.filter_period, TxPeriod.entries, filter.period, { periodName(it) }) { onChange(filter.copy(period = it)) }
            if (filter.period == TxPeriod.CUSTOM) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DateButton(R.string.filter_from, filter.from, Modifier.weight(1f), latest = filter.to) { onChange(filter.copy(from = it)) }
                    DateButton(R.string.filter_to, filter.to, Modifier.weight(1f), earliest = filter.from) { onChange(filter.copy(to = it)) }
                }
            }
            Column {
                GroupTitle(R.string.filter_amount)
                val low = filter.min
                val high = filter.max
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AmountField(R.string.filter_min, filter.minText, low == null, Modifier.weight(1f)) { onChange(filter.copy(minText = it)) }
                    AmountField(R.string.filter_max, filter.maxText, high == null || (low != null && low > high), Modifier.weight(1f)) { onChange(filter.copy(maxText = it)) }
                }
            }
        }
        MButton(
            if (matches == 0) stringResource(R.string.tx_no_match) else pluralStringResource(R.plurals.filter_show, matches, matches),
            { close {} }, Modifier.fillMaxWidth().padding(20.dp), enabled = matches > 0,
        )
    }
}

/** The filters in use, above the list: tap one to remove it. */
@Composable
internal fun ActiveFilters(filter: TransactionFilter, onChange: (TransactionFilter) -> Unit, modifier: Modifier = Modifier) {
    val active = filter.active
    if (active.isEmpty()) return
    val p = pal()
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (group in active) {
            val name = when (group) {
                FilterGroup.DIRECTION -> directionName(filter.direction)
                FilterGroup.STATE -> stateName(filter.state)
                FilterGroup.PERIOD -> if (filter.period == TxPeriod.CUSTOM) range(filter.from?.let { shortDate(it) }, filter.to?.let { shortDate(it) }) else periodName(filter.period)
                FilterGroup.AMOUNT -> stringResource(R.string.amount_xmr, range(filter.min?.let { Format.xmrFull(it) }, filter.max?.let { Format.xmrFull(it) }))
            }
            val remove = stringResource(R.string.filter_remove, name)
            PressableRow({ onChange(filter.without(group)) }, p.selected.c(), Modifier.heightIn(min = 40.dp).semantics { contentDescription = remove }, shape = CircleShape, horizontalPadding = 14.dp) {
                Text(name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = p.onSelected.c(), maxLines = 1)
                AppIcon(AppIcons.Close, null, p.onSelected.c(), Modifier.size(16.dp))
            }
        }
        if (active.size > 1) RowButton(stringResource(R.string.filter_clear), { onChange(filter.cleared()) })
    }
}

@Composable
private fun <T> Choice(@StringRes title: Int, options: List<T>, selected: T, name: @Composable (T) -> String, onSelect: (T) -> Unit) {
    Column {
        GroupTitle(title)
        ChipTabs(options.map { name(it) }, options.indexOf(selected), { onSelect(options[it]) }, minHeight = 42, role = Role.RadioButton)
    }
}

@Composable
private fun GroupTitle(@StringRes title: Int) {
    Text(stringResource(title), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = pal().textDim.c(), modifier = Modifier.padding(bottom = 8.dp).semantics { heading() })
}

@Composable
private fun AmountField(@StringRes label: Int, text: String, isInvalid: Boolean, modifier: Modifier, onChange: (String) -> Unit) {
    MField(
        text, onChange, label = null, modifier, mono = true, placeholder = stringResource(label), isError = text.isNotBlank() && isInvalid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

/** Opens Android's calendar; days that would turn the range around can't be picked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateButton(@StringRes label: Int, day: LocalDate?, modifier: Modifier, earliest: LocalDate? = null, latest: LocalDate? = null, onPick: (LocalDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    TonalButton(day?.let { shortDate(it) } ?: stringResource(label), { picking = true }, modifier, minHeight = 52, icon = AppIcons.Calendar)
    if (!picking) return
    // The picker counts in UTC days, whatever the time zone.
    val state = rememberDatePickerState(
        initialSelectedDateMillis = day?.let { it.toEpochDay() * DAY_MS },
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                val d = LocalDate.ofEpochDay(utcTimeMillis / DAY_MS)
                return d <= LocalDate.now() && (earliest == null || d >= earliest) && (latest == null || d <= latest)
            }
        },
    )
    DatePickerDialog(
        onDismissRequest = { picking = false },
        confirmButton = {
            val picked = state.selectedDateMillis
            RowButton(stringResource(R.string.ok), { picking = false; if (picked != null) onPick(LocalDate.ofEpochDay(picked / DAY_MS)) }, enabled = picked != null)
        },
        dismissButton = { RowButton(stringResource(R.string.cancel), { picking = false }) },
    ) { DatePicker(state, showModeToggle = false) }
}

private const val DAY_MS = 86_400_000L

private fun shortDate(day: LocalDate): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(day)

/** "1 – 5", "≥ 1" or "≤ 5". */
private fun range(low: String?, high: String?): String = when {
    low != null && high != null -> if (low == high) low else "$low – $high"
    low != null -> "≥ $low"
    else -> "≤ ${high.orEmpty()}"
}

@Composable
private fun directionName(d: TxDirection) = stringResource(
    when (d) {
        TxDirection.ANY -> R.string.tx_all
        TxDirection.RECEIVED -> R.string.tx_received
        TxDirection.SENT -> R.string.tx_sent
    },
)

@Composable
private fun stateName(s: TxState) = stringResource(
    when (s) {
        TxState.ANY -> R.string.tx_all
        TxState.PENDING -> R.string.tx_pending
        TxState.CONFIRMED -> R.string.filter_confirmed
        TxState.FAILED -> R.string.tx_failed
    },
)

@Composable
private fun periodName(p: TxPeriod) = stringResource(
    when (p) {
        TxPeriod.ANY -> R.string.filter_any_time
        TxPeriod.WEEK -> R.string.filter_week
        TxPeriod.MONTH -> R.string.filter_month
        TxPeriod.YEAR -> R.string.filter_year
        TxPeriod.CUSTOM -> R.string.filter_custom
    },
)
