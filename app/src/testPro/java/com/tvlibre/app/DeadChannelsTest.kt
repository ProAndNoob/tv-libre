package com.tvlibre.app

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeadChannelsTest {
    @Test
    fun deadHiddenThenBack() {
        DeadChannels.reset()
        val now = 1_000_000_000L
        assertTrue(DeadChannels.due("http://a.example/1.m3u8", now))
        assertFalse(DeadChannels.due("rtmp://a.example/live", now)) // jamais jugée
        assertFalse(DeadChannels.due("file:///sdcard/x.ts", now))
        val r = linkedMapOf("http://a.example/1.m3u8" to true, "http://a.example/2.m3u8" to false)
        assertEquals(1, DeadChannels.record(r, now))
        assertTrue(DeadChannels.isDead("http://a.example/2.m3u8"))
        assertFalse(DeadChannels.isDead("http://a.example/1.m3u8"))
        // Morte : réessayée après 8 h ; vivante : après 3 jours.
        assertFalse(DeadChannels.due("http://a.example/2.m3u8", now + 3_600_000L))
        assertTrue(DeadChannels.due("http://a.example/2.m3u8", now + DeadChannels.DEAD_AGAIN + 1))
        assertFalse(DeadChannels.due("http://a.example/1.m3u8", now + DeadChannels.DEAD_AGAIN + 1))
        // Elle remarche : remise.
        assertEquals(1, DeadChannels.record(mapOf("http://a.example/2.m3u8" to true), now + DeadChannels.DEAD_AGAIN + 1))
        assertFalse(DeadChannels.isDead("http://a.example/2.m3u8"))
    }

    @Test
    fun wholeServerDownHidesNothing() {
        DeadChannels.reset()
        val r = (1..10).associate { "http://srv.example:8080/live/u/p/$it.ts" to false }
        assertEquals(0, DeadChannels.record(r, 5L))
        assertEquals(0, DeadChannels.deadCount())
        // Quelques chaînes mortes sur un serveur qui répond : masquées.
        val mixed = (1..10).associate { "http://srv.example:8080/live/u/p/$it.ts" to (it > 3) }
        assertEquals(3, DeadChannels.record(mixed, 6L))
        assertEquals("srv.example:8080", DeadChannels.host("http://srv.example:8080/live/u/p/1.ts"))
    }

    @Test
    fun savedAndReloaded() {
        DeadChannels.reset()
        val dir = ApplicationProvider.getApplicationContext<android.content.Context>().filesDir
        DeadChannels.record(mapOf("http://b.example/x.m3u8" to false), 7L)
        DeadChannels.save(dir)
        DeadChannels.reset()
        DeadChannels.load(dir)
        assertTrue(DeadChannels.isDead("http://b.example/x.m3u8"))
        DeadChannels.works("http://b.example/x.m3u8")
        assertFalse(DeadChannels.isDead("http://b.example/x.m3u8"))
        assertTrue(ProStore(ApplicationProvider.getApplicationContext()).hideDead)
    }
}
