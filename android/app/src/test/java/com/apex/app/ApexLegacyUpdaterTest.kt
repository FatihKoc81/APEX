package com.apex.app
import java.net.URI
import org.junit.Assert.*
import org.junit.Test
class ApexLegacyUpdaterTest {
    @Test fun exactLegacyReleaseTag() {
        assertEquals(486,apexLegacyTagVersion("apex-v286"))
        assertEquals(633,apexLegacyTagVersion("apex-v433"))
        listOf("apex-test-633","v633","apex-v000433","apex-v0","apex-v433-extra","apex-v999999999").forEach {
            assertNull(it,apexLegacyTagVersion(it))
        }
    }
    @Test fun exactReleaseAssetAndTrustedRedirects(){
        val url=apexLegacyAssetUrl(633)
        assertEquals("https://github.com/FatihKoc81/APEX/releases/download/apex-v433/app-debug.apk",url)
        assertTrue(apexLegacyAssetHostAllowed(URI(url),url))
        assertTrue(apexLegacyAssetHostAllowed(URI("https://release-assets.githubusercontent.com/example?token=fixture"),url))
        listOf("http://release-assets.githubusercontent.com/x","https://release-assets.githubusercontent.com.evil.example/x","https://github.com/other/app/releases/download/apex-v433/app-debug.apk","https://release-assets.githubusercontent.com:444/x").forEach{
            assertFalse(it,apexLegacyAssetHostAllowed(URI(it),url))
        }
    }
    @Test fun installRequiresVerifiedArchive(){
        assertEquals(ApexUpdateInstallAction.NONE,apexUpdateInstallAction(false,false))
        assertEquals(ApexUpdateInstallAction.NONE,apexUpdateInstallAction(false,true))
        assertEquals(ApexUpdateInstallAction.REQUEST_PERMISSION,apexUpdateInstallAction(true,false))
        assertEquals(ApexUpdateInstallAction.INSTALL,apexUpdateInstallAction(true,true))
    }
}
