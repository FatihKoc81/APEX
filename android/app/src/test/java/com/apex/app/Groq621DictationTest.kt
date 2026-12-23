package com.apex.app
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
class Groq621DictationTest {
 @Test fun quietSpeechWaitsOneSecondAndSilenceNeverSends(){
  val g=GroqSpeechGate621()
  repeat(100){assertFalse(g.feed(5.0,10))}
  assertFalse(g.heard)
  repeat(5){assertFalse(g.feed(35.0,90))}
  assertTrue(g.heard)
  repeat(49){assertFalse(g.feed(5.0,10))}
  assertTrue(g.feed(5.0,10))
 }
 @Test fun wavHeaderIs16kMonoPcmAndExact(){
  val raw=ByteArray(3200){(it%128).toByte()};val wav=dictationWav621(raw);assertEquals(3244,wav.size)
  val b=ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);assertEquals(16000,b.getInt(24));assertEquals(1,b.getShort(22).toInt());assertEquals(16,b.getShort(34).toInt());assertArrayEquals(raw,wav.copyOfRange(44,wav.size))
 }
}
