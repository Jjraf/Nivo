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

        // Firebase settings for friends, read from the GOOGLE_SERVICES_JSON repo secret (google-services.json).
        // Without it Nivo works but friends are switched off.
        val fb = firebaseConfig(System.getenv("GOOGLE_SERVICES_JSON").orEmpty())
        fb.forEach { (k, v) -> resValue("string", k, v) }
        // Friend invite links: https://<project>.web.app/add/CODE opens Nivo.
        val inviteHost = fb["fb_project"].orEmpty().let { if (it.isBlank()) "invites.invalid" else "$it.web.app" }
        manifestPlaceholders["inviteHost"] = inviteHost
        resValue("string", "invite_host", inviteHost)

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
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-database")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("androidx.media:media:1.7.0")

    implementation("com.mapbox.maps:android-ndk27:11.25.0")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
}

/** The few values Nivo needs from google-services.json, without the Google Services plugin. */
fun firebaseConfig(json: String): Map<String, String> {
    val out = linkedMapOf("fb_project" to "", "fb_app" to "", "fb_key" to "", "fb_db" to "", "fb_web_client" to "")
    if (json.isBlank()) { println("Firebase: no GOOGLE_SERVICES_JSON, friends off"); return out }
    try {
        @Suppress("UNCHECKED_CAST")
        val j = groovy.json.JsonSlurper().parseText(json) as Map<String, Any?>
        val info = j["project_info"] as Map<*, *>
        val project = info["project_id"] as String
        out["fb_project"] = project
        out["fb_db"] = (info["firebase_url"] as String?) ?: "https://$project-default-rtdb.firebaseio.com"
        @Suppress("UNCHECKED_CAST")
        val client = (j["client"] as List<Map<String, Any?>>).first {
            ((it["client_info"] as Map<*, *>)["android_client_info"] as Map<*, *>)["package_name"] == "com.jjraf.nivo"
        }
        out["fb_app"] = (client["client_info"] as Map<*, *>)["mobilesdk_app_id"] as String
        out["fb_key"] = ((client["api_key"] as List<*>).first() as Map<*, *>)["current_key"] as String
        val invite = ((client["services"] as Map<*, *>?)?.get("appinvite_service") as Map<*, *>?)?.get("other_platform_oauth_client") as List<*>?
        val oauth = ((client["oauth_client"] as List<*>?).orEmpty() + invite.orEmpty()).map { it as Map<*, *> }
        out["fb_web_client"] = oauth.firstOrNull { (it["client_type"] as Number).toInt() == 3 }?.get("client_id") as String? ?: ""
    } catch (e: Exception) {
        println("Firebase: google-services.json couldn't be read (${e.javaClass.simpleName})")
    }
    println("Firebase: " + out.map { (k, v) -> "$k=${if (v.isNotEmpty()) "set" else "MISSING"}" }.joinToString(" "))
    return out
}
