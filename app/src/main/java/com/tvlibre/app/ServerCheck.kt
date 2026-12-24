package com.tvlibre.app

import java.net.HttpURLConnection
import java.net.URL

/**
 * Vérification rapide d'un serveur / d'une playlist : on lit seulement le début de la réponse
 * (quelques Ko), sans télécharger toute la liste. Sert à cacher automatiquement les listes
 * qui ne marchent plus (jamais à les effacer).
 */
object ServerCheck {
    enum class State { OK, DEAD, UNKNOWN }

    /** OK : le serveur répond avec une liste ; DEAD : mort ou vide ; UNKNOWN : pas de réseau, on ne juge pas. */
    fun check(url: String): State {
        if (!url.startsWith("http")) return State.OK
        val first = once(url, StreamUrl.USER_AGENT)
        if (first != State.DEAD) return first
        if (once(url, StreamUrl.VLC_AGENT) == State.OK) return State.OK
        // Serveur Xtream dont la liste M3U est bloquée ou lente : l'appli lit ses chaînes par
        // l'API (player_api.php) ; s'il y répond, il n'est pas en panne.
        val code = Xtream.fromUrl(url) ?: return State.DEAD
        return if (once(Xtream.apiUrl(code), StreamUrl.USER_AGENT) == State.OK) State.OK else State.DEAD
    }

    private fun once(url: String, agent: String): State {
        var current = try { URL(StreamUrl.rawGithub(url)) } catch (e: Exception) { return State.DEAD }
        repeat(5) {
            val conn = try { current.openConnection() as HttpURLConnection } catch (e: Exception) { return State.DEAD }
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", agent)
            try {
                val code = conn.responseCode
                when (code) {
                    in 200..299 -> {
                        val type = conn.contentType.orEmpty().lowercase()
                        if (type.startsWith("video/") || "mpegurl" in type || "mp2t" in type) return State.OK
                        val buf = ByteArray(2048)
                        val n = conn.inputStream.use { s -> var got = 0; while (got < buf.size) { val r = s.read(buf, got, buf.size - got); if (r < 0) break; got += r }; got }
                        if (n <= 0) return State.DEAD // compte Xtream expiré : réponse vide
                        val head = String(buf, 0, n, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\n', '\r', '\t').lowercase()
                        // Page web d'erreur à la place de la liste.
                        if (head.startsWith("<!doctype") || head.startsWith("<html")) return State.DEAD
                        return State.OK
                    }
                    in 300..399 -> current = URL(current, conn.getHeaderField("Location") ?: return State.DEAD)
                    else -> return State.DEAD
                }
            } catch (e: java.net.UnknownHostException) {
                return if (online()) State.DEAD else State.UNKNOWN
            } catch (e: Exception) {
                return if (online()) State.DEAD else State.UNKNOWN
            } finally {
                conn.disconnect()
            }
        }
        return State.DEAD
    }

    /** Internet marche-t-il ? (sinon aucun serveur n'est jugé mort) */
    fun online(): Boolean = runCatching {
        val c = URL("https://raw.githubusercontent.com/").openConnection() as HttpURLConnection
        c.connectTimeout = 6_000; c.readTimeout = 6_000
        try { c.responseCode > 0 } finally { c.disconnect() }
    }.getOrDefault(false)

    /**
     * Met à jour la liste des serveurs en panne : mort à deux vérifications de suite -> caché ;
     * il répond à nouveau -> il revient tout seul.
     */
    fun update(prefs: Prefs, urls: List<String>, results: Map<String, State>) {
        val dead = prefs.deadPlaylists.toMutableSet()
        val suspect = prefs.suspectPlaylists.toMutableSet()
        for (u in urls) when (results[u]) {
            State.OK -> { dead -= u; suspect -= u }
            State.DEAD -> if (u in suspect) dead += u else suspect += u
            else -> Unit
        }
        dead.retainAll(urls.toSet()); suspect.retainAll(urls.toSet())
        prefs.deadPlaylists = dead
        prefs.suspectPlaylists = suspect
    }
}
