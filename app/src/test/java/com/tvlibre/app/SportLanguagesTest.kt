package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SportLanguagesTest {
    private fun ch(name: String, group: String = "", id: String = "") = Channel(name, "http://a/${name.hashCode()}${group.hashCode()}.ts", group = group, tvgId = id)

    @Test fun eurosportSeulementFrEtEn() {
        val list = listOf(
            ch("FR| Eurosport 1 HD", "FR| Sport"), ch("DE| Eurosport 1 HD", "DE| Sport"), ch("IT| Eurosport 1", "IT| Sport"),
            ch("UK| Eurosport 1", "UK| Sport"), ch("Eurosport 1 (PL)"), ch("Eurosport 2 DE"), ch("ES| Eurosport 2"),
            ch("DE| Sky Sport Bundesliga"), ch("beIN Sports 1 AR"), ch("beIN Sports 1 FR"), ch("beIN Sports 1 TR"),
            ch("FR| Eurosport 1 HD", "Films"), ch("DE| ZDF", "DE| Allgemein"),
        )
        assertEquals(
            listOf(
                "FR| Eurosport 1 HD", "UK| Eurosport 1", "Eurosport 2 DE", "ES| Eurosport 2",
                "DE| Sky Sport Bundesliga", "beIN Sports 1 AR", "beIN Sports 1 FR", "beIN Sports 1 TR", "FR| Eurosport 1 HD", "DE| ZDF",
            ),
            SportLanguages.trim(list).map { it.name },
        )
    }

    @Test fun alkassEtNomsArabesJamaisCaches() {
        val list = listOf(
            ch("Al Kass One HD"), ch("EN| Alkass One"), ch("AR| Al Kass Two"), ch("Al Jazeera Sport", "Sport"), ch("EN| Al Jazeera Sport"),
            ch("Equipe de France Sport"), ch("FR| Equipe de France Sport"), ch("beIN Sports 2 IT"), ch("beIN Sports 2 EN"),
        )
        assertEquals(list.map { it.name }, SportLanguages.trim(list).map { it.name })
    }
}
