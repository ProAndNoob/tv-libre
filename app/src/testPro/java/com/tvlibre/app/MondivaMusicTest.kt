package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MondivaMusicTest {
    private fun rms(s: ShortArray, from: Float, to: Float): Double {
        val a = (from * MondivaMusic.RATE).toInt(); val b = (to * MondivaMusic.RATE).toInt()
        var sum = 0.0
        for (i in a until b) sum += s[i].toDouble() * s[i]
        return Math.sqrt(sum / (b - a))
    }

    @Test fun musiqueDeVingtSecondesSansSaturation() {
        val s = MondivaMusic.render()
        assertEquals(20 * MondivaMusic.RATE, s.size)
        assertTrue(s.all { it > Short.MIN_VALUE && it < Short.MAX_VALUE })
        assertTrue("musique audible au début", rms(s, 0.5f, 3f) > 2000)
        assertTrue("clameur plus forte que l'attente avant le but", rms(s, 12.3f, 13.5f) > rms(s, 8f, 9f))
        assertTrue("fondu final", rms(s, 19.95f, 20f) < 300)
    }

    @Test fun lesDrapeauxNeContiennentPasIsrael() {
        assertTrue(Flags.ALL.size >= 32)
        assertTrue(Flags.ALL.none { it.name.contains("Isra", ignoreCase = true) })
    }
}
