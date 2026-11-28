// APK 1: UI process + :svc process (engine, WearTAK plugin service, complication sources, FGS).
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val fleetStoreFile = rootProject.extra["fleetStoreFile"] as String?

android {
    namespace = "net.marshalwatch.launcher"
    compileSdk = 36

    defaultConfig {
        applicationId = "net.marshalwatch.launcher"
        minSdk = 34
        targetSdk = 34 // = WearTAK; keeps legacy BODY_SENSORS semantics under WO6 compat (D4)
        versionCode = 1
        versionName = "0.1.0-phase4"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
        debug {
            // .dev is a separate plugin to WearTAK, so debug builds never disturb the release cert pin.
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("fleet")
        }
    }

    buildFeatures {
        aidl = true
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":weartak-plugin-bridge"))
    implementation(project(":shared-cot-protocol"))
    implementation(files("../libs/weartak-plugin-sdk-release.aar")) // ships the SDK stubs in APK 1

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.wear.compose.foundation)
    implementation(libs.androidx.wear)
    implementation(libs.androidx.wear.ongoing)
    implementation(libs.complications.data.source.ktx)
    implementation(libs.health.services)

    testImplementation(libs.junit)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
}
