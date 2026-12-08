package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VodTest {
    private val c = Xtream.Code("http://serveur.net:8080", "ali", "x9y8")

    @Test fun origines() {
        assertEquals(Vod.FR, Vod.origin("FR | FILMS 2024"))
        assertEquals(Vod.FR, Vod.origin("VOSTFR Séries"))
        assertEquals(Vod.US, Vod.origin("NETFLIX US"))
        assertEquals(Vod.US, Vod.origin("EN - Action"))
        assertEquals(Vod.AR, Vod.origin("AR | Ramadan 2026"))
        assertEquals(Vod.AR, Vod.origin("مسلسلات رمضان"))
        assertEquals(Vod.AR, Vod.origin("Séries", "مسلسل الهيبة"))
        assertEquals(Vod.OTHER, Vod.origin("TR | Diziler"))
    }

    @Test fun filmsXtream() {
        val cats = Vod.categories("""[{"category_id":"1","category_name":"FR | Films"},{"category_id":"2","category_name":"XXX"}]""")
        val list = Vod.movies(c, """[
            {"stream_id":10,"name":"Le Film","stream_icon":"http://i/p.jpg","category_id":"1","container_extension":"mkv","year":"2024"},
            {"stream_id":11,"name":"Adulte","category_id":"2"},
            {"stream_id":12,"name":"Autre","category_id":"1","is_adult":"1"}
        ]""", cats)
        assertEquals(1, list.size)
        val f = list[0]
        assertEquals("http://serveur.net:8080/movie/ali/x9y8/10.mkv", f.url)
        assertEquals(Vod.FR, f.origin); assertEquals("FR | Films", f.category); assertTrue(f.direct)
    }

    @Test fun seriesEtEpisodes() {
        val s = Vod.series(c, """[{"series_id":"5","name":"Ma Série","cover":"http://i/c.jpg","category_id":"3"}]""", mapOf("3" to "US | Séries")).single()
        assertEquals(Vod.US, s.origin)
        assertEquals("http://serveur.net:8080/player_api.php?username=ali&password=x9y8&action=get_series_info&series_id=5", s.url)
        val eps = Vod.episodes(c, """{"info":{},"episodes":{"2":[{"id":"201","episode_num":1,"title":"S2E1","container_extension":"mp4","season":2}],
            "1":[{"id":"102","episode_num":2,"title":"S1E2","container_extension":"mkv"},{"id":"101","episode_num":1,"title":"S1E1","container_extension":"mkv"}]}}""")
        assertEquals(listOf("S1E1", "S1E2", "S2E1"), eps.map { it.title })
        assertEquals("http://serveur.net:8080/series/ali/x9y8/101.mkv", eps[0].url)
        // Certains serveurs donnent une liste au lieu d'un objet
        assertEquals(1, Vod.episodes(c, """{"episodes":[[{"id":"9","episode_num":1,"title":"A"}]]}""").size)
    }

    @Test fun listeM3u() {
        val items = Vod.fromChannels(listOf(
            Channel("Film A", "http://s/movie/u/p/1.mp4", group = "FR Films"),
            Channel("Série B S01E01", "http://s/series/u/p/2.mkv", group = "AR Séries"),
            Channel("TF1", "http://s/live/1.ts", group = "France"),
        ))
        assertEquals(2, items.size)
        assertEquals(Vod.Kind.SERIES, items[1].kind); assertTrue(items[1].direct)
        assertEquals(listOf(Vod.FR, Vod.AR), Vod.byOrigin(items).map { it.first })
    }
}
