package com.apex.app
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OwnerConnections655Test {
    private val view="""{"budget":{"monthlyUsd":5,"ask":false,"maxUsd":10},"spentUsd":0.42,"accounts":[
      {"id":"kimi","title":"Kimi","oauth":false,"state":"ready","source":"server","balance":{"amount":"4.85","currency":"USD"},"serverAvailable":true,"key":"sk-gizli","models":[{"id":"kimi","title":"Kimi K3.1 Pro","job":"Yönetici","state":"ready"}]},
      {"id":"openrouter","title":"OpenRouter","oauth":true,"state":"garip","source":null,"balance":null,"serverAvailable":false,"models":[{"id":"amazon_ergo","title":"Amazon Ergo 1.0","job":"Yazar","state":"ready"},{"id":"muse_ember","title":"Muse","job":"İnceler","state":"no_credit"}]}],
      "free":[{"id":"cf_gemma","title":"Gemma 4","ready":true},{"id":"cf_gptoss","title":"GPT-OSS","ready":false}],"freeUsage":{"used":900,"limit":9000},"server":{"ready":true},"last":{"account":"kimi","state":"ready"}}"""
    @Test fun readsAccountsWithoutEverHoldingAKey(){
        val v=parseOwnerConnections(JSONObject(view));assertEquals(2,v.accounts.size);assertFalse(v.toString().contains("gizli"))
        assertEquals("4,85 $",v.accounts[0].balance);assertTrue(v.accounts[0].connected);assertEquals("unreachable",v.accounts[1].state)
        assertEquals(listOf("Gemma 4"),v.freeReady);assertEquals(10,v.freeUsedPercent);assertEquals("kimi" to "ready",v.last);assertEquals(.42,v.spentUsd,.0001)
        assertTrue(runCatching{parseOwnerConnections(JSONObject(view.replace("\"kimi\",\"title\"","\"../x\",\"title\"")))}.isFailure)
    }
    @Test fun unverifiedProviderIsNeverShownAsReady(){
        val v=parseOwnerConnections(JSONObject(view.replace("\"ready\"","\"budget_unverified\"")))
        assertEquals("budget_unverified",v.accounts[0].state)
        assertNotEquals("Bağlı",ownerAccountStateText(v.accounts[0].state))
        assertTrue(ownerAccountResultText("Kimi","budget_unverified").contains("Ücretli deneme yapılmadı"))
        assertEquals(20.0,ownerBudgetInput("20",20.0)!!,0.001);assertNull(ownerBudgetInput("20.01",20.0))
    }
    @Test fun everyAccountHasOfficialPagesAndPlainWords(){
        val hosts=mapOf("kimi" to "platform.kimi.ai","openrouter" to "openrouter.ai","deepseek" to "platform.deepseek.com","openai" to "platform.openai.com","tripo" to "developers.tripo3d.ai")
        for((id,host) in hosts){assertTrue(ownerKeyPages.getValue(id).startsWith("https://$host/"));assertTrue(ownerCreditPages.getValue(id).startsWith("https://$host/"))}
        assertEquals("Kredi yok",ownerAccountStateText("no_credit"));assertEquals("Anahtar geçersiz",ownerAccountStateText("invalid_key"));assertTrue(ownerAccountResultText("Kimi","invalid_key").contains("saklanmadı"))
    }
    @Test fun keyShapeAndBudgetInput(){
        assertTrue(ownerKeyShape("kimi"," sk-"+"a".repeat(48)+" "));assertFalse(ownerKeyShape("kimi","şifrem123"));assertFalse(ownerKeyShape("openrouter","sk-"+"a".repeat(48)));assertTrue(ownerKeyShape("openrouter","sk-or-v1-"+"a".repeat(64)))
        assertTrue(ownerKeyShape("tripo","tsk_"+"a".repeat(40)));assertTrue(ownerKeyShape("tripo","sk-"+"a".repeat(40)));assertFalse("an OpenRouter key never goes to Tripo",ownerKeyShape("tripo","sk-or-v1-"+"a".repeat(64)));assertFalse(ownerKeyShape("tripo","kısa"))
        assertTrue(ownerAccountResultText("Tripo","ready").contains("3D modele"));assertFalse(ownerAccountResultText("Tripo","ready").contains("gerçek bir cevap"))
        assertEquals(7.5,ownerBudgetInput("7,5",10.0)!!,.0001);assertEquals(0.0,ownerBudgetInput("0",10.0)!!,.0001);for(bad in listOf("","11","-1","5 dolar","1e1"))assertNull(bad,ownerBudgetInput(bad,10.0))
    }
    @Test fun errorsSayWhatToDo(){
        assertTrue(ownerConnectionFailure(OwnerHttpError(404,"")).contains("güncellenmesi"));assertTrue(ownerConnectionFailure(OwnerHttpError(409,"connection_key_format")).contains("kopyalayıp"))
        assertTrue(ownerConnectorFailureText(OwnerHttpError(503,"github_device_flow_disabled")).contains("Enable Device Flow"))
    }
    private val team="""{"bots":[{"id":"repo_health","title":"Depo Nöbetçisi","job":"Bakar","money":false,"ready":true,"on":true,"state":"active","last":{"at":1,"ok":true,"count":1,"text":"F_TV: derleme kaldı"}},{"id":"task_finisher","title":"İş Toparlayıcı","job":"Sürdürür","money":true,"ready":true,"on":false,"state":"off","last":null}],
      "lanes":{"manager":"kimi","writer":"amazon_ergo","test_writer":"deepseek_v41","review":"muse_ember","research":"muse_ember","image":"nano_banana","model3d":null,"hard":"claude_opus"},
      "work":[{"id":"multi_1","prompt":"Düğmeyi düzelt","status":"running","progress":50,"spentUsd":0.0123,"steps":[{"id":"m","role":"manager","provider":"kimi","status":"completed"},{"id":"a","role":"writer","provider":"openai","status":"running"},{"id":"b","role":"test_writer","provider":"deepseek_v41","status":"completed"},{"id":"c","role":"review","provider":null,"status":"queued"}],"events":[{"type":"takeover","role":"writer","from":"amazon_ergo","to":"openai","reason":"provider_balance"}]}]}"""
    @Test fun drawingShowsOnlyWhatTheServerReports(){
        val v=parseTeam(JSONObject(team));val n=teamNodes(v)
        assertEquals(listOf("Kimi K3.1 Pro","Ergo 1.0","DeepSeek V4.1","Nano Banana 3","Tripo P2","Muse","Opus 5.6","Kimi K3.1 Pro"),n.map{it.title});assertEquals(listOf("done","running","done","idle","off","waiting","idle","idle"),n.map{it.state});assertEquals("OpenAI",n[1].by);assertTrue(n.filterIndexed{i,_->i!=1}.all{it.by==null})
        assertEquals("Ergo kredisi bitti, OpenAI devraldı.",teamEventText(v.work[0].events[0]));assertTrue(v.bots[0].alarm);assertFalse(v.bots[1].on);assertTrue(v.bots[1].money)
        val idle=teamNodes(parseTeam(JSONObject("""{"bots":[],"lanes":{"manager":null},"work":[]}""")));assertEquals(8,idle.size);assertEquals("limit",teamNodes(parseTeam(JSONObject("""{"bots":[],"lanes":{"manager":"cf_gptoss","writer":"cf_gptoss"},"linked":["kimi"],"work":[]}""")))[0].state);assertEquals("GPT-OSS (ücretsiz)",teamNodes(parseTeam(JSONObject("""{"bots":[],"lanes":{"writer":"cf_gptoss"},"work":[]}""")))[1].by);assertTrue(idle.all{it.state=="off"});assertEquals("Ergo 1.0",idle[1].title)
    }
    @Test fun hardCodeMovesToOpusAndMissingPiecesAreTold(){
        val steps="""[{"id":"a","role":"writer","provider":"claude_opus","status":"running"},{"id":"g","role":"image","provider":"nano_banana","status":"completed"},{"id":"m","role":"model3d","provider":"tripo","status":"completed","gap":"creative_refused"}]"""
        val v=parseTeam(JSONObject(team.replace(Regex("\"steps\":\\[.*?\\],\"events\""),"\"steps\":"+steps.replace("\\","\\\\")+",\"events\"")));val n=teamNodes(v)
        assertEquals(listOf("handed","done","gap","running"),listOf(n[1],n[3],n[4],n[6]).map{it.state});assertEquals("Ergo 1.0",n[1].title)
        val e=parseTeamEvents(org.json.JSONArray("""[{"type":"escalate","role":"writer","from":"amazon_ergo","to":"claude_opus","reason":"manager_or_review_requeue"},{"type":"gap","role":"model3d","reason":"budget"}]"""))
        assertEquals("Ergo iki kez çözemedi, iş Opus 5.6 modeline geçti.",teamEventText(e[0]));assertEquals("3D model yapılamadı (aylık sınır yetmedi), öbür işler sürüyor.",teamEventText(e[1]))
    }
    @Test fun madeFilesCarryTheOrdersOwnWords(){
        val png=OwnerCreativeArtifact664("a".repeat(64),"nano-banana.png","image/png","b".repeat(64),1,1)
        assertEquals("oyunum-gokyuzu-kalesi-gorsel.png",ownerCreativeName("Oyunum için bir gökyüzü kalesi görseli çiz!",png));assertEquals("apex-3d.glb",ownerCreativeName("??",png.copy(name="tripo.glb",mime="model/gltf-binary")))
        assertEquals("1,5 MB",ownerFileSize690(1572864));assertEquals("1 KB",ownerFileSize690(10))
    }
    @Test fun smallAmountsAndTimesReadNaturally(){
        assertEquals("0,0012 $",ownerDollar(.0012));assertEquals("5,00 $",ownerDollar(5.0));assertEquals("0,00 $",ownerDollar(.0))
        assertEquals("az önce",teamAgo(1000,2000));assertEquals("3 saat önce",teamAgo(0,3*3600000L+5));assertEquals("4 gün önce",teamAgo(0,4*86400000L))
    }
    @Test fun freePlanVerificationIsExplicitAndOldServerCompatible(){
        assertNull(parseOwnerConnections(JSONObject(view)).freePlanVerified)
        assertEquals(false,parseOwnerConnections(JSONObject(view.replace("\"limit\":9000","\"limit\":9000,\"planVerified\":false"))).freePlanVerified)
        assertEquals(true,parseOwnerConnections(JSONObject(view.replace("\"limit\":9000","\"limit\":9000,\"planVerified\":true"))).freePlanVerified)
    }

    @Test fun automaticQuotaFallbackHonesty(){
        val json=JSONObject(view);json.put("automaticText",JSONObject().put("admission","local_admission_blocked").put("paidFallbackApproved",true).put("paidFallbackEligible",false).put("paidOnlyOnVerifiedFreeExhaustion",true))
        val v=parseOwnerConnections(json);assertEquals("local_admission_blocked",v.autoAdmission);assertFalse(v.autoPaidEligible)
        assertTrue(ownerFailureText(OwnerHttpError(503,"provider_free_admission_blocked")).contains("ücretli modele geçilmedi"))
        assertTrue(ownerFailureText(OwnerHttpError(429,"provider_cf_quota_exhausted")).contains("ücretli çağrı yapılmadı"))
        json.getJSONObject("automaticText").put("admission","exhausted").put("paidFallbackEligible",true)
        assertTrue(parseOwnerConnections(json).autoPaidEligible)
    }
    @Test fun sharedBudgetStepsStopAndResume(){
        assertEquals(25.0,ownerBudgetStep(20.0,true,100.0),.0001);assertEquals(15.0,ownerBudgetStep(20.0,false,100.0),.0001);assertEquals(10.0,ownerBudgetStep(7.5,true,100.0),.0001)
        assertEquals(5.0,ownerBudgetStep(5.0,false,100.0),.0001);assertEquals(20.0,ownerBudgetStep(20.0,true,20.0),.0001)
        assertEquals(20.0,parseOwnerConnections(JSONObject(view)).lastUsd,.0001)
        assertEquals(35.0,parseOwnerConnections(JSONObject(view.replace("\"maxUsd\":10","\"maxUsd\":100,\"lastUsd\":35"))).lastUsd,.0001)
    }
}
