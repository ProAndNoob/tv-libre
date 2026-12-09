package com.tvlibre.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class RecorderTest {
    @Test fun jobsAreKept() {
        val jobs = listOf(Recorder.Job("a", "TF1", "http://x/1.m3u8|Referer=y", "JT\t20h", 1000, 2000))
        val back = Recorder.decode(Recorder.encode(jobs))
        assertEquals(1, back.size)
        assertEquals("JT 20h", back[0].title)
        assertEquals("http://x/1.m3u8|Referer=y", back[0].url)
    }

    @Test fun bestVariantIsHighestBandwidth() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nlow/index.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=3000000\nhigh/index.m3u8\n"
        assertEquals("http://s.com/live/high/index.m3u8", Recorder.bestVariant("http://s.com/live/master.m3u8", master))
        assertNull(Recorder.bestVariant("http://s.com/a.m3u8", "#EXTM3U\n#EXTINF:6,\nseg1.ts\n"))
    }

    @Test fun mediaPlaylistParsed() {
        val m = Recorder.parseMedia("http://s.com/a/b.m3u8", "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:10\n#EXTINF:4,\ns10.ts\n#EXTINF:4,\n/abs/s11.ts\n")
        assertEquals(4, m.target)
        assertEquals(listOf(10L, 11L), m.segments.map { it.seq })
        assertEquals("http://s.com/a/s10.ts", m.segments[0].url)
        assertEquals("http://s.com/abs/s11.ts", m.segments[1].url)
    }

    /** Direct en HLS : la playlist avance, les segments déjà pris ne sont pas recopiés. */
    @Test fun liveHlsRecordsNewSegmentsOnce() {
        var round = 0
        val fetched = mutableListOf<String>()
        val fetch = Recorder.Fetch { url, _ ->
            fetched += url
            when {
                url.endsWith("live.m3u8") -> {
                    val start = 1 + round; round++
                    ("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:$start\n" +
                        (start until start + 3).joinToString("") { "#EXTINF:2,\ns$it.ts\n" }).toByteArray()
                }
                else -> url.substringAfterLast('/').toByteArray()
            }
        }
        var clock = 0L
        val out = ByteArrayOutputStream()
        Recorder.record("http://s.com/live.m3u8", out, 10_000, { false }, fetch, sleep = { clock += it }, now = { clock })
        val text = out.toString()
        // Chaque segment une seule fois, dans l'ordre.
        val segs = Regex("""s(\d+)\.ts""").findAll(text).map { it.groupValues[1].toInt() }.toList()
        assertEquals(segs.distinct(), segs)
        assertEquals(segs.sorted(), segs)
        assertTrue(segs.size >= 5)
    }

    @Test fun vodHlsStopsAtEndList() {
        val fetch = Recorder.Fetch { url, _ ->
            if (url.endsWith(".m3u8")) "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\na.ts\n#EXTINF:2,\nb.ts\n#EXT-X-ENDLIST\n".toByteArray()
            else url.substringAfterLast('/').toByteArray()
        }
        val out = ByteArrayOutputStream()
        Recorder.record("http://s.com/v.m3u8", out, Long.MAX_VALUE, { false }, fetch, sleep = {}, now = { 0 })
        assertEquals("a.tsb.ts", out.toString())
    }

    @Test fun aes128SegmentsAreDecrypted() {
        val key = ByteArray(16) { it.toByte() }
        fun enc(data: ByteArray, seq: Long): ByteArray {
            val iv = ByteArray(16).also { b -> for (i in 0 until 8) b[15 - i] = (seq shr (8 * i)).toByte() }
            return Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }.doFinal(data)
        }
        val fetch = Recorder.Fetch { url, _ ->
            when {
                url.endsWith(".m3u8") -> "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:5\n#EXT-X-KEY:METHOD=AES-128,URI=\"k.key\"\n#EXTINF:2,\na.ts\n#EXT-X-ENDLIST\n".toByteArray()
                url.endsWith("k.key") -> key
                else -> enc("VIDEO-DATA".toByteArray(), 5)
            }
        }
        val out = ByteArrayOutputStream()
        Recorder.record("http://s.com/v.m3u8", out, Long.MAX_VALUE, { false }, fetch, sleep = {}, now = { 0 })
        assertArrayEquals("VIDEO-DATA".toByteArray(), out.toByteArray())
    }

    @Test fun stopFlagEndsRecording() {
        val fetch = Recorder.Fetch { url, _ ->
            if (url.endsWith(".m3u8")) "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\na.ts\n".toByteArray() else ByteArray(10)
        }
        var calls = 0
        Recorder.record("http://s.com/v.m3u8", ByteArrayOutputStream(), Long.MAX_VALUE, { ++calls > 5 }, fetch, sleep = {}, now = { 0 })
        assertTrue(calls > 5)
    }

    @Test fun fileNameIsSafe() {
        val n = Recorder.fileName(Recorder.Job("x", "TF1/HD", "u", "Le: \"JT\"", 0, 1))
        assertTrue(n.endsWith(".ts"))
        assertTrue(n.none { it in "/\\:*?\"<>|" })
    }
}
