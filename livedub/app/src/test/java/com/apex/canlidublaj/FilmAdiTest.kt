package com.apex.canlidublaj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class FilmAdiTest {
    @Test fun dosyaAdindanFilmAdi() {
        assertEquals("The Matrix 1999", Prepare.filmAdi("The.Matrix.1999.1080p.BluRay.x264.mkv"))
        assertEquals("Inception 2010", Prepare.filmAdi("Inception (2010) [1080p].mp4"))
        assertEquals("Interstellar", Prepare.filmAdi("Interstellar_1080p_WEB-DL.mkv"))
        assertEquals("Joker", Prepare.filmAdi("Joker.mp4"))
    }
    @Test fun videoTanima() {
        assertTrue(Prepare.videoMu("film.MKV")); assertFalse(Prepare.videoMu("film.srt"))
    }
}

class BaslikTest {
    @Test fun youtubeBasligiTemizlenir() {
        assertEquals("Uyuyan Güzel", Prepare.filmAdiTemizle("Uyuyan Güzel | Fantastik Film"))
        assertEquals("Kara Şövalye 2008", Prepare.filmAdiTemizle("Kara Şövalye (2008) Türkçe Dublaj Full HD İzle"))
        assertTrue(Prepare.youtubeMu("https://youtu.be/4ySTPN0vI74?si=x")); assertFalse(Prepare.youtubeMu("Inception"))
    }
}
