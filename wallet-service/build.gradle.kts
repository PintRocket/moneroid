plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.moneroid.wallet"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
        // arm64-v8a by default; -Pmoneroid.abis=arm64-v8a,x86_64 adds the emulator ABI.
        val abis = (findProperty("moneroid.abis") as String? ?: "arm64-v8a").split(",")
        ndk { abiFilters += abis }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_static",
                    "-DMONERO_OUT=${rootProject.layout.projectDirectory.dir("native/.work/out").asFile}",
                )
            }
        }
    }
    buildFeatures { aidl = true }
    // Same NDK (r30) and CMake as the native container.
    ndkVersion = libs.versions.ndk.get()
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }
}

dependencies {
    implementation(project(":core"))
    testImplementation(libs.junit)
}
