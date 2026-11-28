// Pure Kotlin/JVM. No Android dependencies (architecture §1 rule), so everything here
// is unit-tested on the build host: ./gradlew :shared-cot-protocol:test
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    api(libs.kotlinx.serialization.protobuf)
    // XmlPullParser API. Android ships an implementation; on the JVM tests use kxml2.
    compileOnly(libs.xmlpull)
    testImplementation(libs.kxml2)
    testImplementation(libs.junit)
    testImplementation(kotlin("test"))
}
