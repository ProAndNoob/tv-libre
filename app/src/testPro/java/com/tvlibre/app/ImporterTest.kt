package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImporterTest {
    private val tmp = java.nio.file.Files.createTempDirectory("imp").toFile()

    @Test fun findsXtreamAccountsInJson() {
        val json = """{"playlists":[{"name":"Mon serveur","server":"http://abc.tv:8080","username":"u1","password":"p1"},
            {"name":"Liste","url":"https:\/\/site.com\/liste.m3u"}]}"""
        val found = Importer.scan(json.toByteArray(), tmp)
        assertTrue(found.any { it.url == "http://abc.tv:8080/get.php?username=u1&password=p1&type=m3u_plus&output=ts" || ("get.php" in it.url && "u1" in it.url) })
        assertTrue(found.any { it.url == "https://site.com/liste.m3u" })
        assertEquals("Mon serveur", found.first { "u1" in it.url }.name)
    }

    @Test fun channelLinksGiveTheServerOnce() {
        val text = "http://srv.com:80/live/aa/bb/1.ts\nhttp://srv.com:80/live/aa/bb/2.ts\nhttp://img.com/logo.png\nhttp://srv.com/epg.xml"
        val found = Importer.scan(text.toByteArray(), tmp)
        assertEquals(1, found.size)
        assertTrue("get.php" in found[0].url && "aa" in found[0].url)
    }

    @Test fun readsInsideZip() {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("backup/settings.json"))
            z.write("""{"portal":"http://x.net:25461","login":"me","pass":"secret"}""".toByteArray())
            z.closeEntry()
        }
        val found = Importer.scan(bos.toByteArray(), tmp)
        assertEquals(1, found.size)
        assertTrue("x.net" in found[0].url && "me" in found[0].url)
    }

    @Test fun playlistLinksOnly() {
        assertTrue(Importer.looksLikePlaylist("http://a.com/get.php?username=a&password=b"))
        assertTrue(Importer.looksLikePlaylist("https://iptv-org.github.io/iptv/countries/dz.m3u"))
        assertFalse(Importer.looksLikePlaylist("http://a.com/logo.png"))
        assertFalse(Importer.looksLikePlaylist("http://a.com/xmltv.php?username=a&password=b"))
        assertFalse(Importer.looksLikePlaylist("http://a.com/stream/index.m3u8"))
    }

    @Test fun playlistsSurviveEncoding() {
        val list = listOf(ProStore.Playlist("p1", "Nom\tbizarre", "http://a.com/x.m3u", "", 6, false))
        val back = ProStore.decode(ProStore.encode(list))
        assertEquals(1, back.size)
        assertEquals("Nom bizarre", back[0].name)
        assertFalse(back[0].enabled)
        assertEquals(6, back[0].autoHours)
    }
}

class SabegCodesTest {
    /** Même empreinte que le script qui fabrique les codes (Python hashlib.pbkdf2_hmac). */
    @Test fun hashMatchesGenerator() {
        assertEquals("cd6749c7a418eaf95819c1153dd32cb8", SabegCodes.hash("1111-2222-3333"))
    }

    @Test fun wrongCodesRefused() {
        assertFalse(SabegCodes.valid("1111-2222-3333"))
        assertFalse(SabegCodes.valid("123"))
        assertEquals("1234-5678-90", SabegCodes.format("1234 5678 90"))
    }
}
