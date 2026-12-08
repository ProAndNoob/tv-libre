package com.tvlibre.app

/**
 * Films et séries des abonnements de l'utilisateur (comptes Xtream / Smarters qu'il a collés,
 * ou listes M3U qu'il a ajoutées). TV Libre ne fournit aucun catalogue : il range seulement
 * ce que l'utilisateur possède, par origine (américains, français, arabes) puis par catégorie.
 */
object Vod {
    enum class Kind { MOVIE, SERIES }

    /** Un film, ou une série (ses épisodes sont lus à la demande). */
    data class Item(
        val kind: Kind,
        val name: String,
        val poster: String,
        val category: String,
        val origin: String,
        /** Film : adresse à lire. Série : adresse de la liste des épisodes (API Xtream). */
        val url: String,
        val year: String = "",
        val rating: String = "",
        /** true : l'adresse se lit directement (film, ou épisode venu d'une liste M3U). */
        val direct: Boolean = kind == Kind.MOVIE,
    )

    data class Episode(val season: Int, val number: Int, val title: String, val url: String)

    const val US = "🇺🇸 Américains"
    const val FR = "🇫🇷 Français"
    const val AR = "🌙 Arabes"
    const val OTHER = "🌍 Autres"
    val ORIGINS = listOf(US, FR, AR, OTHER)

    private val arabicLetters = Regex("""[؀-ۿ]""")

    /** Origine d'après le nom de la catégorie ou du titre (« FR | FILMS », « AR SERIES », « NETFLIX US »…). */
    fun origin(category: String, name: String = ""): String {
        val t = " " + category.lowercase().replace(Regex("""[|:\[\]()\-_/.]"""), " ") + " "
        fun has(vararg w: String) = w.any { Regex("""\s$it\s""").containsMatchIn(t) }
        return when {
            has("ar", "arab", "arabic", "arabe", "arabes", "عربي", "عربية", "dz", "ma", "tn", "eg", "egypt", "khaleeji", "gulf", "syria", "osn") ||
                arabicLetters.containsMatchIn(category) || ("مسلسل" in category) -> AR
            has("fr", "french", "francais", "français", "vf", "vff", "vostfr", "france", "be", "ch", "qc", "quebec") -> FR
            has("us", "usa", "en", "eng", "english", "uk", "vo", "american", "americain", "américain", "hollywood", "netflix", "hbo", "amazon", "disney", "apple") -> US
            arabicLetters.containsMatchIn(name) -> AR
            else -> OTHER
        }
    }

    private fun Map<*, *>.s(k: String) = this[k]?.toString()?.takeIf { it != "null" }?.trim().orEmpty()

    private fun enc(v: String) = java.net.URLEncoder.encode(v.trim(), "UTF-8")

    /** Catégories Xtream : id -> nom. */
    fun categories(json: String): Map<String, String> =
        (runCatching { JsonPlaylist.Reader(json).value() as? List<*> }.getOrNull().orEmpty())
            .mapNotNull { it as? Map<*, *> }
            .associate { it.s("category_id").substringBefore('.') to it.s("category_name") }

    private fun adult(m: Map<*, *>, name: String, cat: String) =
        m.s("is_adult").substringBefore('.') == "1" || Playlists.isAdultText(name) || Playlists.isAdultText(cat)

    /** Films d'un compte Xtream (get_vod_streams). */
    fun movies(c: Xtream.Code, json: String, cats: Map<String, String>): List<Item> =
        (runCatching { JsonPlaylist.Reader(json).value() as? List<*> }.getOrNull().orEmpty()).mapNotNull { it as? Map<*, *> }.mapNotNull { m ->
            val id = m.s("stream_id").substringBefore('.').ifEmpty { return@mapNotNull null }
            val name = m.s("name").ifEmpty { id }
            val cat = cats[m.s("category_id").substringBefore('.')].orEmpty().ifEmpty { "Films" }
            if (adult(m, name, cat)) return@mapNotNull null
            val ext = m.s("container_extension").ifEmpty { "mp4" }
            Item(Kind.MOVIE, name, m.s("stream_icon"), cat, origin(cat, name),
                "${c.server}/movie/${enc(c.user)}/${enc(c.pass)}/$id.$ext", m.s("year"), m.s("rating"))
        }

    /** Séries d'un compte Xtream (get_series). */
    fun series(c: Xtream.Code, json: String, cats: Map<String, String>): List<Item> =
        (runCatching { JsonPlaylist.Reader(json).value() as? List<*> }.getOrNull().orEmpty()).mapNotNull { it as? Map<*, *> }.mapNotNull { m ->
            val id = m.s("series_id").substringBefore('.').ifEmpty { return@mapNotNull null }
            val name = m.s("name").ifEmpty { id }
            val cat = cats[m.s("category_id").substringBefore('.')].orEmpty().ifEmpty { "Séries" }
            if (adult(m, name, cat)) return@mapNotNull null
            Item(Kind.SERIES, name, m.s("cover"), cat, origin(cat, name),
                Xtream.apiUrl(c, "get_series_info") + "&series_id=$id", m.s("releaseDate").take(4).ifEmpty { m.s("year") }, m.s("rating"))
        }

    /** Épisodes d'une série (get_series_info), triés par saison puis numéro. */
    fun episodes(c: Xtream.Code, json: String): List<Episode> {
        val root = runCatching { JsonPlaylist.Reader(json).value() as? Map<*, *> }.getOrNull() ?: return emptyList()
        val eps = root["episodes"]
        val lists: List<Pair<String, List<*>>> = when (eps) {
            is Map<*, *> -> eps.entries.map { it.key.toString() to (it.value as? List<*>).orEmpty() }
            is List<*> -> eps.mapIndexed { i, v -> (i + 1).toString() to ((v as? List<*>) ?: listOf(v)) }
            else -> emptyList()
        }
        return lists.flatMap { (season, list) ->
            list.mapNotNull { it as? Map<*, *> }.mapNotNull { e ->
                val id = e.s("id").substringBefore('.').ifEmpty { return@mapNotNull null }
                val ext = e.s("container_extension").ifEmpty { "mp4" }
                val title = e.s("title")
                if (Playlists.isAdultText(title)) return@mapNotNull null
                Episode(
                    e.s("season").substringBefore('.').toIntOrNull() ?: season.toIntOrNull() ?: 1,
                    e.s("episode_num").substringBefore('.').toIntOrNull() ?: 0,
                    title,
                    "${c.server}/series/${enc(c.user)}/${enc(c.pass)}/$id.$ext",
                )
            }
        }.sortedWith(compareBy({ it.season }, { it.number }))
    }

    /**
     * Films et séries trouvés dans une liste M3U (adresses …/movie/… et …/series/…, ou catégories Films / Séries).
     * [fallback] : pour un serveur ajouté exprès dans une rubrique, les autres lignes comptent aussi.
     */
    fun fromChannels(list: List<Channel>, fallback: Kind? = null): List<Item> = list.mapNotNull { ch ->
        val u = ch.url.lowercase().substringBefore('|')
        val g = ch.group.lowercase()
        val kind = when {
            "/series/" in u || Regex("""s[ée]rie|series|مسلسل""").containsMatchIn(g) -> Kind.SERIES
            "/movie/" in u || "/movies/" in u || Regex("""film|movie|cinema|vod|docu|أفلام|فيلم|وثائقي""").containsMatchIn(g) -> Kind.MOVIE
            else -> fallback ?: return@mapNotNull null
        }
        if (Playlists.isAdult(ch)) return@mapNotNull null
        // Dans une liste M3U chaque ligne est déjà un film ou un épisode : lu directement.
        Item(kind, ch.name, ch.logo, ch.group, origin(ch.group, ch.name), ch.url, direct = true)
    }

    /** Rangement : origine -> catégorie -> titres. */
    fun byOrigin(items: List<Item>): List<Pair<String, List<Pair<String, List<Item>>>>> =
        ORIGINS.mapNotNull { o ->
            val inO = items.filter { it.origin == o }
            if (inO.isEmpty()) null
            else o to inO.groupBy { it.category }.toList().sortedBy { it.first.lowercase() }
        }
}
