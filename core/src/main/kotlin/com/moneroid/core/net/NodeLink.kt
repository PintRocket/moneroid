package com.moneroid.core.net

/** A node address as people paste it: `https://node.example.org:18089`, `node.example.org:18089` or just the host. */
public data class NodeLink(public val host: String, public val port: Int, public val tls: Boolean) {
    public companion object {
        /**
         * Null if [text] isn't an address. Without `http://` or `https://`, .onion means HTTP and
         * anything else HTTPS. Without a port, a link means its scheme's port, as in a browser,
         * and a bare host [defaultPort]. The host itself is checked by [Endpoint].
         */
        public fun parse(text: String, defaultPort: Int): NodeLink? {
            val t = text.trim()
            val scheme = t.substringBefore("://", "").lowercase()
            if ("://" in t && scheme != "http" && scheme != "https") return null
            val rest = t.substringAfter("://").removeSuffix("/")

            // "[ipv6]:port", "host:port", or a bare IPv6 literal (more than one colon, no port).
            val portAt = when {
                rest.startsWith("[") -> rest.indexOf(']') + 1
                rest.count { it == ':' } == 1 -> rest.indexOf(':')
                else -> rest.length
            }
            val host = rest.substring(0, portAt)
            val portText = rest.substring(portAt)
            if (host.isEmpty()) return null

            val tls = if (scheme.isEmpty()) !host.endsWith(".onion", ignoreCase = true) else scheme == "https"
            val port = when {
                portText.isEmpty() -> if (scheme.isEmpty()) defaultPort else if (tls) 443 else 80
                portText.matches(PORT) -> portText.drop(1).toInt().takeIf { it in 1..65535 } ?: return null
                else -> return null
            }
            return NodeLink(host, port, tls)
        }

        private val PORT = Regex(":[0-9]{1,5}")
    }
}
