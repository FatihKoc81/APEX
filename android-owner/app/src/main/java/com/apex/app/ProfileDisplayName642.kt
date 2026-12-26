package com.apex.app

import java.util.Locale

private val profileTurkish=Locale.forLanguageTag("tr-TR")
private fun profileWords(name:String?)=name?.trim()?.split(Regex("\\s+"))?.filter{it.isNotBlank()}.orEmpty()
/** Display-only; never changes the provider or server account identity. */
internal fun formatProfileDisplayName(name:String?):String?{
    val words=profileWords(name)
    if(words.isEmpty())return null
    return if(words.size==1)words.first() else words.dropLast(1).joinToString(" ")+" "+words.last().uppercase(profileTurkish)
}
internal fun profileInitials(name:String?):String{
    val letters=profileWords(name).mapNotNull{word->word.firstOrNull{it.isLetterOrDigit()}}
    return when(letters.size){
        0->""
        1->letters.first().toString()
        else->""+letters.first()+letters.last()
    }.uppercase(profileTurkish)
}
