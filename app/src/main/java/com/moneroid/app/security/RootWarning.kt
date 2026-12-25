package com.moneroid.app.security

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.moneroid.app.R
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.ScreenPadding
import com.moneroid.app.ui.WarningBox
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal

/**
 * Shown once, at the first launch that finds signs of root. The user
 * must tick that they understand before going on; Moneroid still works on a rooted phone.
 */
@Composable
fun RootWarningScreen(signs: List<String>, onAcknowledge: () -> Unit) {
    var understood by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.root_warning_title), style = MaterialTheme.typography.headlineSmall)
        WarningBox(stringResource(R.string.root_warning_found, signs.joinToString(", ")))
        Text(stringResource(R.string.root_warning_body))
        Text(stringResource(R.string.root_warning_advice), color = pal().textDim.c())
        Row(
            Modifier.fillMaxWidth().toggleable(understood, role = Role.Checkbox) { understood = it }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(checked = understood, onCheckedChange = null)
            Text(stringResource(R.string.root_warning_understand))
        }
        MButton(stringResource(R.string.root_warning_continue), onAcknowledge, Modifier.fillMaxWidth(), enabled = understood)
    }
}
