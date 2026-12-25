package com.moneroid.core.net

/** How a connection leaves the device. There is no automatic fallback between the two. */
public enum class Transport { TOR, CLEARNET }

/**
 * A remote destination. Validated on construction so that a malformed value can never
 * reach the network layer or be shown to the user in a consent prompt.
 *
 * [host] is one of:
 *  - an ASCII DNS name (IDNs must be punycoded by the caller, so consent prompts can't
 *    show homoglyphs), including `.onion`;
 *  - an IPv4 dotted quad;
 *  - an IPv6 literal, with or without brackets. It is stored in RFC 5952 canonical form,
 *    so one address has exactly one spelling in prompts, grants and the log. Zone IDs
 *    (`%wlan0`) are rejected.
 */
public class Endpoint(
    host: String,
    public val port: Int,
    public val transport: Transport,
    public val tls: Boolean,
) {
    private val ipv6Canonical: String? = Ipv6.canonical(host)

    public val host: String = ipv6Canonical ?: host

    /** True only for a literal that parsed as IPv6. A string merely containing ':' is not one. */
    public val isIpv6: Boolean = ipv6Canonical != null

    init {
        require(port in 1..65535) { "port out of range" }
        require(this.host.length in 1..MAX_HOST_LENGTH) { "host length" }
        require(isIpv6 || HOST_REGEX.matches(this.host)) { "host must be a DNS name, .onion, IPv4 or IPv6 literal" }
        require(!isOnion || transport == Transport.TOR) { ".onion hosts require Tor" }
    }

    public val isOnion: Boolean get() = host.endsWith(".onion", ignoreCase = true)

    /** The host as it appears in a URL: IPv6 literals in brackets. */
    public val urlHost: String get() = if (isIpv6) "[$host]" else host

    /** Scheme, host and port, as [NodeLink.parse] reads them. */
    public val url: String get() = "${if (tls) "https" else "http"}://$urlHost:$port"

    /** Exactly what the consent prompt and the network log display. */
    public fun describe(): String = "$url via ${transport.name.lowercase()}"

    override fun equals(other: Any?): Boolean = other is Endpoint &&
        other.host.equals(host, ignoreCase = true) && other.port == port &&
        other.transport == transport && other.tls == tls

    override fun hashCode(): Int = listOf(host.lowercase(), port, transport, tls).hashCode()

    override fun toString(): String = describe()

    public companion object {
        public const val MAX_HOST_LENGTH: Int = 253

        private val HOST_REGEX = Regex(
            "^(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)*" +
                "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$",
        )
    }
}

/**
 * Strict IPv6 literal parser. Written by hand because java.net.InetAddress may only be
 * used in :network (build policy), and InetAddress also accepts forms we don't want,
 * such as zone IDs.
 */
internal object Ipv6 {
    /** RFC 5952 canonical form of [input], or null if it isn't an IPv6 literal. */
    fun canonical(input: String): String? {
        var s = input
        if (s.startsWith('[') && s.endsWith(']')) s = s.substring(1, s.length - 1)
        if (':' !in s || s.length > 45) return null
        if (!s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) return null

        val dbl = s.indexOf("::")
        if (dbl != s.lastIndexOf("::")) return null // more than one "::" (or ":::")
        val leftPart = if (dbl >= 0) s.substring(0, dbl) else s
        val rightPart = if (dbl >= 0) s.substring(dbl + 2) else null

        val left = groups(leftPart, allowIpv4Tail = rightPart == null) ?: return null
        val right = rightPart?.let { groups(it, allowIpv4Tail = true) ?: return null } ?: emptyList()

        val all: List<Int> = if (dbl < 0) {
            if (left.size != 8) return null
            left
        } else {
            if (left.size + right.size > 7) return null // "::" stands for at least one group
            left + List(8 - left.size - right.size) { 0 } + right
        }
        return format(all)
    }

    private fun groups(part: String, allowIpv4Tail: Boolean): List<Int>? {
        if (part.isEmpty()) return emptyList()
        val items = part.split(':')
        val out = ArrayList<Int>(8)
        items.forEachIndexed { i, g ->
            if ('.' in g) {
                if (!allowIpv4Tail || i != items.lastIndex) return null
                val v4 = ipv4(g) ?: return null
                out += (v4[0] shl 8) or v4[1]
                out += (v4[2] shl 8) or v4[3]
            } else {
                if (g.length !in 1..4) return null
                out += g.toInt(16)
            }
        }
        return out
    }

    private fun ipv4(s: String): IntArray? {
        val p = s.split('.')
        if (p.size != 4) return null
        return IntArray(4) { i ->
            val o = p[i]
            if (o.isEmpty() || o.length > 3 || !o.all { it in '0'..'9' }) return null
            if (o.length > 1 && o[0] == '0') return null // no octal-looking octets
            o.toInt().takeIf { it <= 255 } ?: return null
        }
    }

    /** RFC 5952: lowercase, no leading zeros, "::" for the longest run (≥2) of zero groups, leftmost on ties. */
    private fun format(g: List<Int>): String {
        var bestStart = -1
        var bestLen = 0
        var i = 0
        while (i < 8) {
            if (g[i] == 0) {
                var j = i
                while (j < 8 && g[j] == 0) j++
                if (j - i > bestLen) { bestStart = i; bestLen = j - i }
                i = j
            } else {
                i++
            }
        }
        val hex = g.map { it.toString(16) }
        if (bestLen < 2) return hex.joinToString(":")
        return hex.subList(0, bestStart).joinToString(":") + "::" +
            hex.subList(bestStart + bestLen, 8).joinToString(":")
    }
}
