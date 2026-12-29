package com.tvlibre.app

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.time.Duration

/**
 * Mondiva IPTV Pro : aucune entrée pour ajouter un serveur, un lien, un fichier ou un QR code ;
 * ce qui venait d'ailleurs est retiré ; la gestion synchronisée ne transporte aucun serveur.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class MondivaLockTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private class FakeSeats : Seats.Backend {
        val seats = mutableListOf<Seats.Seat>()
        override fun read(codeHash: String) = seats.toList()
        override fun declare(codeHash: String, device: String, net: String, kind: String) {
            val t = System.currentTimeMillis() / 1000
            seats.removeAll { it.device == device }; seats += Seats.Seat(device, net, t, t, kind)
        }
        override fun publicIp() = "1.2.3.4"
    }

    @Before fun seed() {
        ProActivity.deadCheck = false // adresses fictives (voir DeadChannelsTest)
        DeadChannels.reset()
        Seats.backend = FakeSeats()
        Prefs(ctx).epgBuiltIn = false
        Prefs(ctx).epgUrls = listOf("http://127.0.0.1:9/epg.xml")
        ctx.getSharedPreferences("sabeg", Context.MODE_PRIVATE).edit().putString("playlists", ProStore.encode(listOf(
            ProStore.Playlist("tvlibre", "TV Libre", ProStore.TV_LIBRE_LOCAL),
            ProStore.Playlist("integrees", "Intégrées", Playlists.MINE_ID),
            ProStore.Playlist("p123", "Mon serveur", "http://127.0.0.1:9/get.php?username=a&password=b&type=m3u_plus"),
            ProStore.Playlist("cat1", "Algérie", "http://127.0.0.1:9/dz.m3u"),
        ))).commit()
        val store = ProStore(ctx)
        store.saveCache("integrees", listOf(Channel("A3", "http://127.0.0.1:9/b.m3u8", group = "Algérie")))
        store.startOnLast = false
        store.codeHash = SabegCodes.HASHES.first()
    }

    /** Listes de l'appareil, sans les listes gratuites ajoutées toutes seules (fournies, donc gardées). */
    private fun own(store: ProStore): List<String> {
        // Listes gratuites ajoutées toutes seules (copie de l'appli ou fichier du dépôt) : identifiant "catp…".
        val auto = store.playlists.filter { it.id.startsWith(ProStore.CATALOGUE_PREFIX + "p") }
        assertTrue(auto.all { store.isProvided(it) })
        return store.playlists.filter { it !in auto }.map { it.id }
    }

    private fun idle(ms: Long = 300) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Suppress("UNCHECKED_CAST")
    private fun entries(a: ProActivity, name: String): List<ProSettings.Entry> =
        ProActivity::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(a) as List<ProSettings.Entry>

    @Test fun nothingCanBeAdded() {
        assertTrue(BuildConfig.LOCKED)
        val a = Robolectric.buildActivity(ProActivity::class.java).setup().get()
        idle(40_000)
        val store = ProStore(ctx)
        // Seules les listes fournies restent.
        assertEquals(listOf("integrees", "cat1"), own(store))
        assertTrue(Prefs(ctx).epgUrls.isEmpty())
        assertTrue(Prefs(ctx).userPlaylists.none { "get.php" in it })

        val titles = entries(a, "playlistEntries").map { it.title }
        listOf("Ajouter une playlist", "Envoyer depuis le téléphone", "Importer").forEach { t -> assertFalse(t, titles.any { t in it }) }
        assertTrue(titles.any { "Effacer des serveurs" in it })

        // Ajouts refusés même par le code.
        store.add(ProStore.Playlist("p9", "X", "http://127.0.0.1:9/x.m3u"))
        store.addSingle("Y", "http://127.0.0.1:9/y.m3u8")
        a.addFromText("http://127.0.0.1:9/z.m3u", "Z")
        assertEquals(listOf("integrees", "cat1"), own(store))

        // Téléphone et box : jumelage et (sur téléphone) caster.
        val sync = entries(a, "syncEntries").map { it.title }
        assertTrue(sync.any { "Afficher un code" in it })
        assertTrue(sync.any { "Taper le code" in it })
        assertTrue(sync.any { "Caster" in it })
    }

    @Test fun syncCarriesNoServer() {
        val s = ChannelSync.State(
            5, "d1", setOf("http://h/1.m3u8"), listOf("http://h/1.m3u8"), setOf("Algérie|a3"), setOf("Sport|x"),
            setOf("Info"), listOf("Algérie", "Sport"), setOf(ChannelSync.hash("http://srv/get.php?username=a")),
        )
        val text = ChannelSync.encode(s)
        assertFalse("get.php" in text)
        assertEquals(s, ChannelSync.decode(text))
        assertNull(ChannelSync.decode("#TVLIBRE-SYNC\nhttp://srv/get.php"))
        assertEquals(ChannelSync.digest(s), ChannelSync.digest(s.copy(stamp = 9, device = "d2")))
        // Un changement de gestion arrive sur l'autre appareil.
        val a = Robolectric.buildActivity(ProActivity::class.java).setup().get()
        idle(40_000)
        val m = ProActivity::class.java.getDeclaredMethod("applySync", ChannelSync.State::class.java).apply { isAccessible = true }
        m.invoke(a, s.copy(removed = setOf(ChannelSync.hash("http://127.0.0.1:9/dz.m3u"))))
        idle()
        assertEquals(setOf("Algérie|a3"), Prefs(ctx).hidden)
        assertEquals(setOf("Info"), ProStore(ctx).hiddenGroups)
        assertEquals(listOf("integrees"), own(ProStore(ctx)))
    }
}
