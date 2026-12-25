package com.moneroid.app.settings

import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.moneroid.app.R
import com.moneroid.app.node.NodeManager
import com.moneroid.app.node.SyncController
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ChoiceSheet
import com.moneroid.app.ui.IconSegmented
import com.moneroid.app.ui.IconTabs
import com.moneroid.app.ui.ListGroup
import com.moneroid.app.ui.ListRow
import com.moneroid.app.ui.MSwitch
import com.moneroid.app.ui.RowValue
import com.moneroid.app.ui.ScreenTitle
import com.moneroid.app.ui.TitleRow
import com.moneroid.app.ui.TurningChevron
import com.moneroid.app.wallet.WalletSession

/** The theme picker shows icons only; [label] is for screen readers. */
private class ThemeOption(val setting: ThemeSetting, val icon: ImageVector, @param:StringRes val label: Int)

private val THEMES = listOf(
    ThemeOption(ThemeSetting.SYSTEM, AppIcons.ThemeAuto, R.string.theme_system),
    ThemeOption(ThemeSetting.DARK, AppIcons.ThemeDark, R.string.theme_dark),
    ThemeOption(ThemeSetting.LIGHT, AppIcons.ThemeLight, R.string.theme_light),
)

/** docs/UI.md: Node / Wallet / Interface / Log / Info; Wallet only while a wallet is open. */
enum class SettingsTab(internal val icon: ImageVector, @param:StringRes internal val title: Int) {
    NODE(AppIcons.Node, R.string.settings_node),
    WALLET(AppIcons.Wallet, R.string.settings_wallet),
    INTERFACE(AppIcons.Interface, R.string.settings_interface),
    LOG(AppIcons.Log, R.string.settings_log),
    INFO(AppIcons.Info, R.string.settings_info),
}

/** The title, the tabs, then the tab's page. */
@Composable
fun SettingsScreen(
    settings: SettingsStore,
    nodes: NodeManager,
    sync: SyncController,
    tab: SettingsTab,
    onTab: (SettingsTab) -> Unit,
    onBack: () -> Unit,
    /** Set when a wallet is open: adds the Wallet tab. */
    session: WalletSession? = null,
    onMerchant: () -> Unit = {},
    onClosed: () -> Unit = {},
) {
    val status by sync.status.collectAsState()
    var licenses by rememberSaveable { mutableStateOf(false) }
    if (licenses) return LicensesScreen(onBack = { licenses = false })

    val tabs = SettingsTab.entries.filter { it != SettingsTab.WALLET || session != null }
    val shown = if (tab in tabs) tab else SettingsTab.NODE
    Column(Modifier.fillMaxSize()) {
        // In a wallet Settings is a top-level tab (no Back); from the wallet list it is a sub-screen.
        if (session != null) ScreenTitle(stringResource(R.string.settings)) else TitleRow(stringResource(R.string.settings), onBack)
        IconTabs(
            tabs.map { it.icon to stringResource(it.title) }, tabs.indexOf(shown), { onTab(tabs[it]) },
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        )
        // The page comes in from the side its tab is on; each page starts at its top.
        AnimatedContent(
            shown, Modifier.weight(1f),
            transitionSpec = {
                val side = if (targetState > initialState) 1 else -1
                (slideInHorizontally { it / 8 * side } + fadeIn()) togetherWith (slideOutHorizontally { -it / 8 * side } + fadeOut())
            },
            label = "settings page",
        ) { page ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
                when (page) {
                    SettingsTab.NODE -> NodeSettings(nodes, status)
                    SettingsTab.WALLET -> session?.let { WalletSettings(it, settings, onMerchant, onClosed) }
                    SettingsTab.INTERFACE -> InterfaceSettings(settings)
                    SettingsTab.LOG -> LogSettings()
                    SettingsTab.INFO -> InfoSettings(onLicenses = { licenses = true })
                }
            }
        }
    }
}

@Composable
private fun InterfaceSettings(settings: SettingsStore) {
    val theme by settings.theme.collectAsState()
    val language by settings.language.collectAsState()
    val hideBalances by settings.hideBalances.collectAsState()
    val activity = LocalActivity.current
    var choosingLanguage by remember { mutableStateOf(false) }
    // Each language in its own name, no flags.
    val systemName = stringResource(R.string.language_system)
    val languages = AppLanguage.entries.map { it.nativeName ?: systemName }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        IconSegmented(THEMES.map { it.icon to stringResource(it.label) }, THEMES.indexOfFirst { it.setting == theme }, { settings.setTheme(THEMES[it].setting) })
        ListGroup {
            ListRow(stringResource(R.string.language), icon = AppIcons.Globe, onClick = { choosingLanguage = true }) {
                RowValue(languages[AppLanguage.entries.indexOf(language)])
                TurningChevron(if (choosingLanguage) 180f else 0f)
            }
            ListRow(stringResource(R.string.hide_balances), icon = AppIcons.Hidden, onClick = { settings.setHideBalances(!hideBalances) }) {
                MSwitch(hideBalances, { settings.setHideBalances(it) }, stringResource(R.string.hide_balances))
            }
        }
    }
    if (choosingLanguage) {
        ChoiceSheet(stringResource(R.string.language), languages, AppLanguage.entries.indexOf(language), onDismiss = { choosingLanguage = false }) {
            if (settings.setLanguage(AppLanguage.entries[it])) activity?.recreate()
        }
    }
}
