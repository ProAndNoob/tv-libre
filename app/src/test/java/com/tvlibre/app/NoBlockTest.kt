package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mes chaînes et mes serveurs ne sont jamais retirés, sauf l'adulte. */
class NoBlockTest {
    private val mine = listOf(
        "beIN Sports 1 HD", "beIN SPORTS MAX 4", "Alkass One", "Al Kass Two", "Sky Sports Main Event", "Sky Sports F1",
        "Abu Dhabi Sports 1", "AD Sports Premium", "Sharjah Sports", "OSN Movies Premiere", "OSN Yahala", "SSC 1", "Eurosport 1",
        "Ushuaïa TV", "Discovery Channel", "BBC Earth", "National Geographic",
    ).mapIndexed { i, n -> Channel(n, "http://srv$i.example:8080/live/xxxuser/sex2024/${1000 + i}.ts", group = "Sport") }

    @Test
    fun mySportAndMovieChannelsAreKept() {
        assertEquals(mine.size, Playlists.noAdult(mine).size)
        assertEquals(mine.size, Playlists.mergeDuplicates(Playlists.noAdult(mine)).size)
        assertEquals(mine.size, Playlists.sportByFamily(mine).size)
    }

    @Test
    fun passwordsNeverHideAServer() {
        assertFalse(Playlists.isAdultUrl("http://srv.example:8080/get.php?username=xxxali&password=sexy99&type=m3u_plus"))
        assertFalse(Playlists.isAdultUrl("http://srv.example:8080/live/adultuser/xxx123/55.ts"))
        assertTrue(Playlists.isAdultUrl("http://xxx-tv.example/live.m3u8"))
        assertTrue(Playlists.isAdultUrl("http://srv.example/lists/adult.m3u"))
    }
}
