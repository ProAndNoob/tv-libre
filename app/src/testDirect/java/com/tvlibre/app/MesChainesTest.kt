package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Playlists prêtes : seulement dans la version « direct » (pas dans la version Play Store). */
class MesChainesTest {
    private fun ch(name: String) = Channel(name = name, url = "http://x/$name")

    @org.junit.Before
    fun hd() { Quality.mode = Quality.Mode.HD }

    @Test
    fun algeriaPublicChannelsFirst() {
        val p = Playlists.find(Playlists.MINE_ID)!!
        assertEquals(Playlists.ALGERIA_URL, p.sources[1].url)
        val out = p.sources[2].select(listOf(ch("TV2 (1080p)"), ch("CNA (360p)"), ch("Elwatania TV (1080i)")))
        assertEquals(listOf("CNA (360p)"), out.map { it.name })
        assertEquals("Algérie", out.first().group)
    }

    @Test
    fun euronews() {
        val p = Playlists.find(Playlists.MINE_ID)!!
        assertEquals(listOf("Euronews French (720p)"), p.sources[7].select(listOf(ch("Euronews French (720p)"), ch("CNN"))).map { it.name })
    }

    @Test
    fun saudiQuranSunnah() {
        val ksa = Playlists.find(Playlists.MINE_ID)!!.sources[5]
        assertEquals(listOf("Saudi Quran (1080p)", "Saudi Sunnah (720p)"), ksa.select(listOf(ch("Saudi Sunnah (720p)"), ch("MBC 1"), ch("Saudi Quran (1080p)"))).map { it.name })
    }

    @Test
    fun moroccoPublicFirst() {
        val ma = Playlists.find(Playlists.MINE_ID)!!.sources[4]
        assertEquals(listOf("Al Aoula (720p)", "2M Monde (1080p)", "Chada TV"), ma.select(listOf(ch("Chada TV"), ch("2M Monde (1080p)"), ch("Al Aoula (720p)"))).map { it.name })
    }

    @Test
    fun alJazeera() {
        val qa = Playlists.find(Playlists.MINE_ID)!!.sources[6]
        assertEquals(listOf("Al Jazeera (1080p)", "Al Jazeera Mubasher (720p)"), qa.select(listOf(ch("Al Jazeera Mubasher (720p)"), ch("Qatar TV"), ch("Al Jazeera (1080p)"))).map { it.name })
    }

    @Test
    fun swissAndBelgian() {
        val p = Playlists.find(Playlists.MINE_ID)!!
        assertEquals(listOf("RTS 1 (1080p)", "Léman Bleu"), p.sources[12].select(listOf(ch("Léman Bleu"), ch("RTS 1 (1080p)"))).map { it.name })
        assertEquals("Belgique", p.sources[13].select(listOf(ch("La Une (720p)"))).first().group)
    }

    private fun source(i: Int) = Playlists.find(Playlists.MINE_ID)!!.sources[i]

    @Test
    fun qatarOfficialOnly() {
        val out = source(8).select(TEST_CHANNELS.take(4)).map { it.name }
        assertEquals(listOf("Qatar Television (1080p)", "Al Rayyan (1080p)", "QBC (1080p)"), out)
    }

    @Test
    fun mbcFromShahidOnly() {
        val out = source(9).select(TEST_CHANNELS).map { it.name }
        assertEquals(listOf("MBC 1 (1080p)", "MBC Drama (1080p)"), out)
    }

    @Test
    fun emiratesOfficialOnly() {
        val out = source(11).select(TEST_CHANNELS).map { it.name }
        assertEquals(listOf("Sharjah TV (1080p)", "Al Arabiya (1080p)"), out)
    }

    @Test
    fun freeSportOnly() {
        val out = Playlists.freeSport(TEST_CHANNELS).map { it.name }
        assertEquals(listOf("KTV Sport (1080p)", "beIN SPORTS XTRA (1080p)", "Red Bull TV (1080p)"), out)
        assertEquals(Playlists.SPORT_GROUP, Playlists.freeSport(TEST_CHANNELS).first().group)
    }

    @Test
    fun documentariesOfficialOnly() {
        val list = listOf(
            Channel("Documentary+ (1080p)", "https://ef79.mediatailor.us-west-2.amazonaws.com/v1/master/x/playlist.m3u8"),
            Channel("Terra Mater WILD English (1080p)", "https://amg01775-amg01775c1-amgplt0343.playout.now3.amagi.tv/playlist.m3u8"),
            Channel("Animal Planet (720p)", "http://23.237.104.106:8080/animal/index.m3u8"),
            Channel("Adventure Earth (720p)", "http://1.2.3.4/adventure/index.m3u8"),
        )
        val out = Playlists.documentaries(list)
        assertEquals(listOf("Terra Mater WILD English (1080p)", "Documentary+ (1080p)"), out.map { it.name })
        assertEquals(Playlists.DOC_GROUP, out.first().group)
    }

    @Test
    fun sdAndHdVersionsSdFirst() {
        Quality.both = true
        try {
            val list = listOf(
                ch("France 2 (1080p)"), ch("France 2 (480p)"), ch("France 2 (720p)"),
                ch("TF1 (720p)"), ch("M6 (576p)"),
            )
            val out = Playlists.cleanUp(Quality.bestPerChannel(list).map { it.copy(group = "TNT") })
            assertEquals(listOf("France 2 (480p)", "M6 (576p)", "France 2 (1080p)", "TF1 (720p)"), out.map { it.name })
        } finally {
            Quality.both = false
        }
    }

    @Test
    fun noGeoBlockedInCanada() {
        val ca = source(14)
        val out = ca.select(listOf(ch("CBC News Network (1080p)"), ch("TVA [Geo-blocked]"))).map { it.name }
        assertEquals(listOf("CBC News Network (1080p)"), out)
    }

    @Test
    fun onlyOneBfmAndNoDuplicates() {
        val list = listOf(
            ch("BFM TV (1080p)").copy(group = "TNT"), ch("BFM Lyon (576p)"), ch("BFM2 (1080p)"),
            ch("BFM Business"), ch("BFM TV (576p)").copy(group = "TNT"), ch("TF1").copy(group = "TNT"),
        )
        assertEquals(listOf("BFM TV (1080p)", "BFM TV (576p)", "TF1"), Playlists.onlyOneBfm(list).map { it.name })
        // Depuis le 29/12/2026 les chaînes d'information sont cachées dans les listes fournies.
        assertEquals(listOf("TF1"), Playlists.cleanUp(list).map { it.name })
    }

    @Test
    fun writeThenParseKeepsChannels() {
        val list = listOf(Channel("TF1 (1080p)", "http://a/b.m3u8", "http://l.png", "TNT France", "TF1.fr"))
        assertEquals(list, M3uParser.parse(M3uParser.write(list)))
    }
}

private val TEST_CHANNELS = listOf(
    Channel("Qatar Television (1080p)", "https://qatartv.akamaized.net/hls/live/1/qtv1/master.m3u8"),
    Channel("Al Rayyan (1080p)", "https://alrayyancdn.vidgyor.com/live/index.m3u8"),
    Channel("QBC (1080p)", "https://googlecdn1.alkassdigital.net/livestream/qbc4/main.m3u8"),
    Channel("beIN Sports 1", "https://vg162.adcdsd123321.shop/7.m3u8"),
    Channel("MBC 1 (1080p)", "https://shd-gcp-live.edgenextcdn.net/live/bitmovin-mbc-1-na/x/index.m3u8"),
    Channel("MBC Drama (1080p)", "https://shd-gcp-live.edgenextcdn.net/live/bitmovin-mbc-drama/x/index.m3u8"),
    Channel("MBC Persia (1080p)", "https://shd-gcp-live.edgenextcdn.net/live/bitmovin-mbc-persia/x/index.m3u8"),
    Channel("MBC (1080p)", "https://cdn8.fntvchannel.com/mbc/index.m3u8"),
    Channel("Sharjah TV (1080p)", "https://live.kwikmotion.com/sharjahtvlive/sharjahtv.smil/playlist.m3u8"),
    Channel("Al Arabiya (1080p)", "https://live.alarabiya.net/alarabiapublish/alarabiya.smil/playlist.m3u8"),
    Channel("Dubai TV International (1080p)", "http://185.9.2.18/dubai/index.m3u8"),
    Channel("Sharjah Sports (1080p) [Geo-blocked]", "https://svs.itworkscdn.net/smc4sportslive/smc4tv.smil/playlist.m3u8"),
    Channel("KTV Sport (1080p)", "https://kwtspta.cdn.mangomolo.com/sp/smil:sp.stream.smil/chunklist.m3u8"),
    Channel("beIN SPORTS XTRA (1080p)", "https://bein-xtra-bein.amagi.tv/playlist.m3u8"),
    Channel("Red Bull TV (1080p)", "https://rbmn-live.akamaized.net/hls/live/590964/BoRB-AT/master.m3u8"),
)
