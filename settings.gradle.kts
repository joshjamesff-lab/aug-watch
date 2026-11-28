// Marshal Watch tactical launcher (GW4 + WearTAK). GPL-3.0, see LICENSE.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "marshal-watch"

include(":shared-cot-protocol")    // pure Kotlin/JVM: models, CoT parse/build, chat grammar, geo
include(":weartak-plugin-bridge")  // Android library: the only module that touches the WearTAK SDK
include(":wear-launcher")          // APK 1: UI + :svc engine + WearTAK plugin + complication sources
include(":watchface")              // APK 2: Watch Face Format, resource-only (hasCode=false)
