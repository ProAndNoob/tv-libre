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
}
