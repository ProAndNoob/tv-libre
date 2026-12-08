package com.tvlibre.app

/**
 * Nom simple et rangement des playlists de l'utilisateur : par catégorie (Sport, Films…) ou
 * par pays, au lieu du nom du serveur (« Sport_5.iptvmate.net.m3u8 — iptvmate.net » -> Sport 5).
 */
object PlaylistNames {
    data class Info(val family: String, val label: String)

    const val COUNTRIES = "🌍 Pays"
    const val SPORT = "⚽ Sport"
    const val NEWS = "📰 Infos"
    const val MOVIES = "🎬 Films et séries"
    const val DOCS = "🎓 Documentaires"
    const val KIDS = "🧒 Enfants"
    const val MUSIC = "🎵 Musique"
    const val RELIGION = "🕌 Religion"
    const val LANGS = "🗣 Langues"
    const val SUBS = "🔑 Mes abonnements"
    const val OTHER = "📁 Autres"

    /** Ordre d'affichage des familles. */
    val ORDER = listOf(COUNTRIES, SPORT, NEWS, MOVIES, DOCS, KIDS, MUSIC, RELIGION, LANGS, SUBS, OTHER)

    private val CATEGORIES = listOf(
        SPORT to listOf("sport", "spor", "foot", "soccer", "racing", "motor", "fight"),
        NEWS to listOf("news", "info", "actualit"),
        MOVIES to listOf("movie", "film", "cinema", "series", "serie", "vod", "drama"),
        DOCS to listOf("documentar", "docu", "science", "nature", "history", "histoire", "education", "travel", "animal"),
        KIDS to listOf("kids", "enfant", "cartoon", "anime", "animation", "jeunesse"),
        MUSIC to listOf("music", "musique", "radio"),
        RELIGION to listOf("relig", "quran", "coran", "islam", "sunnah"),
    )

    private val CATEGORY_LABELS = mapOf(
        "sports" to "Sport", "news" to "Infos", "movies" to "Films", "series" to "Séries", "documentary" to "Documentaires",
        "science" to "Science", "kids" to "Enfants", "animation" to "Dessins animés", "music" to "Musique",
        "religious" to "Religion", "education" to "Éducation", "travel" to "Voyage", "cooking" to "Cuisine",
        "general" to "Généralistes", "entertainment" to "Divertissement", "culture" to "Culture", "comedy" to "Comédie",
        "classic" to "Classiques", "family" to "Famille", "lifestyle" to "Art de vivre", "outdoor" to "Nature", "public" to "Chaînes publiques",
        "business" to "Économie", "weather" to "Météo", "auto" to "Auto", "legislative" to "Parlement",
    )

    private val COUNTRY_WORDS = mapOf(
        "france" to "fr", "french" to "fr", "algerie" to "dz", "algeria" to "dz", "dz" to "dz", "maroc" to "ma", "morocco" to "ma",
        "tunisie" to "tn", "tunisia" to "tn", "egypt" to "eg", "egypte" to "eg", "saudi" to "sa", "qatar" to "qa", "emirat" to "ae", "uae" to "ae",
        "belgique" to "be", "belgium" to "be", "suisse" to "ch", "switzerland" to "ch", "canada" to "ca", "quebec" to "ca", "uk" to "uk", "usa" to "us",
        "liban" to "lb", "lebanon" to "lb", "jordan" to "jo", "kuwait" to "kw", "iraq" to "iq", "libya" to "ly", "syria" to "sy", "turkey" to "tr", "turk" to "tr",
    )

    /** Nom du fichier sans extension ni nom de serveur : « Sport_5.iptvmate.net.m3u8 » -> « Sport 5 ». */
    fun pretty(url: String): String {
        var f = url.substringBefore('|').substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
        f = f.replace(Regex("""\.(m3u8?|txt|json|zip|gz|php)$""", RegexOption.IGNORE_CASE), "")
        // Morceau qui ressemble à un nom de serveur collé au nom (« .iptvmate.net »).
        f = f.replace(Regex("""\.[a-z0-9-]+\.(net|com|org|eu|io|tv|me|xyz|info|fr|online|live|site|pro)$""", RegexOption.IGNORE_CASE), "")
        f = f.replace(Regex("""[_\-.+%20]+"""), " ").trim()
        if (f.isEmpty()) return "Ma playlist"
        return f.replaceFirstChar { it.uppercase() }
    }

    fun info(url: String): Info {
        val low = url.lowercase().substringBefore('|')
        // Code Smarters / Xtream : l'abonnement de l'utilisateur (son identifiant, sans le serveur).
        if ("get.php" in low || "player_api.php" in low) {
            val user = Regex("""username=([^&]+)""").find(url)?.groupValues?.get(1).orEmpty()
            return Info(SUBS, if (user.isNotEmpty()) "Abonnement $user" else "Abonnement")
        }
        // Listes iptv-org : …/countries/fr.m3u, …/categories/sports.m3u, …/languages/ara.m3u
        Regex("""/countries/([a-z]{2})\.m3u""").find(low)?.let {
            val cc = it.groupValues[1].let { c -> if (c == "gb") "uk" else c }
            return Info(COUNTRIES, Countries.name(cc))
        }
        Regex("""/categories/([a-z_-]+)\.m3u""").find(low)?.let {
            val cat = it.groupValues[1]
            val label = CATEGORY_LABELS[cat] ?: pretty(url)
            return Info(familyOf(cat) ?: OTHER, label)
        }
        Regex("""/languages/([a-z]{2,3})\.m3u""").find(low)?.let { return Info(LANGS, Lang.name(it.groupValues[1])) }
        if (Regex("""/index(\.[a-z]+)?\.m3u""").containsMatchIn(low)) return Info(OTHER, "Toutes les chaînes du monde")
        val name = pretty(url)
        val words = name.lowercase()
        familyOf(words)?.let { return Info(it, name) }
        COUNTRY_WORDS.entries.firstOrNull { (w, _) -> Regex("""(^|\W)$w""").containsMatchIn(words) }?.let { return Info(COUNTRIES, Countries.name(it.value)) }
        return Info(OTHER, name)
    }

    private fun familyOf(text: String): String? =
        CATEGORIES.firstOrNull { (_, ws) -> ws.any { it in text } }?.first

    /** Playlists rangées par famille (dans l'ordre), avec des noms sans doublon. */
    fun grouped(urls: List<String>): List<Pair<String, List<Pair<String, String>>>> {
        val infos = urls.map { it to info(it) }
        return ORDER.mapNotNull { fam ->
            val items = infos.filter { it.second.family == fam }
            if (items.isEmpty()) return@mapNotNull null
            val seen = HashMap<String, Int>()
            fam to items.map { (url, inf) ->
                val n = (seen[inf.label] ?: 0) + 1
                seen[inf.label] = n
                (if (n == 1) inf.label else "${inf.label} ($n)") to url
            }
        }
    }
}
