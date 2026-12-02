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
