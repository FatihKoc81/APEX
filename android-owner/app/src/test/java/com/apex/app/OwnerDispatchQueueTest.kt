package com.apex.app
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
class OwnerDispatchQueueTest{
    private fun entry(text:String,status:String="queued")=OwnerDispatchEntry("chat-test-id",OwnerIngressRequest(text,"text","auto"),status)
    @Test fun userBubbleIsImmediateAndCompletionIsOrderedEvenWithQueuedMessages(){
        val a=entry("İlk istek");val b=entry("İkinci istek")
        var turns=ownerDispatchAppend(emptyList(),a)
        assertEquals("İlk istek",turns.single().text)
        turns=ownerDispatchAppend(turns,b)
        assertEquals(listOf("İlk istek","İkinci istek"),turns.map{it.text})
        turns=ownerDispatchComplete(turns,a.id,"İlk yanıt")
        assertEquals(listOf("İlk istek","İlk yanıt","İkinci istek"),turns.map{it.text})
        assertEquals(turns,ownerDispatchComplete(turns,a.id,"Yinelenen"))
        assertEquals(turns,ownerDispatchAppend(turns,a))
        assertEquals(listOf("İlk istek","İlk yanıt"),ownerDispatchHistory(turns,b.id).map{it.content})
    }
    @Test fun encryptedWorkspaceSerializationRetainsExactRequestAndRecoversUncertainSending(){
        val a=entry("Hız komutu","sending").copy(attempts=1,firstAttemptAt=System.currentTimeMillis())
        val t=entry("özel kayıt").let{it.copy(request=it.request.copy(temporary=true))}
        val approved=entry("Ücretli","approval").copy(approvalText="Açık onay")
        val chats=listOf(MemberChat(a.chatId,ownerDispatchAppend(emptyList(),a)))
        val encoded=encodeOwnerChats(chats,a.chatId,listOf(a,t,approved))
        val saved=decodeOwnerDispatches(encoded.getJSONArray("dispatches"))
        assertEquals(2,saved.size);assertEquals(a.id,saved[0].id);assertEquals("retry",saved[0].status)
        assertEquals(a.request,saved[0].request);assertTrue(saved[0].retryable())
        assertEquals("approval",saved[1].status);assertEquals("Açık onay",saved[1].approvalText)
        assertFalse(encoded.toString().contains("özel kayıt"))
        assertEquals(a.id,decodeOwnerChats(encoded).first.single().turns.single().requestId)
        assertFalse(saved[0].copy(attempts=OWNER_OUTBOX_ATTEMPTS).retryable())
    }
    @Test fun repeatTextHasNewIdAndDuplicateErrorDoesNotConsumeCapacity(){
        val a=entry("Selam","retry").copy(attempts=1,error="Bu istek daha önce işlendi. Sohbeti veya görev listesini kontrol et.")
        val b=entry("Selam")
        assertNotEquals(a.id,b.id)
        val other=(0..6).map{entry("Selam","retry").copy(attempts=1,error="Model şu anda kullanılamıyor. Başka hazır model seç.")}
        val old=listOf(a)+other
        val chat=MemberChat(a.chatId,old.fold(emptyList<MemberTurn>()){turns,e->ownerDispatchAppend(turns,e)})
        val recovered=ownerRecoverQueue(listOf(chat),old+b)
        assertEquals(listOf(b),recovered.dispatches)
        assertEquals(1,ownerActiveDispatchCount(recovered.dispatches))
        assertTrue(recovered.chats.single().turns.all{it.role=="user"&&it.deliveryNote!=null})
        assertEquals(OWNER_DUPLICATE_NOTE,recovered.chats.single().turns.first().deliveryNote)
        assertNotNull(ownerTerminalHttpNote(OwnerHttpError(503,"provider_model_unavailable")))
        assertNull(ownerTerminalHttpNote(OwnerHttpError(503,"upstream_timeout")))
    }
    @Test fun uncertainRetriesKeepExactIdOnlyWithinWorkerLease(){
        val a=entry("Selam","retry").copy(attempts=1,firstAttemptAt=1000L,error="Belirsiz")
        val chat=MemberChat(a.chatId,ownerDispatchAppend(emptyList(),a))
        assertTrue(a.retryable(1000L+OWNER_CHAT_RETRY_MS-1))
        assertFalse(a.retryable(1000L+OWNER_CHAT_RETRY_MS))
        assertEquals(a.id,ownerRecoverQueue(listOf(chat),listOf(a),1001L).dispatches.single().id)
        val expired=ownerRecoverQueue(listOf(chat),listOf(a),1000L+OWNER_CHAT_RETRY_MS)
        assertTrue(expired.dispatches.isEmpty());assertEquals(a.id,expired.chats.single().turns.single().requestId)
        assertNotNull(expired.chats.single().turns.single().deliveryNote)
    }
    @Test fun publicHizAliasResolvesWithoutSendingCredentials(){
        assertEquals("GitHub deposu: FatihKoc81/Hiz\nGithub daki Hız uygulamamız geliştir",ownerKnownPublicProject("Github daki Hız uygulamamız geliştir"))
        assertEquals("hız nedir?",ownerKnownPublicProject("hız nedir?"))
        assertEquals("FatihKoc81/ARENA uygulama hız geliştir",ownerKnownPublicProject("FatihKoc81/ARENA uygulama hız geliştir"))
    }
    @Test fun catalogAndBranchPickerRejectForeignOrTraversalReferences(){
        val rows=parseOwnerRepoCatalog(JSONObject("""{"repositories":[{"fullName":"FatihKoc81/Hiz","defaultBranch":"main","private":false},{"fullName":"other/evil","defaultBranch":"main"},{"fullName":"FatihKoc81/ARENA","defaultBranch":"../bad"}]}"""))
        assertEquals(listOf("FatihKoc81/Hiz"),rows.map{it.fullName})
        assertTrue(ownerRepoBranch("test/arena"));assertFalse(ownerRepoBranch("../main"));assertFalse(ownerRepoBranch("test//main"))
        val req=OwnerIngressRequest("Geliştir","text","auto",repository="FatihKoc81/Hiz",sourceBranch="test/apk")
        assertTrue(req.valid());assertFalse(req.copy(repository="someone/Hiz").valid())
        assertFalse(req.copy(sourceBranch="../main").valid())
    }
    @Test fun independentPairingPreservesOldReceiptsWithoutAutomaticReplay(){
        val entries=listOf(entry("Önceki görev","queued"),entry("Sonuç bilinmiyor","sending"),entry("Onaylı","approval"))
        val preserved=ownerDispatchesForIndependentPairing(entries)
        assertEquals(entries.map{it.request},preserved.map{it.request})
        assertEquals(entries.map{it.chatId},preserved.map{it.chatId})
        assertTrue(preserved.all{it.status=="retry"&&!it.retryable()&&it.approvalText.isEmpty()})
    }
}
