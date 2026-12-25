package com.apex.app
import java.net.URI
import org.junit.Assert.*
import org.junit.Test
class ApexTestUpdaterTest {
 @Test fun exactTestTagOnly(){assertEquals(619,apexTestTagVersion("apex-test-619"));assertEquals(620,apexTestTagVersion("apex-test-620"));listOf("v620","apex-test-0620","apex-test-0","apex-test-620-extra","apex-play-620","apex-test-9999999999").forEach{assertNull(it,apexTestTagVersion(it))}}
 @Test fun fixedAssetAndHttpsAllowlist(){val url=apexTestAssetUrl(620);assertEquals("https://github.com/FatihKoc81/APEX/releases/download/apex-test-620/APEX-Test.apk",url);assertTrue(apexTestAssetHostAllowed(URI(url),url));assertTrue(apexTestAssetHostAllowed(URI("https://release-assets.githubusercontent.com/github-production-release-asset/fixture?sig=fixture"),url));listOf("http://release-assets.githubusercontent.com/x","https://release-assets.githubusercontent.com.evil.example/x","https://release-assets.githubusercontent.com@evil.example/x","https://evil.example/x","https://github.com/other/app/releases/download/v620/app.apk","https://release-assets.githubusercontent.com:444/x").forEach{assertFalse(it,apexTestAssetHostAllowed(URI(it),url))}}
 @Test fun automaticallyContinuesOnlyAfterVerifiedArchive(){
   assertEquals(ApexUpdateInstallAction.NONE,apexUpdateInstallAction(false,false))
   assertEquals(ApexUpdateInstallAction.NONE,apexUpdateInstallAction(false,true))
   assertEquals(ApexUpdateInstallAction.REQUEST_PERMISSION,apexUpdateInstallAction(true,false))
   assertEquals(ApexUpdateInstallAction.INSTALL,apexUpdateInstallAction(true,true))
 }
}
