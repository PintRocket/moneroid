package com.moneroid.app.wallet

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.moneroid.app.R
import com.moneroid.app.ui.CardShape
import com.moneroid.app.ui.DarkPalette
import com.moneroid.app.ui.MButton
import com.moneroid.app.ui.ScreenPadding
import com.moneroid.app.ui.c
import com.moneroid.app.ui.pal
import kotlinx.coroutines.launch

private enum class GuidePage(@param:DrawableRes val image: Int, @param:StringRes val title: Int, @param:StringRes val text: Int) {
    CREATE(R.drawable.guide_create_wallet, R.string.guide_create_title, R.string.guide_create_text),
    SEED(R.drawable.guide_write_seed, R.string.guide_seed_title, R.string.guide_seed_text),
    RESTORE(R.drawable.guide_restore_wallet, R.string.guide_restore_title, R.string.guide_restore_text),
    OPEN(R.drawable.guide_open_wallet_file, R.string.guide_open_title, R.string.guide_open_text),
}

/** Illustrated steps, shown at the first launch and again from the wallet list ("How it works"). */
@Composable
fun WalletGuideScreen(onDone: () -> Unit) {
    val p = pal()
    val scope = rememberCoroutineScope()
    val pages = GuidePage.entries
    val pager = rememberPagerState { pages.size }
    val last = pager.currentPage == pages.lastIndex
    fun show(page: Int) { scope.launch { pager.animateScrollToPage(page) } }

    BackHandler { if (pager.currentPage > 0) show(pager.currentPage - 1) else onDone() }
    Column(Modifier.fillMaxSize().padding(ScreenPadding), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        HorizontalPager(pager, Modifier.weight(1f)) { i ->
            val page = pages[i]
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // Always dark: the drawings have white parts.
                Box(Modifier.fillMaxWidth().height(220.dp).background(DarkPalette.surface.c(), CardShape), contentAlignment = Alignment.Center) {
                    Image(painterResource(page.image), contentDescription = null)
                }
                Text(stringResource(page.title), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(page.text), color = p.textDim.c())
            }
        }
        val position = stringResource(R.string.guide_position, pager.currentPage + 1, pages.size)
        Row(
            Modifier.align(Alignment.CenterHorizontally).clearAndSetSemantics { contentDescription = position },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (i in pages.indices) {
                Box(Modifier.size(8.dp).background((if (i == pager.currentPage) p.accent else p.line).c(), CircleShape))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!last) MButton(stringResource(R.string.guide_skip), onDone, Modifier.weight(1f), primary = false)
            MButton(
                stringResource(if (last) R.string.guide_start else R.string.next),
                { if (last) onDone() else show(pager.currentPage + 1) }, Modifier.weight(1f),
            )
        }
    }
}
