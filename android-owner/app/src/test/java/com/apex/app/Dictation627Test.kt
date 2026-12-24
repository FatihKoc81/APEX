package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class Dictation627Test{
    private fun frame(value:Int):ByteArray=ByteArray(640).also{b->repeat(320){i->b[2*i]=value.toByte();b[2*i+1]=(value shr 8).toByte()}}
    @Test fun manualCollectorFinishNeverBypassesMinimumOrOverlong(){
        val c=UtteranceCollector623()
        assertEquals(0,c.finish().size)
        repeat(10){assertNull(c.feed(frame(1200)))}
        assertEquals(0,c.finish().size)
        repeat(180){assertNull(c.feed(frame(1200)))}
        assertTrue(c.finish().size>=96000)
        assertEquals(0,c.finish().size)
        val short=UtteranceCollector623(3200)
        repeat(20){assertNull(short.feed(frame(1200)))}
        assertEquals(0,short.finish().size)
    }
    @Test fun silenceBoundaryAndOneFinal(){
        val c=UtteranceCollector623()
        repeat(180){c.feed(frame(1200))}
        repeat(49){assertNull(c.feed(frame(0)))}
        assertNotNull(c.feed(frame(0)))
        assertEquals(0,c.finish().size)
        val t=Dictation621Turn();t.beginSpeech();t.partial("merhaba")
        assertFalse(t.rms(5f,1L));assertFalse(t.rms(-1f,2L));assertFalse(t.rms(-1f,1001L));assertTrue(t.rms(-1f,1002L))
        assertEquals("merhaba",t.finish("merhaba"));assertNull(t.finish("again"))
    }
    @Test fun cancelledOrEmptyTurnNeverSubmits(){
        val t=Dictation621Turn();t.beginSpeech();t.partial("iptal");t.cancel();assertNull(t.finish("iptal"))
        val u=Dictation621Turn();assertNull(u.finish("unsupported"))
        val v=Dictation621Turn();v.beginSpeech();assertNull(v.finish("  "))
    }
}
