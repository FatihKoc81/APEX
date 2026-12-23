import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.nio.file.Files
import java.nio.file.StandardCopyOption

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
val uploadStore = System.getenv("APEX_PLAY_KEYSTORE")
val uploadPass = System.getenv("APEX_PLAY_STORE_PASSWORD")
val uploadAlias = System.getenv("APEX_PLAY_KEY_ALIAS")
val uploadKeyPass = System.getenv("APEX_PLAY_KEY_PASSWORD")
val playVersionCode = System.getenv("APEX_PLAY_VERSION_CODE")?.toIntOrNull()
val playAccountOrigin = (project.findProperty("APEX_PLAY_ACCOUNT_API_ORIGIN") as? String
    ?: System.getenv("APEX_PLAY_ACCOUNT_API_ORIGIN")).orEmpty()
val playGoogleClientId = (project.findProperty("APEX_PLAY_GOOGLE_CLIENT_ID") as? String
    ?: System.getenv("APEX_PLAY_GOOGLE_CLIENT_ID")).orEmpty()
require(playAccountOrigin.isEmpty() || Regex("^https://[A-Za-z0-9.-]+/?$").matches(playAccountOrigin)) {
    "APEX_PLAY_ACCOUNT_API_ORIGIN must be a dedicated HTTPS origin."
}
require(playGoogleClientId.isEmpty() || Regex("^[0-9]+-[a-z0-9]+\\.apps\\.googleusercontent\\.com$").matches(playGoogleClientId)) {
    "Use the Google Web application OAuth client ID (not a Google client secret)."
}
// Explicit Play candidates must be functional even before signing. An upload-key
// signature applied after an unsigned CI build cannot repair missing OAuth config.
require(playVersionCode == null || (playAccountOrigin.isNotBlank() && playGoogleClientId.isNotBlank())) {
    "Set the verified Play account origin and public Google OAuth client ID for every Play candidate, signed or unsigned."
}
val playSigned = listOf(uploadStore, uploadPass, uploadAlias, uploadKeyPass).all { !it.isNullOrBlank() }
require(!playSigned || (playVersionCode != null && playVersionCode > 0)) { "Set the approved Play version code before signing." }
require(!playSigned || (playAccountOrigin.isNotBlank() && playGoogleClientId.isNotBlank())) { "Set the verified Play account origin and Google web client ID before signing." }

// Bundled at build time from the official Apache-licensed Vosk model (never fetched
// when Hey APEX starts). Offline release builds set APEX_WAKE_MODEL_ARCHIVE.
val wakeAssets = layout.buildDirectory.dir("generated/apexWakeAssets")
val wakeLocalArchive = providers.environmentVariable("APEX_WAKE_MODEL_ARCHIVE")
val prepareWakeAsset = tasks.register("prepareWakeAsset") {
    val fileName = "vosk-model-small-en-us-0.15.zip"
    val expectedSize = 41_205_931L
    val expectedSha = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
    val output = wakeAssets.map { it.file("wake/$fileName") }
    inputs.property("modelDigest", expectedSha)
    inputs.files(wakeLocalArchive.map { file(it) })
    outputs.file(output)
    doLast {
        val archive = output.get().asFile
        archive.parentFile.mkdirs()
        val temp = File(archive.parentFile, "$fileName.part")
        val local = wakeLocalArchive.orNull?.let { file(it) }
        var connection: HttpURLConnection? = null
        try {
            val input = if (local != null) local.inputStream() else {
                check(!gradle.startParameter.isOffline) { "Set APEX_WAKE_MODEL_ARCHIVE to the pinned Vosk archive for offline builds." }
                val c = URI("https://alphacephei.com/vosk/models/$fileName").toURL().openConnection() as HttpURLConnection
                connection = c
                c.connectTimeout = 20_000; c.readTimeout = 30_000
                c.instanceFollowRedirects = false
                check(c.responseCode == 200) { "Official Vosk model download failed: HTTP ${c.responseCode}" }
                c.inputStream
            }
            val digest = MessageDigest.getInstance("SHA-256")
            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3)
            var bytes = 0L
            input.use { stream ->
                temp.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        check(System.nanoTime() <= deadline) { "Official Vosk model transfer timed out." }
                        val n = stream.read(buf)
                        if (n < 0) break
                        bytes += n
                        check(bytes <= expectedSize) { "Unexpected Vosk archive length." }
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }
            check(bytes == expectedSize && digest.digest().joinToString("") { "%02x".format(it) } == expectedSha) {
                "Official Vosk model failed the pinned SHA-256 and length check."
            }
            Files.move(temp.toPath(), archive.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally {
            connection?.disconnect()
            temp.delete()
        }
    }
}

android {
    sourceSets.getByName("main").assets.srcDir(wakeAssets)
    namespace = "com.apex.app"
    compileSdk = 36
    defaultConfig {
        // Kept from the NEXORA era on purpose: changing it would make installed
        // apps unable to update in place (Android treats it as a different app).
        applicationId = "com.fatihkoc.apexassistant.test"
        minSdk = 26
        targetSdk = 36
        // +200 (2026-11-28): a locally built APK (versionCode 400) was installed while GitHub Actions was blocked; CI builds stay newer.
        versionCode = playVersionCode ?: 609 // Unsigned validation default; not an approved Play version.
        versionName = "0.2.1"
        // yt-dlp's Python/QuickJS binaries (dubbing downloads YouTube links on the phone): phones only.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        buildConfigField("String", "PLAY_ACCOUNT_API_ORIGIN", "\"$playAccountOrigin\"")
        buildConfigField("String", "PLAY_GOOGLE_CLIENT_ID", "\"$playGoogleClientId\"")
        // Render önce, olmazsa Cloudflare yedek (ServerFallback.kt, owner 2026-12-20).
        buildConfigField("String", "API_FALLBACK_URL", "\"${project.findProperty("APEX_API_FALLBACK_URL") ?: "https://apex-yedek.fatihkoc7.workers.dev/"}\"")
        buildConfigField("String", "API_BASE_URL", "\"${(project.findProperty("APEX_API_BASE_URL") ?: project.findProperty("NEXORA_API_BASE_URL")) ?: "https://apex-oknl.onrender.com/"}\"")
    }
    signingConfigs {
        if (playSigned) create("playUpload") {
            storeFile = file(checkNotNull(uploadStore))
            storePassword = uploadPass
            keyAlias = uploadAlias
            keyPassword = uploadKeyPass
        }
    }
    buildTypes {
        getByName("release") {
            if (playSigned) signingConfig = signingConfigs.getByName("playUpload")
        }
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
tasks.named("preBuild").configure { dependsOn(prepareWakeAsset) }

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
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
    implementation("com.alphacephei:vosk-android:0.3.75") { exclude(group = "net.java.dev.jna") }
    implementation("net.java.dev.jna:jna:5.13.0@aar")
}
