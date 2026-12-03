package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageDupTest {
    private fun ch(name: String, lang: String = "") = Channel(name = name, url = "u/$name", lang = lang)

    @Test fun baseNames() {
        assertEquals("euronews", Playlists.baseName("Euronews English (720p)"))
        assertEquals(Playlists.baseName("France 24 Arabic"), Playlists.baseName("France 24 (1080p)"))
        assertFalse(Playlists.baseName("France 2") == Playlists.baseName("France 3"))
    }

    @Test fun keepsFrenchVersion() {
        val list = listOf(
            ch("Euronews English", "EN"), ch("Euronews Français", "FR"), ch("Euronews Arabic", "AR"),
            ch("France 24 English", "EN"), ch("France 24", "FR"),
            ch("Red Bull TV Deutsch"), ch("Red Bull TV"), ch("Canal Algérie"),
        )
        val names = Playlists.oneLanguageEach(list).map { it.name }
        assertEquals(listOf("Euronews Français", "France 24", "Red Bull TV", "Canal Algérie"), names)
    }

    @Test fun paidChannels() {
        assertTrue(Playlists.isPaid(ch("Eurosport 1 France")))
        assertTrue(Playlists.isPaid(ch("beIN Sports 1")))
        assertFalse(Playlists.isPaid(ch("beIN SPORTS XTRA")))
        assertFalse(Playlists.isPaid(ch("TRT Spor")))
    }
}

class HdVersionsTest {
    @Test fun addsHdForTntAlgeriaAndSport() {
        val list = listOf(
            Channel(name = "Canal Algérie", url = "a", group = "Algérie"),
            Channel(name = "France 2 (480p)", url = "b", group = "TNT France"),
            Channel(name = "France 2 (1080p)", url = "c", group = "TNT France"),
            Channel(name = "Oman Sports", url = "d", group = "Sport (gratuit)"),
            Channel(name = "Arte", url = "e", group = "Divers"),
        )
        val names = Playlists.withHdVersions(list).map { it.name }
        org.junit.Assert.assertEquals(
            listOf("Canal Algérie", "Canal Algérie HD", "France 2 (480p)", "France 2 (1080p)", "Oman Sports", "Oman Sports HD", "Arte"),
            names,
        )
    }
}

class TsStreamTest {
    @Test fun tsToHls() {
        org.junit.Assert.assertEquals("http://a.b/live/u/p/12.m3u8", StreamUrl.tsToHls("http://a.b/live/u/p/12.ts"))
        org.junit.Assert.assertEquals("http://a.b/x.m3u8?t=1|Referer=r", StreamUrl.tsToHls("http://a.b/x.ts?t=1|Referer=r"))
        org.junit.Assert.assertTrue(StreamUrl.isTs("http://a.b/x.TS?t=1"))
        org.junit.Assert.assertFalse(StreamUrl.isTs("http://a.b/x.m3u8"))
    }
}

class CountryTest {
    private fun ch(name: String, id: String) = Channel(name = name, url = "u", tvgId = id)

    @Test fun keepsInterestingCountries() {
        assertTrue(Playlists.interestingCountry(ch("Ennahar", "EnnaharTV.dz")))
        assertTrue(Playlists.interestingCountry(ch("Pluto TV Polar", "PlutoTVPolar.de@SD")))
        assertTrue(Playlists.interestingCountry(ch("Canal Algérie", "")))
        assertFalse(Playlists.interestingCountry(ch("NDTV 24x7", "NDTV24x7.in")))
        assertFalse(Playlists.interestingCountry(ch("TyC Sports", "TyCSports.ar")))
        assertTrue(Playlists.interestingCountry(ch("Futbol Peruano", "FutbolPeruano.pe")))
    }
}

class MyLanguagesTest {
    @Test fun hidesOtherLanguagesButFootball() {
        val list = listOf(
            Channel(name = "France 2", url = "a", group = "TNT France", lang = "FR"),
            Channel(name = "Polsat Sport", url = "b", group = "Sport"),
            Channel(name = "Futbol Peruano", url = "c", group = "Sport"),
            Channel(name = "Ennahar TV", url = "d", group = "Algérie"),
        )
        assertEquals(listOf("France 2", "Futbol Peruano", "Ennahar TV"), Playlists.onlyMyLanguages(list).map { it.name })
        val noLang = list.map { it.copy(lang = "") }
        assertEquals(4, Playlists.onlyMyLanguages(noLang).size)
    }
}
