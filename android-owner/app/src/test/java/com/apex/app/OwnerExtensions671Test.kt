package com.apex.app
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OwnerExtensions671Test {
    // Pazar, 27 Aralık 2026, 19:00
    private val now=Calendar.getInstance().apply{set(2026,Calendar.DECEMBER,27,19,0,0);set(Calendar.MILLISECOND,0)}
    private fun state(edit:(OwnerExtension)->OwnerExtension)=OwnerExtensionsState(1,ownerExtensionCatalog.map(edit))
    private val list=parseOwnerConnectors(JSONObject("""{"preparing":false,"web":{"connected":true},"services":[{"id":"notion","title":"Notion","description":"Notlar","category":"Dosyalar ve belgeler","connected":true,"host":"mcp.notion.com"},{"id":"todoist","title":"Todoist","description":"Görevler","category":"İş ve ekip","connected":false,"reauthorize":true},{"id":"kotu","title":"Yabancı"}]}"""))
    @Test fun unknownProviderStaysHiddenButKnownWebHasReadOnlyRecoveryRow(){
        val off=extRows671(state{it.copy(installed=true,enabled=true,status="configuration_required")},null,false,false,false).associateBy{it.id}
        assertEquals("Kurulum",off.getValue("gmail").action);assertEquals("Kurulum",off.getValue("drive").action);assertEquals("Kurulum",off.getValue("search_console").action);assertNull(off["github"]);assertNull(off["antigravity"]);assertEquals("Yenile",off.getValue("web").action);assertEquals("Durum doğrulanmadı",off.getValue("web").status);assertFalse(off.getValue("web").connected);assertTrue(off.getValue("web").statusUnknown);assertEquals(ExtensionReadback683.UNKNOWN,extensionReadback683(ExtKind.WEB,"web",null,null));assertNull(off["whatsapp"]);assertNull(off["slack"])
        assertEquals("Bağla",off.getValue("calendar").action);assertEquals("Aç",off.getValue("documents").action);assertFalse(off.getValue("pdf").enabled);assertTrue(off.getValue("mail").enabled)
        val on=extRows671(state{it.copy(installed=true,enabled=true,available=true,connected=it.id in setOf("github","antigravity"),status=if(it.id in setOf("github","antigravity"))"connected" else "authorization_required")},list,true,true,true).associateBy{it.id}
        assertEquals("Yönet",on.getValue("github").action);assertEquals("Bağlı",on.getValue("calendar").status);assertEquals("Yönet",on.getValue("notion").action);assertEquals("Yeniden bağla",on.getValue("todoist").action);assertEquals("Bağla",on.getValue("gmail").action);assertTrue(on.getValue("web").connected);assertTrue(on.getValue("pdf").enabled);assertNotNull(on["whatsapp"])
        assertNull("unknown service is not shown",on["kotu"]);assertEquals(on.size,on.keys.distinct().size)
        assertEquals("Bağla",extRows671(state{it.copy(installed=true,enabled=true,available=it.id=="github",status="authorization_required")},null,false,false,false).first{it.id=="github"}.action)
    }
    private fun ask(t:String)=calendarAsk(t,now)?.let{val f=SimpleDateFormat("MM-dd HH:mm",Locale.ROOT);it.title+"|"+f.format(it.from)+"|"+f.format(it.to)}
    @Test fun readsWhichDaysAreAsked(){
        assertEquals("Yarın|12-28 00:00|12-29 00:00",ask("Yarın takvimimde ne var?"));assertEquals("Yarın|12-28 00:00|12-29 00:00",ask("yarin randevum var mi"));assertEquals("Bugün|12-27 00:00|12-28 00:00",ask("bugün toplantılarım neler"))
        assertEquals("Bu hafta|12-27 19:00|12-28 00:00",ask("Bu hafta takvimimde ne var?"));assertEquals("Gelecek hafta|12-28 00:00|01-04 00:00",ask("gelecek hafta programım ne"));assertEquals("Önümüzdeki yedi gün|12-27 19:00|01-03 00:00",ask("Takvimimi göster"))
        for(x in listOf("Türkiye’nin başkenti neresi?","takvim uygulaması yap","Takvimime ekle: yarın 15:30 dişçi","F TV’de takvim ekranı ne durumda","toplantı notlarını yaz","Calendly’de bu haftaki randevularımı göster","Notion’daki toplantı notlarım neler"))assertNull(x,ask(x))
    }
    @Test fun addsToTheCalendarFromOneSentence(){
        fun add(t:String)=calendarAdd(t,now)?.let{it.title+"|"+SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(it.start)}
        assertEquals("Dişçi|12-28 15:30",add("Takvimime ekle: yarın 15:30 dişçi"));assertEquals("Kira öde|01-03 09:00",add("3 ocak saat 9 kira öde takvime ekle"));assertNull(add("Yarın takvimimde ne var?"));assertNull(add("takvime ekle"))
    }
    @Test fun writesTheAnswerInOrder(){
        val a=calendarAsk("yarın takvimimde ne var",now)!!;val e=listOf(PhoneEvent("Dişçi",a.from+55800000L,a.from+59400000L,false,"Düzce"),PhoneEvent("Tatil",a.from,a.to,true,""))
        assertEquals("Yarın takviminde 2 etkinlik var:\n\n- 15:30: Dişçi (Düzce)\n- Tüm gün: Tatil",calendarAnswer(a,e));assertEquals("Yarın takviminde bir şey yok.",calendarAnswer(a,emptyList()))
    }
    private fun zip(vararg f:Pair<String,String>)=ByteArrayInputStream(ByteArrayOutputStream().also{o->ZipOutputStream(o).use{z->f.forEach{(n,t)->z.putNextEntry(ZipEntry(n));z.write(t.toByteArray());z.closeEntry()}}}.toByteArray())
    @Test fun readsWordExcelAndPowerPoint(){
        assertEquals("Kira sözleşmesi\nAylık 12.000 ₺ & depozito",officeText(zip("word/document.xml" to "<w:document><w:body><w:p><w:r><w:t>Kira </w:t></w:r><w:r><w:t xml:space=\"preserve\">sözleşmesi</w:t></w:r></w:p><w:p><w:r><w:t>Aylık 12.000 ₺ &amp; depozito</w:t></w:r></w:p></w:body></w:document>","word/media/image1.png" to "x")))
        assertEquals("Ad | Tutar\nKira | 12000",officeText(zip("xl/worksheets/sheet1.xml" to "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c></row><row r=\"2\"><c r=\"A2\" t=\"inlineStr\"><is><t>Kira</t></is></c><c r=\"B2\"><v>12000</v></c></row></sheetData></worksheet>","xl/sharedStrings.xml" to "<sst><si><t>Ad</t></si><si><t>Tutar</t></si></sst>")))
        assertEquals("Sayfa 1\nBirinci\n\nSayfa 2\nSon",officeText(zip("ppt/slides/slide10.xml" to "<p:sld><a:p><a:r><a:t>Son</a:t></a:r></a:p></p:sld>","ppt/slides/slide2.xml" to "<p:sld><a:p><a:r><a:t>Birinci</a:t></a:r></a:p></p:sld>")))
    }
    @Test fun web681TypedFailureShowsProviderAndGatewaySeparately(){
        val forbidden=extFailure671(OwnerHttpError(409,"connector_upstream_forbidden"),"Web araştırması")
        assertTrue(forbidden.contains("sağlayıcı HTTP 403"));assertTrue(forbidden.contains("APEX HTTP 409 · connector_upstream_forbidden"));assertTrue(forbidden.contains("Ücretli aramaya geçilmedi"))
        val rate=extFailure671(OwnerHttpError(429,"connector_upstream_rate_limited"),"Web araştırması")
        assertTrue(rate.contains("ücretsiz kullanım sınırı"));assertTrue(rate.contains("APEX HTTP 429 · connector_upstream_rate_limited"))
        val protocol=extFailure671(OwnerHttpError(409,"connector_protocol_unsupported"),"Web araştırması")
        assertTrue(protocol.contains("protokolü uyuşmadı"));assertFalse(protocol.contains("sağlayıcı HTTP 403"))
        assertTrue(extFailure671(OwnerHttpError(504,"connector_response_timeout"),"Web araştırması").contains("süre sınırında"))
        val invalid=extFailure671(OwnerHttpError(409,"connector_answer_invalid"),"Web araştırması")
        assertTrue(invalid.contains("connector_answer_invalid"));assertFalse(invalid.contains("ücretsiz kullanım sınırı"))
        val unknown=extFailure671(OwnerHttpError(409,"suspicious_secret"),"Web araştırması")
        assertTrue(unknown.contains("sağlayıcı nedeni doğrulanmadı"));assertFalse(unknown.contains("suspicious_secret"))
        assertEquals("APEX web bağlantı kaydı şu anda okunamadı. (APEX HTTP 503 · connector_state_unavailable)",extFailure671(OwnerHttpError(503,"connector_state_unavailable"),"Web araştırması"))
        assertTrue(extFailure671(OwnerHttpError(409,"connector_upstream_forbidden"),"GitHub").contains("HTTP 409"))
    }
    @Test fun partialGithubIsNeverLabelledFullyConnectedAndErrorsHaveSafeContext(){
        val partial=extRows671(state{it.copy(installed=true,enabled=true,available=it.id=="github",status=if(it.id=="github")"partial" else "configuration_required")},null,true,false,false).first{it.id=="github"}
        assertTrue(partial.partial);assertFalse(partial.connected);assertEquals("Kısmi izin",partial.status);assertEquals("Yönet",partial.action)
        assertTrue(ownerConnectorFailureText(OwnerHttpError(503,"github_web_state_unavailable")).contains("İzin başlatılmadı"))
        assertTrue(ownerConnectorFailureText(OwnerHttpError(503,"connector_state_unavailable")).contains("bağımsızdır"))
        assertTrue(ownerConnectorFailureText(OwnerHttpError(409,"extension_control_rejected")).contains("Eklenti işlemi"))
        assertTrue(ownerConnectorFailureText(OwnerHttpError(409,"unexpected_safe_code")).contains("unexpected_safe_code"))
        assertFalse(ownerConnectorFailureText(OwnerHttpError(409,"sk-outside-secret")).contains("sk-outside-secret"))
    }
}
