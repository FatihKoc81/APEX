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
        assertTrue(runCatching{ownerAgRequest("x".repeat(3001),"request1234567890",true)}.isFailure)
        assertTrue(runCatching{ownerAgRequest("example","bad",true)}.isFailure)
    }
}
