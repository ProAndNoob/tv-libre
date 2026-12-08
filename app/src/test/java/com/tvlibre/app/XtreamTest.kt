package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XtreamTest {
    private val ok = Xtream.Code("http://serveur.net:8080", "ali", "x9y8")

    @Test fun messageSmarters() {
        val msg = """
            ✅ IPTV Smarters Pro
            Name: Maison
            Username: ali
            Password: x9y8
            URL: http://serveur.net:8080
        """.trimIndent()
        assertEquals(ok, Xtream.parse(msg))
    }

    @Test fun messageFrancaisEtArabe() {
        assertEquals(ok, Xtream.parse("Serveur : serveur.net:8080\nIdentifiant : ali\nMot de passe : x9y8"))
        assertEquals(ok, Xtream.parse("الرابط: http://serveur.net:8080\nاسم المستخدم: ali\nكلمة السر: x9y8"))
        assertEquals(ok, Xtream.parse("Host: serveur.net:8080 User: ali Pass: x9y8"))
        assertEquals(ok, Xtream.parse("DNS ➜ http://serveur.net:8080/\nUSER ➜ ali\nPASS ➜ x9y8"))
    }

    @Test fun liens() {
        assertEquals(ok, Xtream.parse("http://serveur.net:8080/get.php?username=ali&password=x9y8&type=m3u_plus&output=ts"))
        assertEquals(ok, Xtream.parse("serveur.net:8080/player_api.php?username=ali&password=x9y8"))
        assertEquals(ok, Xtream.parse("http://serveur.net:8080/live/ali/x9y8/1234.ts"))
        assertEquals(ok, Xtream.parse("http://serveur.net:8080/ali/x9y8/1234"))
        assertEquals(ok, Xtream.parse("Voici ton lien : http://serveur.net:8080/get.php?username=ali&password=x9y8 merci"))
        assertEquals(ok, Xtream.parse("serveur.net:8080 ali x9y8"))
    }

    @Test fun pasUnCode() {
        assertNull(Xtream.parse("https://iptv-org.github.io/iptv/countries/dz.m3u"))
        assertNull(Xtream.parse("bonjour"))
        assertNull(Xtream.parse("https://exemple.com/chaine/index.m3u8"))
    }

    @Test fun lienM3uEtApi() {
        assertEquals("http://serveur.net:8080/get.php?username=ali&password=x9y8&type=m3u_plus&output=ts", Xtream.m3uUrl(ok))
        assertEquals("http://serveur.net:8080/player_api.php?username=ali&password=x9y8&action=get_live_streams", Xtream.apiUrl(ok, "get_live_streams"))
    }

    @Test fun chainesParApi() {
        val api = mapOf(
            Xtream.apiUrl(ok) to """{"user_info":{"auth":1,"allowed_output_formats":["m3u8","ts"]}}""",
            Xtream.apiUrl(ok, "get_live_categories") to """[{"category_id":"3","category_name":"Algérie"},{"category_id":"9","category_name":"XXX Adult"}]""",
            Xtream.apiUrl(ok, "get_live_streams") to """[
                {"num":1,"name":"Canal Algérie","stream_id":101,"stream_icon":"http://l/a.png","category_id":"3","epg_channel_id":"canal.dz","is_adult":"0"},
                {"num":2,"name":"Chaîne X","stream_id":102,"category_id":"9","is_adult":"0"},
                {"num":3,"name":"Autre","stream_id":103,"category_id":"3","is_adult":1}
            ]""",
        )
        val list = Xtream.liveChannels(ok) { api.getValue(it) }
        assertEquals(1, list.size)
        assertEquals("Canal Algérie", list[0].name)
        assertEquals("http://serveur.net:8080/live/ali/x9y8/101.ts", list[0].url)
        assertEquals("Algérie", list[0].group)
        assertEquals("canal.dz", list[0].tvgId)
    }

    @Test(expected = Xtream.Refused::class) fun mauvaisMotDePasse() {
        Xtream.liveChannels(ok) { if ("action" in it) "[]" else """{"user_info":{"auth":0}}""" }
    }

    @Test fun uniquementM3u8() {
        val list = Xtream.liveFrom(ok, listOf(mapOf("name" to "A", "stream_id" to 5.0, "category_id" to "1")), mapOf("1" to "Info"), "m3u8")
        assertTrue(list[0].url.endsWith("/5.m3u8"))
    }
}
