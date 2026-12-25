package com.moneroid.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.moneroid.app.R
import kotlinx.coroutines.launch

/**
 * The app's one pop-up: a card over the blurred screen, with Cancel and the action side by side.
 * [cancel] null: nothing to decide, one button. [busy] shows the loading animation in place of
 * [content] and keeps the pop-up open.
 */
@Composable
fun MDialog(
    title: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    cancel: String? = stringResource(R.string.cancel),
    confirmEnabled: Boolean = true,
    danger: Boolean = false,
    busy: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = pal()
    // Own margins: the platform's default width can fill a phone's screen.
    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BlurBackdrop()
        Column(
            Modifier.padding(horizontal = 24.dp).widthIn(max = 440.dp).fillMaxWidth().background(p.surface.c(), SheetShape).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { heading() })
            if (busy) {
                Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) { LoadingMark() }
                return@Column
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = content,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (cancel != null) MButton(cancel, onDismiss, Modifier.weight(1f), primary = false)
                MButton(confirm, onConfirm, Modifier.weight(1f), enabled = confirmEnabled, danger = danger)
            }
        }
    }
}

/**
 * A panel that slides up from the bottom over the blurred screen. [content] gets a function
 * that slides it down again and then runs the given action.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.(close: (then: () -> Unit) -> Unit) -> Unit) {
    val p = pal()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = p.surface.c(),
        contentColor = p.text.c(),
        shape = SheetTopShape,
        dragHandle = {
            Box(Modifier.padding(vertical = 12.dp).width(36.dp).height(4.dp).background(p.textFaint.c().copy(alpha = 0.5f), CircleShape))
        },
    ) {
        BlurBackdrop()
        content { then -> scope.launch { state.hide() }.invokeOnCompletion { onDismiss(); then() } }
    }
}

/** Title of an [MSheet], with an optional action on the right. */
@Composable
fun SheetTitle(title: String, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, bottom = 12.dp).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).semantics { heading() })
        action?.invoke()
    }
}

/** One choice out of [options], in a panel from the bottom: language, auto-lock, priority. */
@Composable
fun ChoiceSheet(title: String, options: List<String>, selected: Int, onDismiss: () -> Unit, onSelect: (Int) -> Unit) {
    val p = pal()
    MSheet(onDismiss) { close ->
        SheetTitle(title)
        Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 16.dp).selectableGroup()) {
            options.forEachIndexed { i, name ->
                val on = i == selected
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(ButtonShape)
                        .background(if (on) p.selected.c() else p.surface.c())
                        .selectable(on, role = Role.RadioButton) { close { onSelect(i) } }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(name, fontSize = 16.sp, color = (if (on) p.onSelected else p.text).c(), modifier = Modifier.weight(1f))
                    if (on) AppIcon(AppIcons.SyncCheck, null, p.onSelected.c(), Modifier.size(22.dp))
                }
            }
        }
    }
}
