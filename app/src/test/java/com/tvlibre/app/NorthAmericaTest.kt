package com.tvlibre.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** USA et Canada cachés, sauf le sport ; les autres pays ne sont jamais touchés. */
class NorthAmericaTest {
    private fun ch(name: String, group: String = "", id: String = "") = Channel(name, "http://a/${name.hashCode()}.m3u8", group = group, tvgId = id)

    @Test fun usaCanadaCaches() {
        listOf(
            ch("CNN", "News", "CNN.us@SD"),
            ch("ABC News Live", "News", "ABCNewsLive.us"),
            ch("TVA", "General", "TVA.ca"),
            ch("Radio-Canada Info", "News", "RadioCanadaInfo.ca"),
            ch("US| FOX 5 HD", "USA"),
            ch("CA: CTV Toronto", "Canada"),
        ).forEach { assertTrue(it.toString(), NorthAmerica.isHidden(it)) }
    }

    @Test fun sportGarde() {
        listOf(
            ch("ESPN", "", "ESPN.us"),
            ch("CBS Sports Golazo Network", "", "CBSSportsGolazo.us"),
            ch("TSN 1", "", "TSN1.ca"),
            ch("RDS", "", "RDS.ca"),
            ch("TVA Sports", "", "TVASports.ca"),
            ch("NBA TV", "USA"),
            ch("beIN Sports USA", "Sports", "beINSportsUSA.us"),
            ch("HBO", "Movies", "HBO.us"), ch("Movies!", "", "Movies.us"), ch("Super Écran 1", "", "SuperEcran1.ca"),
            ch("Pluto TV Action Movies", "Movies", "PlutoAction.us"), ch("TCM", "", "TCM.us"),
        ).forEach { assertFalse(it.toString(), NorthAmerica.isHidden(it)) }
    }

    @Test fun autresPaysJamaisTouches() {
        listOf(
            ch("France 2", "General", "France2.fr"), ch("Echorouk TV", "Algérie"), ch("Al Jazeera", "News", "AlJazeera.qa"),
            ch("BBC News", "News", "BBCNews.uk"), ch("TF1"),
            Channel("Film", "http://a/movie/u/p/1.mp4", group = "USA"),
        ).forEach { assertFalse(it.toString(), NorthAmerica.isHidden(it)) }
    }
}
