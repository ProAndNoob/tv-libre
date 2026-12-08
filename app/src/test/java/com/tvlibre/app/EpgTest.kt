package com.tvlibre.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpgTest {

    @After fun reset() { Epg.data = emptyMap(); Epg.shiftMs = 0 }

    private val h = 3_600_000L
    private fun t(s: String) = Epg.parseTime(s)!!

    // Format des guides epgshare01 (vérifié le 08/12/2026) + cas difficiles.
    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE tv SYSTEM "xmltv.dtd">
        <tv generator-info-name="test">
          <channel id="France.2.fr">
            <display-name lang="fr">France 2</display-name>
            <icon src="http://x/f2.png"/>
          </channel>
          <channel id="Canal.Algérie.fr"><display-name>Canal Algérie</display-name></channel>
          <channel id="AlJazeera.Arabic.net"><display-name>Al Jazeera</display-name></channel>
          <channel id="Vide.fr"/>
          <channel id="Inconnue.fr"><display-name>Chaîne inconnue</display-name></channel>
          <programme start="20261208190000 +0100" stop="20261208200000 +0100" channel="France.2.fr">
            <title lang="en">News</title>
            <title lang="fr">Le 19/20 &amp; météo</title>
            <sub-title lang="fr">Édition</sub-title>
            <desc lang="fr">L'actualité du jour.</desc>
          </programme>
          <programme start="20261208200000 +0100" stop="20261208210000 +0100" channel="France.2.fr"><title>Journal &#233;t&#xE9;</title></programme>
          <programme start="20261208210000 +0100" stop="20261208230000 +0100" channel="France.2..fr"><title><![CDATA[Film <du soir>]]></title></programme>
          <programme start="20261208180000 +0000" stop="20261208190000 +0000" channel="Canal.Algérie.fr"><title>Akhbar</title></programme>
          <programme start="20261208180000" stop="20261208183000" channel="AlJazeera.Arabic.net"><title lang="ar">نشرة الأخبار</title></programme>
          <programme start="20261208183000 +0000" stop="20261208190000 +0000" channel="AlJazeera.Arabic.net"><title>Late XXX show</title></programme>
          <programme start="20261208180000 +0000" stop="20261208190000 +0000" channel="Inconnue.fr"><title>Rien</title></programme>
        </tv>
    """.trimIndent()

    private val channels = listOf(
        Channel("France 2 HD", "http://a/f2.m3u8", tvgId = "France2.fr@HD"),
        Channel("Canal Algérie (1080p)", "http://a/ca.m3u8", tvgId = "CanalAlgerie.dz"),
        Channel("Al Jazeera", "http://a/aj.m3u8", tvgId = "AlJazeera.qa"),
    )

    private fun load(text: String = xml, from: Long = 0, to: Long = Long.MAX_VALUE): Int {
        val out = HashMap<String, MutableList<Prog>>()
        val n = Epg.parse(StringReader(text), Epg.wanted(channels), from, to, out)
        Epg.data = Epg.finish(out)
        return n
    }

    @Test fun heures() {
        assertEquals(t("20261208180000 +0000"), t("20261208190000 +0100"))
        assertEquals(t("20261208180000 +0000"), t("20261208180000"))
        assertEquals(t("20261208180000 +0000"), t("20261208130000 -0500"))
        assertEquals(t("20261208180000 +0000"), t("202612082000 +02:00"))
        assertNull(Epg.parseTime("2026"))
    }

    @Test fun noms() {
        assertEquals("france2", Epg.norm("France 2 HD (720p) [Geo-blocked]"))
        assertEquals("canalalgerie", Epg.norm("Canal Algérie"))
        assertEquals("canalp", Epg.norm("Canal+"))
        assertEquals("france2", Epg.idStem("France.2.fr"))
        assertEquals("france2", Epg.idStem("France.2..fr"))
        assertEquals("mbc1", Epg.idStem("EN:.MBC.1.sa"))
        assertEquals("tf1", Epg.idStem("TF1.fr@SD"))
        assertEquals("noovo", Epg.idStem("Noovo.ca2"))
        assertEquals("tf1.fr", Epg.normId("TF1.fr@HD"))
    }

    @Test fun lectureEtRapprochement() {
        assertEquals(6, load())
        val f2 = Epg.progs(channels[0])
        assertEquals(3, f2.size)
        assertEquals("Le 19/20 & météo", f2[0].title) // français préféré, entités décodées
        assertEquals("Édition — L'actualité du jour.", f2[0].desc)
        assertEquals("Journal été", f2[1].title)
        assertEquals("Film <du soir>", f2[2].title) // « France.2..fr » rattaché à France 2
        assertEquals("Akhbar", Epg.progs(channels[1]).single().title) // par le nom
        assertEquals("نشرة الأخبار", Epg.progs(channels[2])[0].title)
        assertTrue(Epg.data.values.flatten().none { it.title == "Rien" }) // chaîne absente de la liste : ignorée
    }

    @Test fun adulteMasque() {
        load()
        val p = Epg.progs(channels[2])[1]
        assertTrue(p.adult)
        assertEquals("—", Epg.title(p))
        val (now, _) = Epg.nowNext(channels[2], t("20261208184500 +0000"))
        assertTrue(now!!.adult)
        assertFalse(Epg.matches(channels[2], "XXX", t("20261208184500 +0000")))
    }

    @Test fun enCoursEtSuivant() {
        load()
        val (now, next) = Epg.nowNext(channels[0], t("20261208203000 +0100"))
        assertEquals("Journal été", now!!.title)
        assertEquals("Film <du soir>", next!!.title)
        assertEquals(50, Epg.progress(now, t("20261208203000 +0100")))
        val (n2, x2) = Epg.nowNext(channels[0], t("20261209010000 +0100"))
        assertNull(n2); assertNull(x2)
        // Avant le premier programme : rien en cours, le suivant est le premier.
        val (n3, x3) = Epg.nowNext(channels[0], t("20261208170000 +0000"))
        assertNull(n3); assertEquals("Le 19/20 & météo", x3!!.title)
        assertTrue(Epg.matches(channels[0], "journal", t("20261208203000 +0100")))
    }

    @Test fun decalage() {
        load()
        Epg.shiftMs = h
        val (now, _) = Epg.nowNext(channels[0], t("20261208203000 +0100"))
        assertEquals("Le 19/20 & météo", now!!.title)
        assertEquals(t("20261208190000 +0000"), now.start)
    }

    @Test fun fenetreDeTemps() {
        assertEquals(1, load(from = t("20261208201500 +0100"), to = t("20261208203000 +0100")))
    }

    @Test fun doublonsEtChevauchements() {
        val list = mutableListOf(Prog(0, 10, "a"), Prog(0, 10, "a"), Prog(5, 20, "b"), Prog(20, 30, "c"))
        val res = Epg.finish(mapOf("k" to list))["k"]!!
        assertEquals(listOf("a", "b", "c"), res.map { it.title })
        assertEquals(5, res[0].stop)
    }

    @Test fun premierGuideGagne() {
        val out = HashMap<String, MutableList<Prog>>()
        val owners = HashMap<String, String>()
        val wanted = Epg.wanted(channels)
        Epg.parse(StringReader(xml), wanted, 0, Long.MAX_VALUE, out, owners, "A")
        Epg.parse(StringReader(xml), wanted, 0, Long.MAX_VALUE, out, owners, "B")
        Epg.data = Epg.finish(out)
        assertEquals(3, Epg.progs(channels[0]).size) // pas de doublons du second guide
    }

    @Test fun declarationSansProgrammeNeBloquePas() {
        val out = HashMap<String, MutableList<Prog>>()
        val owners = HashMap<String, String>()
        val wanted = Epg.wanted(channels)
        Epg.parse(StringReader("<tv><channel id=\"France.2.fr\"><display-name>France 2</display-name></channel></tv>"), wanted, 0, Long.MAX_VALUE, out, owners, "A")
        Epg.parse(StringReader(xml), wanted, 0, Long.MAX_VALUE, out, owners, "B")
        Epg.data = Epg.finish(out)
        assertEquals(3, Epg.progs(channels[0]).size)
    }

    @Test fun deuxChainesProchesNeSeMelangentPas() {
        val g = "<tv><channel id=\"AlJazeera.Arabic.net\"><display-name>Al Jazeera Arabic</display-name></channel>" +
            "<channel id=\"AlJazeera.English.net\"><display-name>Al Jazeera English</display-name></channel>" +
            "<programme start=\"20261208180000 +0000\" stop=\"20261208190000 +0000\" channel=\"AlJazeera.Arabic.net\"><title>AR</title></programme>" +
            "<programme start=\"20261208180000 +0000\" stop=\"20261208190000 +0000\" channel=\"AlJazeera.English.net\"><title>EN</title></programme></tv>"
        val chs = listOf(Channel("Al Jazeera", "a"), Channel("Al Jazeera English", "b"))
        val out = HashMap<String, MutableList<Prog>>()
        Epg.parse(StringReader(g), Epg.wanted(chs), 0, Long.MAX_VALUE, out)
        Epg.data = Epg.finish(out)
        assertEquals(listOf("AR"), Epg.progs(chs[0]).map { it.title })
        assertEquals(listOf("EN"), Epg.progs(chs[1]).map { it.title })
    }

    @Test fun grosFichierEnContinu() {
        // 30 000 programmes de chaînes inconnues + 1 utile à la fin : lu sans tout garder en mémoire.
        val sb = StringBuilder("<tv>\n<channel id=\"France.2.fr\"><display-name>France 2</display-name></channel>\n")
        repeat(30_000) { sb.append("<programme start=\"20261208180000 +0000\" stop=\"20261208190000 +0000\" channel=\"X$it.fr\"><title>t$it</title><desc>").append("d".repeat(200)).append("</desc></programme>\n") }
        sb.append("<programme start=\"20261208180000 +0000\" stop=\"20261208190000 +0000\" channel=\"France.2.fr\"><title>Fin</title></programme></tv>")
        assertEquals(1, load(sb.toString()))
        assertEquals("Fin", Epg.progs(channels[0]).single().title)
    }

    @Test fun compressionGzEtZip() {
        val bytes = xml.toByteArray()
        val gz = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(bytes) } }.toByteArray()
        val zip = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("guide.xml")); z.write(bytes); z.closeEntry() } }.toByteArray()
        for (b in listOf(bytes, gz, zip)) {
            val text = Archive.stream(ByteArrayInputStream(b)).reader().readText()
            assertEquals(6, load(text))
        }
    }

    @Test fun enregistrement() {
        load()
        val sb = StringBuilder()
        Epg.write(Epg.data, sb)
        val back = Epg.read(sb.lineSequence())
        assertEquals(Epg.data, back)
    }

    @Test fun enTeteDeLaPlaylist() {
        assertEquals(listOf("https://a/g.xml.gz", "https://b/h.xml"), M3uParser.epgUrls("#EXTM3U url-tvg=\"https://a/g.xml.gz,https://b/h.xml\"\n#EXTINF:-1,A\nhttp://x"))
        assertEquals(listOf("https://exemple.com/guide.xml"), M3uParser.epgUrls("﻿#EXTM3U x-tvg-url=\"https://exemple.com/guide.xml\""))
        assertTrue(M3uParser.epgUrls("#EXTINF:-1,A\nhttp://x").isEmpty())
    }

    @Test fun texte() {
        val p = Prog(t("20261208190000 +0000"), t("20261208200000 +0000"), "Journal")
        assertNotNull(EpgText.span(p))
        assertEquals("encore 30 min", EpgText.left(p, t("20261208193000 +0000")))
        assertEquals("encore 1 h 05", EpgText.left(p.copy(stop = p.stop + 35 * 60_000), t("20261208193000 +0000")))
    }
}
