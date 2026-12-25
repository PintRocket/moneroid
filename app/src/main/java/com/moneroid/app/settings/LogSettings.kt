package com.moneroid.app.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.AppGraph
import com.moneroid.app.R
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.TonalButton
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.app.wallet.writeDocument
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Settings › Log (docs/UI.md, docs/CONSENT.md "Network log"): every request the network
 * gateway let through, as plain text, newest first. Memory only; Export writes the same text.
 */
@Composable
internal fun LogSettings() {
    val p = pal()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lines by remember { mutableStateOf(emptyList<String>()) }
    var tick by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(tick) {
        while (true) {
            lines = AppGraph.gateway.networkLog().map { it.line() }
            delay(2_000)
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = lines.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8)
        scope.launch {
            val ok = writeDocument(context, uri, text)
            message = if (ok) R.string.log_exported else R.string.log_export_failed
        }
    }
    // The buttons come first: below a long log they would be out of reach.
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TonalButton(stringResource(R.string.log_export), { save.launch("moneroid-log.txt") }, enabled = lines.isNotEmpty())
            TonalButton(stringResource(R.string.log_clear), { AppGraph.gateway.clearNetworkLog(); tick++; message = null }, enabled = lines.isNotEmpty(), color = p.error.c())
        }
        message?.let { Text(stringResource(it), fontSize = 13.sp, color = p.textDim.c()) }
        if (lines.isEmpty()) Text(stringResource(R.string.log_empty), fontSize = 14.sp, color = p.textDim.c())
        else SelectionContainer {
            Text(lines.asReversed().joinToString("\n"), fontFamily = RobotoMono, fontSize = 12.sp, lineHeight = 19.sp)
        }
    }
}
