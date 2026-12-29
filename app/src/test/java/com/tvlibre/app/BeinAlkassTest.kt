package com.tvlibre.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BeinAlkassTest {
    private fun ch(name: String, group: String = "", id: String = "") = Channel(name, "http://a/${name.hashCode()}.ts", group = group, tvgId = id)

    @Test fun reconnus() {
        listOf(
            ch("beIN SPORTS 1 HD"), ch("AR| BEIN SPORTS 2"), ch("BEINSPORTS1"), ch("bein1"), ch("BeIN-Sports 3 FHD"),
            ch("beIN SPORTS MAX 4"), ch("SPORT 1 HD", "BEIN SPORTS"), ch("Sport 1", "", "beINSports1.qa"),
            ch("بي إن سبورت 1"), ch("Al Kass One"), ch("ALKASS TWO HD"), ch("قناة الكأس"), ch("AR | Al-Kass 4"),
        ).forEach { assertTrue(it.toString(), Playlists.isBeinAlkass(it)) }
    }

    @Test fun pasLesAutres() {
        listOf(ch("Beinhart TV"), ch("Canal+ Sport"), ch("RMC Sport 1"), ch("SSC 1"), ch("Kassel TV")).forEach {
            assertFalse(it.toString(), Playlists.isBeinAlkass(it))
        }
    }
}
