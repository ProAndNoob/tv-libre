package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class MadePlaylistsTest {
    @Test fun moveLikeDragAndDrop() {
        val l = mutableListOf("a", "b", "c", "d")
        assertTrue(MadePlaylists.move(l, 0, 2))
        assertEquals(listOf("b", "c", "a", "d"), l)
        assertTrue(MadePlaylists.move(l, 3, 0))
        assertEquals(listOf("d", "b", "c", "a"), l)
        assertFalse(MadePlaylists.move(l, 0, -1))
        assertFalse(MadePlaylists.move(l, 3, 4))
    }

    @Test fun m3uRoundTripKeepsOrderAndLocalFiles() {
        val items = listOf(
            Channel("Episode 1", "content://com.android.externalstorage.documents/tree/primary%3AMovies/document/primary%3AMovies%2Fe1.mp4", group = "Movies"),
            Channel("France 24", "https://static.france24.com/live/F24_FR_HI_HLS/live_tv.m3u8", group = "Mes liens"),
        )
        val text = MadePlaylists.toM3u(items)
        assertTrue(text.startsWith("#EXTM3U"))
        assertEquals(items, M3uParser.parse(text))
    }

    @Test fun storeSavesRenamesAndLists() {
        val dir = Files.createTempDirectory("made").toFile()
        val s = MadePlaylists(dir)
        assertEquals("Ma playlist 1", s.freeName("Ma playlist"))
        s.save("Mes_Chaines_Sport", listOf(Channel("A", "https://x/a.m3u8")))
        assertEquals(listOf("Mes_Chaines_Sport"), s.names())
        assertTrue(s.rename("Mes_Chaines_Sport", "Sport"))
        assertEquals(listOf("Sport"), s.names())
        assertEquals("A", s.read("Sport").single().name)
        assertEquals("a_b", MadePlaylists.safe("a/b.m3u"))
    }

    @Test fun folderSortAndMediaDetection() {
        assertEquals(listOf("Ep 2.mp4", "Ep 10.mp4"), listOf("Ep 10.mp4", "Ep 2.mp4").sortedWith(MadePlaylists.natural))
        assertTrue(MadePlaylists.isMedia("film.mkv", null))
        assertTrue(MadePlaylists.isMedia("x", "video/mp4"))
        assertFalse(MadePlaylists.isMedia("notes.txt", "text/plain"))
    }
}
