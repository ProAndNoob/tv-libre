package com.tvlibre.app

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Liste en ligne pour TiviMate : lancée seulement par la compilation GitHub
 * (variable TVLIBRE_PUBLISH_DIR), chaque jour, pour que TiviMate ait toujours
 * « Mes chaînes » à jour sans que TV Libre soit ouverte.
 */
class PublishListTest {
    @Test fun writeMesChainesForTiviMate() {
        val dir = System.getenv("TVLIBRE_PUBLISH_DIR")
        assumeTrue(!dir.isNullOrBlank())
        val got = Loader.collect(Playlists.MINE_ID, emptyList(), emptyList(), "pas une playlist")
        val all = Playlists.noAdult(got.channels).distinctBy { it.url }
        assertTrue("trop peu de chaînes (${all.size}) : ${got.errors.take(3)}", all.size >= 50)
        File(dir!!).mkdirs()
        File(dir, TiviMate.FILE).writeText(TiviMate.write(all, EpgGuides.builtIn(all)))
        println("Liste TiviMate : ${all.size} chaînes, ${all.map { it.group }.distinct().size} catégories")
    }
}
