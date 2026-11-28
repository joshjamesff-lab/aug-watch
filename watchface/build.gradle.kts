// APK 2: Watch Face Format v1 face, resource-only (hasCode=false, no Kotlin plugin). architecture §6.
plugins {
    alias(libs.plugins.android.application)
}

val fleetStoreFile = rootProject.extra["fleetStoreFile"] as String?

android {
    namespace = "net.marshalwatch.watchface"
    compileSdk = 36

    defaultConfig {
        applicationId = "net.marshalwatch.watchface"
        minSdk = 34
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0-phase4"
    }

    signingConfigs {
        if (fleetStoreFile != null) {
            create("fleet") {
                storeFile = file(fleetStoreFile)
                storePassword = rootProject.extra["fleetStorePassword"] as String?
                keyAlias = rootProject.extra["fleetKeyAlias"] as String?
                keyPassword = rootProject.extra["fleetKeyPassword"] as String?
            }
        }
    }

    buildTypes {
        release {
            // R8 strips AGP's generated R.class so WFF release APK/AAB contains zero dex files
            // (required by BundleTool for Watch Face Format bundles on minSdk >= 33).
            isMinifyEnabled = true
            isShrinkResources = false
            signingConfig = signingConfigs.findByName("fleet") ?: signingConfigs.getByName("debug")
        }
    }
    buildFeatures { buildConfig = false }
}
