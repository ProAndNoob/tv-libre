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
}
