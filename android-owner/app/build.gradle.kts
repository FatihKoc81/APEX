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
// The Test-only measurement source (com.fk.presence) is not part of this Play tree; the build refuses if it ever comes back.
require(System.getenv("APEX_PLAY_BUILD") != "true" || !file("src/main/java/com/fk/presence").exists()) { "FK Presence candidate is test-source only; Play build refused." }
val pairedOwnerTest = System.getenv("APEX_OWNER_PAIRED_TEST") == "true"
val ownerVersionCode = System.getenv("APEX_OWNER_TEST_VERSION_CODE")?.toIntOrNull()
require(ownerVersionCode == null || ownerVersionCode > 0) { "Set a positive owner Test version code." }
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
// Explicit owner Test candidates require verified OAuth configuration. Signing is a separate protected release step.
require(!pairedOwnerTest || (System.getenv("APEX_PLAY_BUILD") != "true" && playAccountOrigin.isBlank() && playGoogleClientId.isBlank())) { "Independent paired Test must not contain Play account credentials." }
require(ownerVersionCode == null || pairedOwnerTest || (playAccountOrigin.isNotBlank() && playGoogleClientId.isNotBlank())) { "Set verified account origin and public OAuth client ID for owner Test." }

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


// Offline owner voice verification dependencies. Exact official release artifacts,
// never downloaded or initialized by the phone while it is listening.
val speaker623Dir = layout.buildDirectory.dir("speaker623")
val speaker623Aar = speaker623Dir.map { it.file("sherpa-onnx-static-link-onnxruntime-2.0.4.aar") }
val speaker623Assets = speaker623Dir.map { it.dir("assets") }
val prepareSpeaker623 = tasks.register("prepareSpeaker623") {
    val entries = listOf(
        Triple("sherpa-onnx-static-link-onnxruntime-2.0.4.aar", "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar", "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087"),
        Triple("assets/wespeaker_en_voxceleb_resnet34_LM.onnx", "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/wespeaker_en_voxceleb_resnet34_LM.onnx", "ce2c5db3fb2c438f1d58de35577c951bc27ea0d41ef74968de4a480a1a59e39b"),
        Triple("assets/vosk-model-small-tr-0.3.zip", "https://alphacephei.com/vosk/models/vosk-model-small-tr-0.3.zip", "8c8d07cec1bce31add14967c16891c84152cdf76d391e33c08278119b9ea96e5")
    )
    inputs.property("pinnedSpeaker623Artifacts", entries.joinToString(";"))
    outputs.files(entries.map { speaker623Dir.map { d -> d.file(it.first) } })
    doLast {
        val limits = listOf(42076452L, 26530589L, 45_000_000L)
        val localNames = listOf("APEX_SPEAKER_AAR", "APEX_SPEAKER_MODEL", "APEX_TURKISH_ASR_MODEL")
        entries.forEachIndexed { i, (name,url,expected) ->
            val dest = speaker623Dir.get().file(name).asFile
            dest.parentFile.mkdirs()
            val tmp = File(dest.parentFile, dest.name+".part")
            try {
                val local = System.getenv(localNames[i])?.takeIf { it.isNotBlank() }?.let { file(it) }
                check(local != null || !gradle.startParameter.isOffline) { "Set "+localNames[i]+" to the pinned offline asset" }
                val digest = MessageDigest.getInstance("SHA-256")
                val source = local?.inputStream() ?: URI(url).toURL().openConnection().apply {
                    connectTimeout=20_000;readTimeout=45_000
                }.getInputStream()
                var length=0L
                val deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(4)
                source.use { stream -> tmp.outputStream().use { out ->
                    val buffer=ByteArray(32768)
                    while(true) {
                        check(System.nanoTime()<=deadline)
                        val n=stream.read(buffer);if(n<0)break
                        length+=n;check(length<=limits[i]);digest.update(buffer,0,n);out.write(buffer,0,n)
                    }
                }}
                check(digest.digest().joinToString(""){"%02x".format(it)}==expected){"Pinned offline voice artifact failed SHA-256: "+name}
                Files.move(tmp.toPath(),dest.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
            } finally { tmp.delete() }
        }
    }
}

android {
    sourceSets.getByName("main").assets.srcDir(wakeAssets)
    sourceSets.getByName("main").assets.srcDir(speaker623Assets)
    // Only the separately distributed Test APK can request Android's user-controlled package installer.
    // Keep the Play variant and its merged manifest free of sideload permissions.
    if (System.getenv("APEX_PLAY_BUILD") != "true")
        listOf("debug", "release").forEach { sourceSets.getByName(it).manifest.srcFile("src/testUpdater/AndroidManifest.xml") }
    // Voice screen guidance uses Android MediaProjection only, with per-image consent.
    namespace = "com.apex.app"
    compileSdk = 36
    defaultConfig {
        // Kept from the NEXORA era on purpose: changing it would make installed
        // apps unable to update in place (Android treats it as a different app).
        // The Play app ("APEX") is built from this same source, so it can never show an older design than APEX Test.
        // It has no owner gateway (OwnerTestBuild stays blank) and is delivered unsigned; the upload key is not here.
        val playBuild = System.getenv("APEX_PLAY_BUILD") == "true"
        applicationId = if (playBuild) "com.fatihkoc.apexassistant" else "com.fatihkoc.apexassistant.test"
        manifestPlaceholders["appLabel"] = "APEX" // Owner decision 2026-12-31: both apps are simply called APEX.
        manifestPlaceholders["appIcon"] = if (playBuild) "@mipmap/ic_launcher_play" else "@mipmap/ic_launcher"
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // +200 (2026-11-28): a locally built APK (versionCode 400) was installed while GitHub Actions was blocked; CI builds stay newer.
        versionCode = ownerVersionCode ?: 633 // Unsigned validation only.
        versionName = "0.2.1"
        // yt-dlp's Python/QuickJS binaries (dubbing downloads YouTube links on the phone): phones only.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        buildConfigField("Boolean", "PAIRED_OWNER_TEST", pairedOwnerTest.toString())
        buildConfigField("String", "PLAY_ACCOUNT_API_ORIGIN", "\"$playAccountOrigin\"")
        buildConfigField("String", "PLAY_GOOGLE_CLIENT_ID", "\"$playGoogleClientId\"")
        // Render önce, olmazsa Cloudflare yedek (ServerFallback.kt, owner 2026-12-20).
        buildConfigField("String", "API_FALLBACK_URL", "\"${project.findProperty("APEX_API_FALLBACK_URL") ?: "https://apex-yedek.fatihkoc7.workers.dev/"}\"")
        buildConfigField("String", "API_BASE_URL", "\"${(project.findProperty("APEX_API_BASE_URL") ?: project.findProperty("NEXORA_API_BASE_URL")) ?: "https://apex-oknl.onrender.com/"}\"")
    }
    // No release signing configuration: use protected external signer for owner Test only.
    // Play only (owner 2026-12-31, Play "DEX optimization" warning): R8 shrinks and optimizes the Play bundle; owner Test stays unminified.
    buildTypes {
        getByName("release") {
            isMinifyEnabled = System.getenv("APEX_PLAY_BUILD") == "true"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // CI only: the same R8 rules on the debug app, so the emulator tests run against shrunk code.
        getByName("debug") {
            isMinifyEnabled = System.getenv("APEX_PLAY_BUILD") == "true" && System.getenv("APEX_R8_DEBUG") == "true"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro"), "proguard-ci-tests.pro")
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
tasks.named("preBuild").configure { dependsOn(prepareWakeAsset,prepareSpeaker623) }

dependencies {
    implementation("com.google.firebase:firebase-auth:24.0.1")
    implementation("com.google.firebase:firebase-database:22.0.0")
    implementation("com.google.firebase:firebase-appcheck-playintegrity:19.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    implementation(files(speaker623Aar).builtBy(prepareSpeaker623))
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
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
