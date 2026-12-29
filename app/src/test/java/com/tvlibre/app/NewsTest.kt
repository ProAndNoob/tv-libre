package com.tvlibre.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewsTest {
    private fun ch(name: String, group: String = "", id: String = "") = Channel(name, "http://a/${name.hashCode()}.m3u8", group = group, tvgId = id)

    @Test fun infoCachee() {
        listOf(
            ch("France 24", "", "France24.fr"), ch("BFM TV", "TNT France"), ch("franceinfo"), ch("Al Jazeera", "", "AlJazeera.qa"),
            ch("Sky News Arabia"), ch("Euronews French"), ch("CNN International"), ch("Anything", "News", "x.uk"), ch("قناة", "أخبار"),
        ).forEach { assertTrue(it.toString(), News.isHidden(it)) }
    }

    @Test fun autresGardees() {
        listOf(
            ch("France 2", "TNT France"), ch("TF1"), ch("M6"), ch("beIN Sports News", "Sport"), ch("Sky Sports News"),
            ch("MBC 1"), ch("Echorouk TV", "Algérie"), ch("Ennahar TV", "Algérie", "EnnaharTV.dz"),
            ch("Al Jazeera Documentary", "Documentaires"), ch("Arte"), ch("TV5 Monde"),
        ).forEach { assertFalse(it.toString(), News.isHidden(it)) }
        assertTrue(Playlists.trimProvided(listOf(ch("Pluto TV Films", "Movies"), Channel("X", "https://service-stitcher.clusters.pluto.tv/v1/x.m3u8"))).isEmpty())
        assertFalse(Playlists.isAdult(ch("France 24"))) // listes de l'utilisateur : jamais touchées
    }
}
