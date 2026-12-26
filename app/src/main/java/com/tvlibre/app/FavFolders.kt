package com.tvlibre.app

/**
 * Favoris rangés en dossiers : Français, Arabe, Sport, Cinéma.
 * À l'ajout, le dossier qui convient est proposé en premier (le sport va au Sport, les films au Cinéma).
 * Chaque dossier garde l'ordre choisi par l'utilisateur (déplacer une chaîne de la 10e à la 4e place).
 */
object FavFolders {

    enum class Folder(val key: String, val label: String, val icon: String) {
        FR("fr", "Français", "🇫🇷"),
        AR("ar", "Arabe", "ع"),
        SPORT("sport", "Sport", "⚽"),
        CINEMA("cinema", "Cinéma", "🎬");

        companion object {
            fun of(key: String?): Folder? = values().firstOrNull { it.key == key }
        }
    }

    private val customKey = Regex("""u\d{1,9}""")

    /** Liste écrite par l'utilisateur (clé « u1 », « u2 »…). */
    fun isCustom(key: String) = customKey.matches(key)
    fun isValid(key: String) = Folder.of(key) != null || isCustom(key)

    /** Clé libre pour une nouvelle liste. */
    fun newKey(names: Map<String, String>): String =
        "u" + ((names.keys.filter(::isCustom).maxOfOrNull { it.drop(1).toLong() } ?: 0L) + 1)

    /** Noms écrits par l'utilisateur (listes à lui, ou nouveau nom d'un dossier) : clé → nom. */
    fun decodeNames(text: String): Map<String, String> =
        text.lineSequence().mapNotNull { l ->
            val i = l.indexOf('\t')
            if (i <= 0) null else l.substring(0, i).takeIf(::isValid)?.let { it to l.substring(i + 1).trim() }
        }.filter { it.second.isNotEmpty() }.toMap()

    fun encodeNames(m: Map<String, String>): String =
        m.entries.filter { isValid(it.key) && it.value.isNotBlank() }.joinToString("\n") { "${it.key}\t${clean(it.value)}" }

    private fun clean(s: String) = s.replace('\n', ' ').replace('\t', ' ').trim().take(40)

    private val sportWord = Regex("""(?i)(\bsports?\b|\bbein\b|football|\bfoot\b|\bssc\b|al\s?kass|alkass|رياض|كرة)""")
    private val arabicScript = Regex("""[\u0600-\u06FF]""")

    /** Dossier conseillé pour une chaîne (d'après son nom, son groupe et sa langue). */
    fun guess(c: Channel): Folder {
        val text = c.name + " " + c.group
        if (ProGroups.kind(c) != ProGroups.Kind.LIVE || c.group.startsWith(ProGroups.MOVIE_PREFIX) || c.group.startsWith(ProGroups.SERIES_PREFIX)) return Folder.CINEMA
        if (Playlists.isSport(c) || sportWord.containsMatchIn(text)) return Folder.SPORT
        if (Playlists.isMovieChannel(c.name) || ProGroups.genre(c.group) in 3..4) return Folder.CINEMA
        val rank = Playlists.langRank(c)
        if (rank == 1) return Folder.AR
        if (rank == 0) return Folder.FR
        if (arabicScript.containsMatchIn(text)) return Folder.AR
        // Pays arabes (Algérie, Maghreb, Golfe…) : arabe ; le reste en français.
        return if (ProGroups.region(c.group) in 0..2) Folder.AR else Folder.FR
    }

    /** « adresse → dossier » enregistré (une ligne par favori : dossier, tabulation, adresse). */
    fun decode(text: String): Map<String, String> =
        text.lineSequence().mapNotNull { l ->
            val i = l.indexOf('\t')
            if (i <= 0) null else l.substring(0, i).takeIf(::isValid)?.let { l.substring(i + 1) to it }
        }.toMap()

    fun encode(m: Map<String, String>): String =
        m.entries.filter { isValid(it.value) && '\n' !in it.key }.joinToString("\n") { "${it.value}\t${it.key}" }

    /** Ordre de tous les favoris : celui choisi d'abord, puis les autres dans leur ordre d'arrivée. */
    fun ordered(favorites: Collection<String>, order: List<String>): List<String> {
        val idx = order.withIndex().associate { it.value to it.index }
        return favorites.withIndex().sortedWith(compareBy({ idx[it.value] ?: Int.MAX_VALUE }, { it.index })).map { it.value }
    }

    /**
     * Nouvel ordre de tous les favoris après un déplacement dans un dossier : les places occupées
     * par les chaînes du dossier sont remplies dans leur nouvel ordre, les autres ne bougent pas.
     */
    fun reorder(all: List<String>, folderNewOrder: List<String>): List<String> {
        val inFolder = folderNewOrder.toHashSet()
        val it = folderNewOrder.iterator()
        val out = all.map { u -> if (u in inFolder && it.hasNext()) it.next() else u }.toMutableList()
        // Chaînes du dossier absentes de la liste complète : à la fin.
        while (it.hasNext()) out += it.next()
        return out.distinct()
    }

    /** Déplace un élément d'une liste (de la place [from] à la place [to]). */
    fun <T> move(list: List<T>, from: Int, to: Int): List<T> {
        if (from !in list.indices) return list
        val l = list.toMutableList()
        val x = l.removeAt(from)
        l.add(to.coerceIn(0, l.size), x)
        return l
    }
}
