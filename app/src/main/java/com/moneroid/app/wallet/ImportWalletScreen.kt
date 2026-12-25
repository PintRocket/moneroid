package com.moneroid.app.wallet

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.Hint
import com.moneroid.app.ui.LoadingDialog
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.MField
import com.moneroid.app.ui.PasswordField
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import com.moneroid.wallet.ipc.WalletCodes
import kotlinx.coroutines.launch

// ---- Open a wallet file: a wallet2 .keys file, optionally its cache file

@Composable
fun ImportWalletScreen(session: WalletSession, onCancel: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var keysUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var keysName by remember { mutableStateOf("") }
    var cacheUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var cacheName by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    val pickKeys = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        keysUri = uri; error = null
        keysName = displayName(context, uri)
        if (name.isBlank()) name = keysName.removeSuffix(".keys").filterNot { it.isISOControl() }.take(WalletSession.MAX_NAME_CHARS)
    }
    val pickCache = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        cacheUri = uri; error = null
        cacheName = displayName(context, uri)
    }
    ScrollColumn(stringResource(R.string.import_wallet), onCancel) {
        Text(stringResource(R.string.import_wallet_hint), fontSize = 15.sp, color = pal().textDim.c())
        MButton(
            if (keysUri == null) stringResource(R.string.import_choose_keys) else keysName,
            { pickKeys.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), primary = false,
        )
        MButton(
            if (cacheUri == null) stringResource(R.string.import_choose_cache) else cacheName,
            { pickCache.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), primary = false,
        )
        if (cacheUri != null) {
            MButton(stringResource(R.string.import_no_cache), { cacheUri = null; cacheName = "" }, Modifier.fillMaxWidth(), primary = false)
        }
        Hint(stringResource(R.string.import_cache_hint))
        MField(name, { name = it.take(64); error = null }, stringResource(R.string.wallet_name))
        PasswordField(password, { password = it; error = null }, stringResource(R.string.import_password))
        error?.let {
            ErrorText(
                when (it) {
                    WalletCodes.WRONG_PASSWORD -> stringResource(R.string.password_wrong)
                    WalletCodes.CORRUPT -> stringResource(R.string.import_corrupt)
                    WalletCodes.TOO_LARGE -> stringResource(R.string.cold_error_too_large)
                    WalletCodes.IO_ERROR -> stringResource(R.string.cold_error_file)
                    else -> errorMessage(it)
                },
            )
        }
        MButton(
            stringResource(R.string.open_wallet),
            onClick = {
                val k = keysUri ?: return@MButton
                if (name.isBlank()) return@MButton
                busy = true
                val pw = password.toCharArray()
                val c = cacheUri
                scope.launch {
                    val st = try {
                        session.importFiles(
                            name.trim(),
                            { context.contentResolver.openInputStream(k) ?: throw java.io.IOException("open") },
                            c?.let { u -> { context.contentResolver.openInputStream(u) ?: throw java.io.IOException("open") } },
                            pw,
                        )
                    } catch (e: WalletError) {
                        e.code
                    }
                    busy = false
                    if (st == WalletCodes.OK) password = "" else error = st
                }
            },
            enabled = !busy && keysUri != null && name.isNotBlank() && password.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (busy) LoadingDialog(stringResource(R.string.opening))
}

/** The picked document's file name (for display and the suggested wallet name). */
private fun displayName(context: android.content.Context, uri: android.net.Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()
