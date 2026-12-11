package com.tvlibre.app

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

/**
 * Serveurs morts ou cassés (comme premium.org11.com) : le chargement rend une erreur pour
 * cette liste, sans jamais lancer d'exception ni d'erreur (sinon l'appli se ferme).
 */
class DeadServerTest {
    private lateinit var srv: HttpServer
    private val base get() = "http://127.0.0.1:${srv.address.port}"

    @Before fun start() {
        srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        // Liste sans fin (le serveur n'arrête jamais d'envoyer).
        srv.createContext("/sansfin.m3u") { ex ->
            ex.sendResponseHeaders(200, 0)
            val line = "#EXTINF:-1,Chaîne\nhttp://x.invalid/1.ts\n".repeat(2000).toByteArray()
            runCatching { ex.responseBody.use { o -> o.write("#EXTM3U\n".toByteArray()); while (true) o.write(line) } }
        }
        // Réponse Xtream cassée : [[[[[[… (débordait la pile).
        srv.createContext("/player_api.php") { ex ->
            val b = ("[".repeat(200_000)).toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
        }
        srv.createContext("/get.php") { ex -> ex.sendResponseHeaders(500, -1); ex.close() }
        srv.createContext("/page.m3u") { ex ->
            val b = "<html><body>Compte expiré</body></html>".toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
        }
        srv.executor = java.util.concurrent.Executors.newCachedThreadPool()
        srv.start()
    }

    @After fun stop() = srv.stop(0)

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
