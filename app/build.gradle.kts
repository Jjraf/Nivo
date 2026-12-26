plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.jjraf.nivo"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.jjraf.nivo"
        minSdk = 26
        targetSdk = 35
        // CI passes -PversionCode/-PversionName; local builds stay at 1 so CI builds always count as newer.
        versionCode = (project.findProperty("versionCode") as String?)?.toInt() ?: 1
        versionName = (project.findProperty("versionName") as String?) ?: "1.0-local"

        // Public Mapbox token, from the MAPBOX_TOKEN repo secret. Without it Nivo works but shows no map.
        resValue("string", "mapbox_access_token", System.getenv("MAPBOX_TOKEN").orEmpty().trim())

        // Phones are arm. The phone test passes -PemulatorAbi for its x86 emulator.
        ndk { abiFilters += (project.findProperty("emulatorAbi") as String?)?.let { listOf(it) } ?: listOf("arm64-v8a", "armeabi-v7a") }
    }

    // The permanent signing key comes from GitHub Secrets during CI builds (see .github/workflows/build.yml).
    // It is never stored in this repo. Local builds without it fall back to the normal debug key.
    val keystorePath = System.getenv("SKI_KEYSTORE_PATH")
    val keyPass = System.getenv("SKI_KEY_PASSWORD")
    val hasReleaseKey = !keystorePath.isNullOrBlank() && !keyPass.isNullOrBlank()

    signingConfigs {
        if (hasReleaseKey) {
            create("ski") {
                storeFile = file(keystorePath!!)
                storePassword = keyPass
                keyAlias = "ski"
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            // Shrinking keeps the icon set from making the app huge.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("ski") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("com.mapbox.maps:android-ndk27:11.25.0")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
}
