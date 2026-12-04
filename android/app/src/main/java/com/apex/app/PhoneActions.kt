package com.apex.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import java.util.Locale

/** Phone jobs the server recognises in an order (owner 2026-12-04: "Talimat almıyor, yapamıyorum diyor"). */
object PhoneActions {
    private val TR = Locale("tr", "TR")
    private fun norm(s: String) = s.lowercase(TR).replace(Regex("[^\\p{L}\\p{N}]"), "")

    /** Calls directly with CALL_PHONE (asked once); until it is granted the dialer opens with the number. */
    fun call(activity: Activity, who: String): String {
        val c = runCatching { Messages.findContact(activity, who) }.getOrNull() ?: return "📇 Rehberde \"$who\" bulamadım."
        val (name, number) = c
        val direct = activity.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        if (!direct) activity.requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), 9301)
        val i = Intent(if (direct) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (runCatching { activity.startActivity(i) }.isSuccess) "📞 $name aranıyor ($number)." else "❌ Arama başlatılamadı."
    }

    /** Opens the installed app whose name matches best ("YouTube'u aç"). */
    fun open(context: Context, app: String): String {
        val pm = context.packageManager
        val want = norm(app)
        if (want.isEmpty()) return "❓ Hangi uygulamayı açayım?"
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        var best: Pair<String, String>? = null
        var score = 0
        for (ri in apps) {
            val label = ri.loadLabel(pm).toString()
            val n = norm(label)
            val s = when { n == want -> 3; n.startsWith(want) || want.startsWith(n) && n.length >= 3 -> 2; n.contains(want) -> 1; else -> 0 }
            if (s > score) { score = s; best = label to ri.activityInfo.packageName }
        }
        val (label, pkg) = best ?: return "📱 \"$app\" adında bir uygulama bulamadım."
        val launch = pm.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return "❌ $label açılamadı."
        return if (runCatching { context.startActivity(launch) }.isSuccess) "📱 $label açıldı." else "❌ $label açılamadı."
    }

    fun alarm(context: Context, hour: Int, minute: Int, label: String): String {
        val i = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .apply { if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label) }
        val t = String.format(TR, "%02d:%02d", hour, minute)
        return if (runCatching { context.startActivity(i) }.isSuccess) "⏰ Alarm $t için kuruldu." else "❌ Alarm kurulamadı."
    }
}
