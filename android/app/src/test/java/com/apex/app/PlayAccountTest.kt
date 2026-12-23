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

    @Test fun dedicatedReviewEntryDoesNotDependOnGoogleClientId() {
        val origin = PlayOrigin.parse("https://play-api.example.com")
        assertTrue(playReviewConfigured(origin))
        assertFalse(playGoogleConfigured(origin, ""))
        assertTrue(playGoogleConfigured(origin, "1234567890-fixture.apps.googleusercontent.com"))
        assertFalse(playReviewConfigured(PlayOrigin.parse("https://apex-oknl.onrender.com")))
        assertFalse(playGoogleConfigured(null, "1234567890-fixture.apps.googleusercontent.com"))
    }

    @Test fun initialsUseOnlyVerifiedDisplayNameWithNoOwnerFallback() {
        assertEquals("FK", playInitials("Fatih Koç"))
        assertEquals("AÇ", playInitials("Aslı Deniz Çelik"))
        assertEquals("D", playInitials("Deniz"))
        assertEquals("", playInitials(null))
    }

    @Test fun testUpdatesRequireExactDedicatedPackageAndPinnedCertificate() {
        assertEquals("https://github.com/FatihKoc81/APEX/releases/tag/apex-test-616", testReleaseUrl(APEX_TEST_PACKAGE, 616, APEX_TEST_CERT_SHA256))
        assertNull(testReleaseUrl("com.fatihkoc.apexassistant", 616, APEX_TEST_CERT_SHA256))
        assertNull(testReleaseUrl(APEX_TEST_PACKAGE, 616, "0".repeat(64)))
        assertNull(testReleaseUrl(APEX_TEST_PACKAGE, 0, APEX_TEST_CERT_SHA256))
    }

    @Test fun googleLoginFailureIsVisibleAndTestSpecificWithoutChangingAuth() {
        for (issue in PlayGoogleLoginIssue.values()) assertTrue(playGoogleLoginFailureText(issue, false).isNotBlank())
        assertTrue(playGoogleLoginFailureText(PlayGoogleLoginIssue.CANCELLED, true).contains("Android OAuth"))
        assertTrue(playGoogleLoginFailureText(PlayGoogleLoginIssue.PROVIDER, true).contains("Android OAuth"))
        assertFalse(playGoogleLoginFailureText(PlayGoogleLoginIssue.CANCELLED, false).contains("Android OAuth"))
        assertFalse(playGoogleLoginFailureText(PlayGoogleLoginIssue.SERVER, true).contains("Android OAuth"))
    }

    @Test fun sessionExpiryIsEnforced() {
        val fixture = PlaySession("synthetic", 1000, PlayAccess.MEMBER)
        assertTrue(fixture.active(999))
        assertFalse(fixture.active(1000))
    }
}
