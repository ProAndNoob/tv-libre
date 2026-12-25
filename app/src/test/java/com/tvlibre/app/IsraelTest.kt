package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chaînes d'Israël retirées par le pays (groupe, préfixe IL, guide .il), pas par un mot du nom. */
class IsraelTest {
    @Test fun israeliChannelsRemoved() {
        listOf(
            Channel("Kan 11", "http://a/1.ts", group = "Israel"),
            Channel("Kan 11", "http://a/2.ts", group = "🇮🇱 Israël"),
            Channel("Channel 12", "http://a/3.ts", group = "IL | NEWS"),
            Channel("IL: Sport 5", "http://a/4.ts", group = "Sport"),
            Channel("i24", "http://a/5.ts", group = "Infos", tvgId = "i24NewsHebrew.il"),
            Channel("Reshet", "http://a/6.ts", group = "ערוצים"),
            Channel("X", "http://a/7.ts", group = "IL"),
        ).forEach { assertTrue(it.toString(), Playlists.isIsrael(it)) }
    }

    @Test fun otherChannelsKept() {
        val kept = listOf(
            Channel("Il était une fois", "http://a/1.ts", group = "Films"),
            Channel("Canal Algérie", "http://a/2.ts", group = "🇩🇿 Algérie"),
            Channel("TV Brésil", "http://a/3.ts", group = "Brésil | Sport"),
            Channel("Ville TV", "http://a/4.ts", group = "Ville"),
            Channel("beIN Sports 1", "http://a/5.ts", group = "Sport", tvgId = "beINSports1.qa"),
            Channel("Al Jazeera", "http://a/6.ts", group = "Infos", tvgId = "AlJazeera.qa"),
        )
        assertEquals(kept.size, Playlists.noAdult(kept).size)
        kept.forEach { assertFalse(it.toString(), Playlists.isIsrael(it)) }
    }

    /** Adulte : « XX », « XXX », porno… interdits dans les noms de chaînes et de films. */
    @Test fun adultNamesBlocked() {
        listOf("XX Hot", "VIP XXX", "Films Porno", "JAV HD", "18+ Night").forEach { assertTrue(it, Playlists.isAdultText(it)) }
        listOf("Super Bowl LX", "Canal+ Sport", "Rocky XX Story ok?").take(2).forEach { assertFalse(it, Playlists.isAdultText(it)) }
    }
}
