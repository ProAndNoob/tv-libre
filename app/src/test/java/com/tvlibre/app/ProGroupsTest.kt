package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rangement des chaînes de M'toussa TV : groupes fusionnés, ordre fixe, films à part. */
class ProGroupsTest {
    @Test fun sameGroupWrittenDifferentlyIsMerged() {
        val keys = listOf("|FR| SPORT", "FR - Sport", "fr: sport", " FR | Sport ").map { ProGroups.key(it) }.toSet()
        assertEquals(1, keys.size)
        assertEquals("FR | SPORT", ProGroups.clean("|FR| SPORT"))
        assertEquals("ALGERIE", ProGroups.clean("★ ALGERIE ★"))
        assertEquals("Canal+", ProGroups.clean("Canal+"))
        assertEquals("Autres", ProGroups.clean("  "))
    }

    @Test fun groupsAlwaysInTheSameOrder() {
        val names = listOf("UK | News", "FR | CINEMA", "Kids", "AR | BEIN SPORTS", "FR | INFO", "DZ | Nationales", "TN | Tunisie", "Sports", "FR | TNT")
        val expected = listOf("DZ | Nationales", "TN | Tunisie", "AR | BEIN SPORTS", "FR | TNT", "FR | INFO", "FR | CINEMA", "Sports", "UK | News", "Kids")
        assertEquals(expected, names.sortedWith(ProGroups.groupOrder))
        assertEquals(expected, names.reversed().sortedWith(ProGroups.groupOrder))
    }

    @Test fun channelsSortedNaturally() {
        val sorted = listOf("beIN Sports 10", "beIN Sports 2", "BeIN sports 1 HD").sortedWith(ProGroups.natural)
        assertEquals(listOf("BeIN sports 1 HD", "beIN Sports 2", "beIN Sports 10"), sorted)
    }

    @Test fun moviesAndSeriesAreApart() {
        assertEquals(ProGroups.Kind.MOVIE, ProGroups.kind(Channel("F", "http://s:8080/movie/u/p/1.mkv")))
        assertEquals(ProGroups.Kind.SERIES, ProGroups.kind(Channel("S", "http://s:8080/series/u/p/1.mp4")))
        assertEquals(ProGroups.Kind.LIVE, ProGroups.kind(Channel("L", "http://s:8080/live/u/p/1.ts")))
        assertTrue(ProGroups.kind(Channel("L", "http://s:8080/u/p/1")) == ProGroups.Kind.LIVE)
    }

    @Test fun bigCacheReadLineByLine() {
        val list = (1..2000).map { Channel("C$it", "http://x/$it.ts", group = "G${it % 7}") }
        val sb = StringBuilder()
        M3uParser.writeTo(sb, list)
        assertEquals(list.map { it.url }, M3uParser.parseLines(sb.toString().lineSequence()).map { it.url })
    }
}

class ProSearchTest {
    @Test fun findsWithoutAccentsCaseOrSpaces() {
        val f = ProGroups.fold("beIN SPORTS 1 HD | AR | BEIN SPORTS")
        assertTrue(ProGroups.Query("bein 1").matches(f))
        assertTrue(ProGroups.Query("BeIN1").matches(f))
        assertTrue(ProGroups.Query("sports").matches(f))
        assertTrue(!ProGroups.Query("mbc").matches(f))
        assertTrue(ProGroups.Query("algerie").matches(ProGroups.fold("Canal Algérie | DZ | Nationales")))
        assertTrue(ProGroups.Query("canal+").matches(ProGroups.fold("Canal+ Sport | FR")))
    }
}
