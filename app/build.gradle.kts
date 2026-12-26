plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.moneroid.app"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "com.moneroid.wallet"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        // Plain values: F-Droid reads both from this file without running Gradle.
        versionCode = 1
        versionName = "0.1.0"
        // Dev builds: the scripts/dev.sh build number + 1000, so every published build is newer.
        (findProperty("moneroid.devBuild") as String?)?.let { versionCode = it.toInt() + 1000 }
        // Settings › Info. From the pinned source tag; the commit comes from the build command
        // (-Pmoneroid.commit=…), not from git, so a source tarball builds the same APK.
        resValue("string", "monero_version", rootProject.file("native/MONERO_VERSION").readText().trim())
        resValue("string", "build_commit", (findProperty("moneroid.commit") as String?)?.take(12) ?: "-")
        // These ABIs only (drops armeabi-v7a/x86 copies that dependencies bring along).
        // Same property as :wallet-service. Default: arm64-v8a.
        ndk {
            abiFilters += (findProperty("moneroid.abis") as String? ?: "arm64-v8a").split(",")
        }
    }

    // Same pinned NDK as :wallet-service, so packaging can strip native libraries
    // (without it AGP ships them unstripped, with debug info).
    ndkVersion = libs.versions.ndk.get()

    buildTypes {
        debug {
            // Dev builds install beside a release build, never over it, and carry the build
            // number from scripts/dev.sh so each published build is identifiable on the phone.
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev." + (findProperty("moneroid.devBuild") as String? ?: "0")
            // en-XA (accented, ~30% longer) catches truncation and hardcoded strings.
            // German runs long too, so this matters for the launch languages.
            isPseudoLocalesEnabled = true
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // R8 with obfuscation (on by default with minify) and Log stripping.
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Reproducibility: leave out the VCS info file so the APK depends only on sources.
            vcsInfo { include = false }
        }
    }

    // F-Droid / reproducibility: no Google-signed dependency metadata blob in the APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildFeatures {
        compose = true
        resValues = true // Settings › Info: Monero version, build commit
    }

    // Every language stays in every install: the in-app language switch can't download one.
    bundle {
        language { enableSplit = false }
    }

    androidResources {
        // Builds res/xml/locale_config from the values-* folders, which turns on the
        // per-app language setting (Android 13+). Default locale: res/resources.properties.
        generateLocaleConfig = true
        // Launch languages. Also strips other locales' strings from AndroidX libraries,
        // so the UI is never a mix of languages. Add a locale here when its translation
        // is complete on Weblate.
        localeFilters += listOf("en", "de")
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        // "Newer version available" checks can query the network and change results
        // from day to day. Version bumps are a deliberate, reviewed change instead.
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
        // Suggests androidx.core-ktx helpers; we don't take that dependency for one-liners.
        disable += "UseKtx"
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":network")) // composition root only: NetworkModule.createGateway
    implementation(project(":crypto-storage"))
    implementation(project(":wallet-service"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.zxing.core) // QR encoding (Receive) and decoding (Send); docs/DEPENDENCIES.md
    // In-app QR scanning, so the camera never sends the app to the background.
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)

    testImplementation(libs.junit)
}
