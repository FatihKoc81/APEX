package com.apex.app
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class Speaker623InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private fun data(name:String)=inst.context.assets.open("speaker623/"+name+".pcm").use{it.readBytes()}
    private fun profile(prefix:String=""):OwnerVoiceProfile623{
        val pcm=(0..3).map{data(prefix+"enroll"+it)}
        try{
            Speaker623Engine(c).use{e->
                val vectors=pcm.map{e.embedding(it)}
                try{val p=createOwnerVoiceProfile623(vectors,pcm.map(::speaker623Digest))
                    assertNotNull("Real enrollment samples must be consistent",p);return checkNotNull(p)
                }finally{vectors.forEach{it.fill(0f)}}
            }
        }finally{pcm.forEach{it.fill(0)}}
    }
    private fun session()=OwnerTestSession("apxownertest1."+"A".repeat(43),System.currentTimeMillis()+600000,"Disposable fixture")
    @Test fun realOfflineEmbeddingOwnerDifferentMixedReplayAndEncryptedRevocation(){
        val profile=profile();val owner=data("owner");val other=data("other");val mixed=data("mixed");val sequence=data("sequence")
        val s=session()
        try{
            assertTrue(OwnerVoiceProfileStore623.save(c,s,profile))
            assertTrue(OwnerVoiceProfileStore623.required(c,s))
            // No PCM, no vector plaintext, no profile in regular backupable app files.
            val f=java.io.File(c.noBackupFilesDir,"owner-voice-profile-v1.enc");assertTrue(f.exists());assertTrue(f.length()<5000)
            assertNull(OwnerVoiceProfileStore623.load(c,s.copy(expiresAt=0)))
            val loaded=checkNotNull(OwnerVoiceProfileStore623.load(c,s))
            OwnerSpeakerVerifier623(loaded,Speaker623Engine(c)).use{v->
                assertEquals(Speaker623Decision.ACCEPT,v.verify(owner))
                assertEquals(Speaker623Decision.REPLAY,v.verify(owner))
                assertNotEquals(Speaker623Decision.ACCEPT,v.verify(other))
                assertNotEquals(Speaker623Decision.ACCEPT,v.verify(mixed))
                assertNotEquals(Speaker623Decision.ACCEPT,v.verify(sequence))
                assertEquals(Speaker623Decision.REPLAY,v.verify(data("enroll0")))
                assertEquals(Speaker623Decision.TOO_SHORT,v.verify(ByteArray(3200)))
            }
            assertTrue(f.delete());assertTrue("Missing profile stays fail-closed",OwnerVoiceProfileStore623.required(c,s));assertNull(OwnerVoiceProfileStore623.load(c,s));assertTrue(OwnerVoiceProfileStore623.remove(c,s));assertFalse(OwnerVoiceProfileStore623.required(c,s));assertNull(OwnerVoiceProfileStore623.load(c,s))
        }finally{profile.zero();listOf(owner,other,mixed,sequence).forEach{it.fill(0)};OwnerVoiceProfileStore623.remove(c,s)}
    }
    @Test fun relayNeverSendsUnverifiedAudioOrInterruptsOtherSpeaker(){
        val p=profile();val accepted=AtomicInteger();val sent=AtomicInteger();val rejected=CountDownLatch(1)
        val relay=OwnerVerifiedRelay623(OwnerSpeakerVerifier623(p,Speaker623Engine(c)),{sent.incrementAndGet();true},{accepted.incrementAndGet()},{rejected.countDown()},{throw AssertionError("relay error")})
        fun feed(pcm:ByteArray){var i=0;while(i<pcm.size){val end=minOf(i+640,pcm.size);assertTrue(relay.feed(pcm.copyOfRange(i,end)));i=end};repeat(60){assertTrue(relay.feed(ByteArray(640)))}}
        try{
            val other=data("other");feed(other);other.fill(0)
            assertTrue("Other speaker rejected",rejected.await(30,TimeUnit.SECONDS));Thread.sleep(150);assertEquals(0,sent.get());assertEquals(0,accepted.get())
            val owner=data("owner2");feed(owner);owner.fill(0)
            repeat(300){if(accepted.get()==0)Thread.sleep(100)}
            assertEquals(1,accepted.get());Thread.sleep(600);assertTrue(sent.get()>0)
            relay.close();val count=sent.get();Thread.sleep(500);assertEquals(count,sent.get())
        }finally{relay.close()}
    }
    @Test fun mutedVerifiedRelayDiscardsOldTurnAndNeverResendsAfterResume(){
        val p=profile();val accepted=AtomicInteger();val sent=AtomicInteger();val failures=AtomicInteger()
        val relay=OwnerVerifiedRelay623(OwnerSpeakerVerifier623(p,Speaker623Engine(c)),{sent.incrementAndGet();true},{accepted.incrementAndGet()},{},{failures.incrementAndGet()})
        fun feed(pcm:ByteArray){var i=0;while(i<pcm.size){val end=minOf(i+640,pcm.size);assertTrue(relay.feed(pcm.copyOfRange(i,end)));i=end};repeat(60){assertTrue(relay.feed(ByteArray(640)))}}
        fun awaitCount(value:Int){repeat(300){if(accepted.get()<value)Thread.sleep(100)};assertEquals(value,accepted.get())}
        val first=data("owner2");val during=data("other");val after=data("owner")
        try{
            feed(first);awaitCount(1)
            repeat(100){if(sent.get()==0)Thread.sleep(10)}
            assertTrue(sent.get()>0)
            relay.setCapturePaused(true);val before=sent.get()
            feed(during);Thread.sleep(500);assertEquals(before,sent.get())
            relay.setCapturePaused(false);Thread.sleep(500);assertEquals("Old turn must not resume",before,sent.get())
            // A new distinct owner utterance still traverses the full speaker verifier.
            feed(after);awaitCount(2);repeat(100){if(sent.get()==before)Thread.sleep(10)}
            assertTrue(sent.get()>before);assertEquals(0,failures.get())
        }finally{relay.close();listOf(first,during,after).forEach{it.fill(0)}}
    }
    @Test fun actualTurkishSameAndDifferentSpeaker(){
        val p=profile("tr_");val a=data("tr_owner");val b=data("tr_other")
        try{OwnerSpeakerVerifier623(p,Speaker623Engine(c)).use{v->assertEquals(Speaker623Decision.ACCEPT,v.verify(a));assertNotEquals(Speaker623Decision.ACCEPT,v.verify(b))}}finally{a.fill(0);b.fill(0)}
    }
    @Test fun collectorOneSecondSilenceAndNoShortOrOverlongTurn(){
        val f=ByteArray(640){i->if(i%2==0)80.toByte()else 3.toByte()}
        val c=UtteranceCollector623()
        repeat(100){assertNull(c.feed(f))};repeat(49){assertNull(c.feed(ByteArray(640)))}
        assertTrue(checkNotNull(c.feed(ByteArray(640))).isNotEmpty());c.clear()
        repeat(10){assertNull(c.feed(f))};repeat(49){assertNull(c.feed(ByteArray(640)))}
        assertEquals(0,checkNotNull(c.feed(ByteArray(640))).size)
    }
    @Test fun turkishOfflineAsrWithoutSecondMicrophone(){
        val raw=data("turkish");try{val text=TurkishOffline623.transcribe(c,raw);assertTrue("Turkish local recognizer returned words",text.trim().length>=3)}finally{raw.fill(0)}
    }
    @Test fun sentinelWriteFailureRemainsFailClosedUntilExplicitRemoval(){
        val s=session();val p=profile();val marker=java.io.File(c.noBackupFilesDir,"owner-voice-filter-v1.enabled")
        try{
            OwnerVoiceProfileStore623.remove(c,s);assertTrue(marker.mkdir())
            assertFalse("Invalid sentinel cannot claim successful enable",OwnerVoiceProfileStore623.save(c,s,p))
            assertTrue("Invalid sentinel must still require verification",OwnerVoiceProfileStore623.required(c,s))
            assertNull(OwnerVoiceProfileStore623.load(c,s))
            assertTrue(OwnerVoiceProfileStore623.remove(c,s));assertFalse(OwnerVoiceProfileStore623.required(c,s))
        }finally{p.zero();OwnerVoiceProfileStore623.remove(c,s)}
    }

}
