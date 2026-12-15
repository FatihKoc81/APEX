package com.apex.app

/** Owner 2026-12-15 ("sesli kitabı kaldır, yerine şarkı koy, en çok dinlenen 1000 Türk şarkı"): the 1000 Turkish songs with the
 *  most streams on Spotify Türkiye's daily Top 200 (2017–2021, summed; dataset koraybayso/spotify-charts-but-only-turkish-songs).
 *  Only title / artist / Spotify track id ship in the app (res/raw/sarkilar.tsv) — lyrics are copyrighted, so a song is played
 *  in Spotify or YouTube, never read aloud. Inside APEX a song plays in YouTube's own embedded player (`SongPlayer`); its video
 *  id is found once on the phone (`PhoneDownload.findYoutubeId`, search only) and kept in prefs `apex_songs`. */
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

    private fun prefs(ctx: android.content.Context) = ctx.getSharedPreferences("apex_songs", android.content.Context.MODE_PRIVATE)

    /** YouTube id of the song (cached). Blocking: call off the main thread. */
    fun youtubeId(ctx: android.content.Context, s: Song): String {
        val p = prefs(ctx)
        p.getString("yt_${s.spotifyId}", null)?.let { return it }
        val id = PhoneDownload.findYoutubeId(ctx, p, "${s.artist} ${s.title} official audio")
        p.edit().putString("yt_${s.spotifyId}", id).apply()
        return id
    }
    fun forgetYoutubeId(ctx: android.content.Context, s: Song) = prefs(ctx).edit().remove("yt_${s.spotifyId}").apply()

    /** HTML for YouTube's embedded player (IFrame API); `APEX.ended()` / `APEX.failed()` go back to the app. */
    fun playerHtml(videoId: String) = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;background:#000;height:100%;overflow:hidden}#p{width:100%;height:100%}</style></head><body><div id="p"></div>
<script src="https://www.youtube.com/iframe_api"></script><script>
function onYouTubeIframeAPIReady(){new YT.Player('p',{videoId:'$videoId',playerVars:{autoplay:1,playsinline:1,rel:0,modestbranding:1},
events:{onReady:function(e){e.target.playVideo()},onStateChange:function(e){if(e.data===0)APEX.ended()},onError:function(e){APEX.failed(String(e.data))}}})}
</script></body></html>"""

    private fun open(ctx: android.content.Context, url: String) {
        runCatching {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { android.widget.Toast.makeText(ctx, "Açılamadı", android.widget.Toast.LENGTH_SHORT).show() }
    }
}
