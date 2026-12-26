import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Read server URLs from local.properties (never hardcode GEMINI_API_KEY in the APK!)
val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

val backendHttpUrl: String = localProps.getProperty("ANAYA_BACKEND_HTTP_URL")
    ?: "https://ais-pre-m3dcvkinstxt4cthbp34zr-1050245777128.asia-southeast1.run.app"
val backendWsUrl: String = localProps.getProperty("ANAYA_BACKEND_WS_URL")
    ?: "wss://ais-pre-m3dcvkinstxt4cthbp34zr-1050245777128.asia-southeast1.run.app/ws/live"

android {
    namespace = "com.naman.anaya"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.naman.anaya"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        buildConfigField("String", "BACKEND_HTTP_URL", "\"$backendHttpUrl\"")
        buildConfigField("String", "BACKEND_WS_URL", "\"$backendWsUrl\"")
        buildConfigField("String", "ANAYA_LOCKED_VOICE", "\"Kore\"")
        buildConfigField("String", "ANAYA_LANGUAGE", "\"hi-IN\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Coroutines & OkHttp WebSocket/REST client for secure server proxy
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
