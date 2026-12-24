package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tous mes serveurs fusionnés : une catégorie par thème, une ligne par chaîne, secours gardés. */
class ServerMergeTest {
    @Test fun serversMergedByCategoryWithoutDuplicates() {
        val a = listOf(
            Channel("TF1 HD", "http://a/1.ts", group = "|FR| GENERAL"),
            Channel("beIN Sports 1", "http://a/2.ts", group = "AR | SPORT"),
            Channel("Film Action", "http://a/movie/u/p/9.mkv", group = "FR | Action"),
        )
        val b = listOf(
            Channel("TF1 FHD", "http://b/1.ts", group = "FR - General", logo = "http://logo"),
            Channel("Canal Algérie", "http://b/3.m3u8", group = "DZ | Nationales"),
        )
        val m = ServerMerge.merge(listOf(a, b))
        assertEquals(4, m.size)
        val tf1 = m.first { it.name == "TF1 HD" }
        assertEquals(listOf("http://a/1.ts", "http://b/1.ts"), StreamUrl.alternatives(tf1.url))
        assertEquals("http://logo", tf1.logo)
        // Algérie d'abord, puis arabe, France ; films à la fin.
        assertEquals(listOf("DZ | Nationales", "AR | SPORT", "FR | GENERAL", ProGroups.MOVIE_PREFIX + "FR | Action"), m.map { it.group })
    }

    @Test fun playableLinks() {
        assertEquals("http://x/mon%20film%20%C3%A9.mp4", StreamUrl.playable("http://x/mon film é.mp4"))
        assertEquals("http://x/a.mp4?t=1", StreamUrl.playable("http://x/a.mp4?t=1"))
        assertEquals("https://drive.usercontent.google.com/download?id=1AbCdEfGhIjKlMn&export=download&confirm=t",
            StreamUrl.playable("https://drive.google.com/file/d/1AbCdEfGhIjKlMn/view?usp=sharing"))
        assertTrue(StreamUrl.playable("https://www.dropbox.com/s/abc/film.mp4?dl=0").endsWith("film.mp4?raw=1"))
        assertTrue(StreamUrl.isVod("http://srv:8080/movie/u/p/123.mkv"))
        assertTrue(!StreamUrl.isVod("http://srv:8080/u/p/123.ts"))
    }
}
