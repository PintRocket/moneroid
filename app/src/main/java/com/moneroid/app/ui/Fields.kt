package com.moneroid.app.ui

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.core.wallet.PasswordStrength

/**
 * A password field. Compose keeps the text in a String, which can't be zeroed; the
 * submit paths copy it into a CharArray and zero that after use. [onDone]: the keyboard's
 * Done key.
 */
@Composable
fun PasswordField(
    value: String,
    onChange: (String) -> Unit,
    label: String?,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    isError: Boolean = false,
    focus: FocusRequester? = null,
    onDone: (() -> Unit)? = null,
) {
    MField(
        value, onChange, label, modifier.fillMaxWidth(), placeholder = placeholder, isError = isError, focus = focus,
        visualTransformation = PasswordVisualTransformation(),
        // NoPersonalizedLearning-equivalent: password type keeps keyboards from learning it.
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password, autoCorrectEnabled = false,
            imeAction = if (onDone != null) ImeAction.Done else ImeAction.Default,
        ),
        keyboardActions = if (onDone != null) KeyboardActions { onDone() } else KeyboardActions.Default,
    )
}

/** Focuses the field and opens the keyboard as soon as the window can take input, also after a dialog. */
@Composable
fun rememberAutoFocus(): FocusRequester {
    val focus = remember { FocusRequester() }
    val ready = LocalWindowInfo.current.isWindowFocused
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        focus.requestFocus()
        keyboard?.show()
    }
    return focus
}

@Composable
fun StrengthLine(level: PasswordStrength.Level) {
    val p = pal()
    val (text, color, filled) = when (level) {
        PasswordStrength.Level.EMPTY -> Triple(R.string.strength_empty, p.error, 0)
        PasswordStrength.Level.PIN -> Triple(R.string.strength_pin, p.error, 1)
        PasswordStrength.Level.WEAK -> Triple(R.string.strength_weak, p.error, 1)
        PasswordStrength.Level.FAIR -> Triple(R.string.strength_fair, p.pending, 2)
        PasswordStrength.Level.STRONG -> Triple(R.string.strength_strong, p.positive, 3)
    }
    Column(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(3) { i ->
                Box(
                    Modifier.weight(1f).height(4.dp)
                        .background((if (i < filled) color else p.line).c(), ButtonShape),
                )
            }
        }
        Text(stringResource(text), color = color.c(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
    }
}

/** The quiet outline of fields and boxes. */
@Composable
fun borderColor(): Color = pal().text.c().copy(alpha = 0.18f)

/** Label above (13sp, dim) and a boxed [FieldInput]; an accent outline while focused. */
@Composable
fun MField(
    value: String,
    onChange: (String) -> Unit,
    label: String?,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
    placeholder: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    enabled: Boolean = true,
    isError: Boolean = false,
    textAlign: TextAlign = TextAlign.Start,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    focus: FocusRequester? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier) {
        if (label != null) FieldLabel(label)
        FieldInput(
            value, onChange, Modifier.fillMaxWidth().fieldBox(focused, isError).onFocusChanged { focused = it.hasFocus }, label ?: placeholder,
            mono, placeholder, singleLine, minLines, maxLines, enabled, isError = false, textAlign, keyboardOptions, keyboardActions,
            visualTransformation, focus, trailing,
        )
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(text, fontSize = 13.sp, color = pal().textDim.c(), modifier = Modifier.padding(start = 2.dp, top = 8.dp, bottom = 6.dp))
}

/** The box around one or more [FieldInput]s. */
@Composable
fun Modifier.fieldBox(focused: Boolean, isError: Boolean = false): Modifier {
    val p = pal()
    val edge = when {
        isError -> p.error.c()
        focused -> p.accentText.c()
        else -> borderColor()
    }
    return background(p.input.c(), FieldShape).border(if (focused || isError) 1.5.dp else 1.dp, edge, FieldShape)
}

/**
 * Keeps an autofill service away from a text field, and so from seeds and passwords: focus starts
 * no request, the text menu has no Autofill item, and the window is left out of any request.
 */
@Composable
private fun Modifier.withoutAutofill(): Modifier {
    val view = LocalView.current
    // The window's root, in a dialog too: Compose's own view always reports itself as important.
    SideEffect { view.rootView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS }
    return semantics { contentDataType = ContentDataType.None }
        .filterTextContextMenuComponents { it.key != TextContextMenuKeys.AutofillKey }
}

/** The input itself, without a box, so that several can share one (Send). [isError] colours the text. */
@Composable
fun FieldInput(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    mono: Boolean = false,
    placeholder: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    enabled: Boolean = true,
    isError: Boolean = false,
    textAlign: TextAlign = TextAlign.Start,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    focus: FocusRequester? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val p = pal()
    val style = TextStyle(
        color = (if (isError) p.error else p.text).c().copy(alpha = if (enabled) 1f else 0.38f),
        fontSize = if (mono) 14.sp else 16.sp, fontFamily = if (mono) RobotoMono else Roboto, textAlign = textAlign,
    )
    BasicTextField(
        value = value,
        onValueChange = onChange,
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = visualTransformation,
        cursorBrush = SolidColor(p.accentText.c()),
        textStyle = style,
        modifier = modifier
            .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
            .withoutAutofill()
            .semantics { if (description != null) contentDescription = description },
        decorationBox = { inner ->
            Row(
                Modifier.heightIn(min = 52.dp).padding(start = 14.dp, end = if (trailing != null) 4.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The input takes the full width, so that end-aligned text sits at the edge.
                Box(Modifier.weight(1f).padding(vertical = if (singleLine) 0.dp else 14.dp), propagateMinConstraints = true) {
                    if (value.isEmpty() && placeholder != null) Text(placeholder, style = style.copy(color = p.textFaint.c()), modifier = Modifier.fillMaxWidth())
                    inner()
                }
                trailing?.invoke()
            }
        },
    )
}

/** Switch: accent track with a dark knob when on, outlined when off. */
@Composable
fun MSwitch(checked: Boolean, onChange: (Boolean) -> Unit, label: String, enabled: Boolean = true) {
    val p = pal()
    Switch(
        checked = checked, onCheckedChange = onChange, enabled = enabled,
        modifier = Modifier.semantics { contentDescription = label },
        colors = SwitchDefaults.colors(
            checkedTrackColor = p.accent.c(), checkedThumbColor = p.onAccent.c(), checkedBorderColor = p.accent.c(),
            uncheckedTrackColor = Color.Transparent, uncheckedThumbColor = p.textFaint.c(), uncheckedBorderColor = p.textFaint.c(),
        ),
    )
}

/** A field-styled box showing the choice; tapping it opens a [ChoiceSheet]. */
@Composable
fun MSelect(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val p = pal()
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        FieldLabel(label)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(FieldShape).fieldBox(focused = false)
                .clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                .semantics { contentDescription = label }
                .padding(start = 14.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                options.getOrElse(selected) { "" }, fontSize = 16.sp, color = p.text.c().copy(alpha = if (enabled) 1f else 0.38f),
                modifier = Modifier.weight(1f),
            )
            TurningChevron(if (open) 180f else 0f)
        }
    }
    if (open) ChoiceSheet(label, options, selected, onDismiss = { open = false }, onSelect = onSelect)
}
