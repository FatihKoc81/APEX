package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class OwnerVoice648Test {
 @Test fun micPermissionDoesNotLoopWhenDenied(){
    assertEquals(MicAction648.START,micAction648(true,false,false))
    assertEquals(MicAction648.REQUEST,micAction648(false,false,false))
    assertEquals(MicAction648.REQUEST,micAction648(false,true,true))
    assertEquals(MicAction648.SETTINGS,micAction648(false,true,false))
 }
 @Test fun oneTurnOnlyAndStaleCallbacksCannotSubmit(){
    val gate=VoiceTurn648()
    val a=checkNotNull(gate.start());assertNull(gate.start());gate.cancel()
    assertNull(gate.complete(a,"eski metin"));val b=checkNotNull(gate.start())
    assertNull(gate.complete(a,"eski"));assertEquals("merhaba",gate.complete(b," merhaba "))
    assertNull(gate.complete(b,"duplicate"));val c=checkNotNull(gate.start());assertNull(gate.complete(c,"   "))
 }
 @Test fun wavRoundTripTrimAndMalformedRejected(){
    val sample=PcmVoice648(ByteArray(32000){(it%127).toByte()},16000,1)
    val wav=wav648(sample);assertEquals(32044,wav.size)
    val decoded=checkNotNull(decodeWav648(wav));assertEquals(1000,decoded.durationMs);assertArrayEquals(sample.pcm,decoded.pcm)
    val trim=decoded.trimmed(100,700);assertEquals(600,trim.durationMs)
    assertArrayEquals(sample.pcm.copyOfRange(3200,22400),trim.pcm)
    val broken=wav.copyOf();broken[0]=0;assertNull(decodeWav648(broken))
    assertNull(decodeWav648(wav.copyOf(43)))
    val stereo=PcmVoice648(ByteArray(16_000),8000,2);assertEquals(500,checkNotNull(decodeWav648(wav648(stereo))).durationMs)
    decoded.zero();trim.zero();sample.zero();assertTrue(sample.pcm.all{it==0.toByte()})
 }
 @Test fun extendedDictationCollectorAllowsLongButBoundedTurn(){
    val frame=ByteArray(640){if(it%2==0)80 else 3}
    val c=UtteranceCollector623(maxSamples=960000,brief=true)
    repeat(1000){assertNull(c.feed(frame))}
    repeat(49){assertNull(c.feed(ByteArray(640)))}
    assertTrue(checkNotNull(c.feed(ByteArray(640))).size>320000)
    assertEquals(0,c.finish().size)
 }
}
