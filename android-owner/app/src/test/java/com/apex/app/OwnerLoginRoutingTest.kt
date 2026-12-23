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
}
