package com.tvlibre.app

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPOutputStream

/**
 * Liste en ligne pour TiviMate : lancée seulement par la compilation GitHub
 * (variable TVLIBRE_PUBLISH_DIR), chaque jour, pour que TiviMate ait toujours
 * « Mes chaînes » à jour sans que TV Libre soit ouverte, avec son guide TV rempli
 * (guide fait pour la liste : mêmes identifiants que les chaînes).
 */
class PublishListTest {
    @Test fun writeMesChainesForTiviMate() {
        val dir = System.getenv("TVLIBRE_PUBLISH_DIR")
        assumeTrue(!dir.isNullOrBlank())
        val got = Loader.collect(Playlists.MINE_ID, emptyList(), emptyList(), "pas une playlist")
        val all = Playlists.noAdult(got.channels).distinctBy { it.url }
        assertTrue("trop peu de chaînes (${all.size}) : ${got.errors.take(3)}", all.size >= 50)
        File(dir!!).mkdirs()
        File(dir, TiviMate.FILE).writeText(TiviMate.write(all, listOf(TiviMate.ONLINE_EPG)))
        println("Liste TiviMate : ${all.size} chaînes, ${all.map { it.group }.distinct().size} catégories")

        // Guide TV : les guides gratuits lus avec le rapprochement de TV Libre (identifiant, nom).
        val now = System.currentTimeMillis()
        val out = HashMap<String, MutableList<Prog>>()
        val owners = HashMap<String, String>()
        for (src in EpgGuides.builtIn(all)) {
            runCatching {
                val con = URL(src).openConnection() as HttpURLConnection
                con.connectTimeout = 30_000
                con.readTimeout = 120_000
                con.setRequestProperty("User-Agent", StreamUrl.USER_AGENT)
                Archive.stream(BufferedInputStream(con.inputStream, 1 shl 16)).reader(Charsets.UTF_8).buffered(1 shl 16).use { r ->
                    Epg.parse(r, Epg.wanted(all), now - 6 * 3_600_000L, now + 4 * 86_400_000L, out, owners, src)
                }
            }.onFailure { println("Guide $src : ${it.message}") }
        }
        Epg.data = Epg.finish(out)
        val filled = all.count { Epg.progs(it).isNotEmpty() }
        println("Guide TiviMate : $filled / ${all.size} chaînes remplies")
        GZIPOutputStream(File(dir, "tvlibre-epg.xml.gz").outputStream()).bufferedWriter().use { w ->
            TiviMate.xmltv(all, { Epg.progs(it) }, w)
        }
        assertTrue("guide presque vide ($filled)", filled >= 20)

        // Directs YouTube (lus par TiviMate via TV Libre sur la box) : vérification du flux.
        val yt = all.filter { TiviMate.isYoutube(it.url) }.take(3)
        yt.forEach { c -> println("YouTube ${c.name} : " + (runCatching { TiviMate.youtubeHls(c.url) }.getOrNull()?.take(60) ?: "pas de flux")) }
    }
}
