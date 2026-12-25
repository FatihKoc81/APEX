package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class OwnerMultiContractTest {
    @Test fun managerNameIsOnlyShownFromVerifiedServerMetadata(){
        val candidate=org.json.JSONObject().put("manager","Negan").put("providers",org.json.JSONArray()).put("creative",org.json.JSONArray())
        assertEquals("Negan",ownerConfigForCache(candidate).optString("manager"))
        assertFalse(ownerConfigForCache(candidate.put("manager","Unverified")).has("manager"))
        val task=org.json.JSONObject().put("id","multi_"+"A".repeat(32)).put("status","queued").put("manager","Negan")
        assertEquals("Negan",parseOwnerTaskView(task).manager)
        assertNull(parseOwnerTaskView(task.put("manager","Unverified")).manager)
    }

    @Test fun idleOwnerTaskPollingAvoidsNetworkWasteButActiveTasksStayResponsive(){
        assertEquals(5000L,ownerTaskPollDelay(true,true,false))
        assertEquals(12000L,ownerTaskPollDelay(false,true,false))
        assertEquals(30000L,ownerTaskPollDelay(true,false,false))
        assertEquals(60000L,ownerTaskPollDelay(false,false,false))
        assertEquals(60000L,ownerTaskPollDelay(true,true,true))
    }

    @Test fun taskPathsAreScopedAndRejectTraversal(){
        assertEquals("/owner-test/tasks/multi_"+ "A".repeat(32),ownerMultiTaskPath("multi_"+"A".repeat(32)))
        assertEquals("/owner-test/tasks/task_"+"b".repeat(43),ownerMultiTaskPath("task_"+"b".repeat(43)))
        assertTrue(runCatching{ownerMultiTaskPath("../tasks")}.isFailure)
        assertTrue(runCatching{ownerMultiTaskPath("multi_"+"A".repeat(31))}.isFailure)
        assertTrue(runCatching{ownerMultiTaskPath("multi_"+"A".repeat(32)+"/cancel")}.isFailure)
    }
    @Test fun typedIngressPreservesIdentityOnRetriesAndDistinctSources(){
        val a=OwnerIngressRequest("Bir uygulama geliştir","text","auto")
        val b=a.copy(requestId="12345678-1111-2222-3333-123456789012")
        assertTrue(a.valid());assertTrue(b.valid());assertTrue(a.sameSubmission(b))
        assertFalse(a.sameSubmission(b.copy(source="microphone")))
        assertFalse(a.sameSubmission(b.copy(provider="kimi")))
        assertFalse(a.sameSubmission(b.copy(temporary=true)))
        assertFalse(a.copy(text="").valid())
        assertFalse(a.copy(provider="unknown").valid())
        assertTrue(a.copy(provider="new_configured",dynamicProviderVerified=true).valid())
        assertFalse(a.copy(provider="../bad",dynamicProviderVerified=true).valid())
        assertFalse(a.copy(source="external").valid())
        assertTrue(a.copy(source="realtime",classifyOnly=true).valid())
    }
    @Test fun chatHistoryIsBoundedAndNoUnexpectedRoles(){
        val history=List(50){OwnerIngressTurn(if(it%2==0)"assistant"else"user","ş".repeat(2000))}+OwnerIngressTurn("tool","secret")
        val bounded=boundedOwnerHistory(history)
        assertTrue(bounded.size<=12)
        assertTrue(bounded.all{it.role in setOf("assistant","user")&&it.content.length<=1500})
        assertTrue(bounded.sumOf{it.content.toByteArray(Charsets.UTF_8).size+40}<=5000)
    }
    @Test fun controlsNeverImplicitlyApproveOrRetryRunningJobs(){
        assertEquals(setOf("pause","cancel","priority"),ownerTaskAllowedControls("running"))
        assertEquals(setOf("resume","cancel","priority"),ownerTaskAllowedControls("paused"))
        assertEquals(setOf("approve","cancel","priority"),ownerTaskAllowedControls("waiting_approval"))
        assertEquals(setOf("retry"),ownerTaskAllowedControls("failed"))
        assertTrue(ownerTaskAllowedControls("completed").isEmpty())
        assertTrue(ownerTaskAllowedControls("unknown").isEmpty())
    }
    @Test fun budgetCapsAndConcurrencyAreValidated(){
        assertTrue(OwnerTaskSettings(0.0,0.0,1,1).valid())
        assertTrue(OwnerTaskSettings(.25,1.0,4,6).valid())
        assertFalse(OwnerTaskSettings(1.0,.25,1,1).valid())
        assertFalse(OwnerTaskSettings(-1.0,1.0,1,1).valid())
        assertFalse(OwnerTaskSettings(Double.NaN,1.0,1,1).valid())
        assertFalse(OwnerTaskSettings(1.0,2.0,5,1).valid())
        assertFalse(OwnerTaskSettings(1.0,2.0,1,7).valid())
    }
    @Test fun artifactUrlMustBeOwnerHttpsReleaseApk(){
        assertTrue(ownerVerifiedApk("https://github.com/FatihKoc81/APEX/releases/download/test-621/APEX-Test.apk"))
        assertFalse(ownerVerifiedApk("http://github.com/FatihKoc81/APEX/releases/download/test-621/APEX-Test.apk"))
        assertFalse(ownerVerifiedApk("https://github.com.evil.invalid/FatihKoc81/APEX/releases/download/test-621/APEX-Test.apk"))
        assertFalse(ownerVerifiedApk("https://github.com/other/APEX/releases/download/test-621/APEX-Test.apk"))
        assertFalse(ownerVerifiedApk("https://github.com/FatihKoc81/APEX/releases/download/test-621/APEX-Test.exe"))
        assertFalse(ownerVerifiedApk("https://user@github.com/FatihKoc81/APEX/releases/download/test-621/APEX-Test.apk"))
        assertFalse(ownerVerifiedApk("https://github.com/FatihKoc81/APEX/releases/download/test-621/APEX-Test.apk?tracking=x"))
        val id="multi_"+"A".repeat(32)
        assertTrue(ownerPrivateApk(id,"/owner-test/tasks/$id/apk/0"))
        assertFalse(ownerPrivateApk(id,"/owner-test/tasks/$id/apk/../0"))
        assertFalse(ownerPrivateApk(id,"/owner-test/tasks/$id/apk/0?token=secret"))
        assertFalse(ownerPrivateApk(id,"/owner-test/tasks/multi_"+"B".repeat(32)+"/apk/0"))
        assertFalse(ownerPrivateApk(id,"https://github.com/owner-test/tasks/$id/apk/0"))
    }
    @Test fun archiveCursorIsOpaqueScopedAndRejectsInjection(){
        val id="multi_"+"A".repeat(32)
        assertEquals("/owner-test/tasks",ownerTaskListPath())
        assertEquals("/owner-test/tasks?cursor=$id",ownerTaskListPath(id))
        assertEquals(id,ownerTaskArchiveCursor(id))
        for(value in listOf("",id+"&limit=999",id+"/apk/0","../tasks","task_"+"A".repeat(43),"multi_"+"A".repeat(31))){
            assertTrue(runCatching{ownerTaskListPath(value)}.isFailure)
        }
    }
    @Test fun archivePagesDeduplicateAndKeepEarlierOrder(){
        fun row(c:String,status:String)=OwnerTaskView("multi_"+c.repeat(32),c,status,0,100,0.0,0.0,0.0,false,emptyList(),null,null,null,"","",emptyList())
        val a=row("A","completed");val b=row("B","failed");val c=row("C","completed")
        val updatedB=b.copy(status="queued")
        assertEquals(listOf(a,updatedB,c),mergeOwnerArchivedTasks(listOf(a,b),listOf(updatedB,c,c)))
        assertEquals(listOf(a,b),mergeOwnerArchivedTasks(listOf(a,b),emptyList()))
    }
}
