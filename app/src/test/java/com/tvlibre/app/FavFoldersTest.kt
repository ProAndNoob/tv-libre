package com.tvlibre.app

import com.tvlibre.app.FavFolders.Folder
import org.junit.Assert.assertEquals
import org.junit.Test

/** Favoris en dossiers (Français, Arabe, Sport, Cinéma) et déplacement d'une chaîne. */
class FavFoldersTest {
    private fun ch(name: String, group: String = "", url: String = "http://x/$name.m3u8", lang: String = "") = Channel(name, url, group = group, lang = lang)

    @Test fun rightFolderProposedFirst() {
        assertEquals(Folder.SPORT, FavFolders.guess(ch("beIN SPORTS XTRA", "Sport")))
        assertEquals(Folder.SPORT, FavFolders.guess(ch("Al Kass One", "QA | Qatar")))
        assertEquals(Folder.SPORT, FavFolders.guess(ch("الرياضية", "DZ | Algérie")))
        assertEquals(Folder.CINEMA, FavFolders.guess(ch("Action Movies", "Films")))
        assertEquals(Folder.CINEMA, FavFolders.guess(ch("Inception", "🎬 FR | Action", "http://s/movie/u/p/12.mkv")))
        assertEquals(Folder.CINEMA, FavFolders.guess(ch("MBC 2", "AR | Cinéma")))
        assertEquals(Folder.FR, FavFolders.guess(ch("TF1", "FR | TNT")))
        assertEquals(Folder.FR, FavFolders.guess(ch("France 24 Français", "News")))
        assertEquals(Folder.AR, FavFolders.guess(ch("France 24 Arabic", "News")))
        assertEquals(Folder.AR, FavFolders.guess(ch("Echorouk TV", "DZ | Algérie")))
        assertEquals(Folder.AR, FavFolders.guess(ch("الجزيرة", "")))
        assertEquals(Folder.FR, FavFolders.guess(ch("Canal Algérie", "Algérie", lang = "FR")))
    }

    @Test fun foldersSavedAndRead() {
        val m = mapOf("http://a" to "sport", "http://b|x" to "fr", "http://c" to "nimporte")
        assertEquals(mapOf("http://a" to "sport", "http://b|x" to "fr"), FavFolders.decode(FavFolders.encode(m)))
    }

    @Test fun tenthMovedToFourth() {
        val l = (1..10).map { "c$it" }
        val moved = FavFolders.move(l, 9, 3)
        assertEquals(listOf("c1", "c2", "c3", "c10", "c4", "c5", "c6", "c7", "c8", "c9"), moved)
    }

    @Test fun moveInsideFolderKeepsOthersInPlace() {
        // Tous : s1 f1 s2 f2 s3 ; dossier Sport = s1 s2 s3 ; on remonte s3 en tête.
        val all = listOf("s1", "f1", "s2", "f2", "s3")
        assertEquals(listOf("s3", "f1", "s1", "f2", "s2"), FavFolders.reorder(all, listOf("s3", "s1", "s2")))
    }

    @Test fun orderChosenThenArrival() {
        assertEquals(listOf("b", "a", "c"), FavFolders.ordered(listOf("a", "b", "c"), listOf("b", "z")))
    }

    @Test fun listsWrittenByUser() {
        val names = mapOf("u1" to "Kids", "fr" to "Mes chaînes FR")
        assertEquals("u2", FavFolders.newKey(names))
        assertEquals(names, FavFolders.decodeNames(FavFolders.encodeNames(names + ("bad" to "x"))))
        assertEquals(mapOf("http://k" to "u1"), FavFolders.decode(FavFolders.encode(mapOf("http://k" to "u1"))))
        // « Kids » et « Docu » reconnus comme genres (la chaîne pour enfants est proposée dans Kids).
        assertEquals(ProGroups.genre("FR | Jeunesse"), ProGroups.genre("Kids"))
        assertEquals(ProGroups.genre("Discovery"), ProGroups.genre("Docu"))
    }
}
