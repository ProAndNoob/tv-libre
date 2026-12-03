package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MergeTest {
    @Test
    fun sameChannelMergedBestFirst() {
        val list = listOf(
            Channel(name = "TF1 SD", url = "http://a/sd.m3u8"),
            Channel(name = "France 2", url = "http://a/f2.m3u8"),
            Channel(name = "TF1 FHD (backup)", url = "http://b/fhd.m3u8"),
            Channel(name = "France 3", url = "http://a/f3.m3u8"),
        )
        val m = Playlists.mergeDuplicates(list)
        assertEquals(3, m.size)
        assertEquals("http://b/fhd.m3u8 || http://a/sd.m3u8", m[0].url)
        assertNotEquals(Playlists.variantKey("France 2"), Playlists.variantKey("France 3"))
    }
}
