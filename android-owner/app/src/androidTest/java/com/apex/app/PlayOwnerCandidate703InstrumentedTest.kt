package com.apex.app

import android.content.Intent
import android.os.SystemClock
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/** All identities and device proofs are synthetic. No outbound network or actual account. */
@RunWith(AndroidJUnit4::class)
class PlayOwnerCandidate703InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private val subject="synthetic-google-sub"
    private val token="apxplay1."+"M".repeat(43)
    private val ownerToken="apxownertest1."+"T".repeat(43)
    private val code="C".repeat(43)
    private val bind="B".repeat(43)
    private val request="R".repeat(43)
    private fun enc(v:ByteArray)=Base64.encodeToString(v,Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    private fun jwt(sub:String)= "header."+enc(JSONObject().put("sub",sub).toString().toByteArray())+".signature"
    private fun verify(pub:String,payload:String,sig:String):Boolean{
        val k=KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(pub,Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)))
        val s=Signature.getInstance("SHA256withECDSA");s.initVerify(k);s.update(payload.toByteArray(Charsets.UTF_8))
        return s.verify(Base64.decode(sig,Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
    }
    private class State {var key="";var approved=false;var revoked=false;var begin=0;var claims=0;var reads=0;var consumed=false}
    private fun fixture(state:State,ownerPub:String):PlayOwnerCandidateTransport=PlayOwnerCandidateTransport{route,b,auth->
        when(route){
            "begin"->{assertNull(auth);state.begin++;state.key=b.getString("publicKey");JSONObject().put("nonce",code).put("expiresAt",System.currentTimeMillis()+290000)}
            "claim"->{assertNull(auth);state.claims++;assertEquals(subject,playOwnerJwtSubject(b.getString("idToken")));assertTrue(verify(state.key,playOwnerPairPayload("claim",code,subject,state.key),b.getString("deviceSignature")));JSONObject().put("subject",subject).put("keyFingerprint",playPairHash(state.key)).put("expiresAt",stateExpiry)}
            "inspect"->{assertEquals(ownerToken,auth);assertTrue(verify(ownerPub,playOwnerApprovalPayload("inspect",code),b.getString("ownerSignature")));JSONObject().put("subject",subject).put("keyFingerprint",playPairHash(state.key)).put("expiresAt",stateExpiry)}
            "approve"->{assertEquals(ownerToken,auth);assertEquals(subject,b.getString("subject"));assertTrue(b.getBoolean("approved"));assertTrue(verify(ownerPub,playOwnerApprovalPayload("approve",code,subject,playPairHash(state.key)),b.getString("ownerSignature")));state.approved=true;JSONObject().put("approved",true)}
            "consume"->{assertNull(auth);if(!state.approved||state.consumed)throw PlayOwnerCandidateDenied();assertTrue(verify(state.key,playOwnerPairPayload("consume",code,subject,state.key),b.getString("deviceSignature")));state.consumed=true;JSONObject().put("bindingId",bind).put("expiresAt",System.currentTimeMillis()+86000000).put("scopes",JSONArray(playOwnerReadScopes.toList()))}
            "challenge"->{assertNull(auth);if(state.revoked)throw PlayOwnerCandidateDenied();assertEquals(bind,b.getString("bindingId"));assertTrue(b.getString("scope") in playOwnerReadScopes);JSONObject().put("nonce",request).put("expiresAt",System.currentTimeMillis()+29000)}
            "read"->{assertNull(auth);if(state.revoked)throw PlayOwnerCandidateDenied();val scope=b.getString("scope");assertTrue(verify(state.key,playOwnerReadPayload(bind,request,scope),b.getString("deviceSignature")));assertEquals(subject,playOwnerJwtSubject(b.getString("idToken")));state.reads++;when(scope){"team.read"->JSONObject().put("members",JSONArray().put(JSONObject().put("name","Negan fixture").put("role","Yönetici")));"connections.status.read"->JSONObject().put("connections",JSONArray().put(JSONObject().put("label","Fixture provider").put("connected",true)));else->JSONObject().put("displayName","Fixture").put("workspaceReady",true)}}
            "revoke"->{assertEquals(ownerToken,auth);assertTrue(verify(ownerPub,playOwnerApprovalPayload("revoke",bind),b.getString("ownerSignature")));state.revoked=true;JSONObject().put("approved",true)}
            else->error("unexpected route")
        }.also{if(route=="begin")stateExpiry=it.getLong("expiresAt")}
    }
    private var stateExpiry=0L
    private fun member(sub:String=subject)=PlaySession(token,System.currentTimeMillis()+1800000,PlayAccess.MEMBER,"Fixture",verifiedGoogleSubject=sub,ownerLinkEligible=true)
    private fun owner(alias:String)=OwnerTestSession(ownerToken,System.currentTimeMillis()+1800000,"Synthetic owner","dev_"+"D".repeat(43),System.currentTimeMillis()+7200000,alias)
    @Test fun isolatedClientPairApprovesReadsAndRevokes()=runBlocking{
        assertEquals("",BuildConfig.PLAY_OWNER_BINDING_CANDIDATE_ORIGIN);assertNull(PlayOwnerCandidateHttp.configured())
        val state=State();val testKey=OwnerDeviceProof.create();val transport=fixture(state,testKey.publicKey)
        val play=PlayOwnerCandidateClient(member(),transport,{jwt(subject)},{AndroidPlayOwnerProof()},{subject})
        val test=TestPlayOwnerApprovalClient(owner(testKey.alias),transport,{OwnerDeviceProof.signPlayOwnerApproval(testKey.alias,it)})
        try{
            val pending=play.begin();assertEquals(code,pending.nonce);assertFalse(play.ready())
            try{play.finish();fail("approval bypass")}catch(_:PlayOwnerCandidateDenied){}
            val inspected=test.inspect(code);assertEquals(pending.fingerprint,inspected.fingerprint);test.approve(code,inspected)
            val binding=play.finish();assertEquals(bind,binding.id);assertTrue(play.ready())
            assertEquals("Negan fixture",play.read("team.read").getJSONArray("members").getJSONObject(0).getString("name"))
            assertTrue(play.read("connections.status.read").getJSONArray("connections").getJSONObject(0).getBoolean("connected"))
            assertTrue(play.read("profile.read").getBoolean("workspaceReady"))
            test.revoke(binding.id)
            try{play.read("team.read");fail("revoked read")}catch(_:PlayOwnerCandidateDenied){}
            assertFalse(play.ready());assertEquals(3,state.reads)
        }finally{play.disconnect();OwnerDeviceProof.clear(testKey.alias)}
    }
    @Test fun wrongSelectedGoogleAccountCannotClaimOrUseMemberBinding()=runBlocking{
        val state=State();val testKey=OwnerDeviceProof.create();val play=PlayOwnerCandidateClient(member(),fixture(state,testKey.publicKey),{jwt("other-account")},{AndroidPlayOwnerProof()},{subject})
        try{try{play.begin();fail("cross-account claim")}catch(_:IllegalArgumentException){};assertEquals(0,state.claims);assertFalse(play.ready());assertNull(play.pending)}finally{play.disconnect();OwnerDeviceProof.clear(testKey.alias)}
    }
    @Test fun logoutWhileReadInFlightCannotRestoreOldAccountBinding()=runBlocking{
        val st=State();val testKey=OwnerDeviceProof.create();val actual=fixture(st,testKey.publicKey)
        val started=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
        val delayed=PlayOwnerCandidateTransport{route,b,token->
            val response=actual.post(route,b,token)
            if(route=="read"){started.complete(Unit);release.await()}
            response
        }
        val play=PlayOwnerCandidateClient(member(),delayed,{jwt(subject)},{AndroidPlayOwnerProof()},{subject})
        val test=TestPlayOwnerApprovalClient(owner(testKey.alias),delayed,{OwnerDeviceProof.signPlayOwnerApproval(testKey.alias,it)})
        try{
            val p=play.begin();test.approve(p.nonce,test.inspect(p.nonce));play.finish()
            val reading=async{runCatching{play.read("team.read")}}
            started.await();play.disconnect();release.complete(Unit)
            assertTrue(reading.await().isFailure);assertFalse(play.ready());assertNull(play.binding)
        }finally{release.complete(Unit);play.disconnect();OwnerDeviceProof.clear(testKey.alias)}
    }
    @Test fun currentPlayOwnerAdmissionIsRecheckedBeforeReadAndNonEligibleMembersNeverBegin()=runBlocking{
        val st=State();val key=OwnerDeviceProof.create();val io=fixture(st,key.publicKey)
        var allowed=true
        val play=PlayOwnerCandidateClient(member(),io,{jwt(subject)},{AndroidPlayOwnerProof()},{if(allowed)subject else throw PlayOwnerCandidateDenied()})
        val nonOwner=PlayOwnerCandidateClient(member().copy(ownerLinkEligible=false),io,{jwt(subject)},{AndroidPlayOwnerProof()},{subject})
        val test=TestPlayOwnerApprovalClient(owner(key.alias),io,{OwnerDeviceProof.signPlayOwnerApproval(key.alias,it)})
        try{
            assertTrue(runCatching{nonOwner.begin()}.isFailure);assertEquals(0,st.begin)
            val p=play.begin();test.approve(p.nonce,test.inspect(p.nonce));play.finish()
            allowed=false
            assertTrue(runCatching{play.read("team.read")}.isFailure);assertEquals(0,st.reads);assertFalse(play.ready())
        }finally{play.disconnect();nonOwner.disconnect();OwnerDeviceProof.clear(key.alias)}
    }
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun find(label:String,timeout:Long=12000):AccessibilityNodeInfo?{
        val until=SystemClock.elapsedRealtime()+timeout
        do{nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull{it.text?.toString()?.contains(label)==true||it.contentDescription?.toString()?.contains(label)==true}?.let{return it};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<until)
        return null
    }
    private fun click(label:String){var n=checkNotNull(find(label));repeat(8){if(n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=n.parent?:error("not clickable")};error("not clickable")}
    @Test fun visibleTestApprovalShowsExactFingerprintAndRequiresExplicitTap(){
        val st=State();val key=OwnerDeviceProof.create();val io=fixture(st,key.publicKey)
        val play=PlayOwnerCandidateClient(member(),io,{jwt(subject)},{AndroidPlayOwnerProof()},{subject})
        val test=TestPlayOwnerApprovalClient(owner(key.alias),io,{OwnerDeviceProof.signPlayOwnerApproval(key.alias,it)})
        val pending=runBlocking{play.begin()}
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try{
            inst.runOnMainSync{activity.setContent{ApexTheme{TestPlayOwnerApprovalCandidateDialog(test){activity.finish()}}}}
            assertNotNull(find("Sadece kendi Play ekranındaki kodu"))
            val field=checkNotNull(nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull{it.isEditable})
            assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply{
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,pending.nonce)
            }))
            click("İsteği incele")
            assertNotNull(find(pending.fingerprint))
            assertFalse(st.approved)
            val shot=checkNotNull(inst.uiAutomation.takeScreenshot())
            java.io.File(context.filesDir,"play-owner-candidate-test-approval.png").outputStream().use{shot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};shot.recycle()
            click("Bu hesabı açıkça onayla");assertNotNull(find("Onay verildi"))
            assertTrue(st.approved);runBlocking{play.finish()};assertTrue(play.ready())
        }finally{inst.runOnMainSync{activity.finish()};play.disconnect();OwnerDeviceProof.clear(key.alias)}
    }
    @Test fun visiblePlayCandidateShowsConsentAndPairingCodeWithNoLiveEndpoint(){
        val state=State();val testKey=OwnerDeviceProof.create();val play=PlayOwnerCandidateClient(member(),fixture(state,testKey.publicKey),{jwt(subject)},{AndroidPlayOwnerProof()},{subject})
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            inst.runOnMainSync{activity.setContent{ApexTheme{PlayOwnerConnectCandidateDialog(play){activity.finish()}}}}
            assertNotNull(find("Kişisel çalışma alanı"));click("Güvenli bağlantıyı başlat")
            assertNotNull(find("Eşleştirme kodunu kopyala"));assertNotNull(find("Parmak izi:"))
            assertFalse(play.ready())
            val shot=checkNotNull(inst.uiAutomation.takeScreenshot())
            java.io.File(context.filesDir,"play-owner-candidate-pairing.png").outputStream().use{shot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};shot.recycle()
            click("Test onayı verildi");assertNotNull(find("İşlem tamamlanmadı"))
            assertFalse(play.ready())
        }finally{inst.runOnMainSync{activity.finish()};play.disconnect();OwnerDeviceProof.clear(testKey.alias)}
    }
}
