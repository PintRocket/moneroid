package com.moneroid.app.node

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import android.os.SystemClock
import com.moneroid.app.wallet.WalletSession
import com.moneroid.core.net.NetworkGateway
import com.moneroid.core.net.NetworkState
import com.moneroid.core.net.Transport
import com.moneroid.core.wallet.SyncProgress
import com.moneroid.wallet.ipc.WalletCodes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/** What the header's sync icon and Settings › Node › Connection show. */
sealed interface SyncStatus {
    data object NotConnected : SyncStatus
    data class Connecting(val tor: Boolean) : SyncStatus
    data class Syncing(val tor: Boolean, val percent: Int, val wallet: Long, val daemon: Long) : SyncStatus
    data class Synced(val tor: Boolean, val height: Long) : SyncStatus
    /** The node failed; retried with a growing delay while still connected. */
    data class NodeError(val tor: Boolean) : SyncStatus
}

/**
 * Syncs the open wallet with the tapped node, in steps of [CHUNK_BLOCKS] so the wallet
 * stays usable in between. Runs only while a wallet is open and the gateway is online.
 * [WalletSession.syncing] is true while blocks remain, which keeps a backgrounded wallet
 * open until it is done and the foreground service running.
 */
class SyncController(
    private val session: WalletSession,
    private val gateway: NetworkGateway,
    private val scope: CoroutineScope,
    /** Whether the tapped node is marked trusted; read before every step. */
    private val trusted: () -> Boolean,
) {
    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.NotConnected)
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private var job: Job? = null

    fun start() {
        if (job != null) return
        job = scope.launch {
            combine(session.open.map { it?.entry?.id }.distinctUntilChanged(), gateway.state) { id, net -> id to net }
                .distinctUntilChanged()
                .collectLatest { (id, net) ->
                    if (id == null || net !is NetworkState.Online) {
                        _status.value = SyncStatus.NotConnected
                        session.syncing.value = false
                        return@collectLatest
                    }
                    try {
                        run(net.endpoint.transport == Transport.TOR)
                    } finally {
                        session.syncing.value = false
                    }
                }
        }
    }

    private suspend fun run(tor: Boolean) {
        _status.value = SyncStatus.Connecting(tor)
        var base = -1L
        var failures = 0
        var idle = 0
        var height = -1L
        var lastSave = SystemClock.elapsedRealtime()
        var unsaved = false
        while (true) {
            val r = session.refresh(CHUNK_BLOCKS, trusted())
            if (r?.status == WalletCodes.OK) {
                idle = if (SyncProgress.caughtUp(r.wallet, r.daemon)) 0 else SyncProgress.idleSteps(idle, height, r.wallet, r.fetched)
                height = r.wallet
            }
            if (r == null || r.status != WalletCodes.OK || idle >= SyncProgress.MAX_IDLE_STEPS) {
                if (r?.status == WalletCodes.NO_WALLET) return
                session.syncing.value = false
                _status.value = SyncStatus.NodeError(tor)
                failures++
                delay(RETRY_MS * (1L shl minOf(failures - 1, 3))) // 10, 20, 40, 80 s
                continue
            }
            failures = 0
            if (base < 0) base = r.wallet
            if (r.fetched > 0) {
                unsaved = true
                session.reloadAccounts()
            }
            val done = SyncProgress.caughtUp(r.wallet, r.daemon)
            session.syncing.value = !done
            _status.value = if (done) {
                SyncStatus.Synced(tor, r.daemon)
            } else {
                SyncStatus.Syncing(tor, SyncProgress.percent(base, r.wallet, r.daemon), r.wallet, r.daemon)
            }
            // Save when caught up, and every few minutes during a long sync, so little is
            // lost if the process dies.
            val now = SystemClock.elapsedRealtime()
            if (unsaved && (done || now - lastSave >= SAVE_INTERVAL_MS)) {
                if (session.saveOpen() == WalletCodes.OK) unsaved = false
                lastSave = now
            }
            if (done) {
                base = -1
                withTimeoutOrNull(POLL_MS) { session.wake.first() } // a rescan wakes it early
            }
        }
    }

    companion object {
        /** About one getblocks.bin pull per step plus wallet2's prefetch. */
        const val CHUNK_BLOCKS = 2000
        const val POLL_MS = 20_000L
        const val RETRY_MS = 10_000L
        const val SAVE_INTERVAL_MS = 5 * 60_000L
    }
}
