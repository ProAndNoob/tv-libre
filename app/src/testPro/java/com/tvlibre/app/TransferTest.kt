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

/** Transfert TV Libre -> M'toussa TV : tout arrive, rien en double, rien d'effacé, pas d'adulte. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TransferTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun everythingFromTvLibreArrives() {
        // Côté TV Libre : des centaines de serveurs, codes Xtream, mes liens, une playlist 📝.
        val prefs = Prefs(ctx)
        val urls = (1..300).map { "http://serveur$it.example:8080/get.php?username=u$it&password=p$it&type=m3u_plus" } +
            listOf("https://iptv-org.github.io/iptv/countries/dz.m3u", "http://x.example/bein-sports.m3u", "http://x.example/xxx-adult.m3u")
        prefs.userPlaylists = urls
        prefs.userChannels = listOf(Channel("OSN Movies", "http://y.example/osn.m3u8", group = "Mes liens"))
        MadePlaylists(ctx.filesDir).save("Ma liste", listOf(Channel("Eurosport", "http://z.example/e.ts", group = "Sport")))
        prefs.epgUrls = listOf("http://g.example/epg.xml.gz")

        val json = Transfer.encode(Transfer.collect(prefs, MadePlaylists(ctx.filesDir)))
        val d = Transfer.decode(json)
        assertEquals(302, d.playlists.size) // tout sauf l'adulte, beIN compris (ajouté par l'utilisateur)
        assertTrue(d.playlists.any { "bein" in it.url })
        assertEquals(2, d.files.size)

        // Côté M'toussa TV (autre appli : ses propres réglages).
        prefs.epgUrls = emptyList()
        val store = ProStore(ctx)
        val before = store.playlists
        val m = store.merge(d)
        assertEquals(302, m.added)
        val after = store.playlists
        assertTrue(before.filter { it.url != ProStore.TV_LIBRE_LOCAL }.all { b -> after.any { it.id == b.id && it.enabled == b.enabled } })
        assertFalse(after.first { it.url == ProStore.TV_LIBRE_LOCAL }.enabled)
        assertTrue(after.any { it.isFile && it.name == "Mes liens (TV Libre)" })
        assertTrue(after.any { it.isFile && it.name == "📝 Ma liste" })
        assertTrue("http://g.example/epg.xml.gz" in Prefs(ctx).epgUrls)

        // Deuxième transfert : rien en double.
        val again = store.merge(d)
        assertEquals(0, again.added)
        assertEquals(after.size, store.playlists.size)
    }
}
