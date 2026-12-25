plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.moneroid.policy)
}

// Policy configuration: see build-logic/src/main/kotlin/PolicyPlugin.kt and docs/ARCHITECTURE.md.
// Changing a list here needs the maintainer's agreement.
moneroidPolicy {
    // The only project whose own bytecode may reference networking APIs.
    networkProject.set(":network")
    // The only project allowed to depend on :network (composition root). It may
    // only see the public factory; everything else in :network is `internal`.
    networkConsumers.set(listOf(":app"))

    // Category A: the complete list of permissions the app may request.
    requestedPermissions.set(
        listOf(
            "android.permission.INTERNET", // sync, behind the consent model
            "android.permission.FOREGROUND_SERVICE", // only while the user is actively syncing
            "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
            "android.permission.POST_NOTIFICATIONS", // runtime, optional: sync progress
            "android.permission.CAMERA", // runtime, optional: QR scanning
            "android.permission.HIDE_OVERLAY_WINDOWS", // no other app draws over this one
        ),
    )
    // Category B: signature-level permissions the app declares for itself.
    signaturePermissions.set(
        listOf(
            // From androidx.core: protects internal receivers on API < 33.
            "\${applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
        ),
    )
    approvedExportedComponents.set(listOf("com.moneroid.app.MainActivity"))

    // The only code allowed to use unencrypted preferences: theme and language only.
    unencryptedPrefsPackages.set(listOf("com/moneroid/app/settings/"))
    // Runs in the isolated ":wallet" process: no file APIs (the app does all file I/O).
    isolatedProject.set(":wallet-service")
}
