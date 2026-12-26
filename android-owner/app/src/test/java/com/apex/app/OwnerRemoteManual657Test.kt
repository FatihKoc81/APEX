package com.apex.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal fun remoteFixtureJob657(state:String="owner_remote_session_required")=JSONObject()
    .put("id","runner_"+"a".repeat(64)).put("repo",OWNER_REMOTE_REPO657)
    .put("sourceRef",JSONObject().put("sourceBranch","candidate/example").put("sourceSha","1".repeat(40)))
    .put("files",JSONArray(listOf("README.md"))).put("state",state).put("expiresAt",2000000000000L)
    .put("remoteExecutionVerified",false).put("independentReviewRequired",true).put("testsPassed",false).put("apkVerified",false)
internal fun remoteFixturePacket657(q:JSONObject,job:JSONObject=remoteFixtureJob657())=JSONObject()
    .put("id",job.getString("id")).put("lease","z".repeat(43)).put("engine","antigravity_remote").put("role","writer")
    .put("repo",OWNER_REMOTE_REPO657).put("sourceRef",job.getJSONObject("sourceRef"))
    .put("approvedScope",JSONObject().put("mode","proposal_only").put("files",job.getJSONArray("files")))
    .put("files",JSONArray().put(JSONObject().put("path","README.md").put("content","old sample")))
    .put("prompt",q.getString("prompt")).put("instruction",q.getString("instruction")).put("evidence",JSONObject.NULL)
    .put("timeoutMs",600000).put("subscriptionOnly",true).put("noApiFallback",true)
internal fun remoteFixtureStatus657(enabled:Boolean,job:JSONObject?=null)=JSONObject()
    .put("enabled",enabled).put("mode","manual_official_remote").put("officialWeb","https://antigravity.google.com/")
    .put("permissionPreset","Request review").put("automaticDispatch",false).put("remoteExecutionVerified",false)
    .put("paidFallback",false).put("repo",if(enabled)OWNER_REMOTE_REPO657 else JSONObject.NULL)
    .put("jobs",JSONArray().apply{job?.let{put(it)}})
internal fun remoteFixturePipeline657()=JSONObject().put("profile","kimi-subscription-v1").put("noPaidFallback",true)
    .put("noOpenRouter",true).put("apk","verified_ci_artifact_required")
    .put("kimi",JSONObject().put("model","kimi-k3.1-pro").put("configured",false).put("liveInferenceVerified",false).put("monthlyCapTry",250))
    .put("runner",JSONObject().put("enabled",false).put("engines",JSONObject()))
    .put("antigravity",JSONObject().put("remoteAgent",JSONObject().put("automaticDispatch",false).put("manualOfficialSessionRequired",true).put("remoteExecutionVerified",false)))
internal fun remoteFixtureProposal657()=JSONObject().put("patch",JSONArray().put(JSONObject().put("path","README.md")
    .put("old","old sample").put("new","new sample"))).put("summary","Synthetic proposed improvement").toString()

class OwnerRemoteManual657Test {
    private fun bad(block:()->Unit){assertTrue(runCatching(block).isFailure)}
    @Test fun preparationAndPacketExact(){
        val q=remotePrepare657("candidate/example",listOf("README.md"),"Improve sample",true)
        val j=remoteFixtureJob657();val p=remoteFixturePacket657(q,j)
        val prepared=remotePrepared657(JSONObject().put("job",j).put("packet",p),q)
        assertTrue(prepared.first.pending);val packet=checkNotNull(prepared.second)
        assertEquals("old sample",packet.baseline["README.md"])
        val handoff=remoteHandoff657(packet)
        assertTrue(handoff.contains("old sample")&&handoff.contains("Request Review")&&handoff.contains("commit/push yapma"))
        assertFalse(handoff.contains(packet.lease));assertFalse(handoff.contains("lease"))
        assertFalse(handoff.contains("Authorization:"))
        assertEquals(packet.job.id,remoteCache657(remoteCacheJson657(RemoteCache657(q,p,j)))?.job?.getString("id"))
        bad{remotePrepare657("candidate/example",listOf("README.md"),"Improve",false)}
        bad{remotePrepare657("../main",listOf("README.md"),"Improve",true)}
        for(path in listOf(".github/workflows/a.yml","../README.md","a/keystore.jks","a/credential.txt","README.md/.."))bad{remotePrepare657("candidate/example",listOf(path),"Improve",true)}
        bad{remotePrepare657("candidate/example",listOf("README.md","README.md"),"Improve",true)}
        bad{remotePacket657(remoteJob657(j),JSONObject(p.toString()).put("noApiFallback",false))}
        bad{remotePacket657(remoteJob657(j),JSONObject(p.toString()).apply{getJSONObject("sourceRef").put("sourceSha","2".repeat(40))})}
    }
    @Test fun exactPairedIntakeNoImplicitClaims(){
        val q=remotePrepare657("candidate/example",listOf("README.md"),"Improve sample",true)
        val p=remotePacket657(remoteJob657(remoteFixtureJob657()),remoteFixturePacket657(q))
        val raw=remoteFixtureProposal657()
        val b=remoteIntake657(p,raw,true).getJSONObject("proposal")
        assertEquals(p.lease,b.getString("lease"));assertEquals(p.job.id,b.getString("jobId"))
        bad{remoteIntake657(p,raw,false)}
        for((key,v) in listOf("old" to "changed", "path" to "other.md","new" to "old sample")){
            bad{remoteIntake657(p,JSONObject(raw).apply{getJSONArray("patch").getJSONObject(0).put(key,v)}.toString(),true)}
        }
        bad{remoteIntake657(p,JSONObject(raw).put("lease",p.lease).toString(),true)}
        bad{remoteIntake657(p,JSONObject(raw).put("summary","github_pat_"+"A".repeat(35)).toString(),true)}
        val done=JSONObject().put("job",remoteFixtureJob657("proposal_scope_verified")).put("accepted",true).put("next","independent_review_required")
        assertTrue(remoteIntakeResult657(done,p.job.id).statusLabel.contains("bağımsız"))
        bad{remoteIntakeResult657(JSONObject(done.toString()).apply{getJSONObject("job").put("testsPassed",true)},p.job.id)}
    }
    @Test fun availabilityAndProofStatesFailClosed(){
        assertFalse(remoteStatus657(remoteFixtureStatus657(false)).enabled)
        assertTrue(remoteStatus657(remoteFixtureStatus657(true,remoteFixtureJob657())).enabled)
        bad{remoteStatus657(remoteFixtureStatus657(true).put("automaticDispatch",true))}
        bad{remoteStatus657(remoteFixtureStatus657(true).put("paidFallback",true))}
        val p=remotePipeline657(remoteFixturePipeline657())
        assertTrue(p.kimi.contains("doğrulanmadı"));assertEquals("Bağlı değil",p.codex);assertEquals("Bağlı değil",p.claude)
        bad{remotePipeline657(remoteFixturePipeline657().put("noOpenRouter",false))}
        bad{remoteJob657(remoteFixtureJob657().put("apkVerified",true))}
        assertTrue(remoteJob657(remoteFixtureJob657("cancelled")).statusLabel.contains("bilinmiyor"))
    }
}
