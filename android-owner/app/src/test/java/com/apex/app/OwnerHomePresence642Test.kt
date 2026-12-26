package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class OwnerHomePresence642Test{
 @Test fun exactFifteenMinuteBoundaryAndClockChanges(){
   val p=OwnerAwayStamp(10_000_000L,1_000_000L,3)
   assertFalse(ownerShouldOpenBlank(p,OwnerAwayStamp(p.wall+899_999,p.elapsed+899_999,3)))
   assertTrue(ownerShouldOpenBlank(p,OwnerAwayStamp(p.wall+900_000,p.elapsed+900_000,3)))
   assertFalse("same boot must ignore wall clock changed forward",ownerShouldOpenBlank(p,OwnerAwayStamp(p.wall+9_000_000,p.elapsed+1000,3)))
   assertTrue("new device boot uses wall-clock difference",ownerShouldOpenBlank(p,OwnerAwayStamp(p.wall+900_000,2000,4)))
   assertFalse("negative duration must not count",ownerShouldOpenBlank(p,OwnerAwayStamp(p.wall-1,2,4)))
 }
 @Test fun durableDraftsAndBlankPreserveExistingRows(){
   val old=MemberChat("old-chat-642",listOf(MemberTurn("user","Korunan sohbet")))
   val draft=MemberChat("draft-chat-642")
   val map=ownerDraftsWith(emptyMap(),draft.id,"Korunan taslak")
   assertEquals(map,decodeOwnerDrafts(encodeOwnerDrafts(map)))
   val blank=ownerBlankChat(listOf(old,draft),map)
   assertNotEquals(old.id,blank.id);assertNotEquals(draft.id,blank.id);assertTrue(blank.turns.isEmpty())
   assertEquals("Korunan sohbet",old.title)
   assertEquals("Taslak · Korunan taslak",ownerHistoryTitle(draft,map))
   assertEquals(emptyMap<String,String>(),ownerDraftsWith(map,draft.id,""))
   assertEquals(154,OWNER_ATTACH_CONTENT_HEIGHT_DP)
 }
}
