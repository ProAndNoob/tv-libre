package com.tvlibre.app

/**
 * Codes des applis « Smarters Pro » / Xtream Codes : adresse du serveur (DNS), identifiant
 * et mot de passe de l'utilisateur. Ce sont les propres accès de l'utilisateur : on les lit
 * tels quels, sous toutes les formes où on les reçoit (message copié, lien get.php,
 * player_api.php, lien d'une chaîne …/live/identifiant/motdepasse/123.ts).
 */
object Xtream {
    data class Code(val server: String, val user: String, val pass: String)

    private val SERVER_KEYS = listOf(
        "url", "host", "hôte", "dns", "server", "serveur", "portal", "portail", "lien", "link", "adresse", "address", "domain", "domaine",
        "الرابط", "رابط", "السيرفر", "سيرفر", "الخادم", "العنوان",
    )
    private val USER_KEYS = listOf(
        "username", "user name", "user", "usr", "login", "identifiant", "utilisateur", "nom d'utilisateur", "id",
        "اسم المستخدم", "المستخدم", "يوزر",
    )
    private val PASS_KEYS = listOf(
        "password", "pass", "pwd", "pw", "mot de passe", "mdp", "كلمة السر", "كلمة المرور", "الرقم السري", "باسورد",
    )

    /** Texte collé (message du fournisseur, lien…) -> serveur + identifiant + mot de passe, ou null. */
    fun parse(text: String): Code? {
        val t = text.trim().replace(' ', ' ')
        if (t.isEmpty()) return null
        if (t.none { it.isWhitespace() }) fromUrl(t)?.let { return it }
        // Lien dans un message : get.php / player_api.php / chaîne …/live/u/p/1.ts
        Regex("""https?://\S+""").findAll(t).forEach { m -> fromUrl(m.value.trimEnd('.', ',', ')', ']'))?.let { return it } }
        fromLabels(t)?.let { return it }
        // « serveur:8080 identifiant motdepasse » sur une ligne (espaces, virgules, | ou ;).
        val parts = t.split(Regex("""[\s,;|]+""")).filter { it.isNotBlank() }
        if (parts.size == 3 && looksLikeServer(parts[0])) return Code(base(parts[0]), parts[1], parts[2])
        return null
    }

    private fun looksLikeServer(s: String) = "://" in s || StreamUrl.looksLikeHost(s)

    /** Lien qui contient déjà l'identifiant et le mot de passe. */
    fun fromUrl(url: String): Code? {
        val u = url.trim()
        if (!u.startsWith("http", true) && !StreamUrl.looksLikeHost(u)) return null
        val full = if ("://" in u) u else "http://$u"
        val q = full.substringAfter('?', "")
        if (q.isNotEmpty()) {
            fun param(k: String) = q.split('&').firstOrNull { it.substringBefore('=').equals(k, true) }
                ?.substringAfter('=', "")?.let { java.net.URLDecoder.decode(it, "UTF-8") }.orEmpty()
            val user = param("username"); val pass = param("password")
            if (user.isNotBlank() && pass.isNotBlank()) return Code(base(full), user, pass)
        }
        // http://serveur:8080/live/u/p/123.ts, /movie/u/p/5.mkv, /series/…, ou /u/p/123
        val path = full.substringAfter("://").substringBefore('?').substringBefore('|').split('/').drop(1)
        val i = path.indexOfFirst { it.lowercase() in setOf("live", "movie", "series", "timeshift") }
        val rest = if (i >= 0) path.drop(i + 1) else path
        if (rest.size >= 3 && rest[2].substringBefore('.').all { it.isDigit() } && rest[2].isNotEmpty() &&
            rest[0].isNotBlank() && rest[1].isNotBlank() && (i >= 0 || path.size == 3)
        ) return Code(base(full), rest[0], rest[1])
        return null
    }

    /** Message « URL: … / Username: … / Password: … » (français, anglais, arabe). */
    private fun fromLabels(t: String): Code? {
        var server = ""; var user = ""; var pass = ""
        // Une étiquette par ligne ; « URL: x User: y Pass: z » sur une seule ligne marche aussi.
        val all = (SERVER_KEYS + USER_KEYS + PASS_KEYS).sortedByDescending { it.length }
        val label = Regex(
            "(?i)(?:^|[^\\p{L}\\p{N}'])(" + all.joinToString("|") { Regex.escape(it) } + ")\\s*[:=：➜→>-]+\\s*",
        )
        val hits = label.findAll(t).toList()
        hits.forEachIndexed { n, m ->
            val end = if (n + 1 < hits.size) hits[n + 1].range.first else t.length
            val value = t.substring(m.range.last + 1, end).trim().lineSequence().firstOrNull()?.trim()
                ?.split(Regex("\\s+"))?.firstOrNull()?.trim('"', '\'', '`', '*').orEmpty()
            if (value.isEmpty()) return@forEachIndexed
            val k = m.groupValues[1].lowercase()
            when {
                k in SERVER_KEYS && server.isEmpty() && looksLikeServer(value) -> server = value
                k in USER_KEYS && user.isEmpty() -> user = value
                k in PASS_KEYS && pass.isEmpty() -> pass = value
            }
        }
        return if (server.isNotEmpty() && user.isNotEmpty() && pass.isNotEmpty()) Code(base(server), user, pass) else null
    }

    /** « serveur:8080/get.php?… » -> « http://serveur:8080 » (http par défaut, comme Smarters). */
    fun base(server: String): String {
        val raw = StreamUrl.clean(server).trim().let { if ("://" in it) it else "http://$it" }
        val s = StreamUrl.withScheme(raw)
        val scheme = s.substringBefore("://")
        val host = s.substringAfter("://").substringBefore('/').substringBefore('?')
        return "$scheme://$host"
    }

    /** Guide des programmes du serveur (xmltv.php). */
    fun epgUrl(c: Code): String = "${c.server}/xmltv.php?username=${enc(c.user)}&password=${enc(c.pass)}"

    fun m3uUrl(c: Code): String = StreamUrl.xtream(c.server, c.user, c.pass)!!

    private fun enc(v: String) = java.net.URLEncoder.encode(v.trim(), "UTF-8")

    fun apiUrl(c: Code, action: String = ""): String =
        "${c.server}/player_api.php?username=${enc(c.user)}&password=${enc(c.pass)}" + if (action.isEmpty()) "" else "&action=$action"

    class Refused : Exception("Identifiant ou mot de passe refusé par le serveur")

    /**
     * Chaînes en direct par l'API des applis Smarters (player_api.php), quand le serveur
     * bloque la liste M3U (get.php). [get] télécharge un lien et rend le texte.
     */
    fun liveChannels(c: Code, get: (String) -> String): List<Channel> {
        val info = runCatching { JsonPlaylist.Reader(get(apiUrl(c))).value() as? Map<*, *> }.getOrNull()
        val user = info?.get("user_info") as? Map<*, *>
        if (user != null && user["auth"].toString().substringBefore('.') == "0") throw Refused()
        val formats = (user?.get("allowed_output_formats") as? List<*>)?.map { it.toString() }.orEmpty()
        val ext = if (formats.isNotEmpty() && "ts" !in formats && "m3u8" in formats) "m3u8" else "ts"
        val cats = runCatching { JsonPlaylist.Reader(get(apiUrl(c, "get_live_categories"))).value() as? List<*> }
            .getOrNull().orEmpty().mapNotNull { it as? Map<*, *> }
            .associate { it["category_id"].toString().substringBefore('.') to it["category_name"]?.toString().orEmpty() }
        val streams = JsonPlaylist.Reader(get(apiUrl(c, "get_live_streams"))).value() as? List<*>
            ?: throw Refused()
        return liveFrom(c, streams, cats, ext)
    }

    fun liveFrom(c: Code, streams: List<*>, cats: Map<String, String>, ext: String = "ts"): List<Channel> =
        streams.mapNotNull { it as? Map<*, *> }.mapNotNull { s ->
            if (s["is_adult"].toString().substringBefore('.') == "1") return@mapNotNull null
            val id = s["stream_id"]?.toString()?.substringBefore('.')?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val direct = s["direct_source"]?.toString().orEmpty()
            Channel(
                name = s["name"]?.toString()?.trim().orEmpty().ifEmpty { id },
                url = direct.takeIf { it.startsWith("http") } ?: "${c.server}/live/${enc(c.user)}/${enc(c.pass)}/$id.$ext",
                logo = s["stream_icon"]?.toString().orEmpty(),
                group = cats[s["category_id"].toString().substringBefore('.')]?.takeIf { it.isNotBlank() } ?: "Autres",
                tvgId = s["epg_channel_id"]?.toString().orEmpty().takeIf { it != "null" }.orEmpty(),
            ).let { ch ->
                // Replay du fournisseur (tv_archive) : adresse « timeshift » des serveurs Xtream.
                val days = s["tv_archive_duration"]?.toString()?.substringBefore('.')?.toIntOrNull() ?: 0
                if (s["tv_archive"].toString().substringBefore('.') == "1" && days > 0)
                    ch.copy(catchup = "xc", catchupDays = days, catchupSource = "${c.server}/timeshift/${enc(c.user)}/${enc(c.pass)}/{duration:60}/{local:Y-m-d:H-M}/$id.ts")
                else ch
            }
        }.let(Playlists::noAdult)
}
