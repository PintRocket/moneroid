package com.moneroid.network

import java.security.MessageDigest
import java.security.SecureRandom

/** A node's `WWW-Authenticate: Digest` challenge (RFC 7616, MD5 with qop=auth, as monerod). */
internal class DigestChallenge(
    val realm: String,
    val nonce: String,
    val opaque: String?,
    val qopAuth: Boolean,
) {
    /** Nonce count for this nonce; each request uses the next one. */
    private var nc = 0L

    @Synchronized fun nextNc(): Long = ++nc

    companion object {
        /** Parses one Digest challenge; null for anything else (Basic, other algorithms). */
        fun parse(header: String?): DigestChallenge? {
            if (header == null || !header.regionMatches(0, "Digest ", 0, 7, ignoreCase = true)) return null
            val params = HashMap<String, String>()
            val re = Regex("""([A-Za-z]+)\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^\s,]+))""")
            for (m in re.findAll(header.substring(7))) {
                params[m.groupValues[1].lowercase()] = m.groupValues[2].ifEmpty { m.groupValues[3] }.replace("\\", "")
            }
            val algorithm = params["algorithm"]
            if (algorithm != null && !algorithm.equals("MD5", ignoreCase = true)) return null
            val realm = params["realm"] ?: return null
            val nonce = params["nonce"] ?: return null
            val qop = params["qop"]?.split(',')?.map { it.trim() }
            if (qop != null && "auth" !in qop) return null
            return DigestChallenge(realm, nonce, params["opaque"], qopAuth = qop != null)
        }
    }
}

internal object Digest {
    private val random = SecureRandom()

    /** The `Authorization` header value for one request. */
    fun authorization(c: DigestChallenge, user: String, password: String, method: String, uri: String): String {
        val cnonce = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val nc = "%08x".format(c.nextNc())
        val response = response(c, user, password, method, uri, nc, cnonce)
        return buildString {
            append("Digest username=\"").append(quote(user)).append("\", realm=\"").append(quote(c.realm))
            append("\", nonce=\"").append(quote(c.nonce)).append("\", uri=\"").append(quote(uri))
            append("\", algorithm=MD5, response=\"").append(response).append('"')
            if (c.qopAuth) append(", qop=auth, nc=").append(nc).append(", cnonce=\"").append(cnonce).append('"')
            c.opaque?.let { append(", opaque=\"").append(quote(it)).append('"') }
        }
    }

    fun response(c: DigestChallenge, user: String, password: String, method: String, uri: String, nc: String, cnonce: String): String {
        val ha1 = md5("$user:${c.realm}:$password")
        val ha2 = md5("$method:$uri")
        return if (c.qopAuth) md5("$ha1:${c.nonce}:$nc:$cnonce:auth:$ha2") else md5("$ha1:${c.nonce}:$ha2")
    }

    private fun quote(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
