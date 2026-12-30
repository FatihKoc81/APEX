package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class OwnerVoice691Test {
 @Test fun onlyReadOnlyVoiceStatusUsesFastClient(){
  assertTrue(voiceStatusRead691("GET","/owner-test/realtime/status"))
  assertTrue(voiceStatusRead691("GET","/owner-test/whisper/status"))
  assertFalse(voiceStatusRead691("POST","/owner-test/whisper/transcribe"))
  assertFalse(voiceStatusRead691("POST","/owner-test/ingress"))
  assertFalse(voiceStatusRead691("POST","/owner-test/realtime/status"))
 }
 @Test fun noCloudConsentFromLateAvailabilityOrUnknownState(){
  for(c in listOf(false,true))for(s in listOf(false,true))for(r in listOf(false,true))assertEquals(c&&s&&r,voiceCloudAllowed691(c,s,r))
 }
 @Test fun collectorSubmitsExactlyAtOneSecondSilenceAndDoesNotSendBlank(){
  val c=UtteranceCollector623(brief=true);val quiet=ByteArray(640);val speech=ByteArray(640){if(it%2==0)100.toByte()else 5.toByte()}
  repeat(70){assertNull(c.feed(quiet))}
  repeat(10){assertNull(c.feed(speech))}
  repeat(49){assertNull(c.feed(quiet))}
  val result=checkNotNull(c.feed(quiet));assertEquals(6400,result.size);assertTrue(c.waiting);result.fill(0)
  repeat(60){assertNull(c.feed(quiet))}
  assertTrue(c.finish().isEmpty())
 }
}
