package com.apex.app

/** Owner 2026-12-15 ("sesli kitabı kaldır, yerine şarkı koy, en çok dinlenen 1000 Türk şarkı"): the 1000 Turkish songs with the
 *  most streams on Spotify Türkiye's daily Top 200 (2017–2021, summed; dataset koraybayso/spotify-charts-but-only-turkish-songs).
 *  Only title / artist / Spotify track id ship in the app (res/raw/sarkilar.tsv) — lyrics are copyrighted, so a song is played
 *  in Spotify or YouTube, never read aloud. One tap: `CoverWorker` makes the song in the owner's voice over its own music and
 *  saves it to Music/APEX/Şarkılar. */
internal data class Song(val rank: Int, val title: String, val artist: String, val spotifyId: String)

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
