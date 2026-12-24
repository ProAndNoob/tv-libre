package com.tvlibre.app

/**
 * « Tous mes serveurs » en une seule liste, comme une box IPTV :
 *  - catégories des différents serveurs nettoyées et fusionnées (« |FR| SPORT », « FR - Sport » = une) ;
 *  - toujours le même ordre : Algérie, Maghreb, arabe, France, sport, autres pays… (voir [ProGroups]) ;
 *  - même chaîne sur plusieurs serveurs = une seule ligne, les autres serveurs deviennent ses liens
 *    de secours (le lecteur passe au suivant si le premier ne marche pas) ;
 *  - films et séries des serveurs dans leurs propres catégories, après le direct.
 * Rien n'est retiré, sauf le contenu adulte (interdit partout).
 */
object ServerMerge {
    fun merge(lists: List<List<Channel>>): List<Channel> {
        val out = ArrayList<Channel>()
        val extra = HashMap<Int, LinkedHashSet<String>>() // ligne gardée -> liens des autres serveurs
        val firstOf = HashMap<String, Int>() // clé de la chaîne -> ligne gardée
        val display = HashMap<String, String>() // clé de catégorie -> nom affiché (le premier vu)
        val clean = HashMap<String, String>()
        val seen = HashSet<String>()
        val regions = HashMap<String, Int>()
        for (list in lists) for (c in list) {
            if (!seen.add(c.url) || Playlists.isAdult(c)) continue
            val kind = ProGroups.kind(c)
            val raw = c.group.ifBlank { "Autres" }
            val name = clean.getOrPut(raw) { ProGroups.clean(raw) }
            val shown = when (kind) {
                ProGroups.Kind.LIVE -> name
                ProGroups.Kind.MOVIE -> ProGroups.MOVIE_PREFIX + name
                ProGroups.Kind.SERIES -> ProGroups.SERIES_PREFIX + name
            }
            val g = display.getOrPut(kind.ordinal.toString() + ProGroups.key(shown)) { shown }
            if (kind == ProGroups.Kind.LIVE) {
                // Même nom dans deux pays (beIN Sports 1 France / arabe) : deux chaînes différentes.
                val dk = ProGroups.dupKey(c.name).let { if (it.isEmpty()) it else regions.getOrPut(g) { ProGroups.region(g) }.toString() + ":" + it }
                if (dk.isNotEmpty()) {
                    val i = firstOf[dk]
                    if (i != null) {
                        extra.getOrPut(i) { LinkedHashSet() } += StreamUrl.alternatives(c.url)
                        val k = out[i]
                        if (k.logo.isEmpty() && c.logo.isNotEmpty() || k.tvgId.isEmpty() && c.tvgId.isNotEmpty())
                            out[i] = k.copy(logo = k.logo.ifEmpty { c.logo }, tvgId = k.tvgId.ifEmpty { c.tvgId })
                        continue
                    }
                    firstOf[dk] = out.size
                }
            }
            out += if (c.group == g) c else c.copy(group = g)
        }
        for ((i, more) in extra) {
            val k = out[i]
            val urls = (StreamUrl.alternatives(k.url) + more).distinct()
            out[i] = k.copy(url = urls.joinToString(StreamUrl.ALT))
        }
        fun kindRank(g: String) = when { g.startsWith(ProGroups.MOVIE_PREFIX) -> 1; g.startsWith(ProGroups.SERIES_PREFIX) -> 2; else -> 0 }
        fun bare(g: String) = g.removePrefix(ProGroups.MOVIE_PREFIX).removePrefix(ProGroups.SERIES_PREFIX)
        val byGroup = out.groupBy { it.group }
        return byGroup.keys.sortedWith(compareBy<String> { kindRank(it) }.thenComparator { a, b -> ProGroups.groupOrder.compare(bare(a), bare(b)) })
            .flatMap { g -> byGroup[g]!!.sortedWith(ProGroups.byName) }
    }

    /** Ordre des catégories d'une liste fusionnée (celui de [merge]). */
    val groupOrder: Comparator<String> = Comparator { a, b ->
        fun kindRank(g: String) = when { g.startsWith(ProGroups.MOVIE_PREFIX) -> 1; g.startsWith(ProGroups.SERIES_PREFIX) -> 2; else -> 0 }
        fun bare(g: String) = g.removePrefix(ProGroups.MOVIE_PREFIX).removePrefix(ProGroups.SERIES_PREFIX)
        kindRank(a).compareTo(kindRank(b)).let { if (it != 0) it else ProGroups.groupOrder.compare(bare(a), bare(b)) }
    }
}
