package com.apex.app
import org.junit.Assert.*
import org.junit.Test

class ApexAnswer655Test {
    @Test fun splitsCodeFromWords(){
        assertEquals(listOf(AnswerPart("Şunu yaz:",false),AnswerPart("adb devices\nls",true),AnswerPart("Bitti.",false)),answerParts("Şunu yaz:\n```bash\nadb devices\nls\n```\nBitti."))
        assertEquals(listOf(AnswerPart("a\nb",true)),answerParts("```\na\nb"));assertEquals(listOf(AnswerPart("Düz `kod` yazı",false)),answerParts("Düz `kod` yazı"));assertTrue(answerParts("").isEmpty())
    }
    @Test fun marksBecomeStylesAndNothingIsLost(){
        val a=answerText("## Plan\n* **Sabah:** Şelale\n- 2*3*4 kalır\nBak: https://ornek.com/a.")
        assertEquals("Plan\n•  Sabah: Şelale\n•  2*3*4 kalır\nBak: https://ornek.com/a.",a.text)
        assertEquals("https://ornek.com/a",a.getLinkAnnotations(0,a.length).single().let{a.text.substring(it.start,it.end)});assertEquals("** boş ** kalır",answerText("** boş ** kalır").text)
    }
}
