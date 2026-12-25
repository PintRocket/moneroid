package com.moneroid.app.settings

import android.content.res.AssetManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneroid.app.R
import com.moneroid.app.ui.AppIcon
import com.moneroid.app.ui.AppIcons
import com.moneroid.app.ui.ListGroup
import com.moneroid.app.ui.ListRow
import com.moneroid.app.ui.LoadingBlock
import com.moneroid.app.ui.RobotoMono
import com.moneroid.app.ui.TitleRow
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A license text in assets/licenses and what it belongs to (names and licenses aren't translated). */
internal class LicenseText(val file: String, val component: String, val license: String)

/** Every file there (LicensesTest); scripts/update-licenses.sh writes them. */
internal val LICENSE_TEXTS = listOf(
    LicenseText("monero-LICENSE.txt", "Monero", "BSD 3-Clause"),
    LicenseText("monero-gui-LICENSE.txt", "Monero GUI (drawings)", "BSD 3-Clause"),
    LicenseText("apache-2.0-LICENSE.txt", "AndroidX, Compose, CameraX, Kotlin, ZXing", "Apache 2.0"),
    LicenseText("boost-LICENSE.txt", "Boost", "Boost Software License 1.0"),
    LicenseText("easylogging-NOTICE.txt", "Easylogging++", "MIT"),
    LicenseText("expat-LICENSE.txt", "Expat", "MIT"),
    LicenseText("fontawesome-LICENSE.txt", "Font Awesome Free (icons)", "CC BY 4.0"),
    LicenseText("libiconv-LICENSE.txt", "GNU libiconv", "LGPL 2 or later"),
    LicenseText("libsodium-LICENSE.txt", "libsodium", "ISC"),
    LicenseText("lmdb-LICENSE.txt", "LMDB", "OpenLDAP Public License"),
    LicenseText("openssl-LICENSE.txt", "OpenSSL", "Apache 2.0"),
    LicenseText("randomx-LICENSE.txt", "RandomX", "BSD 3-Clause"),
    LicenseText("roboto-LICENSE.txt", "Roboto Mono", "Apache 2.0"),
    LicenseText("unbound-LICENSE.txt", "Unbound", "BSD 3-Clause"),
)

/** The summary with the credits that have no text of their own. */
internal const val LICENSE_OVERVIEW = "README.txt"

/** Settings › Info › Third-party licenses: the list, then one text at a time on its own page. */
@Composable
internal fun LicensesScreen(onBack: () -> Unit) {
    var file by rememberSaveable { mutableStateOf<String?>(null) }
    val open = file
    BackHandler { if (open != null) file = null else onBack() }
    if (open == null) {
        LicenseList(onBack) { file = it }
    } else {
        val title = LICENSE_TEXTS.firstOrNull { it.file == open }?.component ?: stringResource(R.string.licenses_overview)
        LicensePage(title, open) { file = null }
    }
}

@Composable
private fun LicenseList(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val chevron = @Composable { AppIcon(AppIcons.ChevronRight, null, pal().textFaint.c(), Modifier.size(20.dp)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TitleRow(stringResource(R.string.info_licenses), onBack)
        ListGroup(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            ListRow(stringResource(R.string.licenses_overview), onClick = { onOpen(LICENSE_OVERVIEW) }, trailing = chevron)
            for (l in LICENSE_TEXTS) ListRow(l.component, subtitle = l.license, onClick = { onOpen(l.file) }, trailing = chevron)
        }
    }
}

/** Only the paragraphs on screen are laid out: some texts are long. */
@Composable
private fun LicensePage(title: String, file: String, onBack: () -> Unit) {
    val assets = LocalContext.current.assets
    val paragraphs by produceState<List<String>?>(null, file) { value = withContext(Dispatchers.IO) { readParagraphs(assets, file) } }
    Column(Modifier.fillMaxSize()) {
        TitleRow(title, onBack)
        val shown = paragraphs ?: return@Column LoadingBlock()
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            items(shown) { Text(it, fontFamily = RobotoMono, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 12.dp)) }
        }
    }
}

private fun readParagraphs(assets: AssetManager, file: String): List<String> =
    runCatching { assets.open("licenses/$file").use { it.readBytes().toString(Charsets.UTF_8) } }.getOrDefault("")
        .split(Regex("\\n\\s*\\n")).map { reflow(it.trim('\n')) }.filter { it.isNotBlank() }

/** The texts are broken at about 75 characters, a phone shows fewer: joins a full line with the next one. */
internal fun reflow(paragraph: String): String = buildString {
    var joins = false
    for (line in paragraph.lines()) {
        if (isNotEmpty()) append(if (joins) ' ' else '\n')
        append(if (joins) line.trim() else line.trimEnd())
        joins = line.trimEnd().length >= FULL_LINE
    }
}

private const val FULL_LINE = 55
