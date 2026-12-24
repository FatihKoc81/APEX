package com.apex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class OwnerStartupContractTest{
    private fun session(expiry:Long,token:String="apxownertest1."+"A".repeat(43))=OwnerTestSession(token,expiry,"Fixture Owner")
    @Test fun locallyValidIdentityDoesNotMeanServerAuthorized(){
        assertEquals(OwnerRestoreStatus.VALID,ownerRestoreStatus(session(2000),1000))
        assertEquals(OwnerRestoreStatus.EXPIRED,ownerRestoreStatus(session(1000),1000))
        assertEquals(OwnerRestoreStatus.UNREADABLE,ownerRestoreStatus(session(2000,"wrong"),1000))
        assertEquals(OwnerRestoreStatus.UNREADABLE,ownerRestoreStatus(null,1000))
    }
    @Test fun onlyDefinitiveAuthRejectionInvalidatesStoredToken(){
        assertTrue(ownerRestoreRejected(OwnerHttpError(401,"owner_auth_required")))
        assertTrue(ownerRestoreRejected(OwnerHttpError(403,"owner_forbidden")))
        assertFalse(ownerRestoreRejected(OwnerHttpError(429,"rate_limited")))
        assertFalse(ownerRestoreRejected(OwnerHttpError(503,"gateway_waking")))
        assertFalse(ownerRestoreRejected(IOException("offline")))
        assertFalse(ownerRestoreRejected(java.net.SocketTimeoutException("timeout")))
        assertTrue(ownerWorkspaceAuthRejected(OwnerHttpError(401,"owner_auth_required")))
        assertFalse(ownerWorkspaceAuthRejected(OwnerHttpError(401,"provider_auth")))
    }
}
