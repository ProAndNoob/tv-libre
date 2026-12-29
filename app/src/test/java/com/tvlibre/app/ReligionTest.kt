package com.tvlibre.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Seules les chaînes religieuses de l'islam restent ; les chaînes générales ne sont jamais touchées. */
class ReligionTest {
    private fun ch(name: String, group: String = "", id: String = "") = Channel(name, "http://a/${name.hashCode()}.m3u8", group = group, tvgId = id)

    @Test fun chainesIslamiquesGardees() {
        listOf(
            ch("Saudi Quran (1080p)", "Religious", "SaudiQuran.sa"),
            ch("Coran (TV5)", "Algérie", "TV5.dz"),
            ch("Iqraa Arabic", "Religious", "Iqraa.sa"),
            ch("Al Resalah", "Religious", "AlResalah.sa"),
            ch("Zitouna TV", "Religious", "ZitounaTV.tn"),
            ch("Islam Channel", "Religious", "IslamChannel.uk"),
            ch("Peace TV English", "Religious", "PeaceTV.ae"),
            ch("Huda TV", "🕌 Religion"),
            ch("قناة القرآن الكريم", "دينية"),
        ).forEach { assertFalse(it.toString(), Religion.isOtherFaith(it)) }
    }

    @Test fun autresReligionsCachees() {
        listOf(
            ch("KTO", "Religious", "KTO.fr"),
            ch("Noursat", "Religious", "Noursat.lb"),
            ch("Nour Mariam", "Religious", "NourMariam.lb"),
            ch("Aghapy TV", "Religious", "AghapyTV.eg"),
            ch("Daystar TV", "Religious", "Daystar.us"),
            ch("EWTN"),
            ch("Hope Channel Francais"),
            ch("Torah TV Network"),
            ch("Alkarma TV Middle East"),
            ch("Sat 7 Arabic"),
            ch("Al Hayat TV", "Religious", "AlHayatTV.us"),
            ch("Some channel", "Religious", "Some.fr"),
        ).forEach { assertTrue(it.toString(), Religion.isOtherFaith(it)) }
        assertTrue(Playlists.trimProvided(listOf(ch("KTO", "Religious", "KTO.fr"))).isEmpty())
        assertFalse(Playlists.isAdult(ch("KTO", "Religious", "KTO.fr"))) // listes de l'utilisateur : jamais touchées
    }

    @Test fun chainesGeneralesJamaisTouchees() {
        listOf(
            ch("El Hayat TV", "Algérie", "ElHayatTV.dz"),
            ch("Echorouk TV"), ch("France 2"), ch("TF1"), ch("Al Jazeera"), ch("beIN Sports 1"),
            ch("Christmas Movies", "Movies"), ch("Corpus Christi News"), ch("Kto est kto"),
            ch("La Passion du Christ", "Films"),
            Channel("Jesus", "http://a/movie/u/p/1.mp4", group = "Films"),
        ).forEach { assertFalse(it.toString(), Religion.isOtherFaith(it)) }
    }
}
