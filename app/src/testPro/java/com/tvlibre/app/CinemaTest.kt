package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rubriques du bas : Cinéma français, Cinéma anglais, Séries, Reportages. */
class CinemaTest {
    @Test fun groupsGoToTheRightShelf() {
        val k = ProCinema.KEYS
        assertEquals(k[0], ProCinema.keyOf("Cinéma français"))
        assertEquals(k[0], ProCinema.keyOf("Films FR"))
        assertEquals(k[1], ProCinema.keyOf("Cinéma anglais"))
        assertEquals(k[1], ProCinema.keyOf("Movies | EN"))
        assertEquals(k[2], ProCinema.keyOf("Séries"))
        assertEquals(k[3], ProCinema.keyOf("Reportages"))
        assertEquals(k[3], ProCinema.keyOf("Documentaires"))
        assertEquals(null, ProCinema.keyOf("Sport"))
    }

    @Test fun parseKeepsOnlyShelvesAndNoAdult() {
        val m = ProCinema.parse(
            """
            #EXTM3U
            #EXTINF:-1 group-title="Cinéma français",Film A
            http://x/a.mp4
            #EXTINF:-1 group-title="Reportages",Doc B
            http://x/b.mp4
            #EXTINF:-1 group-title="Cinéma anglais",XXX adult
            http://x/c.mp4
            #EXTINF:-1 group-title="Sport",Match
            http://x/d.m3u8
            """.trimIndent()
        )
        assertEquals(listOf("Film A"), m[ProCinema.KEYS[0]]!!.map { it.name })
        assertEquals("Reportages", m[ProCinema.KEYS[3]]!!.single().group)
        assertTrue(m[ProCinema.KEYS[1]].isNullOrEmpty())
        assertEquals(2, m.values.sumOf { it.size })
    }

    @Test fun shippedFileParses() {
        val f = listOf(java.io.File("../playlists/films.m3u"), java.io.File("playlists/films.m3u")).first { it.exists() }
        assertTrue(f.readText().startsWith("#EXTM3U"))
        ProCinema.parse(f.readText())
    }
}
