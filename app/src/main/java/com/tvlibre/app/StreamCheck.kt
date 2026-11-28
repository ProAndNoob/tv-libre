package com.tvlibre.app

import java.net.HttpURLConnection
import java.net.URL

/** Vérifie rapidement qu'un flux répond (depuis la connexion de l'utilisateur). */
object StreamCheck {
    fun works(url: String): Boolean = try {
        var current = URL(url)
        var ok = false
        for (i in 0 until 5) { // suit les redirections
            val conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 6_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "TVLibre/1.0 (Android)")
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
