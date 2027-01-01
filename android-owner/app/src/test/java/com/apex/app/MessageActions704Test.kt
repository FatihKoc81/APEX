package com.apex.app

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageActions704Test {
    @Test fun quotesOneLine(){assertEquals("> Türkiye'nin başkenti neresi?\n",replyQuote704("  Türkiye'nin başkenti neresi?  "))}
    @Test fun joinsLinesAndShortens(){
        val q=replyQuote704("Birinci satır\n\nikinci satır "+"x".repeat(300))
        assert(q.startsWith("> Birinci satır ikinci satır"));assert(q.endsWith("…\n"));assertEquals(true,q.length<=165)
    }
    @Test fun emptyGivesNothing(){assertEquals("",replyQuote704("   \n "))}
}
