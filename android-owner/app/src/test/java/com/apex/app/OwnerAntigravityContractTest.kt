package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class OwnerAntigravityContractTest {
    @Test fun explicitRoutingFailuresAreActionableAndKeepRetry(){
        val missing=ownerMultiFailureText(OwnerHttpError(503,"antigravity_not_ready"))
        assertTrue(missing.contains("Free") && missing.contains("yeniden denetle") && missing.contains("başka modele gönderilmedi") && !missing.contains("kuyrukta"))
        val scope=ownerMultiFailureText(OwnerHttpError(409,"antigravity_scope_unsupported"))
        assertTrue(scope.contains("salt okunur") && scope.contains("uzak çalışma ortamı"))
        assertTrue(ownerMultiFailureText(OwnerHttpError(409,"antigravity_temporary_forbidden")).contains("gizli oturumu kapat"))
    }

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
    @Test fun everyServerStateIsOneClearWord(){
        assertEquals(OwnerAgLook.RUNNING,job("starting").look);assertEquals(OwnerAgLook.RUNNING,job("in_progress").look)
        assertEquals(OwnerAgLook.DONE,job("completed").look);assertEquals(OwnerAgLook.STOPPED,job("cancelled").look)
        for(state in listOf("failed","unknown_start","requires_action","requires_continuation")){
            assertEquals(OwnerAgLook.FAILED,job(state).look);assertTrue(ownerAgReason(job(state))!!.isNotBlank())
        }
        assertNull(ownerAgReason(job("completed")))
        assertEquals(listOf("Çalışıyor","Bitti","Yarım kaldı","Olmadı","Durduruldu"),listOf("in_progress","completed","incomplete","failed","cancelled").map{job(it).look.label})
        assertEquals("Google'ın ücretsiz kotası doldu. Ücretli kullanıma geçilmedi.",ownerAgReason(job("failed",error="antigravity_quota")))
    }
    @Test fun largeOrderShowsItsRoundsAsOneJob(){
        assertEquals("Çalışıyor",job("in_progress").label);assertEquals("Devam ediyor, 2. tur",job("in_progress").copy(round=2).label);assertEquals("Bitti",job("completed").copy(round=3).label)
        assertTrue(runCatching{ownerAgRequest(OWNER_AG_GO_ON,"request1234567890",true,null,"ag_"+"a".repeat(32))}.isSuccess)
    }
    @Test fun jobNameComesFromTheRepositoryOrTheOrder(){
        assertEquals("APEX",ownerAgName(job("completed",title="hepsini düzelt",repo="FatihKoc81/APEX")))
        assertEquals("İki kişilik tavla",ownerAgName(job("completed",title="iki kişilik tavla")))
        assertEquals("Tek dosyalık, telefonda parmakla…",ownerAgName(job("completed",title="Tek dosyalık, telefonda parmakla oynanan basit bir penaltı oyunu")))
        assertEquals("Antigravity işi",ownerAgName(job("completed")))
    }
    @Test fun downloadedFileCarriesTheJobsOwnName(){
        val at=java.util.Calendar.getInstance().apply{set(2026,11,25,0,20,0)}.timeInMillis
        assertEquals("DERBİ-antigravity-2026-12-25-0020.zip",ownerAgFileName(job("completed",repo="FatihKoc81/DERBI").copy(createdAt=at)))
        assertEquals("Tek-dosyalık-telefonda-parmakla-antigravity-2026-12-25-0020.zip",ownerAgFileName(job("completed",title="Tek dosyalık, telefonda parmakla oynanan basit bir oyun").copy(createdAt=at)))
        assertEquals("Antigravity-işi-antigravity.zip",ownerAgFileName(job("completed",title="../..").copy(title="")))
    }
    @Test fun everyJobsOwnFileIsSavedOnceAndNoOtherJobsFile(){
        fun e(k:OwnerAgFiles.Kind,sha:String="",tries:Int=0)=OwnerAgFiles.Entry(k,"a.zip","content://x",sha,"",tries)
        val fresh=job("completed",'n');val cut=job("incomplete",'c');val saved=job("completed",'s');val old=job("completed",'o');val failed=job("completed",'f');val gaveUp=job("completed",'g')
        val known=mapOf(saved.id to e(OwnerAgFiles.Kind.SAVED,"aa"),old.id to e(OwnerAgFiles.Kind.OLD),failed.id to e(OwnerAgFiles.Kind.FAILED,tries=2),gaveUp.id to e(OwnerAgFiles.Kind.FAILED,tries=8))
        assertEquals(listOf(fresh,cut,failed),OwnerAgFiles.due(listOf(fresh,cut,saved,old,failed,gaveUp,job("in_progress",'r'),job("failed",'x'),job("cancelled",'y')),known))
        assertEquals(known,OwnerAgFiles.decode(OwnerAgFiles.encode(known)));assertTrue(OwnerAgFiles.decode("bozuk").isEmpty())
        val at=1_766_610_000_000L;val j=fresh.copy(createdAt=at)
        assertNull(OwnerAgFiles.notOwn(at+60_000,"bb",j,known));assertNull(OwnerAgFiles.notOwn(null,"bb",j,known))
        assertNotNull(OwnerAgFiles.notOwn(at+60_000,"aa",j,known)) // the penalty game must never be saved as another job's result
        assertNotNull(OwnerAgFiles.notOwn(at-3_600_000,"bb",j,known))
        assertNull(OwnerAgFiles.notOwn(at+60_000,"aa",saved.copy(createdAt=at),known))
        val zip=java.io.File.createTempFile("agzip",".zip");val stamp=java.time.LocalDateTime.of(2026,12,24,19,42,0)
        java.util.zip.ZipOutputStream(zip.outputStream()).use{z->z.putNextEntry(java.util.zip.ZipEntry("index.html").apply{timeLocal=stamp});z.write(1);z.closeEntry()}
        assertEquals(stamp.toInstant(java.time.ZoneOffset.UTC).toEpochMilli(),OwnerAgFiles.newestEntry(zip));zip.delete()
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
