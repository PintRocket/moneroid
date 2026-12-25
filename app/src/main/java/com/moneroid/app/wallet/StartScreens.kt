package com.moneroid.app.wallet

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.CardShape
import com.moneroid.app.ui.DarkPalette
import com.moneroid.app.ui.HeaderButton
import com.moneroid.app.ui.Hint
import com.moneroid.app.ui.ListGroup
import com.moneroid.app.ui.ListRow
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.PressableRow
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.core.wallet.MoneroNetwork
import com.moneroid.wallet.ipc.WALLET_NETWORK

private enum class StartOption(@param:DrawableRes val image: Int, @param:StringRes val title: Int, @param:StringRes val sub: Int) {
    CREATE(R.drawable.guide_create_wallet, R.string.create_wallet, R.string.create_wallet_sub),
    RESTORE(R.drawable.guide_restore_wallet, R.string.restore_wallet, R.string.restore_wallet_sub),
    OPEN(R.drawable.guide_open_wallet_file, R.string.start_open, R.string.start_open_sub),
    MULTISIG(R.drawable.guide_multisig, R.string.create_multisig_wallet, R.string.create_multisig_wallet_sub),
}

/** The first screen (as Monero GUI's WizardHome.qml): four options that fill it. Scrolls if the text is large. */
@Composable
fun StartScreen(onCreate: () -> Unit, onRestore: () -> Unit, onOpen: () -> Unit, onCreateMultisig: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gap = 12.dp
        val each = (maxHeight - 16.dp * 2 - gap * (StartOption.entries.size - 1)) / StartOption.entries.size
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
            for (option in StartOption.entries) {
                StartCard(option, Modifier.heightIn(min = maxOf(each, 96.dp))) {
                    when (option) {
                        StartOption.CREATE -> onCreate()
                        StartOption.RESTORE -> onRestore()
                        StartOption.OPEN -> onOpen()
                        StartOption.MULTISIG -> onCreateMultisig()
                    }
                }
            }
        }
    }
}

@Composable
private fun StartCard(option: StartOption, modifier: Modifier, onClick: () -> Unit) {
    val p = pal()
    PressableRow(onClick, p.surface.c(), modifier.fillMaxWidth(), shape = CardShape, spacing = 18.dp) {
        // Always dark: the drawings have white parts.
        Box(Modifier.size(92.dp).background(DarkPalette.line.c(), CardShape), contentAlignment = Alignment.Center) {
            Image(painterResource(option.image), contentDescription = null, modifier = Modifier.size(72.dp))
        }
        Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(option.title), fontSize = 18.sp, fontWeight = FontWeight.Medium)
            Text(stringResource(option.sub), fontSize = 14.sp, color = p.textDim.c())
        }
    }
}

/** Open: the wallets on this phone, or a wallet file from somewhere else. */
@Composable
fun OpenWalletScreen(wallets: List<WalletEntry>, onOpen: (WalletEntry) -> Unit, onImport: () -> Unit, onSettings: () -> Unit, onBack: () -> Unit) {
    val p = pal()
    ScrollColumn(stringResource(R.string.start_open), onBack, action = {
            HeaderButton(onSettings) { AppIcon(AppIcons.Settings, stringResource(R.string.settings), p.text.c()) }
        }) {
        ListGroup {
            for (w in wallets) ListRow(w.name, icon = AppIcons.Wallet, onClick = { onOpen(w) }) { AppIcon(AppIcons.ChevronRight, null, p.textFaint.c(), Modifier.size(20.dp)) }
        }
        MButton(stringResource(R.string.import_wallet), onImport, Modifier.fillMaxWidth(), primary = false)
        if (WALLET_NETWORK != MoneroNetwork.MAINNET) Hint(stringResource(R.string.network_stagenet), Modifier.padding(horizontal = 4.dp))
    }
}
