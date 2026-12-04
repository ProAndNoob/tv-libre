package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MergeTest {
    @Test
    fun subtitlesForTalkSportNotFootball() {
        assertTrue(Playlists.wantsSubtitles("Racer Select"))
        assertTrue(Playlists.wantsSubtitles("Tennis Channel International"))
        assertFalse(Playlists.wantsSubtitles("CBS Sports Golazo"))
        assertFalse(Playlists.wantsSubtitles("TF1"))
        assertTrue(Playlists.isMovieChannel("Hollywood Movies HD"))
        assertTrue(Playlists.isMovieChannel("MBC Max أفلام"))
        assertFalse(Playlists.isMovieChannel("France 24"))
    }

    @Test
    fun adultAlwaysBanned() {
        listOf("XXX Gold", "Films X 24/7", "Sexe TV", "قناة سكس", "Hot Club", "Erotica", "Dorcel TV").forEach {
            assertTrue(it, Playlists.isAdult(Channel(it, "https://a.example.com/x.m3u8")))
        }
        assertTrue(Playlists.isAdult(Channel("Chaine", "https://cdn.example.com/porn/live.m3u8")))
        assertTrue(Playlists.isAdultText("Ce soir : film X"))
        listOf("Canal Algerie", "Essex Radio", "Sport · Football", "الشروق", "Echourouk", "شعرية").forEach {
            assertFalse(it, Playlists.isAdult(Channel(it, "https://a.example.com/live.m3u8")))
        }
    }

    @Test
    fun addedChannelClassifiedAutomatically() {
        val a = Playlists.autoClassify("Canal Algerie", "http://x.example.dz/live.m3u8", "Mes liens")
        assertEquals("dz", Countries.of(a))
        val b = Playlists.autoClassify("Bein Xtra Bein", "https://bein-xtra-bein.amagi.tv/playlist.m3u8", "Mes liens")
        assertEquals("Sport · Multisport", b.group)
        assertEquals("Info", Playlists.autoClassify("Euronews", "https://e.example.com/a.m3u8", "Mes liens").group)
        assertEquals("Mes liens", Playlists.autoClassify("Ma chaine", "https://e.example.com/a.m3u8", "Mes liens").group)
    }

    @Test
    fun sportGroupedByFamily() {
        val g = Playlists.SPORT_GROUP
        val list = listOf(Channel("TF1", "u0", group = "TNT"), Channel("Fight Network", "u1", group = g),
            Channel("CBS Sports Golazo", "u2", group = g), Channel("KTV Sport", "u3", group = g), Channel("beIN SPORTS XTRA", "u4", group = g))
        val out = Playlists.sportByFamily(list)
        assertEquals(5, out.size)
        assertEquals("TNT", out[0].group)
        assertEquals(listOf("Sport · Football", "Sport · Chaînes arabes", "Sport · Combat", "Sport · Multisport"), out.drop(1).map { it.group })
        // Liste importée : une chaîne de sport hors catégorie sport est aussi classée.
        assertEquals("Sport · Tennis", Playlists.sportByFamily(listOf(Channel("Tennis Sports HD", "x", group = "Divers")))[0].group)
    }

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
