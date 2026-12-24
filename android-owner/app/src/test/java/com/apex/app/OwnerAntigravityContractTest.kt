package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class OwnerAntigravityContractTest {
    @Test fun pathRejectsRawRemoteIdsAndTraversal(){
        val id="ag_"+"a".repeat(32)
        assertEquals("/owner-test/antigravity/jobs/$id",ownerAgJobPath(id))
        for(bad in listOf("v1_remote_123","../tasks","$id/cancel","https://example.org/$id","ag_"+"a".repeat(31))){
            assertTrue(runCatching{ownerAgJobPath(bad)}.isFailure)
        }
    }
    @Test fun explicitConsentRequiredBeforeCreatingRequest(){
        assertTrue(runCatching{ownerAgRequest("example","request1234567890",false)}.isFailure)
        assertTrue(runCatching{ownerAgRequest("","request1234567890",true)}.isFailure)
        assertTrue(runCatching{ownerAgRequest("x".repeat(OWNER_AG_MAX_PROMPT+1),"request1234567890",true)}.isFailure)
        assertTrue(runCatching{ownerAgRequest("example","bad",true)}.isFailure)
    }
    @Test fun repositoryIsReadFromLinksAndNamesOnly(){
        for(ok in listOf("FatihKoc81/APEX","https://github.com/FatihKoc81/APEX","github.com/FatihKoc81/APEX.git"," https://www.github.com/FatihKoc81/APEX/tree/main?tab=readme "))
            assertEquals("FatihKoc81/APEX",ownerAgRepo(ok))
        for(bad in listOf("","APEX","a/b/c","https://example.org/a/b","../x","a/..","a b/c","https://evil.test/github"))assertNull(bad,ownerAgRepo(bad))
        assertTrue(runCatching{ownerAgRequest("example","request1234567890",true,"https://github.com/a/b")}.isFailure)
        assertTrue(runCatching{ownerAgRequest("example","request1234567890",true,"a/b","ag_"+"a".repeat(32))}.isFailure)
    }
    @Test fun handoffTextCarriesOrderAndRepository(){
        assertEquals("Testleri çalıştır\n\nDepo: https://github.com/a/b",ownerAgHandoff(" Testleri çalıştır ","a/b"))
        assertEquals("",ownerAgHandoff(" ",null))
    }
    @Test fun failuresAreExplainedAndNeverSuggestPaying(){
        assertNull(ownerAgErrorText(null))
        assertTrue(ownerAgErrorText("antigravity_quota")!!.contains("Ücretli kullanıma geçilmedi"))
        assertTrue(ownerAgErrorText("something_new")!!.isNotBlank())
    }
    @Test fun resultIsPlainShortTextWithoutMarkdownOrSandboxPaths(){
        val raw="### Ne Yapıldı?\n- **[index.html](file:///workspace/index.html)** oluşturuldu:\n  - **Kaleci:** `sağa` sola gider.\n\n\n\n### Dosyalar\n- `/workspace/cikti/sonuc.zip`\n```\nkod\n```"
        val plain=ownerAgPlain(raw)
        assertEquals("Ne Yapıldı?\n• index.html oluşturuldu:\n• Kaleci: sağa sola gider.\n\nDosyalar\n• sonuc.zip\nkod",plain)
        assertEquals("5 * 3 = 15",ownerAgPlain("5 * 3 = 15"))
    }
    private fun job(state:String,ch:Char='a',title:String="",repo:String?=null,error:String?=null)=OwnerAgJob("ag_"+ch.toString().repeat(32),state,title,repo,"",null,false,false,error)
    @Test fun chatScreenShowsRunningAndUnseenJobsOnly(){
        val running=job("in_progress",'r',repo="FatihKoc81/DERBI");val done=job("completed",'d',"penaltı oyunu yap")
        assertEquals("Antigravity · DERBİ: Çalışıyor",ownerAgStrip(listOf(done,running),emptySet()))
        assertEquals("Antigravity · Penaltı oyunu yap: Bitti",ownerAgStrip(listOf(done),emptySet()))
        assertEquals(done,ownerAgStripJob(listOf(done),setOf("ag_other")))
        assertNull(ownerAgStrip(listOf(done),setOf(done.id)))
        assertNull(ownerAgStrip(emptyList(),emptySet()))
    }
    @Test fun everyServerStateIsOneOfFourClearStates(){
        assertEquals(OwnerAgLook.RUNNING,job("starting").look);assertEquals(OwnerAgLook.RUNNING,job("in_progress").look)
        assertEquals(OwnerAgLook.DONE,job("completed").look);assertEquals(OwnerAgLook.STOPPED,job("cancelled").look)
        for(state in listOf("failed","incomplete","unknown_start","requires_action","requires_continuation")){
            assertEquals(OwnerAgLook.FAILED,job(state).look);assertTrue(ownerAgReason(job(state))!!.isNotBlank())
        }
        assertNull(ownerAgReason(job("completed")))
        assertEquals("Google'ın ücretsiz kotası doldu. Ücretli kullanıma geçilmedi.",ownerAgReason(job("failed",error="antigravity_quota")))
    }
    @Test fun jobNameComesFromTheRepositoryOrTheOrder(){
        assertEquals("APEX",ownerAgName(job("completed",title="hepsini düzelt",repo="FatihKoc81/APEX")))
        assertEquals("İki kişilik tavla",ownerAgName(job("completed",title="iki kişilik tavla")))
        assertEquals("Tek dosyalık, telefonda parmakla…",ownerAgName(job("completed",title="Tek dosyalık, telefonda parmakla oynanan basit bir penaltı oyunu")))
        assertEquals("Antigravity işi",ownerAgName(job("completed")))
    }
    @Test fun downloadedFileCarriesTheJobsOwnName(){
        val at=java.util.Calendar.getInstance().apply{set(2026,11,25,0,20,0)}.timeInMillis
        assertEquals("DERBİ-25-12-0020.zip",ownerAgFileName(job("completed",repo="FatihKoc81/DERBI").copy(createdAt=at)))
        assertEquals("Tek-dosyalık-telefonda-parmakla-25-12-0020.zip",ownerAgFileName(job("completed",title="Tek dosyalık, telefonda parmakla oynanan basit bir oyun").copy(createdAt=at)))
        assertEquals("Antigravity-işi.zip",ownerAgFileName(job("completed",title="../..").copy(title="")))
    }
    @Test fun summaryIsShortProseAndTimesAreReadable(){
        val plain=ownerAgPlain("Penaltı oyunu hazırlandı ve tarayıcıda açılarak denendi.\n\n### Ne Yapıldı?\n"+"* **Kaleci:** sağa sola gider, her atışta biraz daha hızlanır ve topu tutabilir.\n".repeat(20))
        val summary=ownerAgSummary(plain)
        assertTrue(summary,summary.startsWith("Penaltı oyunu hazırlandı")&&summary.length<=260&&!summary.contains("Ne Yapıldı")&&!summary.contains("•"))
        assertEquals("",ownerAgSummary(""))
        assertEquals("sonuc.zip",ownerAgSummary("sonuc.zip"))
        assertTrue(ownerAgSummary("x".repeat(900)+" son.").length<=260)
        assertEquals("42 sn",ownerAgElapsed(0,42_000));assertEquals("4 dk 5 sn",ownerAgElapsed(0,245_000));assertEquals("1 sa 2 dk",ownerAgElapsed(0,3_725_000));assertEquals("0 sn",ownerAgElapsed(5,0))
        val now=java.util.Calendar.getInstance().apply{set(2026,11,24,23,30,0)}.timeInMillis
        assertEquals("Bugün 23:00",ownerAgWhen(now-1_800_000,now));assertEquals("Dün 23:30",ownerAgWhen(now-86_400_000,now));assertEquals("20 Ara 23:30",ownerAgWhen(now-4*86_400_000L,now));assertEquals("",ownerAgWhen(0,now))
    }
    @Test fun jobTimesAreReadFromTheServer(){
        val j=org.json.JSONObject("""{"id":"ag_${"a".repeat(32)}","provider":"antigravity","state":"completed","title":"x","repo":null,"result":"","totalTokens":null,"createdAt":1766600000000,"updatedAt":1766600300000}""")
        assertEquals(1766600000000L,ownerAgJob(j).createdAt);assertEquals(1766600300000L,ownerAgJob(j).updatedAt)
        j.remove("createdAt");assertEquals(0L,ownerAgJob(j).createdAt)
    }
}
