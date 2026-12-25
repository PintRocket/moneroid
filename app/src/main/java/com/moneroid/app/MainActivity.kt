package com.moneroid.app

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.moneroid.app.node.NodeManager
import com.moneroid.app.node.SyncController
import com.moneroid.app.node.SyncStatus
import com.moneroid.app.security.RootCheck
import com.moneroid.app.security.RootWarningScreen
import com.moneroid.app.settings.SettingsScreen
import com.moneroid.app.settings.SettingsStore
import com.moneroid.app.settings.SettingsTab
import com.moneroid.app.ui.BackdropHost
import com.moneroid.app.ui.BottomNav
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.LoadingPage
import com.moneroid.app.ui.MoneroidTheme
import com.moneroid.app.ui.NavItem
import com.moneroid.app.ui.WalletHeader
import com.moneroid.app.ui.windowBackground
import com.moneroid.app.wallet.AccountsSheet
import com.moneroid.app.wallet.AdvancedScreen
import com.moneroid.app.wallet.ContactsScreen
import com.moneroid.app.wallet.CreateMultisigScreen
import com.moneroid.app.wallet.CreateWalletFlow
import com.moneroid.app.wallet.HomeScreen
import com.moneroid.app.wallet.ImportWalletScreen
import com.moneroid.app.wallet.MerchantScreen
import com.moneroid.app.wallet.OpenWallet
import com.moneroid.app.wallet.OpenWalletScreen
import com.moneroid.app.wallet.ProveRequest
import com.moneroid.app.wallet.ReceiveScreen
import com.moneroid.app.wallet.RestoreWalletScreen
import com.moneroid.app.wallet.SendScreen
import com.moneroid.app.wallet.StartScreen
import com.moneroid.app.wallet.UnlockScreen
import com.moneroid.app.wallet.WalletGuideScreen
import com.moneroid.app.wallet.WalletSession
import com.moneroid.app.wallet.accountTitle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var client: WalletClient
    private lateinit var session: WalletSession

    override fun onCreate(savedInstanceState: Bundle?) {
        // Required at targetSdk 35+; insets are handled with safeDrawingPadding. System
        // bar styling is re-applied below once the theme setting is known.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // No screenshots, screen recording, or Recents thumbnails of wallet screens.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        // Covers the dialogs too: overlays stay hidden while this window is visible.
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)

        AppGraph.watchScreenOff(this)
        client = AppGraph.walletClient(this)
        session = AppGraph.session(this)
        val settings = AppGraph.settings(this)
        val nodes = AppGraph.nodes(this)
        val sync = AppGraph.sync(this)
        setContent {
            val themeSetting by settings.theme.collectAsState()
            val dark = themeSetting.isDark(isSystemInDarkTheme())
            LaunchedEffect(dark) { applyWindowTheme(dark) }
            MoneroidTheme(dark = dark) {
                Surface(Modifier.fillMaxSize()) {
                    BackdropHost { Box(Modifier.safeDrawingPadding()) { App(client, session, settings, nodes, sync) } }
                }
            }
        }
    }

    /**
     * Keeps everything outside Compose in step with the chosen theme. This matters on
     * Android 10/11, where an in-app override can differ from the system setting: status
     * and navigation bar icon contrast, and the window background shown during transitions.
     */
    private fun applyWindowTheme(dark: Boolean) {
        val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        window.setBackgroundDrawable(ColorDrawable(windowBackground(dark)))
    }

    // Android 10–12: the in-app language (13+ uses the system's per-app language).
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(SettingsStore.wrap(newBase))
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        AppGraph.touch()
    }

    override fun onStart() {
        super.onStart()
        AppGraph.onForeground(this)
    }

    /**
     * Every ActivityResult launcher ends up here: SAF pickers get the auto-lock grace.
     * Other intents (none today) lock as usual.
     */
    @Deprecated("Overridden only to see which activity the app starts")
    @Suppress("DEPRECATION")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        if (intent.action in PICKER_ACTIONS) AppGraph.expectPicker()
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onStop() {
        // Locks the open wallet (saved first) and ends the wallet process.
        if (!isChangingConfigurations) AppGraph.onBackground(this)
        super.onStop()
    }
}

private val PICKER_ACTIONS = setOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_CREATE_DOCUMENT)

private enum class Route { START, OPEN, UNLOCK, CREATE, RESTORE, MULTISIG, IMPORT, SETTINGS, GUIDE }
private enum class Tab { HOME, SETTINGS, RECEIVE, SEND, CONTACTS, ADVANCED, MERCHANT }

@Composable
private fun App(client: WalletClient, session: WalletSession, settings: SettingsStore, nodes: NodeManager, sync: SyncController) {
    val status by client.status.collectAsState()
    val wallets by session.wallets.collectAsState()
    val open by session.open.collectAsState()
    var route by rememberSaveable { mutableStateOf(Route.START) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var settingsTab by rememberSaveable { mutableStateOf(SettingsTab.NODE) }

    // One-time root warning: only if signs of root are found.
    val rootSigns = remember { if (settings.rootWarningAcknowledged) emptyList() else RootCheck.signs() }
    var rootAcknowledged by rememberSaveable { mutableStateOf(false) }
    if (rootSigns.isNotEmpty() && !rootAcknowledged) {
        return RootWarningScreen(rootSigns) { settings.acknowledgeRootWarning(); rootAcknowledged = true }
    }

    when (val s = status) {
        WalletClient.Status.Disconnected -> return LoadingPage(stringResource(R.string.wallet_process_disconnected))
        is WalletClient.Status.Incompatible -> return StatusText(stringResource(R.string.wallet_process_incompatible, s.remote))
        is WalletClient.Status.SandboxBroken -> return StatusText(stringResource(R.string.wallet_process_sandbox_broken, s.leaks))
        is WalletClient.Status.Connected -> Unit
    }
    val storageFailed by session.storageFailed.collectAsState()
    if (storageFailed) return StatusText(stringResource(R.string.storage_failed))
    val list = wallets ?: return LoadingPage(stringResource(R.string.loading))

    // At launch: straight to the last wallet's password, or the guide if there is nothing yet.
    var started by rememberSaveable { mutableStateOf(false) }
    if (!started) {
        started = true
        val last = session.selectedId
        if (last != null) {
            selectedId = last
            route = Route.UNLOCK
        } else if (list.isEmpty() && !settings.guideSeen) {
            route = Route.GUIDE
        }
    }

    // Whenever a wallet opens, closing it (Lock, auto-lock, process death) leads back to
    // its password screen. Exit sets START before closing.
    LaunchedEffect(open?.entry?.id) { if (open != null) route = Route.UNLOCK }

    val closing by session.closing.collectAsState()
    if (closing && open != null) LoadingDialog(stringResource(R.string.closing))

    open?.let { o ->
        selectedId = o.entry.id
        WalletShell(
            o, session, settings, nodes, sync, settingsTab, { settingsTab = it },
            onLocked = { route = Route.UNLOCK },
            onExited = { route = Route.START },
        )
        return
    }

    val back = { route = parent(route, hasWallets = list.isNotEmpty()) }
    BackHandler(enabled = route != Route.START && route != Route.CREATE, onBack = back)
    when (route) {
        Route.START -> StartScreen(
            onCreate = { route = Route.CREATE },
            onRestore = { route = Route.RESTORE },
            onOpen = { route = if (list.isEmpty()) Route.IMPORT else Route.OPEN },
            onCreateMultisig = { route = Route.MULTISIG },
        )
        Route.OPEN -> OpenWalletScreen(
            list,
            onOpen = { selectedId = it.id; route = Route.UNLOCK },
            onImport = { route = Route.IMPORT },
            onSettings = { route = Route.SETTINGS },
            onBack = back,
        )
        Route.UNLOCK -> list.firstOrNull { it.id == selectedId }?.let { UnlockScreen(it, session, back) } ?: run { route = Route.START }
        Route.GUIDE -> WalletGuideScreen(onDone = { settings.setGuideSeen(); route = Route.START })
        Route.CREATE -> CreateWalletFlow(session, back)
        Route.RESTORE -> RestoreWalletScreen(session, back)
        Route.MULTISIG -> CreateMultisigScreen(session, back)
        Route.IMPORT -> ImportWalletScreen(session, back)
        Route.SETTINGS -> SettingsScreen(settings, nodes, sync, settingsTab, { settingsTab = it }, back)
    }
}

/** Where Back leads: the wallet list for what was opened from it, otherwise the first screen. */
private fun parent(route: Route, hasWallets: Boolean): Route = when (route) {
    Route.UNLOCK, Route.IMPORT, Route.SETTINGS -> if (hasWallets) Route.OPEN else Route.START
    else -> Route.START
}

@Composable
private fun StatusText(text: String) {
    Text(text, Modifier.padding(24.dp))
}

/** Persistent header and bottom navigation around every wallet screen (docs/UI.md). */
@Composable
private fun WalletShell(
    open: OpenWallet,
    session: WalletSession,
    settings: SettingsStore,
    nodes: NodeManager,
    sync: SyncController,
    settingsTab: SettingsTab,
    onSettingsTab: (SettingsTab) -> Unit,
    onLocked: () -> Unit,
    onExited: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable(open.entry.id) { mutableStateOf(Tab.HOME) }
    var sendTo by rememberSaveable(open.entry.id) { mutableStateOf<String?>(null) }
    var prove by remember(open.entry.id) { mutableStateOf<ProveRequest?>(null) }
    var account by rememberSaveable(open.entry.id) { mutableIntStateOf(0) }
    val selected = open.accounts.firstOrNull { it.index == account } ?: open.accounts.firstOrNull()
    val syncStatus by sync.status.collectAsState()
    var advancedTab by remember(open.entry.id) { mutableIntStateOf(0) }
    var choosingAccount by remember { mutableStateOf(false) }
    LaunchedEffect(open.entry.id) {
        if (session.openMultisigSetup) { session.openMultisigSetup = false; advancedTab = 3; tab = Tab.ADVANCED }
    }

    BackHandler(enabled = tab != Tab.HOME && tab != Tab.MERCHANT) { tab = Tab.HOME }
    Column(Modifier.fillMaxSize()) {
        // The merchant view has no header either: leaving it needs the password.
        if (tab != Tab.MERCHANT) WalletHeader(
            accountTitle = accountTitle(selected),
            accountsOpen = choosingAccount,
            sync = syncStatus,
            onAccounts = { choosingAccount = true },
            onSync = { onSettingsTab(SettingsTab.NODE); tab = Tab.SETTINGS },
            onLock = { scope.launch { onLocked(); session.close() } },
            onExit = { scope.launch { onExited(); session.close(exit = true) } },
        )
        Box(Modifier.weight(1f)) {
            when (tab) {
                Tab.HOME -> HomeScreen(
                    selected, session, settings,
                    onSend = { sendTo = null; tab = Tab.SEND },
                    onReceive = { tab = Tab.RECEIVE },
                    onContacts = { tab = Tab.CONTACTS },
                    onProve = { prove = it; tab = Tab.ADVANCED },
                )
                Tab.SEND -> SendScreen(
                    selected?.index ?: 0, session, syncStatus, sendTo,
                    fromLabel = "#${selected?.index ?: 0} " + accountTitle(selected),
                    node = activeNodeLabel(nodes, syncStatus),
                    onOffline = { advancedTab = 2; tab = Tab.ADVANCED },
                    onBack = { tab = Tab.HOME },
                )
                Tab.CONTACTS -> ContactsScreen(session, onPick = { sendTo = it.address; tab = Tab.SEND }, onBack = { tab = Tab.HOME })
                Tab.RECEIVE -> ReceiveScreen(selected?.index ?: 0, session, onBack = { tab = Tab.HOME })
                Tab.MERCHANT -> MerchantScreen(selected?.index ?: 0, session, syncStatus, onExit = { tab = Tab.SETTINGS })
                Tab.ADVANCED -> key(prove) { AdvancedScreen(session, syncStatus, selected?.index ?: 0, prove, initialTab = advancedTab) }
                Tab.SETTINGS -> SettingsScreen(settings, nodes, sync, settingsTab, onSettingsTab, onBack = { tab = Tab.HOME }, session = session, onMerchant = { tab = Tab.MERCHANT }, onClosed = onExited)
            }
        }
        // The merchant view hides the navigation: a customer at the counter can't reach the balance in one tap.
        if (tab != Tab.MERCHANT) BottomNav(
            selected = when (tab) {
                Tab.SETTINGS -> NavItem.SETTINGS
                Tab.ADVANCED -> NavItem.ADVANCED
                else -> NavItem.HOME // sub-screens mark Home
            },
            onSelect = {
                prove = null
                tab = when (it) {
                    NavItem.SETTINGS -> Tab.SETTINGS
                    NavItem.ADVANCED -> Tab.ADVANCED
                    NavItem.HOME -> Tab.HOME
                }
            },
        )
    }

    if (choosingAccount) {
        val hideBalances by settings.hideBalances.collectAsState()
        AccountsSheet(
            open.accounts, selected?.index ?: 0, session,
            onSelect = { account = it },
            onDismiss = { choosingAccount = false },
            hideBalances = hideBalances,
        )
    }
}

/** Review's "Node" line: the tapped node's host, and "· Tor" when it goes through the proxy. */
@Composable
private fun activeNodeLabel(nodes: NodeManager, sync: SyncStatus): String {
    val settings by nodes.settings.collectAsState()
    val id by nodes.activeId.collectAsState()
    val host = settings?.nodes?.firstOrNull { it.id == id }?.host ?: return ""
    val tor = when (sync) {
        is SyncStatus.Synced -> sync.tor
        is SyncStatus.Syncing -> sync.tor
        is SyncStatus.Connecting -> sync.tor
        is SyncStatus.NodeError -> sync.tor
        SyncStatus.NotConnected -> false
    }
    return if (tor) "$host · Tor" else host
}
