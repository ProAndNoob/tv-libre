package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        assertTrue(Sync.same(m, Sync.merge(phone, tv)))
        assertFalse(Sync.same(m, tv))
    }

    @Test
    fun pairingCodeCarriesBox() {
        val text = Sync.encode(phone.copy(box = "1234567890123456789"))
        val back = Sync.decode(text)!!
        assertEquals("1234567890123456789", back.box)
        assertEquals(2, back.channels.size)
        assertEquals(setOf("f2"), back.favorites)
        // Ancien code (v1.30/31) sans boîte : simple envoi.
        assertNull(Sync.decode(Sync.encode(phone))!!.box)
    }
}
