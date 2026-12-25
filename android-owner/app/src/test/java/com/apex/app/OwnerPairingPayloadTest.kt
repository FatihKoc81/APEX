package com.apex.app
import org.junit.Assert.*
import org.junit.Test

class OwnerPairingPayloadTest {
 @Test fun proofBindsActionNonceAndSessionKey(){
    val nonce="a".repeat(43)
    val a=ownerPairingPayload("login",nonce,"pairKey","sessionKey")
    assertFalse(a.contentEquals(ownerPairingPayload("login",nonce,"pairKey","otherSession")))
    assertFalse(a.contentEquals(ownerPairingPayload("login","b".repeat(43),"pairKey","sessionKey")))
    assertFalse(a.contentEquals(ownerPairingPayload("enroll",nonce,"pairKey",null)))
    assertTrue(String(a,Charsets.UTF_8).startsWith("apex-isolated-device-pair-v1\nlogin\n"+nonce+"\n"))
    assertTrue(runCatching{ownerPairingPayload("login",nonce,"pairKey","pairKey")}.isFailure)
 }
 @Test fun originCannotBeUsedInPlayPackage(){
    val host="apex-owner-test-isolated.fatihkoc7.workers.dev"
    assertNull(ownerTestOrigin("com.fatihkoc.apexassistant","https://"+host,host))
    assertNotNull(ownerTestOrigin("com.fatihkoc.apexassistant.test","https://"+host,host))
    assertNull(ownerTestOrigin("com.fatihkoc.apexassistant.test","https://other.invalid",host))
 }
}
