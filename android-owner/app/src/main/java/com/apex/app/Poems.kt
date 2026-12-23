package com.apex.app

/** One poem of the "Ş" list. Only works published before 1929 (public domain), so their full text can ship in the app. */
internal data class Poem(val title: String, val poet: String, val text: String, val cat: String = "") {
    val category: String get() = when {
        cat.isNotBlank() -> cat
        poet == "Yunus Emre" -> "Tasavvuf"
        title.startsWith("Su Kasidesi") -> "Dini"
        poet == "Fuzuli" -> "Gazel"
        poet == "Nedim" -> "Aşk"
        poet == "Ahmet Haşim" -> "Doğa"
        title.startsWith("Vatan") -> "Vatan"
        poet == "Kendi metnin" -> "Diğer"
        else -> "Milli"
    }
}

// Owner's design 2026-12-13: 16 picture tiles (first = all poems); categories outside the list count as "Diğer".
internal val POEM_CATEGORIES = listOf("Tümü", "Milli", "Aşk", "Tasavvuf", "Doğa", "Vatan", "Şehir", "Ayrılık",
    "Hiciv", "Çocuk", "Dini", "Serbest", "Gazel", "Rubai", "Ağıt", "Diğer")
internal fun Poem.tile(): String = if (category in POEM_CATEGORIES) category else "Diğer"

/** Poems the owner imported from his own files (`POST /poems/parse`), kept in filesDir/siirler.json. */
internal object ImportedPoems {
    private fun file(ctx: android.content.Context) = java.io.File(ctx.filesDir, "siirler.json")
    fun load(ctx: android.content.Context): List<Poem> = try {
        run {
        val arr = org.json.JSONArray(file(ctx).takeIf { it.exists() }?.readText() ?: "[]")
        (0 until arr.length()).map { i -> arr.getJSONObject(i).let { Poem(it.optString("title"), it.optString("poet"), it.optString("text"), it.optString("category", "Dosyadan")) } }
        }.let { list ->
        // Owner 2026-12-15 ("Kitapları kaldır demiştim"): book/summary files imported earlier are dropped for good.
        val kept = list.filterNot { isBook(it) }
        if (kept.size != list.size) save(ctx, kept)
        kept
        }
    } catch (_: Exception) { emptyList() }
    private fun isBook(p: Poem): Boolean {
        val head = (p.title + " " + p.poet + " " + p.category).lowercase(java.util.Locale("tr"))
        if (listOf("kitap", "özet", "ozet", "roman").any { it in head }) return true
        val lines = p.text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return lines.isNotEmpty() && lines.sumOf { it.length } / lines.size > 110
    }
    fun save(ctx: android.content.Context, poems: List<Poem>) {
        val arr = org.json.JSONArray()
        poems.filterNot { isBook(it) }.forEach { arr.put(org.json.JSONObject().put("title", it.title).put("poet", it.poet).put("text", it.text).put("category", it.category)) }
        file(ctx).writeText(arr.toString())
    }
}

internal val POEMS = listOf(
    Poem("İstiklal Marşı", "Mehmet Akif Ersoy", """
Korkma, sönmez bu şafaklarda yüzen al sancak;
Sönmeden yurdumun üstünde tüten en son ocak.
O benim milletimin yıldızıdır, parlayacak;
O benimdir, o benim milletimindir ancak.

Çatma, kurban olayım, çehreni ey nazlı hilal!
Kahraman ırkıma bir gül! Ne bu şiddet, bu celal?
Sana olmaz dökülen kanlarımız sonra helal.
Hakkıdır, Hakk'a tapan milletimin istiklal!

Ben ezelden beridir hür yaşadım, hür yaşarım.
Hangi çılgın bana zincir vuracakmış? Şaşarım!
Kükremiş sel gibiyim, bendimi çiğner, aşarım.
Yırtarım dağları, enginlere sığmam, taşarım.

Garbın afakını sarmışsa çelik zırhlı duvar,
Benim iman dolu göğsüm gibi serhaddim var.
Ulusun, korkma! Nasıl böyle bir imanı boğar,
Medeniyyet dediğin tek dişi kalmış canavar?

Arkadaş! Yurduma alçakları uğratma, sakın;
Siper et gövdeni, dursun bu hayasızca akın.
Doğacaktır sana va'dettiği günler Hakk'ın;
Kim bilir, belki yarın, belki yarından da yakın.

Bastığın yerleri toprak diyerek geçme, tanı:
Düşün altındaki binlerce kefensiz yatanı.
Sen şehit oğlusun, incitme, yazıktır, atanı:
Verme, dünyaları alsan da, bu cennet vatanı.

Kim bu cennet vatanın uğruna olmaz ki feda?
Şüheda fışkıracak toprağı sıksan, şüheda!
Canı, cananı, bütün varımı alsın da Hüda,
Etmesin tek vatanımdan beni dünyada cüda.

Ruhumun senden İlahi, şudur ancak emeli:
Değmesin mabedimin göğsüne namahrem eli.
Bu ezanlar ki şahadetleri dinin temeli,
Ebedi yurdumun üstünde benim inlemeli.

O zaman vecd ile bin secde eder, varsa, taşım;
Her cerihamdan İlahi, boşanıp kanlı yaşım,
Fışkırır ruh-ı mücerred gibi yerden na'şım;
O zaman yükselerek arşa değer belki başım.

Dalgalan sen de şafaklar gibi ey şanlı hilal!
Olsun artık dökülen kanlarımın hepsi helal.
Ebediyyen sana yok, ırkıma yok izmihlal:
Hakkıdır, hür yaşamış bayrağımın hürriyet;
Hakkıdır, Hakk'a tapan milletimin istiklal!
"""),
    Poem("Çanakkale Şehitlerine (son bölüm)", "Mehmet Akif Ersoy", """
Ey bu topraklar için toprağa düşmüş asker!
Gökten ecdad inerek öpse o pak alnı değer.
Ne büyüksün ki kanın kurtarıyor Tevhid'i...
Bedr'in arslanları ancak, bu kadar şanlı idi.

Sana dar gelmeyecek makberi kimler kazsın?
"Gömelim gel seni tarihe" desem, sığmazsın.
Herc ü merc ettiğin edvar-ı perişan kitap...
Seni ancak ebediyyetler eder istiab.

"Bu, taşındır" diyerek Kabe'yi diksem başına;
Ruhumun vahyini duysam da geçirsem taşına;
Sonra gök kubbeyi alsam da, rida namıyla,
Kanayan lahdine çeksem bütün ecramıyla;

Mor bulutlarla açık türbene çatsam da tavan,
Yedi kandilli Süreyya'yı uzatsam oradan;
Sen bu avizenin altında, bürünmüş kanına,
Uzanırken gece mehtabı getirsem yanına,

Türbedarın gibi ta fecre kadar bekletsem;
Gündüzün fecr ile avizeni lebriz etsem;
Tüllenen mağribi, akşamları sarsam yarana...
Yine bir şey yapabildim diyemem hatırana.
"""),
    Poem("Ben Yürürüm Yane Yane", "Yunus Emre", """
Ben yürürüm yane yane,
Aşk boyadı beni kane;
Ne akilem ne divane,
Gel gör beni aşk neyledi.

Gah eserim yeller gibi,
Gah tozarım yollar gibi,
Gah akarım seller gibi,
Gel gör beni aşk neyledi.

Akar suyun çağlarım,
Dertli ciğerim dağlarım,
Şeyhim anuban ağlarım,
Gel gör beni aşk neyledi.

Ya elim al kaldır beni,
Ya vaslına erdir beni,
Çok ağlattın güldür beni,
Gel gör beni aşk neyledi.

Miskin Yunus biçareyim,
Baştan ayağa yareyim,
Dost elinden avareyim,
Gel gör beni aşk neyledi.
"""),
    Poem("Dağlar ile Taşlar ile", "Yunus Emre", """
Dağlar ile taşlar ile
Çağırayım Mevlam seni;
Seherlerde kuşlar ile
Çağırayım Mevlam seni.

Sular dibinde mahiler,
Sahralarda ahu ile,
Abdal olup Ya Hu ile
Çağırayım Mevlam seni.

Gök yüzünde İsa ile,
Tur dağında Musa ile,
Elindeki asa ile
Çağırayım Mevlam seni.

Derdi öküş Eyüp ile,
Gözü yaşlı Yakup ile,
Ol Muhammed mahbub ile
Çağırayım Mevlam seni.

Bilmişim dünya halini,
Terk ettim kıl ü kalini,
Baş açık ayak yalın ile
Çağırayım Mevlam seni.

Yunus okur diller ile,
Ol kumru bülbüller ile,
Hakk'ı seven kullar ile
Çağırayım Mevlam seni.
"""),
    Poem("Beni Candan Usandırdı", "Fuzuli", """
Beni candan usandırdı cefadan yar usanmaz mı?
Felekler yandı ahımdan, muradım şem'i yanmaz mı?

Kamu bimarına canan deva-yı derd eder ihsan,
Niçin kılmaz bana derman, beni bimar sanmaz mı?

Şeb-i hicran yanar canım, töker kan çeşm-i giryanım,
Uyarır halkı efganım, kara bahtım uyanmaz mı?

Gül-i ruhsarına karşu gözümden kanlu akar su,
Habibim fasl-ı güldür bu, akar sular bulanmaz mı?

Değildim ben sana mail, sen ettin aklımı zail,
Bana ta'n eyleyen gafil, seni görgeç utanmaz mı?

Fuzuli rind-i şeydadır, hemişe halka rüsvadır,
Sorun kim bu ne sevdadır, bu sevdadan usanmaz mı?
"""),
    Poem("Sadabad Şarkısı", "Nedim", """
Bir safa bahşedelim gel şu dil-i nalâne,
Gidelim serv-i revanım yürü Sadabad'a;
İşte üç çifte kayık iskelede amade,
Gidelim serv-i revanım yürü Sadabad'a.

Gülelim, oynayalım, kam alalım dünyadan,
Ma-i Tesnim içelim çeşme-i nev-peydadan,
Görelim ab-ı hayat aktığın ejderhadan;
Gidelim serv-i revanım yürü Sadabad'a.

Geh varıp havz kenarında hıraman olalım,
Geh gelip Kasr-ı Cinan'a nigeran olalım,
Gah şarkı okuyup gah gazel-han olalım;
Gidelim serv-i revanım yürü Sadabad'a.

İzn alıp cuma namazına deyu maderden,
Bir gün uğrulayalım çerh-i sitem-perverden,
Dolaşıp iskeleye doğru nihan yollardan;
Gidelim serv-i revanım yürü Sadabad'a.

Bir sen ü bir ben ü bir de mutrib-i pakize-eda,
İznin olursa eğer bir de Nedim-i şeyda;
Gayrı yaranı bu günlük edip ey şuh feda,
Gidelim serv-i revanım yürü Sadabad'a.
"""),
    Poem("Çanakkale Şehitlerine (ilk bölüm)", "Mehmet Akif Ersoy", """
Şu Boğaz harbi nedir? Var mı ki dünyada eşi?
En kesif orduların yükleniyor dördü beşi,
Tepeden yol bularak geçmek için Marmara'ya,
Kaç donanmayla sarılmış ufacık bir karaya.

Ne hayasızca tehaşşüd ki ufuklar kapalı!
Nerde gösterdiği vahşetle "Bu: Bir Avrupalı!"
Dedirir yırtıcı, his yoksulu, sırtlan kümesi,
Varsa gelmiş, açılıp mahbesi, yahud kafesi!
"""),
    Poem("Merdiven", "Ahmet Haşim", """
Ağır ağır çıkacaksın bu merdivenlerden,
Eteklerinde güneş rengi bir yığın yaprak,
Ve bir zaman bakacaksın semaya ağlayarak...

Sular sarardı... yüzün perde perde solmakta,
Kızıl havaları seyret ki akşam olmakta...

Eğilmiş arza, kanar, muttasıl kanar güller;
Durur alev gibi dallarda kanlı bülbüller,
Sular mı yandı? Neden tunca benziyor mermer?

Bu bir lisan-ı hafi, belki ruha dolmakta...
Kızıl havaları seyret ki akşam olmakta...
"""),
    Poem("Vatan (ilk kıta)", "Ziya Gökalp", """
Bir ülke ki camiinde Türkçe ezan okunur,
Köylü anlar manasını namazdaki duanın;
Bir ülke ki mektebinde Türkçe Kur'an okunur,
Küçük büyük herkes bilir buyruğunu Hüda'nın;
Ey Türkoğlu, işte senin orasıdır vatanın!
"""),
    Poem("Cenge Giderken (ilk kıta)", "Mehmet Emin Yurdakul", """
Ben bir Türk'üm; dinim, cinsim uludur;
Sinem, özüm ateş ile doludur.
İnsan olan vatanının kuludur;
Türk evladı evde durmaz; giderim.
"""),
    Poem("Hürriyet Kasidesi (seçme beyitler)", "Namık Kemal", """
Görüp ahkam-ı asrı münharif sıdk u selametten,
Çekildik izzet ü ikbal ile bab-ı hükümetten.

Felek her türlü esbab-ı cefasın toplasın gelsin,
Dönersem kahbeyim millet yolunda bir azimetten.

Ne mümkün zulm ile bidad ile imha-yı hürriyet,
Çalış idraki kaldır muktedirsen ademiyetten.
"""),
    Poem("Su Kasidesi (ilk beyitler)", "Fuzuli", """
Saçma ey göz eşkden gönlümdeki odlara su,
Kim bu denlü dutuşan odlara kılmaz çare su.

Ab-gundur günbed-i devvar rengi bilmezem,
Ya muhit olmuş gözümden günbed-i devvare su.

Zevk-i tiğından aceb yoh olsa gönlüm çak çak,
Kim mürur ilen bırakır rahneler divare su.
"""),
).map { it.copy(text = it.text.trim()) }

/** Splits a poem at stanza breaks into pieces of at most [max] characters (the server reads ≤ 1500 per call). */
internal fun poemChunks(text: String, max: Int = 900): List<String> {
    val out = mutableListOf<String>()
    var cur = StringBuilder()
    for (stanza in text.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }) {
        if (cur.isNotEmpty() && cur.length + stanza.length + 2 > max) { out += cur.toString(); cur = StringBuilder() }
        if (stanza.length > max) { stanza.chunked(max).forEach { out += it }; continue }
        if (cur.isNotEmpty()) cur.append("\n\n")
        cur.append(stanza)
    }
    if (cur.isNotEmpty()) out += cur.toString()
    return out
}
