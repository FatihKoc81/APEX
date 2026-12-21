plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.apex.app"
    compileSdk = 35
    defaultConfig {
        // Kept from the NEXORA era on purpose: changing it would make installed
        // apps unable to update in place (Android treats it as a different app).
        applicationId = "com.nexora.mobile"
        minSdk = 26
        targetSdk = 35
        // +200 (2026-11-28): a locally built APK (versionCode 400) was installed while GitHub Actions was blocked; CI builds stay newer.
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1) + 200
        versionName = "0.2.1"
        // yt-dlp's Python/QuickJS binaries (dubbing downloads YouTube links on the phone): phones only.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        // Render önce, olmazsa Cloudflare yedek (ServerFallback.kt, owner 2026-12-20).
        buildConfigField("String", "API_FALLBACK_URL", "\"${project.findProperty("APEX_API_FALLBACK_URL") ?: "https://apex-yedek.fatihkoc7.workers.dev/"}\"")
        buildConfigField("String", "API_BASE_URL", "\"${(project.findProperty("APEX_API_BASE_URL") ?: project.findProperty("NEXORA_API_BASE_URL")) ?: "https://apex-oknl.onrender.com/"}\"")
    }
    signingConfigs {
        // Legacy debug keystore reused so existing installs keep updating. Its
        // password is not a secret worth protecting; move to a real release key
        // stored in GitHub Secrets before any public store release.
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
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    // youtubedl-android runs libpython.so etc. as executables, so they must be extracted to disk.
    packaging { jniLibs { useLegacyPackaging = true } }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // yt-dlp on the phone (YouTube blocks GitHub/Kaggle IPs, not home/mobile connections). No ffmpeg module (140 MB):
    // single-file formats only.
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    // "Hey APEX" wake word (owner 2026-12-04): offline Vosk recognizer with a two-phrase grammar, runs in WakeService.
    implementation("com.alphacephei:vosk-android:0.3.47") { exclude(group = "net.java.dev.jna") }
    implementation("net.java.dev.jna:jna:5.13.0@aar")
}
