package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VodShelvesTest {
    private fun item(kind: Vod.Kind, name: String, cat: String) =
        Vod.Item(kind, name, "", cat, Vod.origin(cat, name), "http://x/$name")

    @Test fun defaultsWhenNothingSaved() {
        val d = VodShelves.decode(null)
        assertEquals(listOf("Films", "Séries", "Séries arabes", "Séries françaises", "Documentaires"), d.map { it.name })
        assertEquals(d, VodShelves.decode(""))
    }

    @Test fun encodeDecodeKeepsEverything() {
        val list = VodShelves.DEFAULTS.map { if (it.id == "docs") it.copy(name = "Docs\tà moi", sources = listOf("http://a/list.m3u", "http://s:8080/get.php?username=u&password=p&type=m3u_plus")) else it } +
            VodShelves.Shelf("r6", "🍿", "Ramadan", VodShelves.Show.ALL)
        val back = VodShelves.decode(VodShelves.encode(list))
        assertEquals(6, back.size)
        assertEquals("Docs à moi", back[4].name)
        assertEquals(2, back[4].sources.size)
        assertEquals(VodShelves.Show.ALL, back[5].show)
        assertEquals("r7", VodShelves.newId(back))
    }

    @Test fun pastedXtreamMessageBecomesLink() {
        val s = VodShelves.source("URL: http://serveur.tv:8080\nUsername: moi\nPassword: 1234")!!
        assertTrue(s.contains("get.php") && s.contains("username=moi"))
        assertEquals("🔑 serveur.tv:8080 · moi", VodShelves.label(s))
        assertEquals("http://site.com/films.m3u", VodShelves.source("http://site.com/films.m3u"))
        assertNull(VodShelves.source("bonjour tout le monde"))
        assertTrue(!VodShelves.label(s).contains("1234"))
    }

    @Test fun selectByShow() {
        val items = listOf(
            item(Vod.Kind.MOVIE, "Inception", "EN | MOVIES"),
            item(Vod.Kind.SERIES, "Bab El Hara", "AR | مسلسلات"),
            item(Vod.Kind.SERIES, "Lupin", "FR | SERIES"),
            item(Vod.Kind.MOVIE, "Planète Terre", "FR | DOCUMENTAIRES"),
        )
        fun names(id: String) = VodShelves.select(VodShelves.DEFAULTS.first { it.id == id }, items).map { it.name }
        assertEquals(listOf("Inception", "Planète Terre"), names("films"))
        assertEquals(listOf("Bab El Hara"), names("series-ar"))
        assertEquals(listOf("Lupin"), names("series-fr"))
        assertEquals(listOf("Planète Terre"), names("docs"))
        // Serveur ajouté exprès mais catégories mal nommées : tout est montré.
        val own = VodShelves.DEFAULTS.first { it.id == "docs" }.copy(sources = listOf("http://a"))
        assertEquals(1, VodShelves.select(own, listOf(items[0])).size)
    }

    @Test fun ownM3uLinesAllCount() {
        val chs = M3uParser.parse("#EXTM3U\n#EXTINF:-1 group-title=\"Ramadan 2026\",Episode 1\nhttp://a/1.mp4\n")
        assertEquals(0, Vod.fromChannels(chs).size)
        assertEquals(Vod.Kind.SERIES, Vod.fromChannels(chs, Vod.Kind.SERIES).single().kind)
    }
}
