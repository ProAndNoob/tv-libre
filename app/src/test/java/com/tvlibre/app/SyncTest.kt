package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class SyncTest {
    private val tv = Sync.Bundle(listOf(Channel("TV1", "https://a.example.com/1.m3u8")), listOf("https://l.example.com/a.m3u"), setOf("f1"))
    private val phone = Sync.Bundle(listOf(Channel("TV1", "https://a.example.com/1.m3u8"), Channel("TV2", "https://a.example.com/2.m3u8")), listOf("https://l.example.com/b.m3u"), setOf("f2"))

    @Test
    fun mergeKeepsEverythingFromBothSides() {
        val m = Sync.merge(tv, phone)
        assertEquals(listOf("TV1", "TV2"), m.channels.map { it.name })
        assertEquals(2, m.playlists.size)
        assertEquals(setOf("f1", "f2"), m.favorites)
        assertTrue(Sync.covers(m, tv))
        assertTrue(Sync.covers(m, phone))
        assertFalse(Sync.covers(tv, phone))
    }

    @Test
    fun bigListSurvivesSplitIntoMessages() {
        val many = Sync.Bundle((1..800).map { Channel("Chaîne $it الجزائر", "https://cdn$it.example.com/live/$it/index.m3u8", group = "Mes liens") }, listOf("https://l.example.com/a.m3u"), setOf("x"))
        val parts = Sync.toParts(Sync.encode(many))
        assertTrue(parts.all { it.length < 4000 && '\n' !in it })
        // Messages d'un autre lot et morceau perdu : ignorés.
        val other = Sync.toParts(Sync.encode(tv))
        val texts = Sync.fromParts(other + parts.reversed() + listOf("bruit"))
        val back = texts.mapNotNull(Sync::decode).fold(Sync.EMPTY) { a, b -> Sync.merge(a, b) }
        assertEquals(801, back.channels.size)
        assertTrue(Sync.fromParts(parts.drop(1)).isEmpty() || parts.size == 1)
    }

    @Test
    fun madePlaylistsTravelToTheOtherDevice() {
        val made = mapOf(
            "beIN et Alkass" to listOf(Channel("beIN Sports 1", "http://x.example/b1.ts", group = "Sport"), Channel("Alkass One", "http://x.example/a1.ts", group = "Sport")),
            "Films" to listOf(Channel("OSN Movies", "http://y.example/osn.m3u8", group = "Cinéma")),
        )
        val phoneMade = phone.copy(made = made)
        val back = Sync.fromParts(Sync.toParts(Sync.encode(phoneMade))).mapNotNull(Sync::decode).single()
        assertEquals(phone.channels.map { it.url }, back.channels.map { it.url })
        assertEquals(made.keys, back.made.keys)
        assertEquals(listOf("beIN Sports 1", "Alkass One"), back.made["beIN et Alkass"]!!.map { it.name })
        assertFalse(Sync.covers(tv, phoneMade))
        assertTrue(Sync.covers(Sync.merge(tv, phoneMade), phoneMade))
    }

    @Test
    fun base64RoundTrip() {
        for (n in 0..10) {
            val d = ByteArray(n) { (it * 37 + 200).toByte() }
            assertTrue(d.contentEquals(Sync.B64.decode(Sync.B64.encode(d))))
        }
        assertEquals("aGVsbG8=", Sync.B64.encode("hello".toByteArray()))
    }

    @Test
    fun pairCodeIsSixDigits() {
        repeat(50) { assertTrue(Regex("""^\d{6}$""").matches(Sync.newPairCode())) }
        assertTrue(Sync.isTopic(Sync.newTopic()))
        assertFalse(Sync.isTopic("hello"))
    }

    /** Vrai test réseau (ntfy.sh), lancé seulement avec SYNC_NET=1. */
    @Test
    fun realTwoDevicesThroughNtfy() {
        assumeTrue(System.getenv("SYNC_NET") == "1")
        // Téléphone : affiche le code.
        val topic = Sync.newTopic()
        val code = Sync.newPairCode()
        Sync.publishPair(code, topic)
        Sync.publish(topic, phone)
        Thread.sleep(3000)
        // Box : tape le code.
        assertEquals(topic, Sync.readPair(code))
        assertNull(Sync.readPair("000001"))
        val gotOnBox = Sync.read(topic)
        assertEquals(setOf("TV1", "TV2"), gotOnBox.channels.map { it.name }.toSet())
        // Box ajoute une chaîne : le téléphone la reçoit.
        val boxNow = Sync.merge(tv.copy(channels = tv.channels + Channel("Box3", "https://a.example.com/3.m3u8")), gotOnBox)
        Sync.publish(topic, boxNow)
        Thread.sleep(3000)
        val gotOnPhone = Sync.read(topic)
        assertTrue(gotOnPhone.channels.any { it.name == "Box3" })
        assertEquals(setOf("f1", "f2"), gotOnPhone.favorites)
        println("SYNC_NET OK: ${gotOnPhone.channels.size} chaînes, topic $topic")
    }
}
