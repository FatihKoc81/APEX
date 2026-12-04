package com.apex.app

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Presses WhatsApp's send button for a message APEX opened (owner 2026-12-04: "WhatsApp'tan mesaj at diyince de atsın").
 * WhatsApp has no API for this, so the owner enables this accessibility service once; it acts only while [pending] is
 * set (within 25 s of APEX opening the chat) and only in WhatsApp.
 */
class WaSendService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val p = pending ?: return
        if (System.currentTimeMillis() > p.until) { pending = null; p.done("zaman aşımı (WhatsApp'ta Gönder düğmesi bulunamadı)"); return }
        val pkg = event?.packageName?.toString() ?: return
        if (!pkg.startsWith("com.whatsapp")) return
        val root = rootInActiveWindow ?: return
        val send = root.findAccessibilityNodeInfosByViewId("$pkg:id/send").firstOrNull()
            ?: findByDesc(root, setOf("gönder", "send"))
            ?: return
        if (send.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            pending = null
            p.done(null)
            // Back to APEX after the message left.
            android.os.Handler(mainLooper).postDelayed({ performGlobalAction(GLOBAL_ACTION_BACK) }, 700)
        }
    }

    private fun findByDesc(n: AccessibilityNodeInfo, words: Set<String>): AccessibilityNodeInfo? {
        val d = n.contentDescription?.toString()?.lowercase()
        if (d != null && d in words && n.isClickable) return n
        for (i in 0 until n.childCount) { val c = n.getChild(i) ?: continue; findByDesc(c, words)?.let { return it } }
        return null
    }

    override fun onInterrupt() {}

    class Pending(val until: Long, val done: (String?) -> Unit)

    companion object {
        @Volatile var pending: Pending? = null

        fun enabled(context: Context): Boolean {
            val me = ComponentName(context, WaSendService::class.java).flattenToString()
            val list = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            return list.split(':').any { it.equals(me, true) }
        }
    }
}
