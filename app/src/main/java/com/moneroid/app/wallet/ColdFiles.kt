package com.moneroid.app.wallet

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Suggested file names (the GUI/CLI defaults where they have one). */
object ColdFiles {
    const val OUTPUTS = "moneroid_outputs"
    const val KEY_IMAGES = "moneroid_key_images"
    const val UNSIGNED_TX = "unsigned_monero_tx"
    const val SIGNED_TX = "signed_monero_tx"
}

/**
 * Writes a finished file into the document the user just chose; deletes the document if that
 * fails. Password-protected files are built first (in memory, at most 16 MiB) and only then
 * saved, so cancelling the password prompt never leaves an empty file.
 */
internal suspend fun writeDocument(context: Context, uri: Uri, bytes: ByteArray): Boolean =
    writeDocument(context, uri) { it.write(bytes) }

/** The same for a file that is written as it is read, such as an exported wallet. */
internal suspend fun writeDocument(context: Context, uri: Uri, write: suspend (OutputStream) -> Unit): Boolean =
    withContext(Dispatchers.IO) {
        val ok = runCatching {
            (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("open")).use { write(it) }
        }.isSuccess
        if (!ok) deleteDocument(context, uri)
        ok
    }

/** Collects a file from the wallet process in memory. */
internal class ColdBuffer : ByteArrayOutputStream()

/** Removes a document this app created for an export that then failed. */
internal fun deleteDocument(context: Context, uri: Uri) {
    runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
}

/**
 * The view-only QR the offline phone shows and the online phone scans:
 * `monero_wallet:<address>?view_key=<64 hex>&height=<restore height>`.
 * Other wallets use similar wallet-restore links; only this form is read.
 */
object ViewOnlyUri {
    private const val SCHEME = "monero_wallet:"

    data class Parsed(val address: String, val viewKey: String, val height: Long?)

    fun build(address: String, viewKey: String, height: Long): String = "$SCHEME$address?view_key=$viewKey&height=$height"

    /** Null unless it is this form with a 64-hex view key; the address is checked later by the wallet process. */
    fun parse(text: String): Parsed? {
        val t = text.trim()
        if (!t.startsWith(SCHEME, ignoreCase = true)) return null
        val rest = t.substring(SCHEME.length)
        val q = rest.indexOf('?')
        if (q <= 0) return null
        val address = rest.substring(0, q)
        if (!address.all { it.isLetterOrDigit() } || address.length > 128) return null
        val params = rest.substring(q + 1).split('&').mapNotNull { p ->
            val i = p.indexOf('=')
            if (i <= 0) null else p.substring(0, i) to p.substring(i + 1)
        }.toMap()
        val key = params["view_key"]?.lowercase() ?: return null
        if (key.length != 64 || !key.all { it in '0'..'9' || it in 'a'..'f' }) return null
        val height = params["height"]?.let { h -> h.toLongOrNull()?.takeIf { it >= 0 } ?: return null }
        return Parsed(address, key, height)
    }
}
