package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL

class TiviMateTest {
    private val chans = listOf(
        Channel("Canal Algérie", "https://a.dz/live.m3u8|Referer=https://site.dz/|User-Agent=VLC", "https://a.dz/logo.png", "Algérie", "CanalAlgerie.dz"),
        Channel("Mon lien", "http://1.2.3.4:8080/live/u/p/5.ts", group = "Mes liens", catchup = "xc", catchupDays = 3),
    )

    @Test fun writesTiviMatePlaylistThatTvLibreReadsBack() {
        val text = TiviMate.write(chans, listOf("https://epg.example/fr.xml.gz", "https://epg.example/ar.xml.gz"))
        assertTrue(text.startsWith("#EXTM3U url-tvg=\"https://epg.example/fr.xml.gz,https://epg.example/ar.xml.gz\""))
        assertTrue("#EXTVLCOPT:http-referrer=https://site.dz/" in text)
        assertTrue("#EXTVLCOPT:http-user-agent=VLC" in text)
        assertTrue("\nhttps://a.dz/live.m3u8\n" in text)
        assertEquals(listOf("https://epg.example/fr.xml.gz", "https://epg.example/ar.xml.gz"), M3uParser.epgUrls(text))
        val back = M3uParser.parse(text)
        assertEquals(2, back.size)
        assertEquals("Canal Algérie", back[0].name)
        assertEquals("Algérie", back[0].group)
        assertEquals("CanalAlgerie.dz", back[0].tvgId)
        assertEquals(mapOf("Referer" to "https://site.dz/", "User-Agent" to "VLC"), StreamUrl.split(back[0].url).second)
        assertEquals("xc", back[1].catchup)
        assertEquals(3, back[1].catchupDays)
    }

    @Test fun servesThePlaylistOverHttp() {
        val text = TiviMate.write(chans, emptyList())
        val port = TiviMate.serve(text)
        val got = URL("http://127.0.0.1:$port/${TiviMate.FILE}").readText()
        assertEquals(text, got)
        // Nouvel envoi : même adresse, liste à jour.
        TiviMate.serve(TiviMate.write(chans.take(1), emptyList()))
        assertEquals(1, M3uParser.parse(URL(TiviMate.localUrl()).readText()).size)
    }

    @Test fun guideUsesSameIdsAsPlaylist() {
        val p = Prog(1_765_270_800_000L, 1_765_274_400_000L, "Journal & météo", "Infos")
        val sb = StringBuilder()
        TiviMate.xmltv(chans, { if (it.name == "Canal Algérie") listOf(p) else emptyList() }, sb)
        val xml = sb.toString()
        assertTrue("<channel id=\"CanalAlgerie.dz\">" in xml)
        assertTrue("channel=\"CanalAlgerie.dz\"" in xml)
        assertTrue("Journal &amp; météo" in xml)
        assertTrue("monlien.tvlibre" !in xml) // sans programme : pas dans le guide
        assertTrue("tvg-id=\"monlien.tvlibre\"" in TiviMate.write(chans, emptyList()))
    }

    @Test fun youtubeGoesThroughTvLibre() {
        val m3u = TiviMate.write(listOf(Channel("France 24", "https://www.youtube.com/c/FRANCE24/live", group = "YouTube en direct")), emptyList())
        assertTrue("\nhttp://127.0.0.1:8089/yt?u=https%3A%2F%2Fwww.youtube.com%2Fc%2FFRANCE24%2Flive\n" in m3u)
        assertTrue(TiviMate.isYoutube("https://youtu.be/abc"))
        assertTrue(!TiviMate.isYoutube("https://example.com/youtube.m3u8"))
    }

    @Test fun everyBackupLinkBecomesItsOwnLine() {
        val c = Channel("beIN Sports 1", "http://a.example/1.ts || http://b.example/1.ts", group = "Sport")
        val back = M3uParser.parse(TiviMate.write(listOf(c), emptyList()))
        assertEquals(listOf("beIN Sports 1", "beIN Sports 1 (secours 2)"), back.map { it.name })
        assertEquals(listOf("http://a.example/1.ts", "http://b.example/1.ts"), back.map { it.url })
    }
}
