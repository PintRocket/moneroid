package com.moneroid.app.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class LicensesTest {
    /** A component added by scripts/update-licenses.sh must show up in the app too. */
    @Test fun everyShippedTextIsListed() {
        val files = File("src/main/assets/licenses").list().orEmpty().toSet()
        assertEquals(files, LICENSE_TEXTS.map { it.file }.toSet() + LICENSE_OVERVIEW)
    }

    @Test fun onlyFullLinesAreJoined() {
        val full = "Permission is hereby granted, free of charge, to any person who"
        assertEquals("MIT License\nCopyright (c) 2026\n$full obtains a copy.", reflow("MIT License\nCopyright (c) 2026\n$full\n  obtains a copy."))
    }
}
