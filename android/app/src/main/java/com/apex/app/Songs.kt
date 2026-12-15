package com.apex.app

/** Owner 2026-12-15 ("sesli kitabı kaldır, yerine şarkı koy, en çok dinlenen 1000 Türk şarkı"): the 1000 Turkish songs with the
 *  most streams on Spotify Türkiye's daily Top 200 (2017–2021, summed; dataset koraybayso/spotify-charts-but-only-turkish-songs).
 *  Only title / artist / Spotify track id ship in the app (res/raw/sarkilar.tsv) — lyrics are copyrighted, so a song is played
 *  in Spotify or YouTube, never read aloud. One tap: `CoverWorker` makes the song in the owner's voice over its own music and
 *  saves it to Music/APEX/Şarkılar. */
internal data class Song(val rank: Int, val title: String, val artist: String, val spotifyId: String)

/** Song categories (owner 2026-12-15: "Kategoriler olsun, şarkı için de"): the dataset has no genre, so the first artist of a
 *  song decides it by this hand-made list; anyone not listed is "Diğer". */
internal val SONG_GENRES = listOf("Tümü", "Pop", "Rap", "Rock & Alternatif", "Arabesk & Fantezi", "Elektronik", "Kaydettiklerim", "Diğer")
private val GENRE_OF: Map<String, String> = listOf(
        "Rap" to "Patron|Şanışer|Şehinşah|Sagopa Kajmer|Anıl Piyancı|No.1|Allame|Şam|Gazapizm|Contra|Ceg|Lil Zey|Keişan|Tuğkan|Norm Ender|Ati242|Tepki|cakal|Vio|Velet|Ceza|Ben Fero|Motive|Khontkar|Hidra|UZI|Sancak|Ozbi|Murda|Eypio|Aspova|Sansar Salvo|Joker|Heijan|Sokrat St|Hayki|Ados|Bedo|Xir|Stabil|Saian|Massaka|Killa Hakan|Kezzo|Baneva|Server Uraz|BEGE|Berksan|Istanbul Trip|Ayben|Canozan|Sefo|Reynmen|Lia Shine",
        "Pop" to "Sezen Aksu|Bilal Sonses|Demet Akalın|Buray|Zeynep Bastık|Tarkan|Oğuzhan Koç|Gökhan Türkmen|Sıla|EDIS|İrem Derici|Harun Kolçak|İlyas Yalçıntaş|Merve Özbey|Sertab Erener|Murat Boz|Hande Yener|Tuğçe Kandemir|Kenan Doğulu|Hadise|emre aydın|Simge|Mustafa Ceceli|Berkay|Serdar Ortaç|Murat Dalkılıç|Hande Ünsal|Feride Hilal Akın|Aleyna Tilki|Ziynet Sali|Ozan Doğulu|Nil Karaibrahimgil|Irmak Arıcı|Ece Seçkin|Derya Uluğ|Yener Çevik|Ufuk Beydemir|Sura İskenderli|Mustafa Sandal|Gülşen|Cem Belevi|Tuğba Yurt|Soner Sarıkabadayı|Burak King|Bilal Hancı|Bengü|Ajda Pekkan|Ayse Hatun Onal|Çağatay Akman|Onur Can Özcan|Kahraman Deniz|Kurtuluş Kuş|Yalın|Emrah Karaduman",
        "Rock & Alternatif" to "Yüzyüzeyken Konuşuruz|Duman|Dolu Kadehi Ters Tut|Can Bonomo|Şebnem Ferah|maNga|Pinhani|mor ve ötesi|Son Feci Bisiklet|Teoman|Perdenin Ardındakiler|Büyük Ev Ablukada|Seksendört|Pera|Model|Gripin|Adamlar|Kaan Boşnak|Evdeki Saat|Madrigal|Fikri Karayel|Yaşlı Amca|İkiye On Kala|Kalben|Cem Adrian|Ceylan Ertem|Mabel Matiz|Manuş Baba|Melike Şahin|Sena Şener|Göksel|Vega|Barış Manço|Kozmos",
        "Arabesk & Fantezi" to "Müslüm Gürses|İbrahim Tatlıses|İdo Tatlıses|Ebru Yaşar|Ersay Üner",
        "Elektronik" to "Mahmut Orhan|Deeperise",
).flatMap { (g, a) -> a.split('|').map { it.lowercase(java.util.Locale("tr", "TR")) to g } }.toMap()
internal fun Song.genre(): String = GENRE_OF[artist.substringBefore(',').trim().lowercase(java.util.Locale("tr", "TR"))] ?: "Diğer"

internal object Songs {
    @Volatile private var cache: List<Song>? = null
    fun load(ctx: android.content.Context): List<Song> = cache ?: synchronized(this) {
        cache ?: ctx.resources.openRawResource(R.raw.sarkilar).bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.mapNotNull { it.split('\t').takeIf { p -> p.size >= 3 } }
                .mapIndexed { i, p -> Song(i + 1, p[0], p[1], p[2]) }.toList()
        }.also { cache = it }
    }

    fun spotify(ctx: android.content.Context, s: Song) = open(ctx, "https://open.spotify.com/track/${s.spotifyId}")
    fun youtube(ctx: android.content.Context, s: Song) =
        open(ctx, "https://www.youtube.com/results?search_query=" + java.net.URLEncoder.encode("${s.artist} ${s.title}", "UTF-8"))

    /** Lyrics are copyrighted and never ship in APEX: YouTube Music shows its licensed lyrics (owner has Premium). */
    fun lyrics(ctx: android.content.Context, s: Song) =
        open(ctx, "https://music.youtube.com/search?q=" + java.net.URLEncoder.encode("${s.artist} ${s.title}", "UTF-8"))

    private fun open(ctx: android.content.Context, url: String) {
        runCatching {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { android.widget.Toast.makeText(ctx, "Açılamadı", android.widget.Toast.LENGTH_SHORT).show() }
    }
}
