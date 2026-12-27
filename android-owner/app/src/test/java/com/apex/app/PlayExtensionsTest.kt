package com.apex.app
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.text.SimpleDateFormat

class PlayExtensionsTest {
    // Cumartesi, 26 Aralık 2026, 20:15
    private val now=Calendar.getInstance().apply{set(2026,Calendar.DECEMBER,26,20,15,0);set(Calendar.MILLISECOND,0)}
    private fun e(t:String)=parsePlayEvent(t,now)?.let{it.title+"|"+SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.ROOT).format(java.util.Date(it.start))+if(it.allDay)"|gün" else ""}
    @Test fun readsTurkishDaysAndHours(){
        assertEquals("Dişçi|2026-12-27 15:30",e("yarın 15:30 dişçi"));assertEquals("Toplantı|2027-01-01 09:00",e("cuma saat 9 toplantı"))
        assertEquals("Ali’nin doğum günü|2027-01-03 00:00|gün",e("3 Ocak Ali’nin doğum günü"));assertEquals("Maç|2026-12-26 21:00",e("bugün akşam 9'da maç"))
        assertEquals("Maç|2026-12-26 21:45",e("Maç 21.45"));assertEquals("Fatura öde|2026-12-27 09:00",e("fatura öde 09:00"));assertEquals("Arabayı servise götür|2026-12-28 00:00|gün",e("pazartesi günü arabayı servise götür"))
        assertEquals("Hatırlatma|2026-12-27 10:00",e("yarın 10:00"));assertEquals("Kira|2027-01-02 00:00|gün",e("haftaya kira"))
    }
    @Test fun refusesWhatHasNoTimeOrIsNotADay(){assertNull(e("dişçiyi ara"));assertNull(e(""));assertNull(e("31 şubat tatil"));assertNull(e("3 elma al"))}
    @Test fun plainTextDropsMarks(){assertEquals("Başlık\n• bir\nkalın yazı",playPlainText("## Başlık\n* bir\n**kalın** yazı "))}
}
