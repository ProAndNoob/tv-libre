package com.tvlibre.app

/** Une chaîne de la playlist. */
data class Channel(
    val name: String,
    val url: String,
    val logo: String = "",
    val group: String = "Autres",
    val tvgId: String = "",
    /** Langues de la chaîne, ex. "FR · EN" (d'après les listes de langues iptv-org). */
    val lang: String = "",
    /** Replay (catch-up) : type ("default", "append", "shift", "flussonic", "xc"), modèle d'adresse, jours gardés. */
    val catchup: String = "",
    val catchupSource: String = "",
    val catchupDays: Int = 0,
)

/** Codes de langue affichés, le français toujours en premier. */
object Lang {
    val ORDER = listOf("fr", "en", "ar", "ber")
    private val berber = setOf("ber", "kab", "tzm", "shi", "rif", "tmh", "taq", "zgh")
    fun short(code: String): String {
        val c = code.lowercase().substringBefore('-').substringBefore('_')
        return when {
            c in berber -> "BER"
            c == "fr" || c == "fra" || c == "fre" -> "FR"
            c == "en" || c == "eng" -> "EN"
            c == "ar" || c == "ara" -> "AR"
            else -> c.uppercase().take(3)
        }
    }
    private fun rank(code: String) = ORDER.indexOf(short(code).lowercase()).let { if (it < 0) 99 else it }
    fun label(codes: Collection<String>): String =
        codes.map { short(it) }.distinct().sortedBy { rank(it) }.joinToString(" · ")
    fun name(code: String): String = when (short(code)) {
        "FR" -> "Français"; "EN" -> "English"; "AR" -> "العربية"; "BER" -> "Tamazight"
        else -> java.util.Locale(code).displayLanguage.ifBlank { code }
    }
}

/**
 * Analyse une playlist M3U étendue :
 *   #EXTM3U
 *   #EXTINF:-1 tvg-id="x" tvg-logo="https://…" group-title="News",Nom de la chaîne
 *   https://exemple.com/flux.m3u8
 */
object M3uParser {
    private val attrRegex = Regex("""([\w-]+)="([^"]*)"""")

    fun parse(input: String): List<Channel> {
        val text = input.removePrefix("\uFEFF")
        // Liste au format JSON (ex. iptv-org « streams.json ») : lue aussi.
        if (JsonPlaylist.looksLikeJson(text)) return JsonPlaylist.parse(text)
        return parseLines(text.lineSequence())
    }

    /** Même lecture, ligne par ligne (gros fichier lu sans le charger en entier en mémoire). */
    fun parseLines(lines: Sequence<String>): List<Channel> {
        val result = mutableListOf<Channel>()
        var pending: Channel? = null
        var referer = ""
        var agent = ""
        var extra = "" // autres en-têtes (Origin, Cookie…) au format "|Nom=valeur"

        for (raw in lines) {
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
                        lang = attrs["tvg-language"].orEmpty(),
                        catchup = (attrs["catchup"] ?: attrs["catchup-type"]).orEmpty().lowercase()
                            .ifEmpty { if ((attrs["timeshift"] ?: attrs["tvg-rec"]).orEmpty().toIntOrNull()?.let { it > 0 } == true) "shift" else "" },
                        catchupSource = attrs["catchup-source"].orEmpty(),
                        catchupDays = (attrs["catchup-days"] ?: attrs["timeshift"] ?: attrs["tvg-rec"]).orEmpty().trim().toIntOrNull() ?: 0,
                    )
                    // Attributs de la ligne (format iptv-org) : navigateur / site imposés par le serveur.
                    attrs["http-user-agent"]?.takeIf { it.isNotBlank() }?.let { agent = it }
                    attrs["http-referrer"]?.takeIf { it.isNotBlank() }?.let { referer = it }
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    val g = line.substringAfter(':').trim()
                    if (g.isNotEmpty()) pending = pending?.copy(group = g)
                }
                line.startsWith("#EXTVLCOPT:http-referrer=", ignoreCase = true) ->
                    referer = line.substringAfter('=').trim()
                // Comme VLC : navigateur imposé par la playlist pour certains serveurs.
                line.startsWith("#EXTVLCOPT:http-user-agent=", ignoreCase = true) ->
                    agent = line.substringAfter('=').trim()
                line.startsWith("#EXTVLCOPT:http-origin=", ignoreCase = true) ->
                    extra += "|Origin=" + line.substringAfter('=').trim()
                // Format Kodi : en-têtes donnés par #KODIPROP (inputstream.adaptive.stream_headers=…).
                line.startsWith("#KODIPROP:", ignoreCase = true) && "stream_headers=" in line.lowercase() -> {
                    val v = line.substring(line.lowercase().indexOf("stream_headers=") + "stream_headers=".length)
                    StreamUrl.split("x|$v").second.forEach { (k, value) ->
                        when {
                            k.equals("User-Agent", true) -> agent = value
                            k.equals("Referer", true) -> referer = value
                            else -> extra += "|$k=$value"
                        }
                    }
                }
                line.startsWith("#") -> Unit // autres directives ignorées
                line.startsWith("```") -> Unit // reste d'un copier-coller depuis un message
                else -> {
                    var url = if ('|' in line || " || " in line) line.trim('`') else StreamUrl.clean(line)
                    // Adresse sans http:// (ex. « 88.99.1.2:8080/live/1.ts ») : on l'ajoute.
                    if ("://" !in url.substringBefore('|') && StreamUrl.looksLikeHost(url.substringBefore('|'))) url = StreamUrl.withScheme(url.substringBefore('|')) + url.removePrefix(url.substringBefore('|'))
                    if ('|' !in line) {
                        if (referer.isNotEmpty()) url += "|Referer=$referer"
                        if (agent.isNotEmpty()) url += "|User-Agent=$agent"
                        url += extra
                    }
                    // Liste de simples liens (sans #EXTINF) : chaque lien devient une chaîne.
                    val ch = pending ?: if ("://" in url) Channel(
                        name = url.substringBefore('|').substringBefore('?').trimEnd('/').substringAfterLast('/').ifBlank { "Chaîne ${result.size + 1}" },
                        url = "",
                    ) else null
                    ch?.let { result += it.copy(url = url) }
                    pending = null
                    referer = ""
                    agent = ""
                    extra = ""
                }
            }
        }
        return result
    }

    /** Écrit une liste de chaînes au format M3U (pour le cache). */
    fun write(channels: List<Channel>): String = buildString { writeTo(this, channels) }

    /** Même écriture, directement dans un fichier (grosse liste sans tout garder en mémoire). */
    fun writeTo(out: Appendable, channels: List<Channel>) = with(out) {
        appendLine("#EXTM3U")
        for (c in channels) {
            fun q(v: String) = v.replace("\"", "'")
            appendLine("#EXTINF:-1 tvg-id=\"${q(c.tvgId)}\" tvg-logo=\"${q(c.logo)}\" group-title=\"${q(c.group)}\"" + (if (c.lang.isNotEmpty()) " tvg-language=\"${q(c.lang)}\"" else "") +
                (if (c.catchup.isNotEmpty()) " catchup=\"${q(c.catchup)}\" catchup-days=\"${c.catchupDays}\"" + (if (c.catchupSource.isNotEmpty()) " catchup-source=\"${q(c.catchupSource)}\"" else "") else "") +
                ",${c.name}")
            appendLine(c.url)
        }
    }

    /** Liens du guide des programmes (EPG) donnés en tête de la playlist : url-tvg, x-tvg-url, tvg-url. */
    fun epgUrls(text: String): List<String> {
        val head = text.removePrefix("\uFEFF").lineSequence().take(5).firstOrNull { it.trimStart().startsWith("#EXTM3U", ignoreCase = true) } ?: return emptyList()
        return attrRegex.findAll(head)
            .filter { it.groupValues[1].lowercase() in setOf("url-tvg", "x-tvg-url", "tvg-url") }
            .flatMap { it.groupValues[2].split(',', ' ') }
            .map { it.trim() }.filter { it.startsWith("http") }.distinct().toList()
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
