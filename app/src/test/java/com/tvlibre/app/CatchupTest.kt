package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatchupTest {
    private val start = Epg.parseTime("20261208180000 +0000")!! // 1796752800
    private val p = Prog(start, start + 3_600_000L, "Journal")
    private val now = start + 2 * 3_600_000L

    @Test fun lectureDesAttributs() {
        val c = M3uParser.parse(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="a" catchup="default" catchup-days="3" catchup-source="http://h/a?s={utc}&e={utcend}",A
            http://h/a.m3u8
            #EXTINF:-1 timeshift="5",B
            http://h/b.m3u8
            #EXTINF:-1,C
            http://h/c.m3u8
            """.trimIndent(),
        )
        assertEquals("default", c[0].catchup); assertEquals(3, c[0].catchupDays)
        assertEquals("shift", c[1].catchup); assertEquals(5, c[1].catchupDays)
        assertFalse(Catchup.has(c[2]))
        // Gardé dans le cache (écriture M3U puis relecture).
        assertEquals(c, M3uParser.parse(M3uParser.write(c)))
    }

    @Test fun modeles() {
        val s = start / 1000
        assertEquals("http://h/a?s=$s&e=${s + 3600}", Catchup.url(Channel("A", "http://h/a.m3u8", catchup = "default", catchupSource = "http://h/a?s={utc}&e={utcend}"), p, now))
        assertEquals("http://h/b.m3u8?utc=$s&lutc=${now / 1000}", Catchup.url(Channel("B", "http://h/b.m3u8", catchup = "shift"), p, now))
        assertEquals("http://h/c.m3u8?x=1&utc=$s&lutc=${now / 1000}", Catchup.url(Channel("C", "http://h/c.m3u8?x=1", catchup = "shift"), p, now))
        assertEquals("http://h/d.m3u8?start=$s&dur=60", Catchup.url(Channel("D", "http://h/d.m3u8", catchup = "append", catchupSource = "?start=\${start}&dur={duration:60}"), p, now))
        assertEquals("http://h/e/2026/12/08/18-00.ts", Catchup.url(Channel("E", "x", catchup = "default", catchupSource = "http://h/e/{Y}/{m}/{d}/{H}-{M}.ts"), p, now))
        assertEquals("http://h/f/20261208180000.ts", Catchup.url(Channel("F", "x", catchup = "default", catchupSource = "http://h/f/{utc:YmdHMS}.ts"), p, now))
    }

    @Test fun flussonic() {
        val s = start / 1000
        assertEquals("http://h/ch/index-$s-3600.m3u8?token=1", Catchup.url(Channel("A", "http://h/ch/index.m3u8?token=1", catchup = "flussonic"), p, now))
        assertEquals("http://h/ch/timeshift_abs-$s.ts", Catchup.url(Channel("B", "http://h/ch/mpegts", catchup = "fs"), p, now))
        // Émission en cours : durée jusqu'à maintenant.
        assertEquals("http://h/ch/video-$s-1800.m3u8", Catchup.url(Channel("C", "http://h/ch/video.m3u8", catchup = "flussonic"), p, start + 1_800_000L))
    }

    @Test fun xtream() {
        val code = Xtream.Code("http://serveur.net:8080", "ali", "x9y8")
        val list = Xtream.liveFrom(code, listOf(
            mapOf("stream_id" to "12", "name" to "Canal Algérie", "tv_archive" to 1, "tv_archive_duration" to "7", "epg_channel_id" to "Canal.dz"),
            mapOf("stream_id" to "13", "name" to "Sans replay", "tv_archive" to 0),
        ), emptyMap())
        assertEquals("xc", list[0].catchup); assertEquals(7, list[0].catchupDays)
        assertFalse(Catchup.has(list[1]))
        val tz = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
            assertEquals("http://serveur.net:8080/timeshift/ali/x9y8/60/2026-12-08:18-00/12.ts", Catchup.url(list[0], p, now))
        } finally { java.util.TimeZone.setDefault(tz) }
        assertEquals("http://serveur.net:8080/xmltv.php?username=ali&password=x9y8", Xtream.epgUrl(code))
    }

    @Test fun disponibilite() {
        val c = Channel("A", "http://h/a.m3u8", catchup = "shift", catchupDays = 1)
        assertTrue(Catchup.available(c, p, now))
        assertFalse(Catchup.available(c, p, start + 2 * 86_400_000L)) // trop vieux
        assertFalse(Catchup.available(c, p.copy(start = now + 1, stop = now + 2), now)) // à venir
        assertFalse(Catchup.available(c, p.copy(title = Epg.ADULT), now)) // adulte : jamais
        assertNull(Catchup.url(Channel("Z", "http://h/z.m3u8"), p, now))
        assertNull(Catchup.url(Channel("Z", "http://h/z.m3u8", catchup = "append"), p, now))
    }

    @Test fun enTetesEtAdressesDeSecours() {
        val c = Channel("A", "http://h/a.m3u8|Referer=http://r/ || http://h2/a.m3u8", catchup = "shift")
        assertEquals("http://h/a.m3u8?utc=${start / 1000}&lutc=${now / 1000}|Referer=http://r/", Catchup.url(c, p, now))
    }

    @Test fun rappels() {
        val r = listOf(Reminder("u1", "TF1", "TF1.fr", "Film", now), Reminder("u2", "M6", "", "Série\tx", now + 3_600_000L))
        val back = Reminders.decode(Reminders.encode(r))
        assertEquals("Série x", back[1].title)
        val (due, keep) = Reminders.split(back, now - 30_000)
        assertEquals(listOf("u1"), due.map { it.url })
        assertEquals(listOf("u2"), keep.map { it.url })
        assertTrue(Reminders.split(back, now + 3 * 3_600_000L).first.isEmpty()) // trop tard : oublié
    }
}
