package com.moneroid.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp

/**
 * What each icon in the app is. All are Font Awesome Free's, where possible
 * the ones Monero GUI uses for the same thing. Black; tint them with
 * [AppIcon]. New ones: scripts/update-icons.sh.
 */
internal object AppIcons {
    private const val BOX = 640f // the widest icons just fit, so all keep Font Awesome's relative sizes
    private const val HEIGHT = 512f

    /** [turn]: degrees clockwise. */
    private fun icon(glyph: FontAwesome, turn: Float = 0f): ImageVector =
        ImageVector.Builder(glyph.name, 24.dp, 24.dp, BOX, BOX).apply {
            group(
                rotate = turn, pivotX = glyph.width / 2f, pivotY = HEIGHT / 2,
                translationX = (BOX - glyph.width) / 2, translationY = (BOX - HEIGHT) / 2,
            ) { addPath(PathParser().parsePathString(glyph.outline).toNodes(), fill = SolidColor(Color.Black)) }
        }.build()

    val Lock = icon(FontAwesome.LOCK)
    val Exit = icon(FontAwesome.SIGN_OUT_ALT)
    val Contacts = icon(FontAwesome.ADDRESS_BOOK)
    val Home = icon(FontAwesome.HOME)
    val Advanced = icon(FontAwesome.SHIELD_ALT)
    val Settings = icon(FontAwesome.COG)

    // Money out points up and right, money in down and left (docs/UI.md).
    val Send = icon(FontAwesome.ARROW_CIRCLE_UP, turn = 45f)
    val Receive = icon(FontAwesome.ARROW_CIRCLE_DOWN, turn = 45f)
    val TxOut = icon(FontAwesome.ARROW_UP, turn = 45f)
    val TxIn = icon(FontAwesome.ARROW_DOWN, turn = 45f)

    val Back = icon(FontAwesome.ARROW_LEFT)
    val ArrowRight = icon(FontAwesome.ARROW_RIGHT)
    val ChevronDown = icon(FontAwesome.CHEVRON_DOWN)
    val ChevronRight = icon(FontAwesome.CHEVRON_RIGHT)
    val ChevronLeft = icon(FontAwesome.CHEVRON_LEFT)
    val Plus = icon(FontAwesome.PLUS)
    val Close = icon(FontAwesome.TIMES)
    val Edit = icon(FontAwesome.EDIT)
    val Delete = icon(FontAwesome.TRASH_ALT)
    val Copy = icon(FontAwesome.COPY)
    val Scan = icon(FontAwesome.QRCODE)
    val All = icon(FontAwesome.INFINITY)
    val Search = icon(FontAwesome.SEARCH)
    val Filter = icon(FontAwesome.SLIDERS_H)
    val Calendar = icon(FontAwesome.CALENDAR_ALT)
    val Warning = icon(FontAwesome.EXCLAMATION_TRIANGLE)
    val Clock = icon(FontAwesome.CLOCK)
    val Proof = icon(FontAwesome.FILE_SIGNATURE)

    // Settings tabs.
    val Node = icon(FontAwesome.SERVER)
    val Wallet = icon(FontAwesome.WALLET)
    val Interface = icon(FontAwesome.PALETTE)
    val Log = icon(FontAwesome.FILE_ALT)
    val Info = icon(FontAwesome.INFO_CIRCLE)

    // Settings › Info.
    val Bug = icon(FontAwesome.BUG)
    val OpenOutside = icon(FontAwesome.EXTERNAL_LINK_ALT)

    // Settings › Interface.
    val ThemeAuto = icon(FontAwesome.ADJUST)
    val ThemeDark = icon(FontAwesome.MOON)
    val ThemeLight = icon(FontAwesome.SUN)
    val Globe = icon(FontAwesome.GLOBE)
    val Hidden = icon(FontAwesome.EYE_SLASH)

    // Settings › Wallet, one per row.
    val Password = icon(FontAwesome.KEY)
    val Timer = icon(FontAwesome.STOPWATCH)
    val Seed = icon(FontAwesome.LIST_OL)
    val Keys = icon(FontAwesome.EYE)
    val Height = icon(FontAwesome.CUBE)
    val Rescan = icon(FontAwesome.REDO_ALT)
    val Export = icon(FontAwesome.FILE_EXPORT)
    val Multisig = icon(FontAwesome.USERS)
    val Merchant = icon(FontAwesome.CASH_REGISTER)

    // Sync status (docs/UI.md "Sync icon"). Syncing arrows carry the percentage as text.
    val SyncCheck = icon(FontAwesome.CHECK)
    val SyncCross = icon(FontAwesome.TIMES)
    val SyncArrows = icon(FontAwesome.SYNC_ALT)
}
