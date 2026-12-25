pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    // Modules may not declare their own repositories: every artifact comes from
    // these two, and every artifact is checksum-verified (gradle/verification-metadata.xml).
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "moneroid"

include(":app")
include(":core")
include(":network")
include(":crypto-storage")
include(":wallet-service")
