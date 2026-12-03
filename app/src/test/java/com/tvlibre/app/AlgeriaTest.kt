package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlgeriaTest {
    @Test
    fun builtinListParses() {
        val list = M3uParser.parse(Playlists.ALGERIA_M3U)
        assertEquals("Programme National (TV1)", list.first().name)
        assertTrue(list.all { it.group == "Algérie" && it.url.startsWith("http") })
        assertTrue(list.any { it.name == "Ennahar TV" } && list.any { it.name == "Echorouk TV" })
        // Aucune vidéo YouTube dans les chaînes algériennes : seulement des flux directs.
        assertTrue(list.all { c -> StreamUrl.alternatives(c.url).none { StreamUrl.isWeb(it) } })
    }

    @Test
    fun alternativesAndHeaders() {
        val url = "https://a/x.m3u8|Referer=https://site/ || https://b/y.m3u8"
        val alts = StreamUrl.alternatives(url)
        assertEquals(2, alts.size)
        assertEquals("https://a/x.m3u8" to mapOf("Referer" to "https://site/"), StreamUrl.split(alts[0]))
        assertEquals("https://b/y.m3u8" to emptyMap<String, String>(), StreamUrl.split(alts[1]))
    }

    @Test
    fun vlcRefererIsKept() {
        val m3u = "#EXTM3U\n#EXTINF:-1,TV2\n#EXTVLCOPT:http-referrer=https://entv.dz/\nhttp://h/i.m3u8\n"
        assertEquals("http://h/i.m3u8|Referer=https://entv.dz/", M3uParser.parse(m3u).single().url)
    }
}

class AdultFilterTest {
    @Test
    fun adultChannelsRemoved() {
        fun c(n: String, g: String = "Autres") = Channel(name = n, url = "http://x/$n", group = g)
        val list = listOf(c("France 2"), c("Canal+"), c("Playboy TV"), c("Film 18+"), c("X", "XXX"), c("Hot Club"),
            c("Erotic TV"), c("Gulli", "Kids"), c("Sexy Hot"), c("Adult Swim"), c("Arte"))
        assertEquals(listOf("France 2", "Canal+", "Gulli", "Arte"), Playlists.noAdult(list).map { it.name })
    }
}

class WebLiveTest {
    @Test
    fun youtubeListParsesAndOpensOutside() {
        val list = M3uParser.parse(Playlists.WEB_M3U)
        assertTrue(list.size >= 15 && list.all { StreamUrl.isWeb(it.url) && it.group == Playlists.WEB_GROUP })
        assertEquals(list.size, list.map { Tnt.key(it.name) }.distinct().size)
        assertTrue(StreamCheck.works("https://www.youtube.com/c/FRANCE24/live"))
    }
}

class DirectVideoTest {
    @Test
    fun tsLinksAreDirectVideos() {
        assertTrue(StreamUrl.isDirectVideo("http://host:8080/live/user/pass/1234.ts"))
        assertTrue(StreamUrl.isDirectVideo("https://a/b/film.MP4?token=1"))
        assertTrue(!StreamUrl.isDirectVideo("https://a/playlist.m3u"))
        assertTrue(!StreamUrl.isDirectVideo("https://a/live/index.m3u8"))
        val list = M3uParser.parse("#EXTM3U\n#EXTINF:-1,Chaîne TS\nhttp://h/x/1.ts\n")
        assertEquals("http://h/x/1.ts", list.single().url)
    }
}

class WebLinkSafetyTest {
    @org.junit.Test
    fun onlyRealYoutubeDailymotionOverHttp() {
        org.junit.Assert.assertTrue(StreamUrl.isWeb("https://www.youtube.com/watch?v=x"))
        org.junit.Assert.assertTrue(StreamUrl.isWeb("https://youtu.be/x"))
        org.junit.Assert.assertTrue(StreamUrl.isWeb("https://www.dailymotion.com/video/x"))
        org.junit.Assert.assertFalse(StreamUrl.isWeb("https://fauxyoutube.com/x"))
        org.junit.Assert.assertFalse(StreamUrl.isWeb("https://youtube.com.evil.net/x"))
        org.junit.Assert.assertFalse(StreamUrl.isWeb("intent://youtube.com/#Intent;end"))
        org.junit.Assert.assertFalse(StreamUrl.isWeb("https://youtube.com@evil.net/x"))
    }

    @org.junit.Test
    fun algerianChannelsHaveLogos() {
        val list = M3uParser.parse(Playlists.ALGERIA_M3U)
        org.junit.Assert.assertTrue(list.all { it.logo.startsWith("https://") && it.tvgId.endsWith(".dz") })
    }
}

class HlsGuessTest {
    @org.junit.Test
    fun extensionlessAndM3u8AreHls() {
        org.junit.Assert.assertTrue(StreamUrl.isHls("https://x.site/api/free/tv1"))
        org.junit.Assert.assertTrue(StreamUrl.isHls("https://x/a/playlist.m3u8?token=1|Referer=https://y/"))
        org.junit.Assert.assertFalse(StreamUrl.isHls("http://x/live/1.ts"))
        org.junit.Assert.assertFalse(StreamUrl.isHls("http://x/film.mp4"))
    }
}

class XumoTest {
    private fun ch(name: String, group: String, url: String = "https://d.cloudfront.net/1/hls/playlist.m3u8?a=[IFA]") =
        Channel(name = name, url = url, group = group, tvgId = "XUMO_1")

    @org.junit.Test
    fun keepsEnglishDropsSpanishAndBein() {
        val out = Playlists.xumo(listOf(
            ch("CBS News 24/7", "XUMO🇺🇸: News"),
            ch("Telemundo Al Día", "XUMO🇺🇸: Latino"),
            ch("beIN SPORTS XTRA", "XUMO🇺🇸: Sports"),
            ch("Noticias Telemundo Ahora", "XUMO🇺🇸: News"),
        ))
        org.junit.Assert.assertEquals(listOf("CBS News 24/7"), out.map { it.name })
        org.junit.Assert.assertEquals("Xumo – News", out[0].group)
        org.junit.Assert.assertFalse(out[0].url.contains("["))
    }
}

class LanguageRulesTest {
    @org.junit.Test
    fun sportKeptAndMirror() {
        org.junit.Assert.assertTrue(Playlists.isSport(Channel(name = "TRT Spor", url = "u", group = "Sports")))
        org.junit.Assert.assertTrue(Playlists.isSport(Channel(name = "Polsat Sport News", url = "u", group = "Autres")))
        org.junit.Assert.assertFalse(Playlists.isSport(Channel(name = "Rossiya 1", url = "u", group = "General")))
        // 2026-12-03 : sab comprend aussi le berbère -> listes kabyle / tamazight incluses.
        org.junit.Assert.assertTrue(Playlists.LANGUAGE_URLS.any { it.endsWith("/kab.m3u") })
        org.junit.Assert.assertEquals(
            "https://raw.githubusercontent.com/iptv-org/iptv/gh-pages/languages/fra.m3u",
            Playlists.mirror("https://iptv-org.github.io/iptv/languages/fra.m3u"),
        )
        if (BuildConfig.WITH_PRESETS) { // version Google Play : aucune playlist proposée
            org.junit.Assert.assertTrue(Playlists.find(Playlists.MINE_ID)!!.sources.none { it.url == Playlists.XUMO_URL })
            org.junit.Assert.assertEquals("Xumo (VPN USA)", Playlists.find("xumo")!!.label)
            org.junit.Assert.assertNotNull(Playlists.find("ca"))
        }
    }
}

class LangTest {
    @org.junit.Test
    fun frenchFirst() {
        org.junit.Assert.assertEquals("FR · EN · AR", Lang.label(listOf("ara", "eng", "fra")))
        org.junit.Assert.assertEquals("FR · BER", Lang.label(listOf("kab", "fr")))
        val c = Channel(name = "X", url = "http://a/b.m3u8", lang = "FR · AR")
        org.junit.Assert.assertEquals("FR · AR", M3uParser.parse(M3uParser.write(listOf(c))).single().lang)
    }
}

class ArrangeTest {
    @org.junit.Test
    fun arabCountriesGroupedAlgeriaFirstMoroccoLast() {
        fun ch(n: String, g: String) = Channel(name = n, url = n, group = g)
        val out = Playlists.arrange(listOf(
            ch("2M", "TNT Maroc"), ch("France 2", "TNT France"), ch("Watania", "Tunisie"),
            ch("Docs", "Documentaires"), ch("TV1", "Algérie"), ch("Sharjah", "Émirats"), ch("A3", "Algérie"),
        ))
        org.junit.Assert.assertEquals(listOf("France 2", "TV1", "A3", "Watania", "Sharjah", "2M", "Docs"), out.map { it.name })
    }
}
