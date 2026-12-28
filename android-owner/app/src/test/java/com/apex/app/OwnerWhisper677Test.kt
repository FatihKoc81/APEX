package com.apex.app
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
class OwnerWhisper677Test {
 @Test fun canonicalBoundedPcmWav(){
  val pcm=ByteArray(32000){(it%100).toByte()};val wav=whisperWav677(pcm);assertEquals(32044,wav.size)
  assertEquals("RIFF",String(wav,0,4));assertEquals("WAVEfmt ",String(wav,8,8));assertEquals("data",String(wav,36,4))
  val b=ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);assertEquals(32036,b.getInt(4));assertEquals(16000,b.getInt(24));assertEquals(32000,b.getInt(40));assertArrayEquals(pcm,wav.copyOfRange(44,wav.size))
  listOf(ByteArray(10),ByteArray(3841),ByteArray(320002)).forEach{assertTrue(runCatching{whisperWav677(it)}.isFailure)}
 }
 @Test fun availabilityIsNeverInferredFromAnUnknownModelOrQuota(){
  val j=JSONObject().put("available",true).put("state","ready").put("model",WHISPER_677_MODEL)
  assertTrue(whisperReady677(j));j.put("state","quota_exhausted");assertFalse(whisperReady677(j));j.put("state","ready").put("model","wrong");assertFalse(whisperReady677(j))
 }
}
