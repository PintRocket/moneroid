package com.moneroid.app.security

import android.os.Build
import java.io.File

/**
 * Signs that the phone is rooted.
 * A heuristic only: it looks for an `su` binary and a test-keys build. Root hidden on
 * purpose (Magisk's DenyList and the like) is not found, and nothing here proves a phone
 * clean. Local only; warn only, never block.
 */
object RootCheck {
    const val SU = "su"
    const val TEST_KEYS = "test-keys"

    private val SU_DIRS = listOf(
        "/system/bin", "/system/xbin", "/system/sbin", "/sbin", "/vendor/bin", "/su/bin",
        "/data/local/bin", "/data/local/xbin", "/debug_ramdisk",
    )

    /** Short labels of what was found; empty if nothing. */
    fun signs(): List<String> = buildList {
        val dirs = (SU_DIRS + System.getenv("PATH").orEmpty().split(':')).filter { it.startsWith("/") }.distinct()
        if (dirs.any { runCatching { File(it, SU).exists() }.getOrDefault(false) }) add(SU)
        if (Build.TAGS?.contains(TEST_KEYS) == true) add(TEST_KEYS)
    }
}
