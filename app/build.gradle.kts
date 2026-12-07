import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) {
        file.inputStream().use { load(it) }
    }
}

fun signingProp(propKey: String, envKey: String): String? =
    keystoreProps.getProperty(propKey)?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv(envKey)?.trim()?.takeIf { it.isNotEmpty() }

val releaseStorePath = signingProp("storeFile", "HYBRIDDASH_KEYSTORE_PATH")
val releaseStoreFile = releaseStorePath?.let { rootProject.file(it) }?.takeIf { it.isFile }
val releaseStorePassword = signingProp("storePassword", "HYBRIDDASH_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingProp("keyAlias", "HYBRIDDASH_KEY_ALIAS")
val releaseKeyPassword = signingProp("keyPassword", "HYBRIDDASH_KEY_PASSWORD")
val hasReleaseSigning = releaseStoreFile != null &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

android {
    namespace = "com.tomwi.hybriddash"
    compileSdk = 36

    defaultConfig {
        applicationId = (findProperty("hybridDashAppId") as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "com.tomwi.hybriddash"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "0.7.2"
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("personal") {
            dimension = "distribution"
        }
        create("public") {
            dimension = "distribution"
            applicationIdSuffix = ".pub"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    "personalImplementation"(libs.androidx.car.app)
    "personalImplementation"(libs.androidx.car.app.projected)

    testImplementation(libs.junit)
}
