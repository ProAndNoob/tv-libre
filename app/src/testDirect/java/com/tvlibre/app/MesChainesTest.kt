package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Playlists prêtes : seulement dans la version « direct » (pas dans la version Play Store). */
class MesChainesTest {
    private fun ch(name: String) = Channel(name = name, url = "http://x/$name")

    @org.junit.Before
    fun hd() { Quality.mode = Quality.Mode.HD }

    @Test
    fun algeriaPublicChannelsFirst() {
        val dz = Playlists.find(Playlists.MINE_ID)!!.sources[1]
        val out = dz.select(listOf(ch("Echorouk TV (720p)"), ch("Canal Algérie (1080p)"), ch("Programme National (1080p)"), ch("Canal Algérie (480p)")))
        assertEquals(listOf("Programme National (1080p)", "Canal Algérie (1080p)", "Echorouk TV (720p)"), out.map { it.name })
        assertEquals("Algérie", out.first().group)
    }

    @Test
    fun euronews() {
        val p = Playlists.find(Playlists.MINE_ID)!!
        assertEquals(listOf("Euronews French (720p)"), p.sources[6].select(listOf(ch("Euronews French (720p)"), ch("CNN"))).map { it.name })
    }

    @Test
    fun saudiQuranSunnah() {
        val ksa = Playlists.find(Playlists.MINE_ID)!!.sources[4]
        assertEquals(listOf("Saudi Quran (1080p)", "Saudi Sunnah (720p)"), ksa.select(listOf(ch("Saudi Sunnah (720p)"), ch("MBC 1"), ch("Saudi Quran (1080p)"))).map { it.name })
    }

    @Test
    fun moroccoPublicFirst() {
        val ma = Playlists.find(Playlists.MINE_ID)!!.sources[3]
        assertEquals(listOf("Al Aoula (720p)", "2M Monde (1080p)", "Chada TV"), ma.select(listOf(ch("Chada TV"), ch("2M Monde (1080p)"), ch("Al Aoula (720p)"))).map { it.name })
    }

    @Test
    fun alJazeera() {
        val qa = Playlists.find(Playlists.MINE_ID)!!.sources[5]
        assertEquals(listOf("Al Jazeera (1080p)", "Al Jazeera Mubasher (720p)"), qa.select(listOf(ch("Al Jazeera Mubasher (720p)"), ch("Qatar TV"), ch("Al Jazeera (1080p)"))).map { it.name })
    }

    @Test
    fun swissAndBelgian() {
        val p = Playlists.find(Playlists.MINE_ID)!!
        assertEquals(listOf("RTS 1 (1080p)", "Léman Bleu"), p.sources[7].select(listOf(ch("Léman Bleu"), ch("RTS 1 (1080p)"))).map { it.name })
        assertEquals("Belgique", p.sources[8].select(listOf(ch("La Une (720p)"))).first().group)
    }

    @Test
    fun writeThenParseKeepsChannels() {
        val list = listOf(Channel("TF1 (1080p)", "http://a/b.m3u8", "http://l.png", "TNT France", "TF1.fr"))
        assertEquals(list, M3uParser.parse(M3uParser.write(list)))
    }
}
