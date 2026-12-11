package com.tvlibre.app

import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Serveurs morts ou cassés (comme premium.org11.com) : le chargement rend une erreur pour
 * cette liste, sans jamais lancer d'exception ni d'erreur (sinon l'appli se ferme).
 */
class DeadServerTest {
    private lateinit var srv: ServerSocket
    private val base get() = "http://127.0.0.1:${srv.localPort}"

    /** Tout petit serveur web (ServerSocket) : une réponse par adresse. */
    @Before fun start() {
        srv = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!srv.isClosed) {
                val sock = runCatching { srv.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { answer(sock) }; runCatching { sock.close() } }
            }
        }
    }

    private fun answer(sock: Socket) {
        val path = sock.getInputStream().bufferedReader().readLine().orEmpty().split(' ').getOrElse(1) { "/" }
        val o = sock.getOutputStream()
        fun head(code: Int, len: Int? = null) =
            o.write(("HTTP/1.1 $code X\r\nConnection: close\r\n" + (len?.let { "Content-Length: $it\r\n" } ?: "") + "\r\n").toByteArray())
        when {
            // Liste sans fin (le serveur n'arrête jamais d'envoyer).
            path.startsWith("/sansfin") -> {
                head(200); o.write("#EXTM3U\n".toByteArray())
                val line = "#EXTINF:-1,Chaîne\nhttp://x.invalid/1.ts\n".repeat(2000).toByteArray()
                while (true) o.write(line)
            }
            // Réponse Xtream cassée : [[[[[[… (débordait la pile).
            path.startsWith("/player_api.php") -> { val b = "[".repeat(200_000).toByteArray(); head(200, b.size); o.write(b) }
            path.startsWith("/get.php") -> head(500, 0)
            else -> { val b = "<html><body>Compte expiré</body></html>".toByteArray(); head(200, b.size); o.write(b) }
        }
        o.flush()
    }

    @After fun stop() = srv.close()

    private fun load(url: String) = Loader.collect(url, emptyList(), emptyList(), "pas une liste")

    @Test fun adresseMorte() {
        val r = load("http://premium.org11.invalid/get.php?username=a&password=b&type=m3u_plus")
        assertTrue(r.channels.isEmpty())
        assertTrue(r.errors.isNotEmpty())
    }

    @Test fun listeSansFin() {
        val r = load("$base/sansfin.m3u")
        assertTrue(r.channels.isEmpty())
        assertTrue(r.errors.joinToString(), r.errors.any { "trop grande" in it })
    }

    @Test fun xtreamCasse() {
        val r = load("$base/get.php?username=a&password=b&type=m3u_plus")
        assertTrue(r.channels.isEmpty())
        assertTrue(r.errors.isNotEmpty())
    }

    @Test fun pageWeb() {
        val r = load("$base/page.m3u")
        assertTrue(r.channels.isEmpty())
        assertTrue(r.errors.isNotEmpty())
    }

    @Test fun toutEnsemble() {
        // « Toutes mes playlists » avec des serveurs morts au milieu : pas de plantage.
        val r = Loader.collect(MainActivity.ALL_MINE, listOf("$base/page.m3u", "http://premium.org11.invalid/x.m3u", "$base/get.php?username=a&password=b"), emptyList(), "pas une liste")
        assertTrue(r.errors.isNotEmpty())
    }
}
