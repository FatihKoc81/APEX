package com.apex.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ApexWelcome659Test {
    @Test fun actualProfileNameHasNoTrailingSentencePeriodAndQuestionKeepsQuestionMark(){
        assertEquals("Fatih KOÇ\nNasıl yardımcı olabilirim?",apexWelcomeText659("Fatih KOÇ."))
        assertEquals("Deniz ÖRNEK\nNasıl yardımcı olabilirim?",apexWelcomeText659("  Deniz Örnek.  "))
        assertEquals("Ayşe IŞIK\nNasıl yardımcı olabilirim?",apexWelcomeText659("Ayşe Işık"))
        assertEquals("Nasıl yardımcı olabilirim?",apexWelcomeText659(null))
        assertEquals("Nasıl yardımcı olabilirim?",apexWelcomeText659("   "))
    }
    @Test fun pairedOwnerAndAnonymousUseSameResolvedDrawerProfileWithoutGuessing(){
        val drawer=checkNotNull(formatProfileDisplayName(ownerDisplayName(null,true)))
        assertEquals(drawer+"\nNasıl yardımcı olabilirim?",apexWelcomeText659(drawer))
        assertEquals("Nasıl yardımcı olabilirim?",apexWelcomeText659(formatProfileDisplayName(ownerDisplayName(null,false))))
        assertEquals("Ayşe IŞIK\nNasıl yardımcı olabilirim?",apexWelcomeText659(formatProfileDisplayName(ownerDisplayName("Ayşe Işık.",true))))
    }

}
