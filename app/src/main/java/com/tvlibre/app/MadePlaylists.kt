package com.tvlibre.app

import java.io.File

/**
 * Playlists créées dans l'appli (comme dans VLC : fichiers, dossiers, liens, puis glisser pour
 * l'ordre). Gardées dans la mémoire interne de l'appli, une par fichier .m3u : une mise à jour
 * ne les efface jamais. Elles apparaissent dans « Mes playlists » avec 📝.
 */
class MadePlaylists(filesDir: File) {
    private val dir = File(filesDir, "mes_playlists_m3u").apply { mkdirs() }

    /** Noms, la plus récemment modifiée d'abord. */
    fun names(): List<String> =
        (dir.listFiles { f -> f.name.endsWith(".m3u") } ?: emptyArray())
            .sortedByDescending { it.lastModified() }
            .map { it.name.removeSuffix(".m3u") }

    fun read(name: String): List<Channel> =
        file(name).takeIf { it.exists() }?.let { M3uParser.parse(it.readText()) }.orEmpty()

    fun save(name: String, items: List<Channel>) = file(name).writeText(toM3u(items))

    fun delete(name: String) { file(name).delete() }

    fun rename(old: String, new: String): Boolean {
        if (safe(new) == safe(old)) return true
        if (file(new).exists()) return false
        return file(old).renameTo(file(new))
    }

    /** Un nom libre : « Ma playlist 1 », « Ma playlist 2 »… */
    fun freeName(base: String): String {
        val taken = names().map { it.lowercase() }.toSet()
        var i = 1
        while ("$base $i".lowercase() in taken) i++
        return "$base $i"
    }

    private fun file(name: String) = File(dir, safe(name) + ".m3u")

    companion object {
        /** Préfixe gardé dans prefs.playlistUrl quand une playlist créée est affichée. */
        const val KEY = "made:"

        /** Nom utilisable comme nom de fichier (sans / \ : * ? " < > |). */
        fun safe(name: String): String =
            name.trim().removeSuffix(".m3u").replace(Regex("""[\\/:*?"<>|\n\r\t]"""), "_").trim().take(60).ifBlank { "Playlist" }

        /** Fichier M3U comme celui de VLC (« Sauvegarder la liste de lecture »). */
        fun toM3u(items: List<Channel>): String = buildString {
            appendLine("#EXTM3U")
            for (c in items) {
                val attrs = buildString {
                    if (c.logo.isNotEmpty()) append(" tvg-logo=\"${c.logo.replace("\"", "'")}\"")
                    if (c.group.isNotEmpty() && c.group != "Autres") append(" group-title=\"${c.group.replace("\"", "'")}\"")
                }
                appendLine("#EXTINF:-1$attrs,${c.name.replace('\n', ' ')}")
                appendLine(c.url)
            }
        }

        /** Déplace l'élément [from] à la place [to] (glisser-déposer ou flèches de la télécommande). */
        fun <T> move(list: MutableList<T>, from: Int, to: Int): Boolean {
            if (from !in list.indices || to !in list.indices || from == to) return false
            list.add(to, list.removeAt(from))
            return true
        }

        private val media = Regex("""\.(mp4|mkv|avi|mov|webm|ts|mts|m2ts|flv|wmv|mpg|mpeg|m4v|3gp|vob|mp3|m4a|aac|ogg|opus|flac|wav)$""", RegexOption.IGNORE_CASE)

        /** Fichier vidéo ou audio (pour « Ajouter un dossier »). */
        fun isMedia(fileName: String, mime: String?): Boolean =
            mime?.startsWith("video/") == true || mime?.startsWith("audio/") == true || media.containsMatchIn(fileName)

        /** Nom affiché d'un fichier : sans l'extension. */
        fun title(fileName: String): String = fileName.substringBeforeLast('.').ifBlank { fileName }

        /** Tri « naturel » : Episode 2 avant Episode 10. */
        val natural: Comparator<String> = Comparator { a, b ->
            val ra = Regex("""\d+|\D+""").findAll(a.lowercase()).map { it.value }.toList()
            val rb = Regex("""\d+|\D+""").findAll(b.lowercase()).map { it.value }.toList()
            for (i in 0 until minOf(ra.size, rb.size)) {
                val x = ra[i]; val y = rb[i]
                val c = if (x[0].isDigit() && y[0].isDigit()) x.trimStart('0').length.compareTo(y.trimStart('0').length).takeIf { it != 0 } ?: x.trimStart('0').compareTo(y.trimStart('0'))
                else x.compareTo(y)
                if (c != 0) return@Comparator c
            }
            ra.size.compareTo(rb.size)
        }
    }
}
