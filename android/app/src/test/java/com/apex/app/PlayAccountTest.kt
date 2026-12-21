package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class PlayAccountTest {
    @Test fun onlyExactServerClaimsOpenOwnerOrMemberSurfaces() {
        assertEquals(PlayAccess.OWNER, playAccess("owner", true, false))
        assertEquals(PlayAccess.MEMBER, playAccess("member", false, true))
        assertEquals(PlayAccess.DENIED, playAccess("member", true, true))
        assertEquals(PlayAccess.DENIED, playAccess("owner", false, true))
        assertEquals(PlayAccess.DENIED, playAccess("unknown", true, true))
    }

    @Test fun dedicatedOriginMustBeHttpsAndMustNotBeLegacyFallback() {
        assertNotNull(PlayOrigin.parse("https://play-api.example.com"))
        for (value in listOf(
            "", "http://play-api.example.com", "https://play-api.example.com:444",
            "https://u:p@play-api.example.com", "https://play-api.example.com/api",
            "https://play-api.example.com?other=true", "https://play-api.example.com/#settings",
            "https://apex-oknl.onrender.com", "https://apex-yedek.fatihkoc7.workers.dev/"
        )) assertNull(value, PlayOrigin.parse(value))
    }

    @Test fun initialsUseOnlyVerifiedDisplayNameWithNoOwnerFallback() {
        assertEquals("FK", playInitials("Fatih Koç"))
        assertEquals("AÇ", playInitials("Aslı Deniz Çelik"))
        assertEquals("D", playInitials("Deniz"))
        assertEquals("", playInitials(null))
    }

    @Test fun sessionExpiryIsEnforced() {
        val fixture = PlaySession("synthetic", 1000, PlayAccess.MEMBER)
        assertTrue(fixture.active(999))
        assertFalse(fixture.active(1000))
    }
}
