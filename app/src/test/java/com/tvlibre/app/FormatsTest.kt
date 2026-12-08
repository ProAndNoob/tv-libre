package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Tous les formats de listes que TV Libre accepte (fichier, lien, copier-coller). */
class FormatsTest {

    private val m3u = """
        #EXTM3U url-tvg="https://g/guide.xml.gz"
        #EXTINF:-1 tvg-id="TF1.fr" tvg-logo="http://l/tf1.png" group-title="France",TF1
        http://s/tf1.m3u8
        #EXTINF:-1 tvg-id="Canal.dz" group-title="Algérie",Canal Algérie
        http://s/ca.m3u8
    """.trimIndent()

    private val json = """[{"name":"Echorouk","url":"http://s/ech.m3u8","group":"Algérie","logo":"http://l/e.png"}]"""

    private fun gz(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()
    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    private fun names(bytes: ByteArray) = M3uParser.parse(Archive.text(bytes)).map { it.name }

    @Test fun m3uSimple() = assertEquals(listOf("TF1", "Canal Algérie"), names(m3u.toByteArray()))

    @Test fun finsDeLigneWindows() = assertEquals(listOf("TF1", "Canal Algérie"), names(m3u.replace("\n", "\r\n").toByteArray()))

    @Test fun marqueBomEtUtf16() {
        assertEquals(listOf("TF1", "Canal Algérie"), names(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + m3u.toByteArray()))
        assertEquals(listOf("TF1", "Canal Algérie"), names(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + m3u.toByteArray(Charsets.UTF_16LE)))
        assertEquals(listOf("TF1", "Canal Algérie"), names(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + m3u.toByteArray(Charsets.UTF_16BE)))
        // Liste commençant directement par #EXTINF avec BOM : la 1re chaîne n'est pas perdue.
        assertEquals(1, M3uParser.parse("﻿#EXTINF:-1,A\nhttp://s/a.m3u8").size)
    }

    @Test fun gzEtZip() {
        assertEquals(listOf("TF1", "Canal Algérie"), names(gz(m3u.toByteArray())))
        assertEquals(listOf("TF1", "Canal Algérie"), names(zip("liste.m3u" to m3u.toByteArray())))
        // zip avec plusieurs listes, du JSON, un zip dans le zip, et des fichiers à ignorer.
        val all = names(zip(
            "a.m3u" to m3u.toByteArray(),
            "b.json" to json.toByteArray(),
            "c.zip" to zip("d.m3u8" to "#EXTINF:-1,Dz\nhttp://s/dz.m3u8".toByteArray()),
            "__MACOSX/a.m3u" to "#EXTINF:-1,Mac\nhttp://s/mac.m3u8".toByteArray(),
            "image.png" to byteArrayOf(1, 2, 3),
        ))
        assertEquals(listOf("TF1", "Canal Algérie", "Echorouk", "Dz"), all)
    }

    @Test fun json() {
        val c = M3uParser.parse(json).single()
        assertEquals("Echorouk", c.name); assertEquals("Algérie", c.group); assertEquals("http://l/e.png", c.logo)
        // Format iptv-org streams.json
        val org = M3uParser.parse("""[{"channel":"Canal.dz","url":"http://s/c.m3u8","quality":"720p","user_agent":"UA","referrer":"http://r/"}]""").single()
        assertEquals("Canal.dz", org.tvgId)
        assertTrue(org.url.startsWith("http://s/c.m3u8|"))
    }

    @Test fun kodiEtVlc() {
        val c = M3uParser.parse(
            """
            #EXTM3U
            #EXTINF:-1,Kodi
            #KODIPROP:inputstream.adaptive.stream_headers=User-Agent=UA&Referer=http://r/
            http://s/k.m3u8
            #EXTINF:-1,Vlc
            #EXTVLCOPT:http-user-agent=UA2
            #EXTVLCOPT:http-referrer=http://r2/
            http://s/v.m3u8
            #EXTINF:-1,Pipe
            http://s/p.m3u8|User-Agent=UA3
            """.trimIndent(),
        )
        assertEquals(3, c.size)
        val (u0, h0) = StreamUrl.split(c[0].url)
        assertEquals("http://s/k.m3u8", u0); assertEquals("UA", h0["User-Agent"]); assertEquals("http://r/", h0["Referer"])
        val (_, h1) = StreamUrl.split(c[1].url)
        assertEquals("UA2", h1["User-Agent"]); assertEquals("http://r2/", h1["Referer"])
        assertEquals("UA3", StreamUrl.split(c[2].url).second["User-Agent"])
    }

    @Test fun simplesLiensSansExtinf() {
        val c = M3uParser.parse("http://s/one.m3u8\nhttps://s/two/index.m3u8\n88.99.1.2:8080/live/1.ts")
        assertEquals(3, c.size)
        assertTrue(c[2].url.startsWith("http://88.99.1.2:8080/"))
    }

    @Test fun xtream() {
        val code = Xtream.parse("URL: http://serveur.net:8080\nUsername: ali\nPassword: x9y8")!!
        assertEquals("http://serveur.net:8080/get.php?username=ali&password=x9y8&type=m3u_plus&output=ts", Xtream.m3uUrl(code))
        assertEquals("http://serveur.net:8080/xmltv.php?username=ali&password=x9y8", Xtream.epgUrl(code))
    }

    @Test fun cacheGardeTout() {
        // Ce que l'appli enregistre (M3U) se relit à l'identique : rien n'est perdu.
        val list = M3uParser.parse(m3u) + Channel("Replay", "http://s/r.m3u8", group = "G", catchup = "shift", catchupDays = 3)
        assertEquals(list, M3uParser.parse(M3uParser.write(list)))
    }
}
