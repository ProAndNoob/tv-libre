package com.tvlibre.app

/** Pays d'une chaîne (pour trier la liste) et noms de catégories en français. */
object Countries {
    /** Pays proposés en premier, dans cet ordre. */
    private val NAMES = linkedMapOf(
        "dz" to "🇩🇿 Algérie", "ma" to "🇲🇦 Maroc", "tn" to "🇹🇳 Tunisie", "sa" to "🇸🇦 Arabie saoudite",
        "ae" to "🇦🇪 Émirats", "qa" to "🇶🇦 Qatar", "eg" to "🇪🇬 Égypte", "lb" to "🇱🇧 Liban",
        "fr" to "🇫🇷 France", "ch" to "🇨🇭 Suisse", "be" to "🇧🇪 Belgique", "ca" to "🇨🇦 Canada",
        "us" to "🇺🇸 USA", "uk" to "🇬🇧 Royaume-Uni", "kw" to "🇰🇼 Koweït", "om" to "🇴🇲 Oman",
        "bh" to "🇧🇭 Bahreïn", "jo" to "🇯🇴 Jordanie", "iq" to "🇮🇶 Irak", "ly" to "🇱🇾 Libye",
        "sy" to "🇸🇾 Syrie", "ps" to "🇵🇸 Palestine", "mr" to "🇲🇷 Mauritanie", "ye" to "🇾🇪 Yémen",
        "sd" to "🇸🇩 Soudan", "de" to "🇩🇪 Allemagne", "it" to "🇮🇹 Italie", "es" to "🇪🇸 Espagne",
        "pt" to "🇵🇹 Portugal", "nl" to "🇳🇱 Pays-Bas", "tr" to "🇹🇷 Turquie", "lu" to "🇱🇺 Luxembourg",
        "mc" to "🇲🇨 Monaco",
    )

    /** Mots du nom de catégorie ou de chaîne qui donnent le pays (chaînes sans identifiant). */
    private val WORDS = mapOf(
        "dz" to listOf("algérie", "algerie", "algeria", "dzair", "الجزائر"), "ma" to listOf("maroc", "morocco", "المغرب"),
        "tn" to listOf("tunisie", "tunisia", "تونس"), "sa" to listOf("saoudite", "saudi", "ksa", "السعودية"),
        "ae" to listOf("émirats", "emirats", "emirates", "uae", "dubai", "abu dhabi", "الإمارات"),
        "fr" to listOf("tnt france", "france"), "ch" to listOf("suisse", "switzerland", "schweiz"),
        "be" to listOf("belgique", "belgium"), "ca" to listOf("canada", "québec", "quebec"),
        "us" to listOf("usa", "united states"), "uk" to listOf("royaume-uni", "united kingdom"),
        "qa" to listOf("qatar", "قطر"), "eg" to listOf("égypte", "egypte", "egypt", "مصر"),
    )

    /** Expressions préparées une fois (des dizaines de milliers de chaînes à classer). */
    private val WORD_RX = WORDS.mapValues { (_, ws) -> ws.map { Regex("""(^|\W)""" + Regex.escape(it) + """(\W|$)""") } }

    fun of(c: Channel): String {
        val code = Playlists.country(c).let { if (it == "gb") "uk" else it }
        if (code.length == 2) return code
        val text = (c.group + " " + c.name).lowercase()
        // La catégorie d'abord (« Algérie », « TNT France »…), puis le nom.
        WORDS.forEach { (k, ws) -> if (ws.any { it in c.group.lowercase() }) return k }
        WORD_RX.forEach { (k, rxs) -> if (rxs.any { it.containsMatchIn(text) }) return k }
        return if (c.group.equals("TNT", true)) "fr" else ""
    }

    fun name(code: String): String = NAMES[code] ?: code.uppercase()

    fun order(code: String): Int = NAMES.keys.indexOf(code).let { if (it < 0) 999 else it }

    /** Catégories iptv-org en français (affichage seulement). */
    private val GENRES = mapOf(
        "general" to "Général", "sports" to "Sport", "sport" to "Sport", "religious" to "Religion",
        "movies" to "Films", "movie" to "Films", "news" to "Info", "kids" to "Enfants", "music" to "Musique",
        "culture" to "Culture", "documentary" to "Documentaires", "entertainment" to "Divertissement",
        "series" to "Séries", "comedy" to "Comédie", "cooking" to "Cuisine", "education" to "Éducation",
        "lifestyle" to "Art de vivre", "travel" to "Voyage", "family" to "Famille", "classic" to "Classiques",
        "animation" to "Animation", "business" to "Économie", "weather" to "Météo", "outdoor" to "Nature",
        "science" to "Science", "auto" to "Auto", "shop" to "Achats", "legislative" to "Parlement",
        "undefined" to "Autres", "relax" to "Détente",
    )

    fun genre(group: String): String = GENRES[group.trim().lowercase()] ?: group

    /** Résumé d'une liste ajoutée : « Lien accepté, N chaînes », par catégorie et par pays. */
    fun summary(list: List<Channel>, max: Int = 8): String {
        fun top(m: Map<String, Int>) = m.entries.sortedByDescending { it.value }.let { e ->
            e.take(max).joinToString("\n") { "  • ${it.key} : ${it.value}" } + if (e.size > max) "\n  • … ${e.size - max} autres" else ""
        }
        val cats = list.groupingBy { genre(it.group).ifBlank { "Autres" } }.eachCount()
        val countries = list.groupingBy { of(it).let { c -> if (c.isBlank()) "Autres" else name(c) } }.eachCount()
        return "📥 ${list.size} chaînes téléchargées\n\n🗂 Par catégorie (${cats.size}) :\n" + top(cats) +
            "\n\n🌍 Par pays (${countries.size}) :\n" + top(countries)
    }
}
