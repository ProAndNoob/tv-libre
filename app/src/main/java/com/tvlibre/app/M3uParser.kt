package com.tvlibre.app

/** Une chaîne de la playlist. */
data class Channel(
    val name: String,
    val url: String,
    val logo: String = "",
    val group: String = "Autres",
    val tvgId: String = "",
)

/**
 * Analyse une playlist M3U étendue :
 *   #EXTM3U
 *   #EXTINF:-1 tvg-id="x" tvg-logo="https://…" group-title="News",Nom de la chaîne
 *   https://exemple.com/flux.m3u8
 */
object M3uParser {
    private val attrRegex = Regex("""([\w-]+)="([^"]*)"""")

    fun parse(text: String): List<Channel> {
        val result = mutableListOf<Channel>()
        var pending: Channel? = null
        var referer = ""

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val attrs = attrRegex.findAll(line)
                        .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    // Le nom est après la dernière virgule située hors des guillemets.
                    val name = nameAfterComma(line).ifBlank { attrs["tvg-name"].orEmpty() }
                    val group = attrs["group-title"].orEmpty().split(';').first().trim()
                    pending = Channel(
                        name = name.ifBlank { "Sans nom" },
                        url = "",
                        logo = attrs["tvg-logo"].orEmpty(),
                        group = group.ifBlank { "Autres" },
                        tvgId = attrs["tvg-id"].orEmpty(),
                    )
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    val g = line.substringAfter(':').trim()
                    if (g.isNotEmpty()) pending = pending?.copy(group = g)
                }
                line.startsWith("#EXTVLCOPT:http-referrer=", ignoreCase = true) ->
                    referer = line.substringAfter('=').trim()
                line.startsWith("#") -> Unit // autres directives ignorées
                else -> {
                    val url = if (referer.isNotEmpty() && '|' !in line) "$line|Referer=$referer" else line
                    pending?.let { result += it.copy(url = url) }
                    pending = null
                    referer = ""
                }
            }
        }
        return result
    }

    /** Écrit une liste de chaînes au format M3U (pour le cache). */
    fun write(channels: List<Channel>): String = buildString {
        appendLine("#EXTM3U")
        for (c in channels) {
            fun q(v: String) = v.replace("\"", "'")
            appendLine("#EXTINF:-1 tvg-id=\"${q(c.tvgId)}\" tvg-logo=\"${q(c.logo)}\" group-title=\"${q(c.group)}\",${c.name}")
            appendLine(c.url)
        }
    }

    private fun nameAfterComma(line: String): String {
        var inQuotes = false
        var lastComma = -1
        line.forEachIndexed { i, c ->
            if (c == '"') inQuotes = !inQuotes
            else if (c == ',' && !inQuotes) lastComma = i
        }
        return if (lastComma >= 0) line.substring(lastComma + 1).trim() else ""
    }
}
