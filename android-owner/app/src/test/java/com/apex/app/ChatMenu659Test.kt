package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class ChatMenu659Test {
    @Test fun titlePinRoundTripAndPinnedOrderPreserveOtherChat(){
        val a=MemberChat("fixture-menu-a",listOf(MemberTurn("user","Aktif")))
        val b=MemberChat("fixture-menu-b",listOf(MemberTurn("user","Önceki")))
        val meta=mapOf(b.id to OwnerChatMeta659("Yeni ad",true))
        assertEquals(meta,decodeChatMetadata659(encodeChatMetadata659(meta)))
        assertEquals(listOf(b,a),ownerChatSort659(listOf(a,b),a.id,meta))
        assertEquals("Yeni ad",ownerChatTitle659(b,emptyMap(),meta))
        assertEquals("Aktif",ownerChatTitle659(a,emptyMap(),meta))
        assertEquals(listOf(a,b),ownerChatSort659(listOf(a,b),a.id,mapOf(b.id to OwnerChatMeta659("Yeni ad",false))))
        assertEquals("Düzenli ad",normalizeChatTitle659("  Düzenli\n ad "))
        assertNull(normalizeChatTitle659(" "))
    }
    @Test fun onlyKnownUnsentQueueCanBeDeletedWithExplicitConsent(){
        val r=OwnerIngressRequest("Fixture","text","auto",requestId="00000000-0000-4000-a000-000000000659")
        val e=OwnerDispatchEntry("fixture-menu-a",r)
        assertTrue(localChatDeleteSafe659(e))
        assertTrue(localChatDeleteSafe659(e.copy(status="retry",attempts=1,error="Yerel kayıt alınamadığı için gönderilmedi.")))
        assertFalse(localChatDeleteSafe659(e.copy(status="retry",attempts=2,error="Yerel kayıt alınamadığı için gönderilmedi.")))
        assertFalse(localChatDeleteSafe659(e.copy(status="sending",attempts=1)))
        assertFalse(localChatDeleteSafe659(e.copy(status="retry",attempts=1,error="Gönderim sonucu doğrulanmadı")))
        assertFalse(localChatDeleteSafe659(e.copy(status="approval",attempts=1)))
    }
    @Test fun savedPinnedOldChatRetainedAlongsideRecentRows(){
        val rows=(0..45).map{MemberChat("fixture-chat-"+it,listOf(MemberTurn("user","Sohbet "+it)))}
        val kept=decodeOwnerChats(encodeOwnerChats(rows,rows.last().id,pinned=setOf(rows.first().id))).first
        assertEquals(SAVED_CHATS,kept.size);assertTrue(kept.any{it.id==rows.first().id});assertTrue(kept.any{it.id==rows.last().id})
    }
}
