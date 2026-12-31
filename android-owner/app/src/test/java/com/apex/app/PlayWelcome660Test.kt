package com.apex.app
import org.junit.Assert.*
import org.junit.Test
class PlayWelcome660Test{
    @Test fun profileNamePunctuationAndLocale(){
        assertEquals("Fatih KOÇ\nNasıl yardımcı olabilirim?",playWelcomeText660(" Fatih Koç. "))
        assertEquals("İpek IŞIK\nNasıl yardımcı olabilirim?",playWelcomeText660("İpek Işık"))
        assertEquals("Ada\nNasıl yardımcı olabilirim?",playWelcomeText660("Ada..."))
        assertEquals("Nasıl yardımcı olabilirim?",playWelcomeText660(null))
        assertEquals("Nasıl yardımcı olabilirim?",playWelcomeText660("  ... "))
        assertEquals("Deniz Can YILMAZ\nNasıl yardımcı olabilirim?",playWelcomeText660("Deniz   Can Yılmaz"))
    }
    @Test fun perChatTitlePinAndDraftOrdering(){
        val a=MemberChat(turns=listOf(MemberTurn("user","first")))
        val b=MemberChat(turns=listOf(MemberTurn("user","second")),customTitle="Renamed",pinned=true)
        assertEquals("Renamed",b.title);assertEquals("first",a.title)
        assertEquals(listOf(b.id,a.id),sortPlayChats660(listOf(a,b),a.id).map{it.id})
        assertEquals("new title",normalizePlayChatTitle660("  new\n title  "))
        assertEquals("Renamed",playHistoryTitle(b,mapOf(b.id to "draft")))
        val draft=MemberChat();assertNotEquals(draft.id,playBlankChat(listOf(draft),mapOf(draft.id to "unsent")).id)
    }
}
