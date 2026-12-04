package com.tvlibre.app

import java.net.HttpURLConnection
import java.net.URL

/**
 * Synchronisation téléphone -> télé, sans compte : le téléphone envoie ses chaînes et playlists
 * sur paste.rs (texte privé, adresse secrète) et affiche un code court ; la télé tape ce code
 * et ajoute ce qui lui manque. Rien n'est jamais effacé sur la télé.
 */
object Sync {
    private const val HOST = "https://paste.rs/"
    private const val MARK = "#TVLIBRE-SYNC"
    private const val PLAYLIST = "#TVLIBRE-PLAYLIST:"
    private const val FAV = "#TVLIBRE-FAV:"

    data class Bundle(val channels: List<Channel>, val playlists: List<String>, val favorites: Set<String>)

    fun encode(b: Bundle): String = buildString {
        appendLine(MARK)
        b.playlists.forEach { appendLine(PLAYLIST + it) }
        b.favorites.forEach { appendLine(FAV + it) }
        append(M3uParser.write(b.channels))
    }

    fun decode(text: String): Bundle? {
        if (!text.trimStart().startsWith(MARK)) return null
        val lines = text.lines()
        return Bundle(
            channels = M3uParser.parse(lines.filterNot { it.startsWith(MARK) || it.startsWith(PLAYLIST) || it.startsWith(FAV) }.joinToString("\n")),
            playlists = lines.filter { it.startsWith(PLAYLIST) }.map { it.removePrefix(PLAYLIST).trim() }.filter { it.isNotEmpty() },
            favorites = lines.filter { it.startsWith(FAV) }.map { it.removePrefix(FAV).trim() }.filter { it.isNotEmpty() }.toSet(),
        )
    }

    /** Code tapé (« AbC1 ») ou lien complet -> adresse du texte. */
    fun urlOf(code: String): String? {
        val c = code.trim().removePrefix("https://").removePrefix("http://").removePrefix("paste.rs/").trim('/')
        return if (Regex("""^[A-Za-z0-9]{2,20}$""").matches(c)) HOST + c else null
    }

    /** Envoie (réseau, hors écran principal) ; renvoie le code court. */
    fun upload(text: String): String {
        val con = URL(HOST).openConnection() as HttpURLConnection
        con.requestMethod = "POST"
        con.doOutput = true
        con.connectTimeout = 15_000
        con.readTimeout = 30_000
        con.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
        con.outputStream.use { it.write(text.toByteArray()) }
        val body = (if (con.responseCode in 200..299) con.inputStream else con.errorStream).bufferedReader().readText().trim()
        if (con.responseCode !in 200..299) throw Exception("paste.rs ${con.responseCode}")
        return body.substringAfterLast('/').substringBefore('.')
    }

    fun download(code: String): String {
        val url = urlOf(code) ?: throw Exception("code ?")
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 15_000
        con.readTimeout = 30_000
        if (con.responseCode !in 200..299) throw Exception("code inconnu (${con.responseCode})")
        return con.inputStream.bufferedReader().readText()
    }
}
