package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlgeriaTest {
    @Test
    fun builtinListParses() {
        val list = M3uParser.parse(Playlists.ALGERIA_M3U)
        assertEquals("Programme National (TV1)", list.first().name)
        assertTrue(list.all { it.group == "Algérie" && it.url.startsWith("http") })
        assertTrue(list.any { it.name == "Ennahar TV" } && list.any { it.name == "Echorouk TV" })
    }

    @Test
    fun alternativesAndHeaders() {
        val url = "https://a/x.m3u8|Referer=https://site/ || https://b/y.m3u8"
        val alts = StreamUrl.alternatives(url)
        assertEquals(2, alts.size)
        assertEquals("https://a/x.m3u8" to mapOf("Referer" to "https://site/"), StreamUrl.split(alts[0]))
        assertEquals("https://b/y.m3u8" to emptyMap<String, String>(), StreamUrl.split(alts[1]))
    }

    @Test
    fun vlcRefererIsKept() {
        val m3u = "#EXTM3U\n#EXTINF:-1,TV2\n#EXTVLCOPT:http-referrer=https://entv.dz/\nhttp://h/i.m3u8\n"
        assertEquals("http://h/i.m3u8|Referer=https://entv.dz/", M3uParser.parse(m3u).single().url)
    }
}
