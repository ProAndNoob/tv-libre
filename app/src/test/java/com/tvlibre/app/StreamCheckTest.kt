package com.tvlibre.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamCheckTest {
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
}
