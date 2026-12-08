package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistNamesTest {
    private fun i(u: String) = PlaylistNames.info(u)

    @Test fun pasDeNomDeServeur() {
        assertEquals(PlaylistNames.Info(PlaylistNames.SPORT, "Sport 5"), i("https://x.iptvmate.net/Sport_5.iptvmate.net.m3u8"))
        assertEquals(PlaylistNames.Info(PlaylistNames.SPORT, "Sport"), i("https://raw.githubusercontent.com/a/b/main/sport.m3u8"))
        assertEquals(PlaylistNames.Info(PlaylistNames.SPORT, "Tvzspor"), i("https://tvradiozap.eu/tvzspor.m3u"))
        assertEquals(PlaylistNames.Info(PlaylistNames.COUNTRIES, Countries.name("fr")), i("https://raw.githubusercontent.com/a/b/main/playlist_france.m3u8"))
    }

    @Test fun listesIptvOrg() {
        assertEquals(PlaylistNames.Info(PlaylistNames.DOCS, "Documentaires"), i("https://iptv-org.github.io/iptv/categories/documentary.m3u"))
        assertEquals(PlaylistNames.Info(PlaylistNames.DOCS, "Science"), i("https://iptv-org.github.io/iptv/categories/science.m3u"))
        assertEquals(PlaylistNames.Info(PlaylistNames.OTHER, "Chaînes publiques"), i("https://iptv-org.github.io/iptv/categories/public.m3u"))
        assertEquals(PlaylistNames.Info(PlaylistNames.COUNTRIES, Countries.name("dz")), i("https://iptv-org.github.io/iptv/countries/dz.m3u"))
        assertEquals(PlaylistNames.LANGS, i("https://iptv-org.github.io/iptv/languages/ara.m3u").family)
    }

    @Test fun abonnement() {
        assertEquals(PlaylistNames.Info(PlaylistNames.SUBS, "Abonnement ali"), i("http://serveur.net:8080/get.php?username=ali&password=x&type=m3u_plus"))
    }

    @Test fun rangement() {
        val g = PlaylistNames.grouped(listOf(
            "https://a/Sport_1.iptvmate.net.m3u8", "https://iptv-org.github.io/iptv/countries/fr.m3u",
            "https://b/sport.m3u8", "https://c/sport.m3u8",
        ))
        assertEquals(listOf(PlaylistNames.COUNTRIES, PlaylistNames.SPORT), g.map { it.first })
        assertEquals(listOf("Sport 1", "Sport", "Sport (2)"), g[1].second.map { it.first })
    }
}
