package com.apex.app

import java.util.Locale

/** Welcome label is display-only; it never mutates the Google/Play profile identity. */
internal fun playWelcomeText660(profileName:String?):String{
    val parts=profileName?.trim()?.trimEnd('.')?.trimEnd()?.split(Regex("\\s+"))?.filter{it.isNotBlank()}.orEmpty()
    val name=when(parts.size){
        0->""
        1->parts.first()
        else->parts.dropLast(1).joinToString(" ")+" "+parts.last().uppercase(Locale.forLanguageTag("tr-TR"))
    }
    return if(name.isBlank())"Nasıl yardımcı olabilirim?"else "$name\nNasıl yardımcı olabilirim?"
}
