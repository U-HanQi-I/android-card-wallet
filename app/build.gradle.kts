import java.security.KeyStore
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.clowly.cardwallet"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.clowly.cardwallet"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "1.4"
    }

    // Only opt in on the signing machine. Never generate a replacement key.
    if (providers.gradleProperty("walletSign").orNull == "true") {
        val folder = file(providers.environmentVariable("WALLET_SIGNING_DIR").get())
        val signing = signingConfigs.create("wallet") {
            storeFile = folder.resolve("wallet.p12")
            storeType = "PKCS12"
            storePassword = folder.resolve("password").readText().trim()
            keyAlias = "wallet"
            keyPassword = storePassword
            val keyStore = KeyStore.getInstance("PKCS12")
            storeFile!!.inputStream().use { keyStore.load(it, storePassword!!.toCharArray()) }
            val hash = MessageDigest.getInstance("SHA-256")
                .digest(keyStore.getCertificate("wallet").encoded)
                .joinToString("") { "%02x".format(it) }
            check(hash == "a87aa8921bb0aad1e189728167c6b504b0d7d5d7980a53e668b13400b0854531") {
                "Signing certificate does not match Card Wallet v1.3"
            }
        }
        buildTypes.getByName("release").signingConfig = signing
    }
    buildTypes.create("preview") {
        initWith(buildTypes.getByName("release"))
        applicationIdSuffix = ".preview"
        matchingFallbacks += "release"
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("io.coil-kt:coil-compose:2.7.0")
    testImplementation("junit:junit:4.13.2")
}
