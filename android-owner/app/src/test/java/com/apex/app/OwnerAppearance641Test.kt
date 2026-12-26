package com.apex.app
import org.junit.Assert.*
import org.junit.Test
class OwnerAppearance641Test{
 @Test fun onlyVerifiedOwnerHasFallbackInitials(){assertEquals("FK",playInitials(ownerDisplayName(null,true)));assertNull(ownerDisplayName(null,false));assertEquals("AY",playInitials(ownerDisplayName("Ali Yılmaz",false)))}
 @Test fun managerAliasBoundedAndOptional(){assertEquals("Negan",normalizeManagerAlias("  Negan  "));assertEquals("",normalizeManagerAlias(" \n "));assertEquals(30,normalizeManagerAlias("a".repeat(60)).length)}
 @Test fun taskStripCountsRealActiveOnly(){
  fun row(state:String)=OwnerTaskView("id","prompt",state,1,null,null,null,null,false,emptyList(),null,null,null,"","",emptyList())
  assertEquals(0,ownerActiveTaskCount(emptyList()));assertEquals(2,ownerActiveTaskCount(listOf(row("running"),row("queued"),row("waiting_approval"),row("completed"))));assertEquals(0,ownerActiveTaskCount(listOf(row("completed"),row("failed"),row("cancelled"))))
 }
}
