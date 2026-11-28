// Root build. Versions live in gradle/libs.versions.toml.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// Fleet signing. WearTAK pins the plugin's signing cert on first bind (TOFU), so the
// release key must never change. Values come from keystore.properties (not in git) or env.
val keystoreProps = java.util.Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}
extra["fleetStoreFile"] = keystoreProps.getProperty("storeFile") ?: System.getenv("MW_STORE_FILE")
extra["fleetStorePassword"] = keystoreProps.getProperty("storePassword") ?: System.getenv("MW_STORE_PASSWORD")
extra["fleetKeyAlias"] = keystoreProps.getProperty("keyAlias") ?: System.getenv("MW_KEY_ALIAS") ?: "marshalwatch"
extra["fleetKeyPassword"] = keystoreProps.getProperty("keyPassword") ?: System.getenv("MW_KEY_PASSWORD")
