package com.moneroid.app.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.moneroid.app.R
import com.moneroid.app.security.DeviceChecks
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.KvLine
import com.moneroid.app.ui.ListGroup
import com.moneroid.app.ui.ListRow
import com.moneroid.app.ui.MCard
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.MoneroNetwork
import com.moneroid.wallet.ipc.WALLET_NETWORK

/** Settings › Info (docs/UI.md). */
@Composable
internal fun InfoSettings(onLicenses: () -> Unit) {
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    val sourceUrl = stringResource(R.string.info_source_url)
    val donateAddress = stringResource(R.string.info_donate_address)
    var showingChecks by remember { mutableStateOf(false) }
    var reportingBug by remember { mutableStateOf(false) }
    // Read again each time the pop-up opens or closes: settings may have changed meanwhile.
    val checks = remember(showingChecks) { DeviceChecks.run(context) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ListGroup {
            ListRow(stringResource(R.string.info_device_security), icon = AppIcons.Advanced, onClick = { showingChecks = true }) {
                TrafficLight(DeviceChecks.overall(checks))
            }
            ListRow(stringResource(R.string.info_licenses), icon = AppIcons.Log, onClick = onLicenses) {
                AppIcon(AppIcons.ChevronRight, null, pal().textFaint.c(), Modifier.size(20.dp))
            }
            if (sourceUrl.isNotEmpty()) { // not before the repository is public
                ListRow(stringResource(R.string.bug_report), icon = AppIcons.Bug, onClick = { reportingBug = true }) {
                    AppIcon(AppIcons.OpenOutside, null, pal().textFaint.c(), Modifier.size(18.dp))
                }
            }
        }
        MCard {
            KvLine(stringResource(R.string.info_version), version)
            KvLine(stringResource(R.string.info_commit), stringResource(R.string.build_commit), mono = true)
            KvLine(stringResource(R.string.info_monero), stringResource(R.string.monero_version))
            KvLine(stringResource(R.string.info_network), networkName())
            KvLine(stringResource(R.string.info_license), "GNU GPL v3")
        }
        if (sourceUrl.isNotEmpty() || donateAddress.isNotEmpty()) MCard {
            // Selectable, to copy them.
            SelectionContainer {
                Column {
                    if (sourceUrl.isNotEmpty()) KvLine(stringResource(R.string.info_source), sourceUrl)
                    if (donateAddress.isNotEmpty()) KvLine(stringResource(R.string.info_donate), donateAddress, mono = true)
                }
            }
        }
    }
    if (showingChecks) DeviceSecurityDialog(checks) { showingChecks = false }
    if (reportingBug) BugReportDialog("$sourceUrl/issues/new?template=bug_report.yml") { reportingBug = false }
}

/** The network this build works on, as shown to the user. */
@Composable
internal fun networkName(): String =
    stringResource(if (WALLET_NETWORK == MoneroNetwork.MAINNET) R.string.info_mainnet else R.string.info_stagenet)
