package com.moneroid.app.node

import com.moneroid.core.net.Endpoint
import com.moneroid.core.net.NodeLogin
import com.moneroid.core.net.NodeTarget
import com.moneroid.core.net.ProxyConfig
import com.moneroid.core.net.Transport
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/** A saved node (Settings › Node). [id] is local only; the rest is what the user entered. */
data class NodeConfig(
    val id: String,
    val host: String,
    val port: Int,
    /** TOR: only through the proxy (every .onion node, and others by choice). CLEARNET: directly while no proxy is set. */
    val transport: Transport,
    val tls: Boolean,
    val user: String = "",
    val password: String = "",
    /**
     * The user runs this node and trusts it (wallet2's trusted daemon).
     * Not part of the connection: changing it applies from the next sync step, no disconnect.
     */
    val trusted: Boolean = false,
) {
    /** Throws IllegalArgumentException for anything [Endpoint] or [NodeLogin] rejects. */
    fun endpoint(): Endpoint = Endpoint(host, port, transport, tls)

    fun target(): NodeTarget = NodeTarget(endpoint(), if (user.isEmpty()) null else NodeLogin(user, password))

    /**
     * How the node is reached now: with a [proxy] always through it,
     * without one directly. Null: [Transport.TOR], so never directly, and no proxy is set.
     */
    fun target(proxy: ProxyConfig?): NodeTarget? = when {
        proxy != null -> copy(transport = Transport.TOR).target()
        transport == Transport.TOR -> null
        else -> target()
    }

    fun label(): String = endpoint().let { "${it.urlHost}:${it.port}" }

    /** Changes that end the user's consent if this node is connected (docs/CONSENT.md). */
    fun sameConnection(o: NodeConfig): Boolean =
        host.equals(o.host, ignoreCase = true) && port == o.port && transport == o.transport && tls == o.tls &&
            user == o.user && password == o.password

    override fun equals(other: Any?): Boolean =
        other is NodeConfig && id == other.id && trusted == other.trusted && sameConnection(other)
    override fun hashCode(): Int = id.hashCode()
}

/**
 * Everything under Settings › Node that is stored: the proxy and the saved nodes. No "active
 * node": consent is never stored. [proxy] null (the field left empty, the default) means
 * direct connections; nodes that need the proxy can't be connected until one is set.
 */
data class NodeSettings(val proxy: ProxyConfig?, val nodes: List<NodeConfig>)

/**
 * Binary format, stored through the Keystore layer (file `nodes`). Anything unreadable fails closed to null and
 * the caller starts from an empty list.
 */
object NodeCodec {
    private const val MAGIC = 0x4D4E4F44 // "MNOD"
    // 1: proxy always set, no trusted flag. 2: optional proxy, trusted flag.
    // 3: no certificate pin; pins in older files are dropped.
    private const val VERSION = 3
    private const val MAX_NODES = 200

    fun encode(s: NodeSettings): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { o ->
            o.writeInt(MAGIC)
            o.writeByte(VERSION)
            o.writeBoolean(s.proxy != null)
            s.proxy?.let { o.writeUTF(it.host); o.writeInt(it.port) }
            o.writeInt(s.nodes.size)
            for (n in s.nodes) {
                o.writeUTF(n.id)
                o.writeUTF(n.host)
                o.writeInt(n.port)
                o.writeByte(n.transport.ordinal)
                o.writeBoolean(n.tls)
                o.writeUTF(n.user)
                o.writeUTF(n.password)
                o.writeBoolean(n.trusted)
            }
        }
        return bytes.toByteArray()
    }

    fun decode(b: ByteArray): NodeSettings? = try {
        DataInputStream(ByteArrayInputStream(b)).use { i ->
            if (i.readInt() != MAGIC) return null
            val version = i.readUnsignedByte()
            if (version !in 1..VERSION) return null
            val proxy = if (version == 1 || i.readBoolean()) ProxyConfig(i.readUTF(), i.readInt()) else null
            val count = i.readInt()
            if (count !in 0..MAX_NODES) return null
            val nodes = List(count) {
                val n = NodeConfig(
                    id = i.readUTF(),
                    host = i.readUTF(),
                    port = i.readInt(),
                    transport = Transport.entries.getOrNull(i.readUnsignedByte()) ?: return null,
                    tls = i.readBoolean(),
                    user = i.readUTF(),
                    password = i.readUTF(),
                    trusted = run {
                        if (version < 3 && i.readBoolean()) i.skipBytes(32).let { if (it != 32) return null } // old pin
                        version >= 2 && i.readBoolean()
                    },
                )
                n.target() // validates; throws on anything malformed
                n
            }
            if (i.read() != -1) return null
            NodeSettings(proxy, nodes)
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
