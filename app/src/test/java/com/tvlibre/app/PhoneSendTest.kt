package com.tvlibre.app

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

class PhoneSendTest {
    private fun call(url: String, method: String = "GET", body: ByteArray? = null, type: String? = null): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        if (body != null) {
            c.doOutput = true
            type?.let { c.setRequestProperty("Content-Type", it) }
            c.setFixedLengthStreamingMode(body.size.toLong())
            c.outputStream.use { it.write(body) }
        }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        return code to text
    }

    @Test
    fun phoneSendsLinksXtreamAndBigFiles() {
        val dir = java.nio.file.Files.createTempDirectory("recus").toFile()
        val got = CopyOnWriteArrayList<PhoneSend.Item>()
        val s = PhoneSend(dir, export = { "#EXTM3U\n#EXTINF:-1,TF1\nhttp://a/tf1.m3u8\n" }) { got += it }
        val base = s.start("127.0.0.1")!!
        try {
            assertTrue(base.startsWith("http://127.0.0.1:"))
            val (code, page) = call(base)
            assertEquals(200, code)
            assertTrue("Envoyer à la box" in page && "Xtream" in page && "multiple" in page)
            // Mauvais code (ancien QR code) : refusé.
            assertEquals(404, call(base.replace(s.token, "abcdefghij")).first)
            assertTrue("TF1" in call(base + "chaines.m3u").second)

            val form = "application/x-www-form-urlencoded"
            val r = call(base + "lien", "POST", "texte=${java.net.URLEncoder.encode("http://serveur.example/liste.m3u\nhttp://b.example/x.m3u", "UTF-8")}&nom=Ma+liste".toByteArray(), form)
            assertEquals(200, r.first); assertTrue(r.second, "\"ok\":true" in r.second)
            val link = got.filterIsInstance<PhoneSend.Item.Link>().single()
            assertEquals("Ma liste", link.name)
            assertEquals(2, link.text.lines().size)

            assertEquals(200, call(base + "xtream", "POST", "serveur=http%3A%2F%2Fs.example%3A8080&id=moi&mdp=p%40ss".toByteArray(), form).first)
            assertEquals(PhoneSend.Item.Xtream("http://s.example:8080", "moi", "p@ss", ""), got.filterIsInstance<PhoneSend.Item.Xtream>().single())
            assertEquals(400, call(base + "xtream", "POST", "serveur=x&id=&mdp=".toByteArray(), form).first)
            assertEquals(400, call(base + "lien", "POST", "texte=http%3A%2F%2Fa.example%2Fxxx%2Fporn.m3u".toByteArray(), form).first)

            // Gros fichiers, plusieurs : reçus entiers, même nom deux fois -> deux fichiers.
            val big = ByteArray(6_000_000) { (it % 251).toByte() }
            repeat(2) { assertEquals(200, call(base + "fichier?nom=" + java.net.URLEncoder.encode("../film été.ts", "UTF-8"), "PUT", big).first) }
            val files = got.filterIsInstance<PhoneSend.Item.Upload>()
            assertEquals(2, files.size)
            files.forEach { assertArrayEquals(big, it.file.readBytes()); assertEquals(dir, it.file.parentFile) }
            assertEquals(setOf("film été.ts", "film été (2).ts"), files.map { it.file.name }.toSet())
        } finally {
            s.stop()
            dir.deleteRecursively()
        }
    }

    @Test
    fun httpsAttemptClosedAtOnce() {
        val dir = java.nio.file.Files.createTempDirectory("recus").toFile()
        val s = PhoneSend(dir) { }
        val base = s.start("127.0.0.1")!!
        try {
            // Début d'un « ClientHello » TLS (Chrome essaie https:// d'abord) : connexion fermée tout de suite.
            java.net.Socket("127.0.0.1", s.port).use { sock ->
                sock.soTimeout = 3_000
                sock.getOutputStream().write(byteArrayOf(0x16, 0x03, 0x01, 0x02, 0x00, 0x01))
                val t0 = System.currentTimeMillis()
                assertEquals(-1, sock.getInputStream().read())
                assertTrue(System.currentTimeMillis() - t0 < 2_000)
            }
            assertEquals(200, call(base).first)
        } finally { s.stop(); dir.deleteRecursively() }
    }

    @Test
    fun receivedFileVideoOrPlaylist() {
        val dir = java.nio.file.Files.createTempDirectory("recus").toFile()
        try {
            val ts = File(dir, "x.bin").apply { writeBytes(ByteArray(188 * 3).also { b -> for (i in 0 until 3) b[i * 188] = 0x47 }) }
            assertTrue(PhoneSend.isVideo(ts))
            val m3u = File(dir, "liste.ts").apply { writeText("#EXTM3U\n#EXTINF:-1,A\nhttp://a/a.ts\n") }
            assertFalse(PhoneSend.isVideo(m3u)) // une liste nommée .ts reste une liste
            val mp4 = File(dir, "film.mp4").apply { writeBytes(byteArrayOf(0, 0, 0, 0x20, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())) }
            assertTrue(PhoneSend.isVideo(mp4))
            assertEquals("film.ts", PhoneSend.safeName("/sdcard/../film.ts"))
            assertEquals("fichier.m3u", PhoneSend.safeName(".."))
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun qrCodeReadsBack() {
        val url = "http://192.168.1.23:8095/ab12cd34ef/"
        val m = QrCode.matrix(url)
        val cell = 4
        val n = m.size * cell
        val px = IntArray(n * n) { i -> if (m[(i / n) / cell][(i % n) / cell]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val read = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(n, n, px))))
        assertEquals(url, read.text)
    }
}
