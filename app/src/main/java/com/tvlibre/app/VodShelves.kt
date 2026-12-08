package com.tvlibre.app

/**
 * Rubriques Films / Séries de l'accueil, réglées par l'utilisateur : nom, icône, contenu
 * affiché et serveurs (ses propres listes M3U ou codes Smarters / Xtream).
 * Sans serveur ajouté, une rubrique prend les films et séries de tous ses abonnements.
 */
object VodShelves {
    enum class Show { MOVIES, SERIES, SERIES_AR, SERIES_FR, DOCS, ALL }

    data class Shelf(
        val id: String,
        val icon: String,
        val name: String,
        val show: Show,
        val sources: List<String> = emptyList(),
    )

    val DEFAULTS = listOf(
        Shelf("films", "🎬", "Films", Show.MOVIES),
        Shelf("series", "🎞", "Séries", Show.SERIES),
        Shelf("series-ar", "🌙", "Séries arabes", Show.SERIES_AR),
        Shelf("series-fr", "🇫🇷", "Séries françaises", Show.SERIES_FR),
        Shelf("docs", "🌍", "Documentaires", Show.DOCS),
    )

    val ICONS = listOf("🎬", "🎞", "📺", "🌙", "🇫🇷", "🇺🇸", "🇩🇿", "🌍", "🦁", "🧒", "⚽", "🎵", "🕌", "⭐", "🍿", "🎭")

    const val MAX = 12
    private const val SEP = '\u001F'

    private fun clean(s: String) = s.replace(Regex("""[\t\r\n$SEP]"""), " ").trim()

    fun encode(list: List<Shelf>): String = list.joinToString("\n") { s ->
        listOf(clean(s.id), clean(s.icon), clean(s.name), s.show.name, s.sources.joinToString(SEP.toString()) { clean(it) }).joinToString("\t")
    }

    /** Rien d'enregistré (ou illisible) : les rubriques de départ. */
    fun decode(text: String?): List<Shelf> {
        val list = text.orEmpty().lines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size < 4 || p[0].isBlank()) return@mapNotNull null
            val show = runCatching { Show.valueOf(p[3]) }.getOrDefault(Show.ALL)
            Shelf(p[0], p[1].ifBlank { "🎬" }, p[2].ifBlank { "Films" }, show,
                p.getOrElse(4) { "" }.split(SEP).filter { it.isNotBlank() }.distinct())
        }.distinctBy { it.id }
        return list.ifEmpty { DEFAULTS }
    }

    fun newId(existing: List<Shelf>): String {
        var n = existing.size + 1
        while (existing.any { it.id == "r$n" }) n++
        return "r$n"
    }

    /** Lien ou code collé -> adresse à garder (code Xtream rangé en lien get.php), ou null. */
    fun source(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val oneLine = t.none { it.isWhitespace() }
        if (oneLine && t.startsWith("http", true) && Xtream.fromUrl(t) == null) return t
        Xtream.parse(t)?.let { return Xtream.m3uUrl(it) }
        return if (oneLine && (t.startsWith("http", true) || StreamUrl.looksLikeHost(t))) (if ("://" in t) t else "http://$t") else null
    }

    /** Nom à montrer pour un serveur : sans le mot de passe. */
    fun label(src: String): String {
        Xtream.fromUrl(src)?.let { c -> return "🔑 " + c.server.substringAfter("://") + " · " + c.user }
        return "🔗 " + src.substringAfter("://").substringBefore('?').take(70)
    }

    private val docWords = Regex("""docu|documentaire|documentary|وثائقي|وثائقية|nat ?geo|national geographic|discovery|animal planet|histoire|history""", RegexOption.IGNORE_CASE)

    fun isDoc(i: Vod.Item) = docWords.containsMatchIn(i.category) || docWords.containsMatchIn(i.name)

    private fun matches(show: Show, i: Vod.Item) = when (show) {
        Show.MOVIES -> i.kind == Vod.Kind.MOVIE
        Show.SERIES -> i.kind == Vod.Kind.SERIES
        Show.SERIES_AR -> i.kind == Vod.Kind.SERIES && i.origin == Vod.AR
        Show.SERIES_FR -> i.kind == Vod.Kind.SERIES && i.origin == Vod.FR
        Show.DOCS -> isDoc(i)
        Show.ALL -> true
    }

    /**
     * Titres d'une rubrique. Avec ses propres serveurs, si le tri ne trouve rien
     * (catégories mal nommées), tout ce que donnent ces serveurs est montré.
     */
    fun select(shelf: Shelf, items: List<Vod.Item>): List<Vod.Item> {
        val f = items.filter { matches(shelf.show, it) }
        return if (f.isEmpty() && shelf.sources.isNotEmpty()) items else f
    }
}
