package com.tvlibre.app

/** Playlists publiques de chaînes gratuites (projet iptv-org, https://github.com/iptv-org/iptv). */
object Playlists {
    val presets: List<Pair<String, String>> = listOf(
        "Algérie" to "https://iptv-org.github.io/iptv/countries/dz.m3u",
        "France" to "https://iptv-org.github.io/iptv/countries/fr.m3u",
        "Maroc" to "https://iptv-org.github.io/iptv/countries/ma.m3u",
        "Tunisie" to "https://iptv-org.github.io/iptv/countries/tn.m3u",
        "Langue arabe" to "https://iptv-org.github.io/iptv/languages/ara.m3u",
        "Langue française" to "https://iptv-org.github.io/iptv/languages/fra.m3u",
        "Infos (monde)" to "https://iptv-org.github.io/iptv/categories/news.m3u",
        "Sport (gratuit)" to "https://iptv-org.github.io/iptv/categories/sports.m3u",
        "Enfants" to "https://iptv-org.github.io/iptv/categories/kids.m3u",
    )
    val default: String = presets.first().second
}
