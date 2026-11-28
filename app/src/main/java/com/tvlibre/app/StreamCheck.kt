package com.tvlibre.app

import java.net.HttpURLConnection
import java.net.URL

/** Vérifie rapidement qu'un flux répond (depuis la connexion de l'utilisateur). */
object StreamCheck {
    /** Vrai si au moins une des adresses de la chaîne répond. */
    fun works(url: String): Boolean =
        StreamUrl.isWeb(url) || StreamUrl.alternatives(url).any { !StreamUrl.isWeb(it) && worksOne(it) }

    private fun worksOne(full: String): Boolean = try {
        val (url, headers) = StreamUrl.split(full)
        var current = URL(url)
        var ok = false
        for (i in 0 until 5) { // suit les redirections
            val conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 6_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", StreamUrl.USER_AGENT)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    current = URL(current, conn.getHeaderField("Location") ?: break)
                    continue
                }
                if (code in 200..299) {
                    val head = conn.inputStream.use { s -> ByteArray(512).let { b -> String(b, 0, maxOf(0, s.read(b))) } }
                    ok = looksLikeStream(url, head)
                }
            } finally {
                conn.disconnect()
            }
            break
        }
        ok
    } catch (e: Exception) {
        false
    }

    /** Une playlist HLS doit commencer par #EXTM3U ; une page HTML d'erreur ne compte pas. */
    fun looksLikeStream(url: String, head: String): Boolean {
        val h = head.trimStart()
        if (h.startsWith("#EXTM3U")) return true
        if (h.startsWith("<!DOCTYPE", true) || h.startsWith("<html", true)) return false
        return !url.substringBefore('?').endsWith(".m3u8", true)
    }
}

/**
 * Adresse d'une chaîne :
 *  - plusieurs adresses de secours séparées par " || " (la première qui marche est jouée) ;
 *  - en-têtes à la manière de Kodi : "https://…/flux.m3u8|Referer=https://site/".
 */
object StreamUrl {
    const val ALT = " || "

    /** Comme un navigateur : certains serveurs refusent les applis inconnues. */
    const val USER_AGENT = "Mozilla/5.0 (Linux; Android 10; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    /** Recherche du direct sur YouTube (secours quand le flux de la chaîne ne marche pas). */
    fun youtubeLive(query: String): String =
        "https://www.youtube.com/results?search_query=" + java.net.URLEncoder.encode("$query direct live", "UTF-8") + "&sp=EgJAAQ%253D%253D"

    /** Direct sur YouTube ou Dailymotion : ouvert dans l'appli YouTube / le navigateur. */
    fun isWeb(url: String): Boolean {
        val h = url.substringAfter("://").substringBefore('/').lowercase()
        return h.endsWith("youtube.com") || h == "youtu.be" || h.endsWith("dailymotion.com")
    }

    fun alternatives(url: String): List<String> = url.split(ALT).map { it.trim() }.filter { it.isNotEmpty() }

    fun split(one: String): Pair<String, Map<String, String>> {
        val parts = one.split('|')
        val headers = parts.drop(1).mapNotNull { h ->
            val i = h.indexOf('=')
            if (i <= 0) null else h.substring(0, i).trim() to h.substring(i + 1).trim()
        }.toMap()
        return parts.first().trim() to headers
    }
}
