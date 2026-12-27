package com.apex.app
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OwnerResultInbox655Test {
    private fun task(id:Char,status:String,extra:String="")=parseOwnerTaskView(JSONObject("""{"id":"multi_${id.toString().repeat(32)}","prompt":"iş","status":"$status","steps":[]$extra}"""))
    @Test fun writesTheResultOnceIntoItsOwnChat(){
        val a=MemberChat("sohbet-1",listOf(MemberTurn("user","yap")));val b=MemberChat("sohbet-2",listOf(MemberTurn("user","başka")))
        val rows=listOf(task('a',"completed",""","result":"Bitti, testler geçti.","spentUsd":0.0312"""),task('b',"running"),task('c',"cancelled"),task('d',"completed",""","result":"yabancı""""))
        val waiting=mapOf(rows[0].id to "sohbet-1",rows[1].id to "sohbet-2",rows[2].id to "sohbet-2")
        val (chats,done)=ownerDeliverResults(listOf(a,b),rows,waiting)
        assertEquals("Bitti, testler geçti.\n\nHarcanan: 0,03 $",chats[0].turns.last().text);assertEquals(1,chats[1].turns.size);assertEquals(listOf(rows[0].id,rows[2].id),done)
        assertEquals(chats,ownerDeliverResults(chats,rows,waiting).first)
    }
    @Test fun everyResultSaysWhatItCost(){
        assertEquals("",ownerSpentText(null));assertEquals("\n\nHarcanan: 0 $ (ücretsiz modeller)",ownerSpentText(0.0));assertEquals("\n\nHarcanan: 0,0042 $",ownerSpentText(0.0042));assertEquals("\n\nHarcanan: 1,20 $",ownerSpentText(1.2))
    }
    @Test fun saysWhenItCouldNotFinish(){
        val t=ownerResultText(task('e',"failed",""","error":"Hiçbir model cevap vermedi.""""))!!
        assertTrue(t.startsWith("Bu iş tamamlanamadı. Hiçbir model cevap vermedi."));assertTrue(t.contains("yeniden deneyebilirsin"));assertNull(ownerResultText(task('f',"queued")))
    }
}
