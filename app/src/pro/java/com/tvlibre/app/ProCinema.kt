package com.tvlibre.app

import java.io.File

/**
 * Rubriques fixes en bas de la liste des groupes : Cinéma français, Cinéma anglais, Séries,
 * Reportages. Leurs liens viennent du fichier playlists/films.m3u du dépôt GitHub : on y ajoute
 * des liens gratuits et légaux, ils arrivent dans l'appli sans mise à jour.
 * Ce ne sont pas des serveurs de l'utilisateur : rien à ajouter ni à supprimer de son côté.
 */
object ProCinema {
    const val URL = "https://raw.githubusercontent.com/ProAndNoob/tv-libre/main/playlists/films.m3u"

    data class Shelf(val key: String, val icon: String, val label: String)

    val SHELVES = listOf(
        Shelf("\u0002cine-fr", "🎬", "Cinéma français"),
        Shelf("\u0002cine-en", "🎬", "Cinéma anglais"),
        Shelf("\u0002series", "🎞", "Séries"),
        Shelf("\u0002docs", "🌍", "Reportages"),
    )
    val KEYS = SHELVES.map { it.key }

    fun shelf(key: String) = SHELVES.firstOrNull { it.key == key }

    /** group-title du fichier -> rubrique (« Cinéma français », « Films FR », « Séries », « Documentaires »…). */
    fun keyOf(groupTitle: String): String? {
        val g = groupTitle.lowercase()
        return when {
            Regex("""s[ée]rie|مسلسل""").containsMatchIn(g) -> SHELVES[2].key
            Regex("""report|docu|وثائق""").containsMatchIn(g) -> SHELVES[3].key
            Regex("""angl|english|\ben\b|\bus\b|\buk\b""").containsMatchIn(g) -> SHELVES[1].key
            Regex("""fran|french|\bfr\b|cin[ée]ma|film""").containsMatchIn(g) -> SHELVES[0].key
            else -> null
        }
    }

    /** Fichier M3U -> titres de chaque rubrique (jamais d'adulte ni d'Israël). */
    fun parse(text: String): Map<String, List<Channel>> {
        val out = LinkedHashMap<String, MutableList<Channel>>()
        val seen = HashSet<String>()
        for (c in M3uParser.parse(text)) {
            val key = keyOf(c.group) ?: continue
            if (Playlists.isAdult(c) || !seen.add(c.url)) continue
            out.getOrPut(key) { mutableListOf() } += c.copy(group = shelf(key)!!.label)
        }
        return out
    }

    fun cacheFile(dir: File) = File(dir, "cinema.m3u")

    /** Liste gardée sur l'appareil (affichée tout de suite, même sans Internet). */
    fun loadSaved(dir: File): Map<String, List<Channel>> =
        runCatching { parse(cacheFile(dir).readText()) }.getOrDefault(emptyMap())

    /** Télécharge la liste ; null si GitHub ne répond pas (on garde l'ancienne). */
    fun download(dir: File): Map<String, List<Channel>>? {
        val text = runCatching { Loader.download(URL) }.getOrNull() ?: return null
        if (!text.trimStart().startsWith("#EXTM3U")) return null
        runCatching { cacheFile(dir).writeText(text) }
        return parse(text)
    }
}

/**
 * Liens ajoutés par l'utilisateur dans ces rubriques (SABEG IPTV seulement ; pas dans Mondiva
 * IPTV Pro, où l'on n'ajoute ni serveur ni lien). Gardés sur l'appareil, jamais effacés
 * par une mise à jour de la liste GitHub.
 */
object ProCinemaUser {
    val CAN_ADD = BuildConfig.RELEASE_TAG != "mondiva"
    /** Ligne « ➕ Ajouter un lien » en tête d'une rubrique. */
    const val ADD = "tvlibre-cinema-add:"

    fun file(dir: File) = File(dir, "cinema-mes-liens.m3u")

    fun load(dir: File): Map<String, List<Channel>> =
        if (!CAN_ADD) emptyMap() else runCatching { ProCinema.parse(file(dir).readText()) }.getOrDefault(emptyMap())

    fun save(dir: File, links: Map<String, List<Channel>>) {
        val sb = StringBuilder("#EXTM3U\n")
        for ((key, list) in links) {
            val label = ProCinema.shelf(key)?.label ?: continue
            for (c in list) {
                val name = c.name.replace(Regex("""[\r\n,]"""), " ").trim()
                val logo = if (c.logo.isNotBlank()) " tvg-logo=\"${c.logo.replace("\"", "")}\"" else ""
                sb.append("#EXTINF:-1$logo group-title=\"$label\",$name\n").append(c.url.trim()).append('\n')
            }
        }
        runCatching { file(dir).writeText(sb.toString()) }
    }

    fun add(dir: File, key: String, name: String, url: String): Boolean {
        val label = ProCinema.shelf(key)?.label ?: return false
        val c = Channel(name.ifBlank { url.substringAfterLast('/').substringBefore('?').ifBlank { "Lien" } }, url.trim(), group = label)
        if (Playlists.isAdult(c)) return false
        val m = load(dir).mapValues { it.value.toMutableList() }.toMutableMap()
        val l = m.getOrPut(key) { mutableListOf() }
        if (l.none { it.url == c.url }) l += c
        save(dir, m)
        return true
    }

    fun remove(dir: File, url: String) {
        save(dir, load(dir).mapValues { e -> e.value.filter { it.url != url } })
    }
}
