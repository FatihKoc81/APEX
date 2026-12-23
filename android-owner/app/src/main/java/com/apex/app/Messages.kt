package com.apex.app

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telephony.SmsManager
import java.util.Locale

/**
 * Message orders (owner 2026-12-04: "Aşkıma mesaj at. Seni seviyorum yaz." — APEX answered "Ben doğrudan mesaj
 * gönderemiyorum"). The app runs on the owner's phone, so it finds the contact and sends the SMS itself
 * (SmsManager, no extra tap). "WhatsApp" in the order opens WhatsApp with the text ready (WhatsApp lets no other
 * app press its send button).
 */
data class MessageOrder(val recipient: String, val body: String, val whatsapp: Boolean)

private val TRL = Locale("tr", "TR")
private val ORDER = Regex(
    "^(.{1,60}?)\\s+(?:bir\\s+)?(sms|mesaj|masaj|mesej|msj)\\p{L}*(?:\\s+(?:mesajı|mesaj|sms))?\\s+(?:(?:at|gönder|gonder|yolla|yaz|çek|cek|ilet)\\p{L}*|ay(?!\\p{L}))\\s*[.,:!;-]*\\s*(.*)$",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val QUOTED = Regex("[\"“”'‘’«](.+?)[\"“”'‘’»]")
private val TAIL = Regex("^(.*?)[\\s,]*(?:diye\\s+)?(?:yaz|yağız|de|söyle|soyle|olarak\\s+yaz|yazsın|desin)\\p{L}*[.!]*$", RegexOption.IGNORE_CASE)
private val DIYE = Regex("^(.+?)\\s+(?:[\"“'‘«](.+?)[\"”'’»]|(.+?))\\s+diye$", RegexOption.IGNORE_CASE)

// "WhatsApp'tan", "whatsapp üzerinden", "wp ile" … anywhere in the order (owner 2026-12-04).
private val WA = Regex("(?<![\\p{L}])(?:whatsapp|whatsap|watsap|vatsap|watsapp|wapp|wp)\\p{L}*(?:['’]\\p{L}+)?(?:\\s+(?:üzerinden|uzerinden|ile|den|dan|tan|ten))?", RegexOption.IGNORE_CASE)
private val MSG_WORD = Regex("(?<![\\p{L}])(?:sms|mesaj|masaj|mesej|msj)", RegexOption.IGNORE_CASE)

fun parseMessageOrder(text: String): MessageOrder? {
    var src = stripWake(text)
    val wa = WA.containsMatchIn(src)
    if (wa) src = WA.replace(src, if (MSG_WORD.containsMatchIn(src)) " " else " mesaj ").replace(Regex("\\s+"), " ").trim()
    val m = ORDER.find(src) ?: return null
    var who = m.groupValues[1].trim().trimEnd(',', ':')
    var rest = m.groupValues[3].trim().replace(Regex("^(m[ıiuü]s[ıiuü]n|lütfen|lutfen)[?.!]*\\s*", RegexOption.IGNORE_CASE), "")
    var body = ""
    // "Aşkıma 'seni seviyorum' diye mesaj at"
    DIYE.find(who)?.let { d -> who = d.groupValues[1].trim(); body = d.groupValues[2].ifBlank { d.groupValues[3] }.trim() }
    if (body.isBlank() && rest.isNotBlank()) {
        rest = TAIL.find(rest)?.groupValues?.get(1)?.trim()?.ifBlank { rest } ?: rest
        body = QUOTED.find(rest)?.groupValues?.get(1) ?: rest
    }
    body = body.trim().trim('"', '“', '”', '\'', '‘', '’', '«', '»').trim()
    val whatsapp = wa
    who = who.removePrefix("bana ").trim()
    // An empty body is allowed: APEX then asks "Ne yazayım?" and the next sentence is the message.
    if (who.isBlank() || who.split(Regex("\\s+")).size > 4) return null
    if (Regex("^(ben|sen|biz|siz|o|ona|bu|şu|kim|nasıl|neden|bir)$", RegexOption.IGNORE_CASE).matches(who)) return null
    return MessageOrder(who, body, whatsapp)
}

/** "Hey APEX, …" said to wake the phone is not part of the order. */
fun stripWake(text: String): String =
    text.trim().replace(Regex("^(hey|hi|hay|ey|okay|ok)?\\s*,?\\s*(apex|apeks|ap[eı]ks)\\b[\\s,.!:]*", RegexOption.IGNORE_CASE), "").trim()

/** Name forms to look up: "Aşkıma" → aşkıma, aşkım; "Ahmet'e" → ahmet; "Ayşeye" → ayşe. */
fun recipientStems(who: String): List<String> {
    val w = norm(who)
    val out = linkedSetOf<String>()
    val apo = who.indexOfFirst { it == '\'' || it == '’' }
    if (apo > 0) out += norm(who.substring(0, apo))
    out += w
    for (suf in listOf("ya", "ye", "na", "ne", "a", "e")) if (w.length > suf.length + 2 && w.endsWith(suf)) out += w.dropLast(suf.length)
    return out.toList()
}

private fun norm(s: String) = s.lowercase(TRL).replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

object Messages {
    fun permissions(whatsapp: Boolean): Array<String> =
        if (whatsapp) arrayOf(Manifest.permission.READ_CONTACTS) else arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.SEND_SMS)

    fun granted(context: Context, whatsapp: Boolean) = permissions(whatsapp).all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** (name, number) of the best contact match, or the number itself when [who] is a phone number. */
    fun findContact(context: Context, who: String): Pair<String, String>? {
        val digits = who.filter { it.isDigit() || it == '+' }
        if (digits.count { it.isDigit() } >= 7 && digits.length >= who.replace(" ", "").length - 1) return who to digits
        val stems = recipientStems(who)
        var best: Pair<String, String>? = null
        var bestScore = 0
        context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY),
            null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val number = c.getString(1) ?: continue
                val n = norm(name)
                var score = 0
                stems.forEachIndexed { i, s ->
                    val bonus = 10 - i
                    score = maxOf(score, when {
                        n == s -> 300 + bonus
                        n.split(' ').contains(s) -> 200 + bonus
                        n.startsWith(s) -> 120 + bonus
                        s.length >= 4 && n.contains(s) -> 60 + bonus
                        else -> 0
                    })
                }
                if (score > 0 && c.getInt(2) == 1) score += 1
                if (score > bestScore) { bestScore = score; best = name to number }
            }
        }
        return best
    }

    /** Sends the SMS; [done] gets null on success or a Turkish error. */
    fun sendSms(context: Context, number: String, body: String, done: (String?) -> Unit) {
        val sms = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else @Suppress("DEPRECATION") SmsManager.getDefault()
        val parts = sms.divideMessage(body)
        val action = "com.apex.app.SMS_SENT." + System.nanoTime()
        var left = parts.size
        var failed: String? = null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (resultCode != android.app.Activity.RESULT_OK && failed == null) failed = when (resultCode) {
                    SmsManager.RESULT_ERROR_NO_SERVICE -> "şebeke yok"
                    SmsManager.RESULT_ERROR_RADIO_OFF -> "telefon uçak modunda"
                    else -> "hata kodu $resultCode"
                }
                if (--left <= 0) { runCatching { context.unregisterReceiver(this) }; done(failed) }
            }
        }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(receiver, IntentFilter(action))
        val sent = ArrayList(parts.indices.map {
            PendingIntent.getBroadcast(context, it, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
        })
        try { sms.sendMultipartTextMessage(number, null, parts, sent, null) }
        catch (e: Exception) { runCatching { context.unregisterReceiver(receiver) }; done(e.message ?: "gönderilemedi") }
    }

    /** WhatsApp chat with the text typed in (Turkish numbers get +90). */
    fun openWhatsApp(context: Context, number: String, body: String): Boolean {
        var d = number.filter { it.isDigit() }
        if (d.startsWith("00")) d = d.drop(2)
        else if (d.startsWith("0")) d = "90" + d.drop(1)
        else if (d.length == 10 && d.startsWith("5")) d = "90$d"
        val uri = Uri.parse("https://api.whatsapp.com/send?phone=$d&text=" + Uri.encode(body))
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b", null)) {
            val i = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { if (pkg != null) setPackage(pkg) }
            if (runCatching { context.startActivity(i) }.isSuccess) return true
        }
        return false
    }
}
