package com.apex.app
import org.junit.Assert.*
import org.junit.Test
class ProfileDisplayName642Test{
 @Test fun surnameAndInitialsAcrossProfiles(){
   assertEquals("Fatih KOÇ",formatProfileDisplayName(" Fatih Koç "))
   assertEquals("Ali Rıza IŞIK",formatProfileDisplayName("Ali Rıza Işık"))
   assertEquals("İpek İNCE",formatProfileDisplayName("İpek ince"))
   assertEquals("Ayla",formatProfileDisplayName("Ayla"))
   assertNull(formatProfileDisplayName(" "))
   assertEquals("FK",profileInitials("Fatih Koç"))
   assertEquals("AI",profileInitials("Ali Rıza Işık"))
   assertEquals("İİ",profileInitials("İpek İnce"))
   assertEquals("A",profileInitials("Ayla"))
   assertEquals("",profileInitials(null))
 }
}
