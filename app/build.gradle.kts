import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) {
        f.inputStream().use { load(it) }
    }
}
val mapsApiKey: String = (localProps.getProperty("MAPS_API_KEY")
    ?: System.getenv("MAPS_API_KEY")
    ?: "").trim()

val releaseStoreFilePath: String? = (localProps.getProperty("GEOLENS_STORE_FILE")
    ?: System.getenv("GEOLENS_STORE_FILE"))?.trim()?.takeIf { it.isNotEmpty() }
val releaseStorePassword: String? = (localProps.getProperty("GEOLENS_STORE_PASSWORD")
    ?: System.getenv("GEOLENS_STORE_PASSWORD"))?.trim()?.takeIf { it.isNotEmpty() }
val releaseKeyAlias: String? = (localProps.getProperty("GEOLENS_KEY_ALIAS")
    ?: System.getenv("GEOLENS_KEY_ALIAS"))?.trim()?.takeIf { it.isNotEmpty() }
val releaseKeyPassword: String? = (localProps.getProperty("GEOLENS_KEY_PASSWORD")
    ?: System.getenv("GEOLENS_KEY_PASSWORD"))?.trim()?.takeIf { it.isNotEmpty() }
val releaseKeystoreFile = releaseStoreFilePath?.let { rootProject.file(it) }?.takeIf { it.exists() }
val hasReleaseSigning = releaseKeystoreFile != null &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

android {
    namespace = "com.gpsmapcamera.app"
    compileSdk = 36
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.geolens.camera"
        minSdk = 26
        targetSdk = 36
        versionCode = 12
        versionName = "1.7.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        val escapedKey = mapsApiKey.replace("\\", "\\\\").replace("\"", "\\\"")
        buildConfigField("String", "MAPS_API_KEY", "\"$escapedKey\"")
        manifestPlaceholders["MAPS_API_KEY"] = mapsApiKey.ifBlank { "UNCONFIGURED" }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.video)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.camera.effects)
    implementation(libs.androidx.camera.extensions)

    implementation(libs.androidx.exifinterface)
    implementation(libs.play.services.location)
    implementation(libs.play.services.maps)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.guava.android)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
