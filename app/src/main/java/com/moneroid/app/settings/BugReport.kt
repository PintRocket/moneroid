package com.moneroid.app.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.ErrorText
import com.moneroid.app.ui.MDialog

/**
 * Settings › Info › Report a bug: opens [url], a new issue on the project's page, in the browser. Asks first,
 * because the browser doesn't use the app's proxy and an issue is public. Nothing is sent along.
 */
@Composable
internal fun BugReportDialog(url: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var noBrowser by remember { mutableStateOf(false) }
    MDialog(
        stringResource(R.string.bug_report), stringResource(R.string.bug_report_open), onDismiss,
        onConfirm = { if (openInBrowser(context, url)) onDismiss() else noBrowser = true },
    ) {
        Text(stringResource(R.string.bug_report_text), fontSize = 15.sp)
        if (noBrowser) ErrorText(stringResource(R.string.bug_report_no_browser))
    }
}

private fun openInBrowser(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    true
} catch (_: ActivityNotFoundException) {
    false
}
