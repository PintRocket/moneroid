package com.moneroid.app.node

import com.moneroid.core.net.NetworkGateway
import com.moneroid.core.net.ProxyConfig
import com.moneroid.storage.SecretStore
import java.io.IOException
import java.security.SecureRandom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Settings › Node: the saved nodes, the Tor proxy, and which node the user tapped.
 *
 * Consent rules (docs/CONSENT.md): tapping a node is the consent, for
 * this unlocked session only. Nothing about it is stored, so after a restart, lock or exit
 * the app is offline until the next tap. Editing the connected node's address, port, login,
 * transport, or the proxy it uses, disconnects it.
 */
class NodeManager(
    private val store: SecretStore,
    private val gateway: NetworkGateway,
    private val scope: CoroutineScope,
) {
    private val mutex = Mutex()
    private val random = SecureRandom()

    private val _settings = MutableStateFlow<NodeSettings?>(null) // null: not loaded yet
    val settings: StateFlow<NodeSettings?> = _settings.asStateFlow()

    /** The node the user tapped in this session; null when offline. Never stored. */
    private val _activeId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    init {
        scope.launch {
            mutex.withLock {
                val stored = try { store.read(FILE) } catch (_: IOException) { null }
                _settings.value = stored?.let { b -> NodeCodec.decode(b).also { b.fill(0) } }
                    ?: NodeSettings(proxy = null, nodes = emptyList()) // proxy empty by default
            }
        }
    }

    /** The user tapped [id]. False if the node needs the proxy and none is set: nothing happens. */
    fun connect(id: String): Boolean {
        val s = _settings.value ?: return false
        val node = s.nodes.firstOrNull { it.id == id } ?: return false
        gateway.connect(node.target(s.proxy) ?: return false, s.proxy)
        _activeId.value = id
        return true
    }

    /** The tapped node is marked trusted. False when offline. */
    fun activeTrusted(): Boolean {
        val id = _activeId.value ?: return false
        return _settings.value?.nodes?.firstOrNull { it.id == id }?.trusted == true
    }

    /** Kill switch, and what lock and exit do. */
    fun goOffline() {
        _activeId.value = null
        gateway.goOffline()
    }

    /** Adds [node], or replaces the saved node with its id. */
    suspend fun save(node: NodeConfig) = mutex.withLock {
        node.target() // validate before storing
        val s = _settings.value ?: return@withLock
        val old = s.nodes.firstOrNull { it.id == node.id }
        if (old != null && _activeId.value == node.id && !old.sameConnection(node)) goOffline()
        persist(s.copy(nodes = if (old == null) s.nodes + node else s.nodes.map { if (it.id == node.id) node else it }))
    }

    suspend fun delete(id: String) = mutex.withLock {
        val s = _settings.value ?: return@withLock
        if (_activeId.value == id) goOffline()
        persist(s.copy(nodes = s.nodes.filterNot { it.id == id }))
    }

    /** [proxy] null: the field was emptied. Any change moves the connected node's route, so it disconnects. */
    suspend fun setProxy(proxy: ProxyConfig?) = mutex.withLock {
        val s = _settings.value ?: return@withLock
        if (proxy == s.proxy) return@withLock
        if (_activeId.value != null) goOffline()
        persist(s.copy(proxy = proxy))
    }

    fun newId(): String = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }


    private suspend fun persist(s: NodeSettings) {
        val b = NodeCodec.encode(s)
        try {
            store.write(FILE, b)
        } finally {
            b.fill(0)
        }
        _settings.value = s
    }

    private companion object {
        const val FILE = "nodes"
    }
}
