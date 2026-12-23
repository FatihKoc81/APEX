package com.apex.app
import org.junit.Assert.*
import org.junit.Test
class OwnerLoginRoutingTest {
 @Test fun markerOnlyRoutesMatchingSubjectAndOutageNeverDowngrades(){
   val marker=ownerSubjectMarker("synthetic-owner")
   assertEquals(OwnerLoginRoute.OWNER,selectOwnerRoute("synthetic-owner",marker,true))
   assertEquals(OwnerLoginRoute.OWNER_UNAVAILABLE,selectOwnerRoute("synthetic-owner",marker,false))
   assertEquals(OwnerLoginRoute.MEMBER,selectOwnerRoute("other-google-account",marker,true))
   assertEquals(OwnerLoginRoute.MEMBER,selectOwnerRoute(null,marker,true))
   assertEquals(OwnerLoginRoute.MEMBER,selectOwnerRoute("synthetic-owner","",true))
 }

@Test fun playAndTestOnlyOnApprovedHost(){
  assertNotNull(ownerTestOrigin("com.fatihkoc.apexassistant","https://apex-oknl.onrender.com","apex-oknl.onrender.com"))
  assertNotNull(ownerTestOrigin("com.fatihkoc.apexassistant.test","https://apex-oknl.onrender.com","apex-oknl.onrender.com"))
  assertNull(ownerTestOrigin("com.other","https://apex-oknl.onrender.com","apex-oknl.onrender.com"))
  assertNull(ownerTestOrigin("com.fatihkoc.apexassistant","http://apex-oknl.onrender.com","apex-oknl.onrender.com"))
  assertNull(ownerTestOrigin("com.fatihkoc.apexassistant","https://apex-oknl.onrender.com/path","apex-oknl.onrender.com"))
}
}
