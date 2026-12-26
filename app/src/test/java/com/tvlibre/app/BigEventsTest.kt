package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BigEventsTest {
    private val h = 3_600_000L
    private val now = 1_000_000_000_000L

    @Test fun beinChannels() {
        assertTrue(BigEvents.isBein(Channel("beIN SPORTS 1 HD", "u1")))
        assertTrue(BigEvents.isBein(Channel("AR: Bein Sport 3", "u2")))
        assertTrue(BigEvents.isBein(Channel("بي ان سبورت 2", "u3")))
        assertFalse(BigEvents.isBein(Channel("Canal+ Sport", "u4")))
        assertFalse(BigEvents.isBein(Channel("beIN Movies 1", "u5")))
    }

    @Test fun eventsNotReplays() {
        assertTrue(BigEvents.isEvent(Prog(now, now + h, "Premier League : Arsenal vs Chelsea")))
        assertTrue(BigEvents.isEvent(Prog(now, now + h, "الدوري الإسباني: ريال مدريد ضد برشلونة")))
        assertTrue(BigEvents.isEvent(Prog(now, now + h, "Athlétisme - Ligue de Diamant Zurich")))
        assertTrue(BigEvents.isEvent(Prog(now, now + h, "Live: NBA Lakers - Celtics")))
        assertFalse(BigEvents.isEvent(Prog(now, now + h, "Replay : Arsenal vs Chelsea")))
        assertFalse(BigEvents.isEvent(Prog(now, now + h, "ملخص مباراة ريال مدريد ضد برشلونة")))
        assertFalse(BigEvents.isEvent(Prog(now, now + h, "beIN Sports News")))
    }

    @Test fun findDedupAndOrder() {
        val a = Channel("beIN SPORTS 1", "a")
        val b = Channel("beIN SPORTS 1 (serveur 2)", "b")
        val c = Channel("beIN SPORTS 3", "c")
        val other = Channel("TF1", "t")
        val progs = mapOf(
            "a" to listOf(Prog(now + 2 * h, now + 4 * h, "Ligue 1 : PSG vs OM"), Prog(now - h, now + h, "Magazine du foot")),
            "b" to listOf(Prog(now + 2 * h, now + 4 * h, "Ligue 1 : PSG vs OM")),
            "c" to listOf(Prog(now - 10 * 60_000, now + h, "Athletics World Championships"), Prog(now + 30 * h, now + 31 * h, "Liga : Real vs Barça")),
            "t" to listOf(Prog(now, now + h, "France vs Brésil")),
        )
        val ev = BigEvents.find(listOf(a, b, c, other), { progs[it.url].orEmpty() }, now, 24)
        assertEquals(listOf("Athletics World Championships", "Ligue 1 : PSG vs OM"), ev.map { it.title })
        assertTrue(ev[0].live(now))
        assertTrue(ev[0].athletics)
    }
}
