package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Un code = 5 appareils au plus, du même réseau Internet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeatsTest {
    private fun msg(t: Long, dev: String, net: String) =
        """{"id":"x$t","time":$t,"event":"message","topic":"t","message":"SEAT1 $dev $net"}"""

    @Test fun parseKeepsLatestNetworkAndFirstTime() {
        val s = Seats.parse(listOf(
            msg(100, "a", "n1"), """{"event":"open"}""", "pas du json", msg(200, "b", "n1"),
            msg(300, "a", "n2"), """{"time":400,"event":"message","message":"autre chose"}""",
        ))
        assertEquals(2, s.size)
        val a = s.first { it.device == "a" }
        assertEquals("n2", a.net); assertEquals(100, a.first); assertEquals(300, a.last)
    }

    @Test fun fiveDevicesSameNetwork() {
        val seats = mutableListOf<Seats.Seat>()
        for (i in 1..5) {
            assertEquals(Seats.Verdict.Ok, Seats.canJoin(seats, "d$i", "box"))
            seats += Seats.Seat("d$i", "box", i.toLong(), i.toLong())
        }
        assertEquals(Seats.Verdict.Full, Seats.canJoin(seats, "d6", "box"))
        // Un appareil déjà compté peut toujours se réactiver.
        assertEquals(Seats.Verdict.Ok, Seats.canJoin(seats, "d3", "box"))
    }

    @Test fun otherNetworkRefused() {
        val seats = listOf(Seats.Seat("d1", "box", 1, 1))
        assertEquals(Seats.Verdict.OtherNetwork, Seats.canJoin(seats, "d2", "voisin"))
        assertEquals(Seats.Verdict.Ok, Seats.canJoin(emptyList(), "d2", "voisin"))
    }

    @Test fun sixthDeviceLosesActivation() {
        val seats = (1..6).map { Seats.Seat("d$it", "box", it.toLong(), 1000) }
        assertTrue(Seats.keeps(seats, "d1", 2000))
        assertTrue(Seats.keeps(seats, "d5", 2000))
        assertFalse(Seats.keeps(seats, "d6", 2000))
        // Appareil activé avant cette version, pas encore compté : 5 autres déjà là → retiré.
        assertFalse(Seats.keeps(seats.take(5), "ancien", 2000))
        assertTrue(Seats.keeps(seats.take(4), "ancien", 2000))
    }

    @Test fun topicHidesCode() {
        val h = SabegCodes.HASHES.first()
        assertTrue(Seats.topic(h).startsWith("sabeg-act-"))
        assertFalse(Seats.topic(h).contains(h))
        assertEquals(Seats.netId(h, "1.2.3.4"), Seats.netId(h, " 1.2.3.4 "))
    }
}
