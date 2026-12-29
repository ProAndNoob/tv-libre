package com.tvlibre.app

/**
 * Chaînes de sport en double dans plusieurs langues (Eurosport 1 FR / DE / IT…) : seules les
 * versions française et anglaise restent affichées (demande de l'auteur, 29/12/2026), dans
 * toutes les listes, les siennes comprises. Rien n'est effacé, les autres versions sont cachées.
 * - Une chaîne qui n'a aucune version FR ou EN n'est pas un doublon : gardée.
 * - Les versions arabes sont gardées (beIN Sports…), comme les chaînes de langue inconnue.
 * - beIN Sports et Alkass : toutes les langues gardées (demande de l'auteur).
 * - La langue n'est lue qu'au début ou à la fin du nom (« FR| … », « … DE »).
 * - Chaînes numérotées (Eurosport 1 / Eurosport 2) : différentes, jamais regroupées.
 */
object SportLanguages {
    private val CODES = mapOf(
        "fr" to listOf("fr", "fra", "fre", "french", "france", "français", "francais", "vf"),
        "en" to listOf("en", "eng", "english", "uk", "gb", "us", "usa", "ie", "anglais"),
        "ar" to listOf("ar", "ara", "arabic", "arab", "arabia", "mena", "عربي", "العربية"),
        "x" to listOf(
            "de", "ger", "deu", "german", "deutsch", "deutschland", "it", "ita", "italia", "italy", "es", "esp", "spa", "spain", "españa",
            "pt", "por", "portugal", "br", "brasil", "brazil", "pl", "pol", "polska", "poland", "nl", "ned", "nederland", "ro", "rom", "romania",
            "tr", "tur", "turk", "türk", "turkey", "gr", "greece", "hu", "hun", "cz", "cze", "sk", "se", "swe", "sweden", "dk", "den", "denmark",
            "nor", "norway", "fi", "fin", "finland", "ru", "rus", "russia", "bg", "bul", "rs", "srb", "serbia", "hr", "cro", "croatia",
            "slo", "mk", "alb", "ua", "ukr", "latam", "latino", "mx", "ar-es", "ex-yu", "exyu", "balkan", "il", "hindi", "asia",
        ),
    )
    private val TOKEN_LANG: Map<String, String> = CODES.flatMap { (l, ws) -> ws.map { it to l } }.toMap()
    private val quality = hashSetOf("hd", "fhd", "uhd", "sd", "4k", "hevc", "h265", "1080p", "720p", "backup", "vip", "raw", "live")
    private val split = Regex("""[\s|:/\-\[\]()•.,_]+""")

    private fun tokens(s: String) = s.lowercase().split(split).filter { it.isNotEmpty() }

    /** "fr", "en", "ar", "x" (autre langue) ou "" (inconnue). */
    fun language(c: Channel): String {
        // Seulement au début ou à la fin (« FR| … », « … DE », « … (Italia) ») : « Equipe de France » n'est pas allemand.
        fun edge(s: String): String? {
            val t = tokens(s).filter { it !in quality }
            if (t.isEmpty()) return null
            return TOKEN_LANG[t.first()] ?: TOKEN_LANG[t.last()]
        }
        edge(c.name)?.let { return it }
        edge(c.group)?.let { return it }
        c.lang.lowercase().split(';', ',').map { it.trim() }.firstNotNullOfOrNull { l ->
            when { l.startsWith("fr") -> "fr"; l.startsWith("en") -> "en"; l.startsWith("ar") -> "ar"; l.length in 2..12 -> "x"; else -> null }
        }?.let { return it }
        val cc = Playlists.country(c)
        return if (cc.length == 2) TOKEN_LANG[cc] ?: "x" else ""
    }

    /** Clé de la chaîne sans la langue ni la qualité : « FR| Eurosport 1 HD » et « Eurosport 1 (DE) » -> même clé. */
    fun baseKey(c: Channel): String =
        Playlists.variantKey(tokens(c.name).filter { it !in TOKEN_LANG }.joinToString(" "))

    /** Versions en d'autres langues à cacher (chaînes de sport qui existent aussi en FR ou EN). */
    fun extras(all: List<Channel>): Set<Channel> {
        val out = HashSet<Channel>()
        all.filter { !StreamUrl.isVod(it.url) && NorthAmerica.isSport(it) && !Playlists.isBeinAlkass(it) }
            .groupBy { baseKey(it) }
            .forEach { (k, l) ->
                if (k.length < 2) return@forEach
                val langs = l.map { language(it) }
                if (langs.none { it == "fr" || it == "en" }) return@forEach
                l.forEachIndexed { i, c -> if (langs[i] == "x") out += c }
            }
        return out
    }

    fun trim(list: List<Channel>): List<Channel> {
        val extra = extras(list)
        return if (extra.isEmpty()) list else list.filterNot { it in extra }
    }
}
