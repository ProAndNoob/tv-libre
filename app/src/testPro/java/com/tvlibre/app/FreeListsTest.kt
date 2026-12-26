package com.tvlibre.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Listes gratuites ajoutées toutes seules : chez tout le monde, une seule fois, rien d'effacé. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FreeListsTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun freeListsAddedOnceAndNothingRemoved() {
        val store = ProStore(ctx)
        val mine = ProStore.Playlist(store.newId(), "Mon serveur", "http://mon.serveur.example/get.php?username=a&password=b")
        store.add(mine)
        val before = store.playlists

        val n = store.addFreeLists(ProActivity.AUTO_FALLBACK)
        assertEquals(ProActivity.AUTO_FALLBACK.size, n)
        val after = store.playlists
        assertTrue(after.containsAll(before)) // rien d'effacé
        assertTrue(after.all { it.id == "tvlibre" || it.url.startsWith("http") })
        assertEquals(before.size + n, after.size)
        assertTrue(after.filter { it.url in ProActivity.AUTO_FALLBACK.map { e -> e.second } }.all { store.isProvided(it) })

        // Une liste effacée par l'utilisateur ne revient pas ; pas de doublon au deuxième passage.
        val sport = after.first { it.name == "Sport" }
        store.remove(sport.id)
        assertEquals(0, store.addFreeLists(ProActivity.AUTO_FALLBACK))
        assertFalse(store.playlists.any { it.url == sport.url })

        // Nouvelle ligne dans le fichier du dépôt : ajoutée ; adulte : jamais.
        val extra = ProActivity.parseLists("# x\nNouvelle|https://example.org/nouvelle.m3u\nXXX|https://example.org/xxx.m3u\n")
        assertEquals(1, store.addFreeLists(extra))
        assertTrue(store.playlists.any { it.url == "https://example.org/nouvelle.m3u" })
        assertTrue(store.playlists.any { it.url == mine.url })
    }
}
