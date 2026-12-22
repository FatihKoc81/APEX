package com.apex.app

import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-local, atomic authorization for isolated review voice; never reads owner preferences. */
internal object ReviewVoiceScope {
    private data class Grant(val bound: PlaySession? = null, val wake: Boolean = false, val projection: Boolean = false)
    @Volatile private var grant = Grant()
    internal data class Report(val id: String, val text: String)
    private val lastReport = MutableStateFlow<Report?>(null)
    val report = lastReport.asStateFlow()

    @Synchronized fun bind(session: PlaySession) {
        lastReport.value = null
        grant = Grant(session.takeIf { it.review && it.reviewVision && it.access == PlayAccess.MEMBER && it.token.startsWith("apxreview1.") && it.active() })
    }
    @Synchronized fun clear() { grant = Grant(); lastReport.value = null }
    private fun active(g: Grant, session: PlaySession): Boolean =
        g.bound?.let { it.token == session.token && it.active() && it.reviewVision } == true
    fun matches(session: PlaySession): Boolean = active(grant, session)
    @Synchronized fun enableWake(session: PlaySession): Boolean {
        val g = grant
        if (!active(g, session)) return false
        grant = g.copy(wake = true)
        return true
    }
    @Synchronized fun disableWake(expectedToken: String? = null) {
        val g = grant
        if (expectedToken != null && g.bound?.token != expectedToken) return
        grant = g.copy(wake = false, projection = false)
    }
    @Synchronized fun allowProjection(session: PlaySession): Boolean {
        val g = grant
        if (!active(g, session) || !g.wake) return false
        grant = g.copy(projection = true)
        return true
    }
    @Synchronized fun stopProjection(expectedToken: String? = null) {
        val g = grant
        if (expectedToken != null && g.bound?.token != expectedToken) return
        grant = g.copy(projection = false)
    }
    fun wakeSession(): PlaySession? {
        val g = grant
        return g.bound?.takeIf { g.wake && it.active() }
    }
    @Synchronized fun rememberReport(token: String, id: String?, text: String) {
        val g = grant
        if (g.bound?.token != token || g.bound?.active() != true || !g.wake || !g.projection) return
        lastReport.value = id?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{43}")) && text.isNotBlank() }
            ?.let { Report(it, text.take(1200)) }
    }

    @Synchronized fun clearReport(token: String, id: String) {
        if (grant.bound?.token == token && lastReport.value?.id == id) lastReport.value = null
    }

    fun projectionSession(): PlaySession? {
        val g = grant
        return g.bound?.takeIf { g.wake && g.projection && it.active() }
    }
}

internal fun reviewScreenGuideCommand(text: String): ScreenGuideCommand =
    when (text.trim().lowercase(Locale.ROOT).trimEnd('.', '?', '!').trimEnd()) {
        "capture", "capture screen", "capture the screen", "take a screenshot", "take screenshot", "screenshot" -> ScreenGuideCommand.CAPTURE
        "stop", "cancel", "stop listening" -> ScreenGuideCommand.STOP
        else -> screenGuideCommand(text)
    }
