package com.moneroid.app

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import com.moneroid.app.node.NodeManager
import com.moneroid.app.node.SyncController
import com.moneroid.app.node.SyncService
import com.moneroid.app.settings.SettingsStore
import com.moneroid.app.wallet.WalletSession
import com.moneroid.core.net.NetworkGateway
import com.moneroid.network.NetworkModule
import com.moneroid.storage.AndroidKeystoreKeys
import com.moneroid.storage.KeystoreFileStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Composition root, done by hand (no DI framework). Deliberately not an Application
 * subclass: Application.onCreate also runs in the isolated wallet process, which must
 * not build any of this. Everything here is created on first use from the main process's UI.
 */
object AppGraph {
    val gateway: NetworkGateway by lazy { NetworkModule.createGateway() }

    /** Lives as long as the main process, so an open wallet survives the activity. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Hold only the application context, which lives as long as the process.
    @SuppressLint("StaticFieldLeak")
    @Volatile private var settingsInstance: SettingsStore? = null

    @SuppressLint("StaticFieldLeak")
    @Volatile private var walletClientInstance: WalletClient? = null

    @Volatile private var sessionInstance: WalletSession? = null
    @Volatile private var storeInstance: KeystoreFileStore? = null
    @Volatile private var nodesInstance: NodeManager? = null
    @Volatile private var syncInstance: SyncController? = null

    @Volatile private var visible = false
    @Volatile private var lastInteraction = SystemClock.elapsedRealtime()
    private var backgroundJob: Job? = null

    /**
     * A file picker the app starts sends it to the background;
     * the lock waits for that once (single use), for at most [PICKER_GRACE_MS]. Screen off
     * ends the wait.
     */
    @Volatile private var pickerUntil = 0L
    private const val PICKER_GRACE_MS = 120_000L

    /** Called right before the app starts a SAF picker. */
    fun expectPicker() {
        pickerUntil = SystemClock.elapsedRealtime() + PICKER_GRACE_MS
    }

    @Volatile private var screenOffRegistered = false

    /** Once per process: screen off ends any picker grace. */
    fun watchScreenOff(context: Context) {
        if (screenOffRegistered) return
        screenOffRegistered = true
        val app = context.applicationContext
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, intent: android.content.Intent) {
                if (intent.action == android.content.Intent.ACTION_SCREEN_OFF) onScreenOff(app)
            }
        }
        val filter = android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF)
        if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else app.registerReceiver(receiver, filter)
    }

    /** Screen off: no picker grace; lock now if the UI isn't showing. */
    fun onScreenOff(context: Context) {
        pickerUntil = 0L
        if (!visible) onBackground(context)
    }
    private var inactivityJob: Job? = null

    fun onForeground(context: Context) {
        visible = true
        backgroundJob?.cancel()
        touch()
        walletClient(context).bind()
        val s = session(context)
        if (inactivityJob?.isActive != true) {
            inactivityJob = scope.launch {
                while (true) {
                    delay(15_000)
                    if (visible && s.open.value != null && !merchantOpen &&
                        SystemClock.elapsedRealtime() - lastInteraction >= settings(context).autoLockMinutes.value * 60_000L
                    ) {
                        runCatching { s.close() }
                    }
                }
            }
        }
    }

    /**
     * Set while the merchant view is open: the inactivity lock pauses.
     * Leaving the view needs the wallet password. Screen-off and background locks still apply.
     */
    @Volatile var merchantOpen = false

    /** Any touch or key in the activity. */
    fun touch() {
        lastInteraction = SystemClock.elapsedRealtime()
    }

    /**
     * Auto-lock when backgrounded (THREAT_MODEL.md A5/A6): once any sync has finished
     * (it stays open while syncing), save and close the open
     * wallet, then end the wallet process unless the UI came back meanwhile. A wallet being
     * created stays (its seed may be on screen while the user fetches paper); it is not
     * stored until the seed check passes.
     */
    fun onBackground(context: Context) {
        visible = false
        val s = session(context)
        val c = walletClient(context)
        val grace = pickerUntil - SystemClock.elapsedRealtime()
        pickerUntil = 0L  // single use
        backgroundJob?.cancel()
        backgroundJob = scope.launch {
            if (grace > 0) delay(grace)
            s.syncing.first { !it }
            if (visible) return@launch
            if (s.open.value != null) runCatching { s.close() }
            if (!visible && s.pendingSeed == null) c.unbind()
        }
    }

    /** Background syncing is over: offline ends the sync, and [onBackground] then locks. */
    fun endBackgroundSync(context: Context) {
        if (!visible) nodes(context).goOffline()
    }

    fun settings(context: Context): SettingsStore =
        settingsInstance ?: synchronized(this) {
            settingsInstance ?: SettingsStore(context.applicationContext).also { settingsInstance = it }
        }

    fun walletClient(context: Context): WalletClient =
        walletClientInstance ?: synchronized(this) {
            walletClientInstance ?: WalletClient(context.applicationContext, gateway).also { walletClientInstance = it }
        }

    /** The Keystore-layer store for everything secret (wallets, attempt counters, node list). */
    private fun store(context: Context): KeystoreFileStore =
        storeInstance ?: synchronized(this) {
            storeInstance ?: KeystoreFileStore(File(context.applicationContext.filesDir, "vault"), AndroidKeystoreKeys()).also {
                // Before any read: removes leftovers of an interrupted write (old keys).
                runBlocking(Dispatchers.IO) { it.cleanUp() }
                storeInstance = it
            }
        }

    fun nodes(context: Context): NodeManager =
        nodesInstance ?: synchronized(this) {
            nodesInstance ?: NodeManager(store(context), gateway, scope).also { nodesInstance = it }
        }

    fun sync(context: Context): SyncController {
        session(context)
        return syncInstance!!
    }

    fun session(context: Context): WalletSession =
        sessionInstance ?: synchronized(this) {
            sessionInstance ?: run {
                val app = context.applicationContext
                val nodes = nodes(app)
                val s = WalletSession(walletClient(app), store(app), app.contentResolver, scope)
                // Consent lasts one unlocked session: lock, exit or a lost wallet ends it.
                s.onClosed = { nodes.goOffline() }
                val sync = SyncController(s, gateway, scope) { nodes.activeTrusted() }.also { it.start() }
                syncInstance = sync
                // The foreground service runs exactly while blocks remain.
                scope.launch {
                    s.syncing.collect { syncing ->
                        if (syncing) SyncService.start(app) else SyncService.stop(app)
                    }
                }
                s
            }.also { sessionInstance = it }
        }
}
