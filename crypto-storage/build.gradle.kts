plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.moneroid.storage"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }
    defaultConfig { minSdk = libs.versions.minSdk.get().toInt() }
}

kotlin { explicitApi() }

dependencies {
    implementation(libs.kotlinx.coroutines.core) // Dispatchers.IO, Mutex (already used by :core)
    testImplementation(libs.junit)
}
