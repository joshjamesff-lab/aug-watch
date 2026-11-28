// The only module that imports WearTAK plugin SDK types (architecture §1 rule).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "net.marshalwatch.bridge"
    compileSdk = 36
    defaultConfig {
        minSdk = 34
        consumerProguardFiles("consumer-rules.pro")
    }
    buildFeatures {
        aidl = true      // IWearTakHostServices (copied from weartak-plugin-host-services-sdk, GPL-3.0)
        buildConfig = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    api(project(":shared-cot-protocol"))
    // WearTAK plugin SDK, GPL-3.0, from aegorsuch/weartak-wearos @468136c (see libs/README.md).
    // compileOnly here; :wear-launcher adds it as implementation so the stubs ship in APK 1.
    compileOnly(files("../libs/weartak-plugin-sdk-release.aar"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
}
