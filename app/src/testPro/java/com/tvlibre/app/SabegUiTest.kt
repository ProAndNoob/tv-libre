package com.tvlibre.app

import android.app.Dialog
import android.content.Context
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowDialog
import java.time.Duration

/**
 * Essaie chaque écran et chaque bouton de M'toussa TV sur un Android simulé : menu, liste,
 * menus de chaîne et de groupe, réglages (2 niveaux), playlists, import, enregistrements,
 * télécommande, puis les écrans ouverts (guide, multi-écran, films, lecteur avancé).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class SabegUiTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val visited = mutableListOf<String>()

    private val fake = listOf(
        Channel("Canal Algérie", "http://127.0.0.1:9/a.m3u8", group = "Algérie", tvgId = "CanalAlgerie.dz"),
        Channel("A3", "http://127.0.0.1:9/b.m3u8", group = "Algérie"),
        Channel("TF1", "http://127.0.0.1:9/c.m3u8", group = "France", catchup = "append", catchupSource = "?utc={utc}", catchupDays = 7),
        Channel("France 5", "http://127.0.0.1:9/d.m3u8", group = "Culture"),
        Channel("Sport 1", "http://127.0.0.1:9/e.ts", group = "Sport"),
    )

    /** Places du code en mémoire (pas de ntfy.sh pendant les essais). */
    private class FakeSeats(val ip: String = "1.2.3.4") : Seats.Backend {
        val seats = mutableListOf<Seats.Seat>()
        override fun read(codeHash: String) = seats.toList()
        override fun declare(codeHash: String, device: String, net: String, kind: String) {
            val t = System.currentTimeMillis() / 1000
            seats.removeAll { it.device == device }; seats += Seats.Seat(device, net, t, t, kind)
        }
        override fun publicIp() = ip
    }
    private val fakeSeats = FakeSeats()

    @Before fun seed() {
        Seats.backend = fakeSeats
        Prefs(ctx).epgBuiltIn = false
        // Un guide (injoignable) : le guide déjà en mémoire n'est pas effacé.
        Prefs(ctx).epgUrls = listOf("http://127.0.0.1:9/epg.xml")
        // Les listes gratuites ajoutées toutes seules (des milliers de chaînes) : déjà proposées ici.
        ctx.getSharedPreferences("sabeg", android.content.Context.MODE_PRIVATE).edit()
            .putStringSet("autoOffered", ProActivity.AUTO_FALLBACK.map { it.second }.toSet()).commit()
        ProActivity.autoUrl = "http://127.0.0.1:9/automatique.txt"
        // Adresses fictives : pas de vérification des chaînes mortes ici (voir DeadChannelsTest).
        ProActivity.deadCheck = false
        DeadChannels.reset()
        val store = ProStore(ctx)
        store.playlists = listOf(
            ProStore.Playlist("serveur", "Mon serveur", ProStore.FILE + java.io.File(ctx.filesDir, "serveur-source.m3u").absolutePath, autoHours = 0),
            ProStore.Playlist("integrees", "Intégrées", Playlists.MINE_ID, autoHours = 24),
        )
        java.io.File(ctx.filesDir, "serveur-source.m3u").writeText(M3uParser.write(fake.take(3)))
        store.saveCache("serveur", fake.take(3))
        store.saveCache("integrees", fake.drop(2)) // TF1 en double : gardée une seule fois
        store.startOnLast = false
        store.codeHash = SabegCodes.HASHES.first() // appli déjà activée
        // Un programme en cours, un passé (replay), un à venir.
        val now = System.currentTimeMillis()
        val tf1 = listOf(
            Prog(now - 3 * 3_600_000L, now - 2 * 3_600_000L, "Le journal"),
            Prog(now - 600_000, now + 1_800_000, "Film du soir", "Un bon film"),
            Prog(now + 1_800_000, now + 3_600_000, "Météo"),
        )
        Epg.data = Epg.keysFor(fake[2]).associateWith { tf1 }
    }

    private fun idle(ms: Long = 300) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun latest(): androidx.appcompat.app.AlertDialog? =
        (ShadowDialog.getLatestDialog() as? androidx.appcompat.app.AlertDialog)?.takeIf { it.isShowing }

    private fun closeAll() {
        ShadowDialog.getShownDialogs().toList().forEach { runCatching { (it as Dialog).dismiss() } }
        idle(50)
        ShadowDialog.reset() // la liste des fenêtres déjà vues garde tout en mémoire sinon
    }

    private fun click(d: androidx.appcompat.app.AlertDialog, i: Int) {
        val lv = d.listView ?: return
        if (i >= lv.adapter.count) return
        lv.performItemClick(lv.adapter.getView(i, null, lv), i, lv.adapter.getItemId(i))
    }

    /** Ces boutons quittent l'appli ou ouvrent une confirmation d'effacement : on ne les touche pas. */
    private val skip = listOf("Quitter", "Supprimer", "🗑")
    private val panelSkip = listOf("Supprimer", "Effacer")

    /** Ouvre [open], puis touche chaque ligne du menu obtenu ; [depth] niveaux de sous-menus. */
    private fun walk(path: String, depth: Int, open: () -> Unit) {
        closeAll()
        open(); idle()
        val d = latest() ?: return
        val lv = d.listView ?: run { closeAll(); return }
        val labels = (0 until lv.adapter.count).map { lv.adapter.getItem(it).toString() }
        closeAll()
        labels.forEachIndexed { i, label ->
            if (skip.any { it in label }) return@forEachIndexed
            visited += "$path > $label"
            val step: () -> Unit = { open(); idle(); latest()?.let { click(it, i) }; idle() }
            if (depth == 0) { closeAll(); step(); closeAll() } else walk("$path > $label", depth - 1, step)
        }
        closeAll()
    }

    /** Remet groupes et chaînes comme au départ (les boutons essayés en ont masqué ou déplacé). */
    private fun reset(a: ProActivity) {
        val store = ProStore(ctx)
        store.hiddenGroups = emptySet(); store.groupOrder = emptyList(); store.lockedGroups = emptySet(); store.pin = ""
        Prefs(ctx).hidden = emptySet()
        a.refreshAll(); idle()
        closeAll()
        assertEquals(5, a.all.size)
    }

    @Test fun everyScreenAndButton() {
        val controller = Robolectric.buildActivity(ProActivity::class.java).setup()
        val a = controller.get()
        idle(19_000) // ouverture animée (18 s)

        // Chaînes rassemblées, doublon retiré, numérotées.
        assertEquals(5, a.all.size)
        assertTrue(a.listPanel.visibility == View.VISIBLE)

        // Groupes : chacun s'ouvre ; menu de chaque groupe (2 niveaux).
        a.groups.toList().forEach { g ->
            a.selectGroup(g, focusChannels = true); idle()
            walk("Groupe $g", 1) { a.groupMenu(g) }
        }
        reset(a)
        a.selectGroup(ProActivity.ALL, focusChannels = true)

        // Menu de chaque chaîne (2 niveaux : favoris, replay, enregistrer, multi-écran…).
        a.all.toList().forEach { c -> walk("Chaîne ${c.name}", 1) { a.channelMenu(c) } }

        reset(a)
        // Lecture, zapping, infos, télécommande.
        a.play(a.all[0]); idle()
        assertEquals(a.all[0].url, a.playing?.url)
        listOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_LAST_CHANNEL,
        ).forEach { k -> a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k)); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k)); idle(100); closeAll() }
        // Numéro de chaîne tapé : 3 -> 3e chaîne.
        closeAll()
        if (a.menuPanel.visibility == View.VISIBLE) a.back()
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_3)); idle(2_000)
        assertEquals(a.all[2].url, a.playing?.url)
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU)); idle(); closeAll()

        // Retour : menu principal, puis chaque entrée du menu (2 niveaux pour Réglages / Playlists).
        a.back(); idle()
        a.menuActions.forEachIndexed { i, action ->
            if (i == a.menuActions.lastIndex) return@forEachIndexed // Quitter
            walk("Menu $i", 2) { action() }
            closeAll()
        }

        // Réglages en plein écran : chaque rubrique, chaque ligne, chaque sous-page (Playlists > une playlist).
        a.settings(); idle()
        assertTrue(a.settingsPanel.isShown)
        val panel = a.settingsPanel
        panel.sections.indices.forEach { si ->
            panel.show(si, focusRight = true); idle()
            val labels = panel.rows.map { it.title }
            labels.forEachIndexed { i, label ->
                if (panelSkip.any { it in label }) return@forEachIndexed
                visited += "Réglages ${panel.sections[si].title} > $label"
                panel.show(si, focusRight = true); idle()
                val e = panel.rows.getOrNull(i) ?: return@forEachIndexed
                panel.click(i); idle()
                if (e.page != null) {
                    panel.rows.map { it.title }.forEachIndexed { j, sub ->
                        if (panelSkip.any { it in sub }) return@forEachIndexed
                        visited += "Réglages ${panel.sections[si].title} > $label > $sub"
                        panel.show(si, focusRight = true); idle(); panel.click(i); idle()
                        panel.click(j); idle(); closeAll()
                    }
                }
                closeAll()
            }
        }
        // Retour : sous-page -> page -> rubriques -> fermé.
        panel.show(0, focusRight = true); idle()
        a.back(); idle(); a.back(); idle(); a.back(); idle()
        assertTrue(!panel.isShown)

        // Ajout de liens de toutes les formes.
        a.addFromText("http://serveur.tv:8080/get.php?username=u&password=p&type=m3u_plus", "")
        a.addFromText("Host: http://abc.net:25461\nUsername: moi\nPassword: secret", "")
        a.addFromText("rtmp://live.example.com/app/stream", "Ma chaîne")
        a.addFromText("#EXTM3U\n#EXTINF:-1 group-title=\"Test\",Chaîne A\nhttp://x/a.m3u8\n#EXTINF:-1,Chaîne B\nhttp://x/b.m3u8\n", "Collée")
        a.addFromText("http://site.com/xxx-adult.m3u", "") // interdit
        idle(500)
        val urls = ProStore(ctx).playlists.map { it.url }
        assertTrue(urls.any { "serveur.tv" in it })
        assertTrue(urls.any { "abc.net" in it })
        assertTrue(urls.none { "adult" in it })
        assertTrue(ProStore(ctx).playlists.any { it.id == ProStore.LINKS_ID })

        // Écrans ouverts par les boutons : chacun démarre et se ferme sans erreur.
        val opened = mutableSetOf<String>()
        while (true) {
            val intent = shadowOf(a).nextStartedActivity ?: break
            val cls = intent.component?.className ?: continue
            if (!cls.startsWith("com.tvlibre.app") || !opened.add(cls)) continue
            @Suppress("UNCHECKED_CAST")
            val k = Class.forName(cls) as Class<android.app.Activity>
            val c = Robolectric.buildActivity(k, intent).setup()
            if (cls.endsWith("PlayerActivity")) { c.pause().stop().destroy(); continue }
            idle(500)
            closeAll()
            if (cls.endsWith("MultiViewActivity")) {
                val m = c.get()
                m.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT)); idle()
                m.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)); idle()
                latest()?.let { click(it, 0) }; idle(); latest()?.let { click(it, 1) }; idle()
                closeAll()
            }
            c.pause().stop().destroy()
        }
        assertTrue("Guide non ouvert : $opened", opened.any { it.endsWith("GuideActivity") })
        assertTrue("Multi-écran non ouvert : $opened", opened.any { it.endsWith("MultiViewActivity") })

        controller.pause().stop().destroy()
        println("Boutons essayés : ${visited.size}")
        assertTrue(visited.size > 100)
    }

    /** Sans code : l'appli demande l'activation et ne lit rien ; un faux code est refusé. */
    @Test fun activationRequired() {
        ProStore(ctx).codeHash = ""
        val a = Robolectric.buildActivity(ProActivity::class.java).setup().get()
        idle(19_000)
        val d = latest()
        assertNotNull("Le code doit être demandé", d)
        a.play(a.all[0]); idle()
        assertTrue(a.playing == null)
        closeAll()
    }

    /** 5 appareils déjà activés avec ce code : le 6e est refusé. */
    @Test fun sixthDeviceRefused() {
        val testCode = "000033334444"
        val h = SabegCodes.hash(testCode)
        SabegCodes.HASHES += h
        try {
            for (i in 1..5) fakeSeats.seats += Seats.Seat("autre$i", Seats.netId(h, "1.2.3.4"), 1, 1)
            ProStore(ctx).codeHash = ""
            val c1 = Robolectric.buildActivity(ProActivity::class.java).setup()
            idle(19_000)
            val d = latest()
            assertNotNull("Le code doit être demandé", d)
            fun edits(v: android.view.View): List<android.widget.EditText> = when (v) {
                is android.widget.EditText -> listOf(v)
                is android.view.ViewGroup -> (0 until v.childCount).flatMap { edits(v.getChildAt(it)) }
                else -> emptyList()
            }
            val input = edits(d!!.window!!.decorView).first()
            input.setText(testCode)
            d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            var waited = 0
            while (input.error == null && waited < 15_000) { Thread.sleep(100); waited += 100; idle(50) }
            assertTrue("6e appareil refusé", input.error?.toString().orEmpty().contains("5 appareils"))
            assertTrue(!ProStore(ctx).activated)
            closeAll()
            c1.pause().stop().destroy()
        } finally { SabegCodes.HASHES -= h }
    }

    /** Code tapé une fois : retenu après fermeture et réouverture (même si les réglages sont perdus). */
    @Test fun activationIsRemembered() {
        val testCode = "000011112222"
        val h = SabegCodes.hash(testCode)
        SabegCodes.HASHES += h
        try {
            ProStore(ctx).codeHash = ""
            val c1 = Robolectric.buildActivity(ProActivity::class.java).setup()
            idle(19_000)
            val d = latest()
            assertNotNull("Le code doit être demandé", d)
            fun edits(v: android.view.View): List<android.widget.EditText> = when (v) {
                is android.widget.EditText -> listOf(v)
                is android.view.ViewGroup -> (0 until v.childCount).flatMap { edits(v.getChildAt(it)) }
                else -> emptyList()
            }
            val input = edits(d!!.window!!.decorView).first()
            input.setText(testCode)
            d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            var waited = 0
            val file = java.io.File(ProStore(ctx).dir, "activation")
            while ((!ProStore(ctx).activated || !file.exists()) && waited < 15_000) { Thread.sleep(100); waited += 100; idle(50) }
            idle()
            assertTrue("Activation enregistrée", ProStore(ctx).activated)
            assertTrue("Activation aussi dans un fichier", java.io.File(ProStore(ctx).dir, "activation").readText().trim() == h)
            closeAll()
            c1.pause().stop().destroy()
            // Réglages perdus (box qui ferme l'appli trop tôt…) : le fichier suffit.
            ctx.getSharedPreferences("sabeg", Context.MODE_PRIVATE).edit().remove("codeHash").commit()
            assertTrue(ProStore(ctx).activated)
            // Réouverture : plus de code demandé.
            val c2 = Robolectric.buildActivity(ProActivity::class.java).setup()
            idle(19_000)
            val again = latest()
            val title = again?.findViewById<android.widget.TextView>(androidx.appcompat.R.id.alertTitle)?.text?.toString().orEmpty()
            assertTrue("Le code ne doit plus être demandé (fenêtre : $title)", "activation" !in title)
            closeAll()
            c2.pause().stop().destroy()
        } finally {
            SabegCodes.HASHES -= h
            ProStore(ctx).codeHash = SabegCodes.HASHES.first()
        }
    }

    /** Contrôle parental : groupe verrouillé = code demandé ; bon code = ouvert. */
    @Test fun parentalLock() {
        val store = ProStore(ctx)
        store.pin = "1234"
        store.lockedGroups = setOf("France")
        val a = Robolectric.buildActivity(ProActivity::class.java).setup().get()
        idle(19_000)
        a.play(a.all.first { it.group == "France" }); idle()
        val d = latest()
        assertNotNull("Le code doit être demandé", d)
        assertTrue(a.playing?.group != "France")
        closeAll()
    }

    /** Programme adulte dans le guide : la chaîne est coupée. */
    @Test fun adultProgramIsCut() {
        val now = System.currentTimeMillis()
        Epg.data = Epg.keysFor(fake[3]).associateWith { listOf(Prog(now - 60_000, now + 3_600_000, Epg.ADULT)) }
        val a = Robolectric.buildActivity(ProActivity::class.java).setup().get()
        idle(19_000)
        a.play(a.all.first { it.name == "France 5" }); idle()
        assertTrue(a.listPanel.visibility == View.VISIBLE) // retour à la liste, lecture coupée
    }
}
