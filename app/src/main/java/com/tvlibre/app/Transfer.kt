package com.tvlibre.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * Transfert TV Libre -> M'toussa TV (sur le même appareil) : tous mes serveurs, codes Xtream,
 * liens de playlists, mes liens et mes playlists créées 📝, d'un coup. Rien n'est filtré
 * sauf l'adulte (interdit partout). Les données ne quittent jamais l'appareil.
 */
object Transfer {
    const val AUTHORITY = "com.tvlibre.app.transfert"
    const val URI = "content://$AUTHORITY/tout"
    const val PRO_PACKAGE = "com.tvlibre.player"
    const val TV_LIBRE_PACKAGE = "com.tvlibre.app"

    /** Une source : lien (serveur, Xtream, playlist) ou liste gardée en texte M3U. */
    data class Item(val name: String, val url: String = "", val m3u: String = "")

    data class Data(val playlists: List<Item>, val files: List<Item>, val epg: List<String>)

    fun encode(d: Data): String = JSONObject()
        .put("v", 1)
        .put("playlists", JSONArray().apply { d.playlists.forEach { put(JSONObject().put("name", it.name).put("url", it.url)) } })
        .put("files", JSONArray().apply { d.files.forEach { put(JSONObject().put("name", it.name).put("m3u", it.m3u)) } })
        .put("epg", JSONArray().apply { d.epg.forEach { put(it) } })
        .toString()

    fun decode(text: String): Data {
        val o = JSONObject(text)
        fun items(key: String, field: String) = o.optJSONArray(key)?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val x = a.optJSONObject(i) ?: return@mapNotNull null
                val v = x.optString(field)
                if (v.isBlank()) null else if (field == "url") Item(x.optString("name"), url = v) else Item(x.optString("name"), m3u = v)
            }
        }.orEmpty()
        val epg = o.optJSONArray("epg")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
        return Data(items("playlists", "url"), items("files", "m3u"), epg)
    }

    /** Tout ce que j'ai ajouté dans TV Libre (côté TV Libre). */
    fun collect(prefs: Prefs, made: MadePlaylists, filesDir: java.io.File? = null): Data {
        val lists = prefs.userPlaylists.map { it.trim() }.filter { it.isNotEmpty() && !Playlists.isAdultUrl(it) }.distinct()
            .map { Item(PlaylistNames.info(it).label, url = it) }
        val files = buildList {
            val links = Playlists.noAdult(prefs.userChannels).filterNot { it.url.startsWith("file:") } // vidéos de TV Libre : illisibles ailleurs
            if (links.isNotEmpty()) add(Item("Mes liens (TV Libre)", m3u = M3uParser.write(links)))
            made.names().forEach { n ->
                val ch = Playlists.noAdult(made.read(n)).map { c -> if (c.group.isBlank() || c.group == "Autres") c.copy(group = n) else c }
                if (ch.isNotEmpty() && !Playlists.isAdultText(n)) add(Item("📝 $n", m3u = M3uParser.write(ch)))
            }
            // Chaînes déjà téléchargées par TV Libre sur cette box (même si un serveur ne répond
            // plus à M'toussa TV) : toutes mes playlists, et la dernière liste affichée.
            filesDir?.let { java.io.File(it, "tivimate/mes-playlists.m3u") }?.takeIf { it.exists() }?.let { f ->
                val ch = Playlists.noAdult(M3uParser.parse(f.readText()))
                if (ch.isNotEmpty()) add(Item("Copie TV Libre : mes playlists", m3u = M3uParser.write(ch)))
            }
            prefs.cachedPlaylist?.let { t -> Playlists.noAdult(M3uParser.parse(t)) }?.takeIf { it.isNotEmpty() }?.let { ch ->
                add(Item("Copie TV Libre : dernière liste", m3u = M3uParser.write(ch)))
            }
        }
        return Data(lists, files, prefs.epgUrls)
    }
}
