package com.moneroid.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * The bundled fonts are byte-for-byte Monero GUI's (fonts/, monero-gui 22d82174, Roboto 2.137
 * and Roboto Mono 3.000, Apache 2.0). A changed or added file must be recorded in
 * docs/DEPENDENCIES.md and here.
 */
class BundledFontsTest {
    private val expected = mapOf(
        "roboto_regular.ttf" to "a04fa85c6861b60cf9057c2615c7dd32977ba00612019ffac6096d48a8f14866",
        "roboto_medium.ttf" to "aec8c63f631b1ea9ca7f3ac7c9dfab4f150d19be8e3eb5304ab759a05e40eccd",
        "roboto_mono_regular.ttf" to "d9a432893a11c9ffddf7696edcbdf44eabe6e4361eb53584d1c333b65d8172cf",
        "roboto_mono_medium.ttf" to "78c5f2ee0cdadc4a2801992f7d616bf94fa92879737d195f86e5978de5af3a7f",
    )

    @Test fun fontsMatchRecordedChecksums() {
        val dir = File("src/main/res/font")
        val actual = dir.listFiles()!!.filter { it.isFile }.associate { f ->
            f.name to MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        }
        assertEquals(expected, actual)
    }

    @Test fun licenseIsShipped() {
        val license = File("src/main/assets/licenses/roboto-LICENSE.txt").readText()
        assert(license.contains("Apache License") && license.contains("Version 2.0"))
    }
}
