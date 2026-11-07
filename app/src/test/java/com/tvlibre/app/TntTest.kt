package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Test

class TntTest {
    private fun ch(name: String, id: String = "") = Channel(name = name, url = "http://x/$name", tvgId = id)

    @Test
    fun sdModeKeepsLowestVersion() {
        Quality.mode = Quality.Mode.SD
        try {
            val out = Quality.bestPerChannel(listOf(ch("France 2 (1080p)", "France2.fr"), ch("France 2 (480p)", "France2.fr"), ch("TF1 (1080p)", "TF1.fr")))
            assertEquals(listOf("France 2 (480p)", "TF1 (1080p)"), out.map { it.name })
        } finally {
            Quality.mode = Quality.Mode.HD
        }
    }

    @Test
    fun keepsTntInOrderWithBestQuality() {
        Quality.mode = Quality.Mode.HD
        val all = listOf(
            ch("Arte (720p)", "Arte.fr@SD"),
            ch("France 2 (480p) [Geo-blocked]", "France2.fr"),
            ch("France 2 (1080p) [Geo-blocked]", "France2.fr"),
            ch("TF1 (1080p)", "TF1.fr"),
            ch("Franceinfo (1080p)", "franceinfo.fr"),
            ch("France 3 Alpes (720p)", "France3Alpes.fr"),
            ch("L'Équipe (1080p)", "LEquipe.fr"),
            ch("Some Random Channel (1080p)"),
        )
        val tnt = Tnt.select(all)
        assertEquals(
            listOf("TF1 (1080p)", "France 2 (1080p) [Geo-blocked]", "France 3 Alpes (720p)", "Arte (720p)", "Franceinfo (1080p)", "L'Équipe (1080p)"),
            tnt.map { it.name },
        )
        assertEquals("TNT", tnt.first().group)
    }

    @Test
    fun qualityHeight() {
        assertEquals(1080, Quality.height("M6 (1080p)"))
        assertEquals(720, Quality.height("BFM TV HD"))
        assertEquals(0, Quality.height("LCP"))
    }
}
