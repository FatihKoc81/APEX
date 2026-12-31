# CI emulator tests only (debug app shrunk with APEX_R8_DEBUG). The test APK reuses the app's Kotlin
# runtime, so keep it here; the Play release does not use this file.
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
