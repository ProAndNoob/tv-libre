package com.tvlibre.app

import java.net.HttpURLConnection
import java.net.URL

/**
 * Synchronisation téléphone <-> télé, sans compte.
 * Jumelage une seule fois : un appareil affiche un code court (paste.rs), l'autre le tape.
 * Le code contient l'adresse secrète d'une « boîte » partagée (jsonblob.com) ; ensuite chaque
 * appareil y lit et y écrit tout seul (à l'ouverture, après chaque ajout, toutes les 5 min),
 * dans les deux sens. On ne fait qu'additionner : rien n'est jamais effacé.
 */
object Sync {
    private const val HOST = "https://paste.rs/"
    private const val MARK = "#TVLIBRE-SYNC"
    private const val PLAYLIST = "#TVLIBRE-PLAYLIST:"
    private const val FAV = "#TVLIBRE-FAV:"
    private const val BOX = "#TVLIBRE-BOX:"
    private const val BOX_HOST = "https://jsonblob.com/api/jsonBlob"

    data class Bundle(
        val channels: List<Channel>,
        val playlists: List<String>,
        val favorites: Set<String>,
        /** Boîte partagée de la synchro auto (seulement dans un code de jumelage). */
        val box: String? = null,
    )

    /** Réunion des deux côtés : on garde tout, sans doublon (ordre : a puis b). */
    fun merge(a: Bundle, b: Bundle): Bundle = Bundle(
        channels = (a.channels + b.channels).distinctBy { it.url },
        playlists = (a.playlists + b.playlists).distinct(),
        favorites = a.favorites + b.favorites,
        box = a.box ?: b.box,
    )

    /** Même contenu (l'ordre ne compte pas) : rien à écrire. */
    fun same(a: Bundle, b: Bundle): Boolean =
        a.channels.map { it.url }.toSet() == b.channels.map { it.url }.toSet() &&
            a.playlists.toSet() == b.playlists.toSet() && a.favorites == b.favorites

    fun encode(b: Bundle): String = buildString {
        appendLine(MARK)
        b.box?.let { appendLine(BOX + it) }
        b.playlists.forEach { appendLine(PLAYLIST + it) }
        b.favorites.forEach { appendLine(FAV + it) }
        append(M3uParser.write(b.channels))
    }

    fun decode(text: String): Bundle? {
        if (!text.trimStart().startsWith(MARK)) return null
        val lines = text.lines()
        return Bundle(
            channels = M3uParser.parse(lines.filterNot { it.startsWith(MARK) || it.startsWith(PLAYLIST) || it.startsWith(FAV) || it.startsWith(BOX) }.joinToString("\n")),
            playlists = lines.filter { it.startsWith(PLAYLIST) }.map { it.removePrefix(PLAYLIST).trim() }.filter { it.isNotEmpty() },
            favorites = lines.filter { it.startsWith(FAV) }.map { it.removePrefix(FAV).trim() }.filter { it.isNotEmpty() }.toSet(),
            box = lines.firstOrNull { it.startsWith(BOX) }?.removePrefix(BOX)?.trim()?.takeIf { isBoxId(it) },
        )
    }

    fun isBoxId(id: String) = Regex("""^[A-Za-z0-9-]{4,64}$""").matches(id)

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

    // ---- Boîte partagée (synchro auto) ----

    class BoxGone : Exception("boîte expirée")

    private fun open(url: String, method: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "TVLibre")
        }

    private fun send(con: HttpURLConnection, text: String) {
        con.doOutput = true
        con.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        val json = org.json.JSONObject().put("tvlibre", text).toString()
        con.outputStream.use { it.write(json.toByteArray()) }
    }

    /** Crée la boîte avec ce contenu ; renvoie son identifiant secret. */
    fun createBox(text: String): String {
        val con = open(BOX_HOST, "POST")
        send(con, text)
        if (con.responseCode !in 200..299) throw Exception("jsonblob ${con.responseCode}")
        val id = (con.getHeaderField("Location") ?: con.getHeaderField("X-jsonblob") ?: "").trimEnd('/').substringAfterLast('/')
        if (!isBoxId(id)) throw Exception("jsonblob ?")
        return id
    }

    /** Contenu de la boîte ; BoxGone si elle n'existe plus. */
    fun readBox(id: String): String {
        val con = open("$BOX_HOST/$id", "GET")
        if (con.responseCode == 404) throw BoxGone()
        if (con.responseCode !in 200..299) throw Exception("jsonblob ${con.responseCode}")
        val body = con.inputStream.bufferedReader().readText()
        return runCatching { org.json.JSONObject(body).optString("tvlibre") }.getOrDefault("")
    }

    fun writeBox(id: String, text: String) {
        val con = open("$BOX_HOST/$id", "PUT")
        send(con, text)
        if (con.responseCode == 404) throw BoxGone()
        if (con.responseCode !in 200..299) throw Exception("jsonblob ${con.responseCode}")
    }
}
