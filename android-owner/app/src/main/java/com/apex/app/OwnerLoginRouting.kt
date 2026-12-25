package com.apex.app

import java.security.MessageDigest
import java.util.Base64
import org.json.JSONObject

// Immutable per-owner subject hash is a routing hint only. Server independently verifies OAuth claims.
internal enum class OwnerLoginRoute { OWNER, MEMBER, OWNER_UNAVAILABLE }
internal fun ownerSubjectMarker(subject: String): String = MessageDigest.getInstance("SHA-256")
    .digest(("apex-owner-routing-v1:" + subject).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
internal fun selectOwnerRoute(subject: String?, marker: String, gatewayChallenge: Boolean): OwnerLoginRoute {
    if(subject.isNullOrBlank() || !marker.matches(Regex("[a-f0-9]{64}")) || ownerSubjectMarker(subject) != marker) return OwnerLoginRoute.MEMBER
    return if(gatewayChallenge) OwnerLoginRoute.OWNER else OwnerLoginRoute.OWNER_UNAVAILABLE
}
internal fun unverifiedGoogleSubjectForRouting(token: String): String? = runCatching {
    val parts=token.split('.'); require(parts.size==3 && parts[1].length<=12000)
    JSONObject(String(Base64.getUrlDecoder().decode(parts[1]),Charsets.UTF_8)).optString("sub").takeIf { it.matches(Regex("[A-Za-z0-9_-]{6,255}")) }
}.getOrNull()

internal fun unverifiedGoogleDisplayName(token:String):String?=runCatching {
    val parts=token.split('.');require(parts.size==3&&parts[1].length<=12000)
    JSONObject(String(Base64.getUrlDecoder().decode(parts[1]),Charsets.UTF_8)).optString("name").trim().take(80).takeIf{it.isNotBlank()}
}.getOrNull()

// These are populated in the private Test build after trusted owner subject enrollment.
// Production/Play builds stay blank; no owner host or marker shipped by default.
internal object OwnerTestBuild {
    val ORIGIN = if(BuildConfig.PAIRED_OWNER_TEST) "https://apex-owner-test-isolated.fatihkoc7.workers.dev" else ""
    val HOST = if(BuildConfig.PAIRED_OWNER_TEST) "apex-owner-test-isolated.fatihkoc7.workers.dev" else ""
    const val SUBJECT_MARKER = ""
}

/** Marker is non-secret routing metadata only; no raw Google subject or token is retained here. */
internal object OwnerRoutingMarkerStore {
    private const val prefs="apex_owner_routing_config"
    fun load(context:android.content.Context):String?=context.getSharedPreferences(prefs,android.content.Context.MODE_PRIVATE).getString("marker",null)?.takeIf{it.matches(Regex("[a-f0-9]{64}"))}
    fun save(context:android.content.Context,marker:String):Boolean {require(marker.matches(Regex("[a-f0-9]{64}")));return context.getSharedPreferences(prefs,android.content.Context.MODE_PRIVATE).edit().putString("marker",marker).commit()}
}
