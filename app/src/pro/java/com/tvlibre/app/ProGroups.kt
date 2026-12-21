package com.tvlibre.app

/**
 * Rangement des chaînes de M'toussa TV (des centaines de serveurs mélangés) :
 *  - noms de groupes nettoyés et fusionnés (« |FR| SPORT », « FR - Sport », « fr: sport » = un seul groupe) ;
 *  - groupes toujours dans le même ordre : Algérie, Maghreb, chaînes arabes, France, sport,
 *    autres pays, puis le reste de A à Z ; dans un pays : général, info, sport, cinéma… ;
 *  - films et séries des serveurs (adresses /movie/ et /series/) à part, après les chaînes en direct ;
 *  - chaînes d'un groupe triées par nom (1, 2, 10 dans le bon ordre).
 * Rien n'est retiré : seulement rangé.
 */
object ProGroups {
    enum class Kind { LIVE, MOVIE, SERIES }

    /**
     * Clé d'une chaîne pour reconnaître la même chaîne sur plusieurs serveurs : « TF1 HD »,
     * « TF1 FHD (backup) » et « tf1 » -> « tf1 » ; « France 2 » et « France 3 » restent
     * différentes. Nom en arabe : ses lettres, sans espaces ni ponctuation.
     */
    fun dupKey(name: String): String {
        // Un seul passage, sans expression régulière : appelé pour des dizaines de milliers de chaînes.
        val out = StringBuilder(name.length)
        val word = StringBuilder()
        var depth = 0
        var first = true
        fun flush() {
            if (word.isEmpty()) return
            val w = word.toString()
            word.setLength(0)
            if (!first && w in qualityWords) return
            // « Chaîne 1-15 » et « Chaîne 11-5 » restent différentes.
            if (out.isNotEmpty() && out.last().isDigit() && w[0].isDigit()) out.append('-')
            out.append(w)
            first = false
        }
        for (c in name) {
            when (c) {
                '(', '[' -> { flush(); depth++; continue }
                ')', ']' -> { flush(); if (depth > 0) depth--; continue }
            }
            if (depth > 0 || c == '.') continue
            val ch = if (c.code in 0xC0..0x24F) baseLetter(c) else c
            if (ch.isLetterOrDigit()) word.append(ch.lowercaseChar()) else flush()
        }
        flush()
        return out.toString()
    }

    /** é -> e, ç -> c… */
    private fun baseLetter(c: Char): Char =
        java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD).firstOrNull() ?: c

    private val qualityWords = hashSetOf(
        "4k", "uhd", "fhd", "hd", "sd", "hq", "hevc", "h265", "1080", "1080p", "720", "720p", "576", "576p",
        "480", "480p", "360", "360p", "backup", "secours", "mirror", "vip",
    )

    const val MOVIE_PREFIX = "🎬 "
    const val SERIES_PREFIX = "🎞 "

    fun kind(c: Channel): Kind {
        val u = c.url.substringBefore('?').lowercase()
        return when {
            "/series/" in u -> Kind.SERIES
            "/movie/" in u || "/movies/" in u -> Kind.MOVIE
            else -> Kind.LIVE
        }
    }

    private val edge = Regex("""^[\s|:\-–—_*#=~.•●★☆►▶»«▬═>/\\]+|[\s|:\-–—_*#=~.•●★☆►◀»«▬═</\\]+$""")
    private val prefix = Regex("""^([\p{L}]{2,4}|[\p{L}]{2,3}\s?\d?)\s*(?:\||:|-|–|—|»|►|/)+\s*(.+)$""")
    private val spaces = Regex("""\s+""")

    /** Nom de groupe propre (affichage) : décorations retirées, « XX | Nom » pour les préfixes de pays. */
    fun clean(raw: String): String {
        var g = raw.replace(spaces, " ").replace(edge, "").trim()
        prefix.matchEntire(g)?.let { m ->
            val rest = m.groupValues[2].replace(edge, "").trim()
            if (rest.isNotEmpty()) g = m.groupValues[1].uppercase() + " | " + rest
        }
        return g.ifBlank { "Autres" }
    }

    /** Clé de fusion : lettres et chiffres seulement, sans casse ni accents. */
    fun key(name: String): String {
        // Films / séries : clé à part (masquer « 🎬 FR | Action » ne masque pas le direct « FR | Action »).
        val p = when { name.startsWith(MOVIE_PREFIX) -> "m:"; name.startsWith(SERIES_PREFIX) -> "s:"; else -> "" }
        val n = java.text.Normalizer.normalize(clean(name.removePrefix(MOVIE_PREFIX).removePrefix(SERIES_PREFIX)).lowercase(), java.text.Normalizer.Form.NFD)
        val sb = StringBuilder(p)
        for (ch in n) if (Character.isLetterOrDigit(ch)) sb.append(ch)
        return sb.toString()
    }

    // ---------- Ordre des groupes ----------

    private fun words(vararg w: String) = w.toList()

    /** Pays (ou famille) dans l'ordre voulu ; premier trouvé gagne. */
    private val REGIONS: List<Pair<List<String>, List<String>>> = listOf(
        // codes en préfixe (« DZ | ») ; mots n'importe où
        words("dz", "alg") to words("algerie", "algeria", "dzair", "الجزائر", "جزائر"),
        words("ma", "tn", "ly", "mr", "mag") to words("maroc", "morocco", "tunisie", "tunisia", "libye", "libya", "mauritanie", "maghreb", "المغرب", "تونس", "ليبيا"),
        words("ar", "ara", "arb", "sa", "ae", "qa", "kw", "eg", "lb", "jo", "iq", "sy", "ps", "om", "bh", "ye", "sd", "ksa", "uae", "osn", "mbc") to
            words("arab", "arabe", "arabic", "عرب", "العربية", "saudi", "saoudite", "emirats", "emirates", "qatar", "egypt", "egypte", "liban", "lebanon",
                "kuwait", "koweit", "jordan", "jordanie", "iraq", "irak", "syria", "syrie", "palestine", "oman", "bahrain", "yemen", "sudan", "soudan",
                "mbc", "rotana", "osn", "alkass", "al kass", "ssc", "abu dhabi", "dubai", "khaleej", "gulf", "خليج", "مصر", "السعودية", "قطر"),
        words("fr", "fra", "tnt") to words("france", "francais", "français", "tnt", "canal+", "canal plus", "french"),
        words() to words("sport", "sports", "bein", "football", "foot", "رياضة", "رياضية", "dazn", "eurosport", "rmc sport"),
        words("be", "ch", "ca", "qc", "lu", "mc", "afr") to words("belgique", "belgium", "suisse", "swiss", "canada", "quebec", "québec", "luxembourg", "afrique", "africa"),
        words("uk", "gb", "en", "us", "usa", "ie") to words("english", "anglais", "royaume", "united kingdom", "england", "usa", "american", "ireland"),
        words("tr", "de", "it", "es", "pt", "nl", "kur") to words("turk", "turquie", "allemagne", "germany", "deutsch", "italie", "italia", "espagne", "españa", "spain", "portugal", "kurd", "berbere", "amazigh", "kabyle", "tamazight"),
    )

    /** Genre dans un pays (« FR | Info » avant « FR | Cinéma »). */
    private val GENRES: List<List<String>> = listOf(
        words("general", "général", "généraliste", "generaliste", "national", "nationales", "tnt", "hertz", "principales", "main", "عامة"),
        words("info", "news", "actualit", "اخبار", "أخبار"),
        words("sport", "bein", "football", "foot", "رياضة"),
        words("cinema", "cinéma", "film", "movie", "افلام", "أفلام"),
        words("serie", "série", "series", "مسلسلات"),
        words("enfant", "kids", "jeunesse", "cartoon", "dessin", "اطفال", "أطفال"),
        words("docu", "discovery", "nature", "وثائقي"),
        words("music", "musique", "اغاني", "أغاني"),
        words("relig", "islam", "quran", "coran", "قرآن", "دين", "دينية"),
    )

    private fun hasWord(text: String, w: String): Boolean {
        var i = text.indexOf(w)
        while (i >= 0) {
            val before = if (i == 0) ' ' else text[i - 1]
            if (!before.isLetterOrDigit()) return true
            i = text.indexOf(w, i + 1)
        }
        return false
    }

    /** Rang du pays / de la famille d'un groupe (plus petit = plus haut). */
    fun region(name: String): Int {
        val g = clean(name).lowercase()
        val code = g.substringBefore(" | ", "").trim()
        if (code.isNotEmpty()) REGIONS.forEachIndexed { i, (codes, _) -> if (code in codes) return i }
        REGIONS.forEachIndexed { i, (_, ws) -> if (ws.any { hasWord(g, it) }) return i }
        if (code.isNotEmpty()) return REGIONS.size // autre pays connu par son code
        return REGIONS.size + 1
    }

    fun genre(name: String): Int {
        val g = clean(name).lowercase()
        GENRES.forEachIndexed { i, ws -> if (ws.any { hasWord(g, it) }) return i }
        return GENRES.size
    }

    /** Ordre fixe des groupes (le même à chaque ouverture, quel que soit l'ordre d'arrivée des serveurs). */
    val groupOrder: Comparator<String> = compareBy<String>({ region(it) }, { genre(it) }).thenComparator { a, b -> natural.compare(a, b) }

    // ---------- Ordre des chaînes ----------

    private val num = Regex("""\d+""")

    /** Comparaison « naturelle » : beIN 2 avant beIN 10, sans tenir compte de la casse ni des accents. */
    val natural: Comparator<String> = Comparator { a, b ->
        val ka = sortKey(a); val kb = sortKey(b)
        ka.compareTo(kb).let { if (it != 0) it else a.compareTo(b) }
    }

    private val keyCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun sortKey(s: String): String = keyCache[s] ?: run {
        val n = java.text.Normalizer.normalize(s.lowercase().trim().replace(edge, ""), java.text.Normalizer.Form.NFD)
            .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
        val k = num.replace(n) { it.value.trimStart('0').padStart(6, '0') }
        if (keyCache.size > 200_000) keyCache.clear()
        keyCache[s] = k
        k
    }

    // ---------- Recherche ----------

    /** Texte simplifié pour chercher : minuscules, sans accents, mots séparés par une espace. */
    fun fold(text: String): String {
        val n = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
        val sb = StringBuilder(n.length)
        var space = true
        for (ch in n) {
            when {
                Character.getType(ch) == Character.NON_SPACING_MARK.toInt() -> Unit
                ch.isLetterOrDigit() || ch == '+' -> { sb.append(ch); space = false }
                else -> if (!space) { sb.append(' '); space = true }
            }
        }
        return sb.toString().trim()
    }

    /** Recherche : chaque mot tapé est dans le nom (ou le groupe), ou bien tout collé (« bein1 » = « beIN 1 »). */
    class Query(text: String) {
        // « bein1 » = « bein » + « 1 » ; « mbc2 » = « mbc » + « 2 ».
        val words = fold(text).split(' ').flatMap { w ->
            val parts = mutableListOf<String>(); val cur = StringBuilder()
            for (ch in w) {
                if (cur.isNotEmpty() && cur.last().isDigit() != ch.isDigit()) { parts += cur.toString(); cur.clear() }
                cur.append(ch)
            }
            if (cur.isNotEmpty()) parts += cur.toString()
            parts
        }.filter { it.isNotEmpty() }
        private val compact = words.joinToString("")
        val isEmpty get() = words.isEmpty()
        fun matches(folded: String): Boolean =
            words.isNotEmpty() && (words.all { it in folded } || (compact.length >= 3 && compact in folded.replace(" ", "")))
    }

    val byName: Comparator<Channel> = Comparator { a, b -> natural.compare(a.name, b.name) }
}
