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

    /** Mondiva IPTV Pro : 2 box/télés et 1 téléphone par code. */
    @Test fun mondivaTwoTvOnePhone() {
        val lim = Seats.MONDIVA
        val seats = mutableListOf<Seats.Seat>()
        assertEquals(Seats.Verdict.Ok, Seats.canJoin(seats, "tv1", "box", Seats.TV, lim)); seats += Seats.Seat("tv1", "box", 1, 1, Seats.TV)
        assertEquals(Seats.Verdict.Ok, Seats.canJoin(seats, "tv2", "box", Seats.TV, lim)); seats += Seats.Seat("tv2", "box", 2, 2, Seats.TV)
        assertEquals(Seats.Verdict.Full, Seats.canJoin(seats, "tv3", "box", Seats.TV, lim))
        assertEquals(Seats.Verdict.Ok, Seats.canJoin(seats, "ph1", "box", Seats.PHONE, lim)); seats += Seats.Seat("ph1", "box", 3, 3, Seats.PHONE)
        assertEquals(Seats.Verdict.Full, Seats.canJoin(seats, "ph2", "box", Seats.PHONE, lim))
        // Téléphone passé en 4G (autre réseau) : il garde sa place.
        seats[2] = Seats.Seat("ph1", "4g", 3, 10, Seats.PHONE)
        assertTrue(Seats.keeps(seats, "ph1", 20, Seats.PHONE, lim))
        // Une 3e télé arrivée quand même : c'est elle qui perd la place, pas le téléphone.
        seats += Seats.Seat("tv3", "box", 4, 4, Seats.TV)
        assertFalse(Seats.keeps(seats, "tv3", 20, Seats.TV, lim))
        assertTrue(Seats.keeps(seats, "tv1", 20, Seats.TV, lim))
        assertTrue(Seats.keeps(seats, "ph1", 20, Seats.PHONE, lim))
        val p = Seats.parse(listOf("""{"time":5,"event":"message","message":"SEAT1 x n p"}"""))
        assertEquals(Seats.PHONE, p.first().kind)
        assertEquals("2 box/télés et 1 téléphone", lim.text())
    }
}
