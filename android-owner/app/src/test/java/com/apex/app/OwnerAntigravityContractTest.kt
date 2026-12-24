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
        assertNull(ownerAgPreview(plain))
        val long="Oyun hazır. "+"Uzun açıklama sürüyor. ".repeat(60)
        val short=ownerAgPreview(long)!!
        assertTrue(short.length<=262&&short.startsWith("Oyun hazır.")&&short.endsWith("…"))
        assertEquals("5 * 3 = 15",ownerAgPlain("5 * 3 = 15"))
    }
    @Test fun chatScreenShowsRunningAndUnseenJobsOnly(){
        fun job(state:String)=OwnerAgJob("ag_"+"a".repeat(32),state,"",null,"",null,false,false,null)
        assertEquals("Antigravity: Çalışıyor",ownerAgStrip(job("in_progress"),job("in_progress").id))
        assertEquals("Antigravity: Tamamlandı",ownerAgStrip(job("completed"),null))
        assertNull(ownerAgStrip(job("completed"),job("completed").id))
        assertNull(ownerAgStrip(null,null))
    }
}
