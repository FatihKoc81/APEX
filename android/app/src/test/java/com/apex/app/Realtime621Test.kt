package com.apex.app
import org.junit.Assert.*
import org.junit.Test

class Realtime621Test {
    @Test fun actualQuietSpeechIsNeverGatedOrClipped(){
        val gain=Realtime621Gain()
        val quiet=ShortArray(480){if(it%2==0)200 else -200}
        val before=quiet.sumOf{kotlin.math.abs(it.toInt())}
        repeat(12){gain.process(quiet,quiet.size)}
        assertTrue(quiet.sumOf{kotlin.math.abs(it.toInt())}>=before)
        val peak=ShortArray(480){if(it%2==0)32767 else -32768}
        gain.process(peak,peak.size)
        assertTrue(peak.all{kotlin.math.abs(it.toInt())<=32768})
        val whisper=ShortArray(480){if(it%2==0)7 else -7}
        gain.process(whisper,whisper.size)
        assertTrue(whisper.any{it.toInt()!=0})
    }
    @Test fun interruptionUsesActuallyPlayedSamplesNotBuffered(){
        assertEquals(100,realtime621HeardMs(24000,2400,0))
        assertEquals(1000,realtime621HeardMs(24000,50000,0))
        assertEquals(10,realtime621HeardMs(500,230,0xfffffff6L))
    }
    @Test fun dictationWaitsForOneSecondAndSubmitsOnce(){
        val t=Dictation621Turn()
        assertFalse(t.rms(-4f,0)); t.beginSpeech();t.rms(8f,0);t.partial("selam")
        assertFalse(t.rms(-2f,100));assertFalse(t.rms(-2f,1099));assertTrue(t.rms(-2f,1100));assertFalse(t.rms(-2f,1300))
        assertEquals("selam",t.finish("  selam  "));assertNull(t.finish("duplicate"))
    }
    @Test fun silenceAndCancellationCannotSend(){
        val silent=Dictation621Turn();assertFalse(silent.rms(-5f,3000));assertNull(silent.finish("unexpected"))
        val cancelled=Dictation621Turn();cancelled.beginSpeech();cancelled.partial("text");cancelled.cancel();assertNull(cancelled.finish("text"))
        val empty=Dictation621Turn();empty.beginSpeech();assertNull(empty.finish(" "))
        val quiet=Dictation621Turn();quiet.beginSpeech();quiet.partial("whisper");assertFalse(quiet.rms(-5f,100));assertFalse(quiet.rms(-5f,5000))
        assertEquals("whisper",quiet.finish("whisper"))
    }
}
