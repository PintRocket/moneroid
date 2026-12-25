plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.moneroid.network"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }
    defaultConfig { minSdk = libs.versions.minSdk.get().toInt() }
}

kotlin {
    // Everything is internal unless deliberately exported; the public surface is NetworkModule.
    explicitApi()
}

dependencies {
    api(project(":core"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
