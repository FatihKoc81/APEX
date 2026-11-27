plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.apex.canlidublaj"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.apex.canlidublaj"
        // AudioPlaybackCapture (other apps' sound) exists from Android 10.
        minSdk = 29
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
        versionName = "0.1.0"
        buildConfigField("String", "API_BASE_URL", "\"${project.findProperty("APEX_API_BASE_URL") ?: "https://apex-oknl.onrender.com/"}\"")
    }
    signingConfigs {
        // Same stable debug key as the APEX app (restored by CI), so updates install over each other.
        create("stableDebug") {
            storeFile = file("nexora-debug.keystore")
            enableV1Signing = true
            enableV2Signing = true
            storePassword = "nexoraDebug2026"
            keyAlias = "nexora"
            keyPassword = "nexoraDebug2026"
        }
    }
    buildTypes {
        getByName("debug") { if (file("nexora-debug.keystore").exists()) signingConfig = signingConfigs.getByName("stableDebug") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
}
