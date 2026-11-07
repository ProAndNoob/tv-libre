package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Version Play Store : aucune chaîne fournie, seulement la démo de test. */
class PlayVersionTest {
    @Test
    fun onlyDemoPreset() {
        assertEquals(listOf("demo"), Playlists.presets.map { it.id })
        assertEquals("", Playlists.default)
    }

    @Test
    fun demoHasTestVideos() {
        assertEquals(2, M3uParser.parse(Playlists.DEMO_M3U).size)
    }
}
