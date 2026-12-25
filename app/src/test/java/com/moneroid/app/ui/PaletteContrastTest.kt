package com.moneroid.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Every text colour in the palette stays readable (WCAG AA, 4.5:1) on the colour it sits on. */
class PaletteContrastTest {
    private fun luminance(argb: Long): Double {
        fun ch(shift: Int): Double {
            val c = ((argb shr shift) and 0xFF) / 255.0
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
    }

    private fun contrast(a: Long, b: Long): Double {
        val la = luminance(a); val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun pairs(p: Palette) = mapOf(
        "text" to (p.text to p.background),
        "textDim" to (p.textDim to p.background),
        "textFaint" to (p.textFaint to p.background),
        "text on surface" to (p.text to p.surface),
        "textDim on surface" to (p.textDim to p.surface),
        "onAccent" to (p.onAccent to p.accent),
        "accentText" to (p.accentText to p.background),
        "accentText on surface" to (p.accentText to p.surface),
        "onSecondaryButton" to (p.onSecondaryButton to p.secondaryButton),
        "onSelected" to (p.onSelected to p.selected),
        "positive" to (p.positive to p.background),
        "onPositiveContainer" to (p.onPositiveContainer to p.positiveContainer),
        "error" to (p.error to p.background),
        "error on surface" to (p.error to p.surface),
        "onErrorContainer" to (p.onErrorContainer to p.errorContainer),
        "onWarningContainer" to (p.onWarningContainer to p.warningContainer),
        "pending" to (p.pending to p.background),
        "tor" to (p.tor to p.background),
        "tor on surface" to (p.tor to p.surface),
        "text in input" to (p.text to p.input),
    )

    @Test fun darkPaletteMeetsAA() = check("dark", DarkPalette)
    @Test fun lightPaletteMeetsAA() = check("light", LightPalette)

    private fun check(name: String, p: Palette) {
        val failures = pairs(p).mapNotNull { (role, pair) ->
            val r = contrast(pair.first, pair.second)
            if (r < 4.5) "$role ${"%.2f".format(r)}" else null
        }
        assertTrue("$name below 4.5:1: $failures", failures.isEmpty())
    }

    /** The launch window (XML) must match Compose, or the screen flashes at start-up. */
    @Test fun windowBackgroundMatchesResources() {
        fun res(dir: String) = File("src/main/res/$dir/colors.xml").readText()
            .substringAfter("name=\"window_background\">").substringBefore("<")
        assertEquals("#%08X".format(LightPalette.background), res("values"))
        assertEquals("#%08X".format(DarkPalette.background), res("values-night"))
    }
}
