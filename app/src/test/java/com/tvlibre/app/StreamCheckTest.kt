package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamCheckTest {
    @Test
    fun syncRoundTrip() {
        val b = Sync.Bundle(listOf(Channel("Ma chaine", "http://1.2.3.4:8000/a.ts", group = "Mes liens")), listOf("http://srv/get.php?username=a"), setOf("http://x/y.m3u8"))
        val back = Sync.decode(Sync.encode(b))!!
        assertEquals("Ma chaine", back.channels.single().name)
        assertEquals("Mes liens", back.channels.single().group)
        assertEquals(b.playlists, back.playlists)
        assertEquals(b.favorites, back.favorites)
        assertEquals(null, Sync.decode("#EXTM3U"))
        assertEquals("https://paste.rs/AbC1", Sync.urlOf(" abc1 ".replace("abc1", "AbC1")))
    }

    @Test
    fun jsonPlaylistAccepted() {
        val json = """[{"channel":"CanalAlgerie.dz","feed":null,"title":"Canal Algérie","url":"https://a.example.com/live.m3u8","quality":"720p","labels":[],"user_agent":"UA \"x\"","referrer":null},
            {"channel":null,"title":"Test","url":"http://b.example.com/x.ts","labels":["Geo-blocked"]}, {"foo": 1.5e3, "ok": true}]"""
        val list = M3uParser.parse(json)
        assertEquals(2, list.size)
        assertEquals("Canal Algérie (720p)", list[0].name)
        assertEquals("CanalAlgerie.dz", list[0].tvgId)
        assertTrue(list[0].url.startsWith("https://a.example.com/live.m3u8|User-Agent=UA"))
        assertTrue(list[1].name.contains("[Geo-blocked]"))
        assertEquals(0, M3uParser.parse("{bad json").size)
    }

    @Test
    fun guessNameFromSingleLink() {
        assertEquals("Bein Xtra Bein", StreamUrl.guessName("https://bein-xtra-bein.amagi.tv/playlist.m3u8"))
        assertEquals("Canal Algerie", StreamUrl.guessName("http://1.2.3.4:8080/live/canal_algerie.m3u8?token=x"))
    }

    @Test
    fun hlsMustStartWithExtm3u() {
        assertTrue(StreamCheck.looksLikeStream("https://a/b.m3u8", "#EXTM3U\n#EXT-X-VERSION:3"))
        assertFalse(StreamCheck.looksLikeStream("https://a/b.m3u8", "<html><body>Forbidden"))
        assertFalse(StreamCheck.looksLikeStream("https://a/b.m3u8?token=1", "{\"error\":1}"))
        assertTrue(StreamCheck.looksLikeStream("https://a/b.mpd", "<?xml version"))
    }

    @Test
    fun vlcOnlyForRtmpUdpAndOldFormats() {
        assertTrue(StreamUrl.vlcOnly("rtmp://a/live/x"))
        assertTrue(StreamUrl.vlcOnly("udp://@239.0.0.1:1234"))
        assertTrue(StreamUrl.vlcOnly("http://a/film.avi"))
        assertFalse(StreamUrl.vlcOnly("https://a/b.m3u8|Referer=https://x/"))
        assertFalse(StreamUrl.vlcOnly("http://a/live.ts"))
    }

    @Test
    fun cleanPastedLink() {
        org.junit.Assert.assertEquals("http://a:80/u/p/140.ts", StreamUrl.clean("```\nhttp://a:80/u/p/140.ts\n```"))
        org.junit.Assert.assertEquals("https://a/b.m3u8", StreamUrl.clean("  `https://a/b.m3u8`  "))
    }

    @Test
    fun githubPageLinksBecomeRaw() {
        org.junit.Assert.assertEquals("https://raw.githubusercontent.com/u/r/main/a/b.m3u",
            StreamUrl.rawGithub("https://github.com/u/r/blob/main/a/b.m3u"))
        org.junit.Assert.assertEquals("https://raw.githubusercontent.com/u/r/main/b.m3u",
            StreamUrl.rawGithub("https://github.com/u/r/blob/main/b.m3u?plain=1"))
        org.junit.Assert.assertEquals("https://gist.githubusercontent.com/u/abc123/raw",
            StreamUrl.rawGithub("https://gist.github.com/u/abc123"))
        org.junit.Assert.assertEquals("https://raw.githubusercontent.com/u/r/main/b.m3u",
            StreamUrl.rawGithub("https://raw.githubusercontent.com/u/r/main/b.m3u"))
    }

    @Test
    fun plainListOfLinks() {
        val ch = M3uParser.parse("http://a/x/chaine1.m3u8\nhttp://a/y/140.ts\n")
        org.junit.Assert.assertEquals(2, ch.size)
        org.junit.Assert.assertEquals("140.ts", ch[1].name)
    }

    @Test
    fun schemeFixed() {
        org.junit.Assert.assertEquals("https://iptv-org.github.io/iptv/countries/ch.m3u", StreamUrl.withScheme("Https://iptv-org.github.io/iptv/countries/ch.m3u"))
        org.junit.Assert.assertEquals("https://iptv-org.github.io/iptv/countries/ch.m3u", StreamUrl.withScheme("iptv-org.github.io/iptv/countries/ch.m3u"))
        // Serveurs qui commencent par des chiffres : http:// ajouté.
        org.junit.Assert.assertEquals("http://88.99.168.21:8080/live/a/b/1.ts", StreamUrl.withScheme("88.99.168.21:8080/live/a/b/1.ts"))
        org.junit.Assert.assertEquals("http://88.99.168.21/get.php?username=a", StreamUrl.withScheme("88.99.168.21/get.php?username=a"))
        org.junit.Assert.assertEquals("http://myserver.net:8000/live/1.ts", StreamUrl.withScheme("myserver.net:8000/live/1.ts"))
        org.junit.Assert.assertEquals("http://myserver.net:80/a.m3u", StreamUrl.withScheme("myserver.net:80/a.m3u"))
        org.junit.Assert.assertEquals("https://myserver.net:443/a.m3u", StreamUrl.withScheme("myserver.net:443/a.m3u"))
        val ch = M3uParser.parse("#EXTM3U\n#EXTINF:-1,Test\n88.99.168.21:8080/live/1.ts\n5.6.7.8:25461/x.m3u8\n")
        org.junit.Assert.assertEquals(listOf("http://88.99.168.21:8080/live/1.ts", "http://5.6.7.8:25461/x.m3u8"), ch.map { it.url })
    }

    @Test
    fun extinfUserAgent() {
        val ch = M3uParser.parse("#EXTM3U\n#EXTINF:-1 http-user-agent=\"Moz\" group-title=\"E\",13eme Rue\nhttps://a/b.m3u8\n")
        org.junit.Assert.assertEquals("https://a/b.m3u8|User-Agent=Moz", ch[0].url)
    }

    @Test
    fun shortCodes() {
        org.junit.Assert.assertEquals("https://iptv-org.github.io/iptv/countries/ch.m3u", StreamUrl.shortCode(" CH "))
        org.junit.Assert.assertEquals("https://iptv-org.github.io/iptv/languages/fra.m3u", StreamUrl.shortCode("fra"))
        org.junit.Assert.assertEquals(null, StreamUrl.shortCode("https://a/b.m3u"))
    }

    @Test
    fun kodiHeaders() {
        val (u, h) = StreamUrl.split("https://a/b.m3u8|User-Agent=Mozilla%2F5.0&Referer=https%3A%2F%2Fsite%2F")
        org.junit.Assert.assertEquals("https://a/b.m3u8", u)
        org.junit.Assert.assertEquals("Mozilla/5.0", h["User-Agent"])
        org.junit.Assert.assertEquals("https://site/", h["Referer"])
        val (_, h2) = StreamUrl.split("https://a/b.m3u8|Referer=https://x/?a=1&b=2|User-Agent=VLC")
        org.junit.Assert.assertEquals("https://x/?a=1&b=2", h2["Referer"])
        val ch = M3uParser.parse("#EXTINF:-1,X\n#KODIPROP:inputstream.adaptive.stream_headers=User-Agent=K&Referer=https://r/\nhttps://a/c.m3u8\n")
        org.junit.Assert.assertEquals("https://a/c.m3u8|Referer=https://r/|User-Agent=K", ch[0].url)
    }

    @Test
    fun xtreamLink() {
        org.junit.Assert.assertEquals("http://srv:8080/get.php?username=ab&password=c%26d&type=m3u_plus&output=ts",
            StreamUrl.xtream("srv:8080/", "ab", "c&d"))
        org.junit.Assert.assertEquals(null, StreamUrl.xtream("http://srv", "", "x"))
    }

    @Test
    fun zipAndGz() {
        val bos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bos).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("a.m3u")); z.write("#EXTM3U\n#EXTINF:-1,A\nhttp://a/1.m3u8\n".toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("b/b.m3u8")); z.write("#EXTM3U\n#EXTINF:-1,B\nhttp://a/2.m3u8\n".toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("logo.png")); z.write(byteArrayOf(1, 2, 3)); z.closeEntry()
        }
        org.junit.Assert.assertEquals(2, M3uParser.parse(Archive.text(bos.toByteArray())).size)
        val gz = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(gz).use { it.write("#EXTINF:-1,C\nhttp://a/3.m3u8\n".toByteArray()) }
        org.junit.Assert.assertEquals("C", M3uParser.parse(Archive.text(gz.toByteArray()))[0].name)
    }
}
