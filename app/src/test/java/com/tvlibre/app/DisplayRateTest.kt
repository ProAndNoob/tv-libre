package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayRateTest {
    private val m60 = DisplayRate.Mode(1, 1920, 1080, 60f)
    private val m50 = DisplayRate.Mode(2, 1920, 1080, 50f)
    private val m24 = DisplayRate.Mode(3, 1920, 1080, 24f)
    private val m4k50 = DisplayRate.Mode(4, 3840, 2160, 50f)
    private val modes = listOf(m60, m50, m24, m4k50)

    @Test fun fpsFromFrameTimes() {
        assertEquals(25f, DisplayRate.fps(List(60) { 40_000L })!!, 0.01f)
        assertEquals(50f, DisplayRate.fps(List(59) { 20_000L } + 400_000L)!!, 0.01f)
        assertNull(DisplayRate.fps(List(5) { 40_000L }))
    }

    @Test fun frenchChannelOn60HzBoxGoesTo50Hz() {
        assertEquals(m50, DisplayRate.choose(modes, m60, 25f))
        assertEquals(m50, DisplayRate.choose(modes, m60, 50f))
    }

    @Test fun nothingChangesWhenScreenAlreadyFits() {
        assertNull(DisplayRate.choose(modes, m60, 30f))
        assertNull(DisplayRate.choose(modes, m60, 59.94f))
        assertNull(DisplayRate.choose(modes, m50, 25f))
    }

    @Test fun sameDefinitionOnly() {
        assertNull(DisplayRate.choose(listOf(m60, m4k50), m60, 25f))
    }

    @Test fun filmsAt24() {
        assertEquals(m24, DisplayRate.choose(modes, m60, 23.976f))
    }
}
