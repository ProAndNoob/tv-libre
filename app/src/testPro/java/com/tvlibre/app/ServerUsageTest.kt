package com.tvlibre.app

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerUsageTest {
    private val d = ServerUsage.DAY

    @Test
    fun suggestsOnlyOldAndUnused() {
        val u = ServerUsage(ApplicationProvider.getApplicationContext())
        val t0 = 1_000_000_000_000L
        u.seen(listOf("vieux", "regarde", "peu", "integrees", "liens"), t0)
        // Récent : jamais proposé.
        assertTrue(u.low(listOf("vieux", "regarde", "peu"), t0 + 5 * d).isEmpty())
        val now = t0 + 40 * d
        u.seen(listOf("nouveau"), now - 3 * d)
        repeat(5) { u.played("regarde", now - it * d) }
        repeat(2) { u.played("peu", now - it * 2 * d) }
        u.played("vieux", now - 35 * d) // hors des 30 jours
        assertEquals(listOf("vieux", "peu"), u.low(listOf("vieux", "regarde", "peu", "nouveau", "integrees", "liens"), now))
        assertEquals("pas regardé depuis 35 jours", u.label("vieux", now))
        // Gardé : plus proposé pendant 2 mois, puis à nouveau.
        u.keep(listOf("vieux"), now)
        assertEquals(listOf("peu"), u.low(listOf("vieux", "peu"), now))
        assertEquals(listOf("vieux"), u.low(listOf("vieux"), now + 61 * d))
        // Zapping : une seule fois toutes les 10 minutes.
        u.played("z", now); u.played("z", now + 60_000L)
        assertEquals(1, u.stamps("z").size)
        assertTrue(u.mayAsk(now)); u.askedAt = now
        assertTrue(!u.mayAsk(now + 2 * d)); assertTrue(u.mayAsk(now + 8 * d))
    }
}
