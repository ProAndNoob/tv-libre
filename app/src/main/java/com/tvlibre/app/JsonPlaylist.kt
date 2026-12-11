package com.tvlibre.app

/**
 * Listes de chaînes au format JSON (ex. https://iptv-org.github.io/api/streams.json, ou tout
 * fichier .json qui contient des objets avec une adresse « url » / « stream » / « link »…).
 * Lecteur JSON minimal, sans bibliothèque.
 */
object JsonPlaylist {
    fun looksLikeJson(text: String): Boolean = text.trimStart().let { it.startsWith("[") || it.startsWith("{") }

    private val URL_KEYS = listOf("url", "stream_url", "streamurl", "stream", "link", "src", "file", "source", "uri", "m3u8", "hls")
    private val NAME_KEYS = listOf("title", "name", "channel_name", "channelname", "label", "channel")
    private val GROUP_KEYS = listOf("group", "group_title", "category", "categories", "genre")
    private val LOGO_KEYS = listOf("logo", "tvg_logo", "icon", "image", "thumbnail")

    fun parse(text: String): List<Channel> {
        val root = try { Reader(text).value() } catch (e: Exception) { return emptyList() }
        val out = mutableListOf<Channel>()
        walk(root, out)
        return out.distinctBy { it.url }
    }

    private fun walk(v: Any?, out: MutableList<Channel>) {
        when (v) {
            is List<*> -> v.forEach { walk(it, out) }
            is Map<*, *> -> {
                val ch = toChannel(v)
                if (ch != null) out += ch else v.values.forEach { walk(it, out) }
            }
        }
    }

    private fun str(m: Map<*, *>, keys: List<String>): String {
        for (k in keys) {
            val e = m.entries.firstOrNull { (it.key as? String)?.lowercase() == k } ?: continue
            when (val x = e.value) {
                is String -> if (x.isNotBlank()) return x.trim()
                is List<*> -> (x.firstOrNull { it is String && it.isNotBlank() } as? String)?.let { return it.trim() }
                is Map<*, *> -> str(x, listOf("name", "title"))
                    .takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        return ""
    }

    private fun toChannel(m: Map<*, *>): Channel? {
        val url = str(m, URL_KEYS)
        if (!Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://""").containsMatchIn(url)) return null
        val id = (m.entries.firstOrNull { (it.key as? String)?.lowercase() in setOf("channel", "tvg_id", "tvgid", "id") }?.value as? String)
            ?.takeIf { '.' in it && ' ' !in it }.orEmpty()
        var name = str(m, NAME_KEYS).ifEmpty { id.substringBefore('.').ifEmpty { StreamUrl.guessName(url) } }
        (m.entries.firstOrNull { (it.key as? String) == "quality" }?.value as? String)?.let { if (it.isNotBlank()) name += " ($it)" }
        (m.entries.firstOrNull { (it.key as? String) == "labels" }?.value as? List<*>)?.filterIsInstance<String>()?.forEach { name += " [$it]" }
        val cc = Playlists.country(Channel(name, url, tvgId = id))
        val group = str(m, GROUP_KEYS).ifEmpty { if (cc.length == 2) Countries.name(if (cc == "gb") "uk" else cc) else "Autres" }
        val headers = buildString {
            str(m, listOf("user_agent", "useragent", "user-agent")).takeIf { it.isNotEmpty() }?.let { append("|User-Agent=$it") }
            str(m, listOf("referrer", "referer")).takeIf { it.isNotEmpty() }?.let { append("|Referer=$it") }
        }
        return Channel(name, url + headers, str(m, LOGO_KEYS), group, id)
    }

    /** Lecteur JSON : objets -> Map, tableaux -> List, textes, nombres, true/false/null. */
    internal class Reader(val s: String) {
        var i = 0
        /** Profondeur : une réponse de serveur cassée ([[[[…) ne fait pas déborder la pile. */
        private var depth = 0
        private fun enter() { if (++depth > 200) throw IllegalStateException("réponse trop imbriquée") }
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            if (i >= s.length) throw IllegalStateException("fin")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> if (c == '-' || c.isDigit()) number() else throw IllegalStateException("car. $c")
            }
        }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            enter()
            i++; ws()
            if (s[i] == '}') { i++; depth--; return m }
            while (true) {
                ws(); val k = string(); ws()
                i++ // ':'
                m[k] = value(); ws()
                if (s[i] == ',') { i++; continue }
                i++ // '}'
                depth--
                return m
            }
        }
        fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            enter()
            i++; ws()
            if (s[i] == ']') { i++; depth--; return l }
            while (true) {
                l += value(); ws()
                if (s[i] == ',') { i++; continue }
                i++ // ']'
                depth--
                return l
            }
        }
        fun string(): String {
            val sb = StringBuilder()
            i++ // '"'
            while (true) {
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        when (val e = s[i++]) {
                            'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                            'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }
        fun number(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(start, i).toDouble()
        }
    }
}
