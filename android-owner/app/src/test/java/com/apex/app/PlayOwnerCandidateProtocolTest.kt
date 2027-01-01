package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class PlayOwnerCandidateProtocolTest {
    @Test fun noLiveCandidateDefaultAndStrictOrigin(){
        assertNull(PlayOwnerCandidateHttp.configured())
        assertNull(playOwnerCandidateOrigin("https://example.com","other.example"))
        assertNull(playOwnerCandidateOrigin("https://example.com/path","example.com"))
        assertNull(playOwnerCandidateOrigin("http://example.com","example.com"))
        assertNull(playOwnerCandidateOrigin("https://user@example.com","example.com"))
        assertEquals("example.com",playOwnerCandidateOrigin("https://example.com","example.com")?.host)
    }
    @Test fun proofDomainSeparationAndNoPrivilegeFromUnverifiedEmail(){
        val n="N".repeat(43);val id="I".repeat(43);val subject="subject-unique"
        val fp=playPairHash("key")
        assertEquals("apex-play-owner-pair-v1\nclaim\n"+n+"\n"+subject+"\n"+fp,playOwnerPairPayload("claim",n,subject,"key"))
        assertNotEquals(playOwnerPairPayload("claim",n,subject,"key"),playOwnerPairPayload("consume",n,subject,"key"))
        assertEquals("apex-play-owner-approval-v1\napprove\n"+n+"\n"+subject+"\n"+fp,playOwnerApprovalPayload("approve",n,subject,fp))
        assertEquals("apex-play-owner-access-v1\n"+id+"\n"+n+"\nteam.read",playOwnerReadPayload(id,n,"team.read"))
        assertTrue(runCatching{playOwnerReadPayload(id,n,"github.write")}.isFailure)
        val member=PlaySession("apxplay1."+"A".repeat(43),Long.MAX_VALUE,PlayAccess.MEMBER,"owner@example.com")
        assertNull(member.verifiedGoogleSubject)
        assertFalse(member.ownerLinkEligible)
        assertEquals(PlayAccess.MEMBER,member.access)
    }
}
