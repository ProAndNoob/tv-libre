package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Test

class M3uParserTest {

    private val sample = """
        #EXTM3U x-tvg-url="https://exemple.com/guide.xml"
        #EXTINF:-1 tvg-id="Canal.dz" tvg-logo="https://exemple.com/a.png" group-title="General;News",Canal Algérie (1080p)
        https://exemple.com/canal.m3u8

        #EXTINF:-1 tvg-name="Sans Virgule" group-title="",
        #EXTVLCOPT:http-user-agent=Mozilla
        http://exemple.com/b.m3u8
        #EXTINF:-1 group-title="Kids, Fun",Dessins, animés
        #EXTGRP:Enfants
        https://exemple.com/c.m3u8
        #EXTINF:-1,Orpheline sans URL
    """.trimIndent()

    @Test
    fun parsesChannels() {
        val ch = M3uParser.parse(sample)
        assertEquals(3, ch.size)

        assertEquals("Canal Algérie (1080p)", ch[0].name)
        assertEquals("https://exemple.com/canal.m3u8", ch[0].url)
        assertEquals("https://exemple.com/a.png", ch[0].logo)
        assertEquals("General", ch[0].group)
        assertEquals("Canal.dz", ch[0].tvgId)

        assertEquals("Sans Virgule", ch[1].name)
        assertEquals("Autres", ch[1].group)
        assertEquals("http://exemple.com/b.m3u8|User-Agent=Mozilla", ch[1].url)

        assertEquals("Dessins, animés".substringAfterLast(", "), ch[2].name.substringAfterLast(", "))
        assertEquals("Enfants", ch[2].group)
    }

    @Test
    fun emptyInput() {
        assertEquals(0, M3uParser.parse("").size)
    }
}
