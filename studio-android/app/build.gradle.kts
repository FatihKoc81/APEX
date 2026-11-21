plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.apexstudio.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.apexstudio.studio"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1) + 100
        versionName = "0.2.0"
        buildConfigField("String", "API_BASE_URL", "\"https://apex-oknl.onrender.com/\"")
        buildConfigField("String", "STUDIO_OWNER_TOKEN", "\"${System.getenv("STUDIO_OWNER_TOKEN") ?: ""}\"")
    }
    signingConfigs {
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
        getByName("debug") { signingConfig = signingConfigs.getByName("stableDebug") }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
