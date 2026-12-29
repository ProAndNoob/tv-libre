package com.tvlibre.app

import java.net.HttpURLConnection
import java.net.URL

/** Vérifie rapidement qu'un flux répond (depuis la connexion de l'utilisateur). */
object StreamCheck {
    /** Vrai si au moins une des adresses de la chaîne répond. */
    fun works(url: String): Boolean =
        StreamUrl.isWeb(url) || StreamUrl.alternatives(url).any { !StreamUrl.isWeb(it) && worksOne(it) }

    /**
     * Vraie vérification de lecture : la playlist, puis la variante vidéo, puis le premier
     * segment doit arriver (plus de 10 Ko). Une playlist qui répond sans vidéo derrière
     * ne compte pas.
     */
    private fun worksOne(full: String): Boolean = try {
        val (url, headers) = StreamUrl.split(full)
        val first = fetch(URL(url), headers, 64_000)
        if (first == null) false
        else {
            val (finalUrl, body) = first
            if (!looksLikeStream(url, body)) false
            else if (!body.trimStart().startsWith("#EXTM3U")) true // flux direct (mp4, ts…)
            else {
                var base = finalUrl
                var playlist = body
                if ("#EXT-X-STREAM-INF" in playlist) {
                    val variant = firstUri(playlist)?.let { URL(base, it) }
                    val v = variant?.let { fetch(it, headers, 64_000) }
                    if (v == null || !v.second.trimStart().startsWith("#EXTM3U")) {
                        playlist = ""
                    } else {
                        base = v.first; playlist = v.second
                    }
                }
                val segment = firstUri(playlist)?.let { URL(base, it) }
                val bytes = segment?.let { segmentSize(it, headers) } ?: 0
                bytes > 10_000
            }
        }
    } catch (e: Throwable) {
        false
    }

    private fun firstUri(playlist: String): String? =
        playlist.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }

    private fun open(u: URL, headers: Map<String, String>): HttpURLConnection? {
        var current = u
        repeat(5) { // suit les redirections
            val conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", StreamUrl.USER_AGENT)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                current = URL(current, loc ?: return null)
                return@repeat
            }
            if (code in 200..299) return conn
            conn.disconnect()
            return null
        }
        return null
    }

    /** (adresse finale, début du contenu) ou null. */
    private fun fetch(u: URL, headers: Map<String, String>, max: Int): Pair<URL, String>? {
        val conn = open(u, headers) ?: return null
        return try {
            val bytes = conn.inputStream.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (out.size() < max) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n) }
                out.toByteArray()
            }
            conn.url to String(bytes)
        } finally {
            conn.disconnect()
        }
    }

    private fun segmentSize(u: URL, headers: Map<String, String>): Int {
        val conn = open(u, headers) ?: return 0
        return try {
            conn.inputStream.use { s ->
                var total = 0
                val buf = ByteArray(8192)
                while (total <= 10_000) { val n = s.read(buf); if (n < 0) break; total += n }
                total
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Code HTTP de l'adresse (200, 404…), ou -1 si le serveur ne répond pas du tout.
     * Sert à dire « lien mort » plutôt que « format non lisible ».
     */
    fun httpStatus(full: String): Int = try {
        val (url, headers) = StreamUrl.split(full)
        var current = URL(url)
        var code = -1
        for (i in 0 until 5) {
            val conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", StreamUrl.USER_AGENT)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            code = conn.responseCode
            val loc = conn.getHeaderField("Location")
            conn.disconnect()
            if (code in 300..399 && loc != null) current = URL(current, loc) else break
        }
        code
    } catch (e: java.net.MalformedURLException) {
        0 // rtmp://, udp://… : impossible à tester ici
    } catch (e: Throwable) {
        -1
    }

    enum class Why { NO_ANSWER, CERTIFICATE, REFUSED, GONE, SERVER_ERROR, WEB_PAGE, FORMAT, UNTESTABLE }

    /**
     * Pourquoi une chaîne reste noire, pour un message clair : serveur muet, certificat refusé,
     * accès refusé (401/403 : abonnement, lien expiré ou appareil non autorisé), lien disparu
     * (404/410), panne du serveur (5xx), page web au lieu d'une vidéo, ou format illisible.
     * Simple lecture du début de la réponse : rien n'est contourné.
     */
    fun diagnose(full: String): Pair<Why, Int> = try {
        val (url, headers) = StreamUrl.split(full)
        var current = URL(url)
        var result: Pair<Why, Int> = Why.NO_ANSWER to -1
        for (i in 0 until 5) {
            val conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", StreamUrl.USER_AGENT)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                val code = conn.responseCode
                val loc = conn.getHeaderField("Location")
                if (code in 300..399 && loc != null) { current = URL(current, loc); continue }
                result = when {
                    code == 401 || code == 403 || code == 451 -> Why.REFUSED to code
                    code == 404 || code == 410 -> Why.GONE to code
                    code >= 500 -> Why.SERVER_ERROR to code
                    code >= 400 -> Why.REFUSED to code
                    else -> {
                        val type = conn.contentType.orEmpty().lowercase()
                        val head = runCatching { conn.inputStream.use { s -> val b = ByteArray(512); val n = s.read(b); if (n > 0) String(b, 0, n) else "" } }.getOrDefault("")
                        if ("text/html" in type || head.trimStart().startsWith("<", true)) Why.WEB_PAGE to code else Why.FORMAT to code
                    }
                }
                break
            } finally { conn.disconnect() }
        }
        result
    } catch (e: java.net.MalformedURLException) {
        Why.UNTESTABLE to 0 // rtmp://, udp://… : impossible à tester ici
    } catch (e: javax.net.ssl.SSLException) {
        Why.CERTIFICATE to -1
    } catch (e: java.security.cert.CertificateException) {
        Why.CERTIFICATE to -1
    } catch (e: Throwable) {
        Why.NO_ANSWER to -1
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

    /**
     * "Https://…" (majuscule du clavier) -> "https://…" ; "iptv-org.github.io/…" sans
     * http(s):// -> "https://iptv-org.github.io/…".
     */
    fun withScheme(url: String): String {
        val u = url.trim()
        val i = u.indexOf("://")
        if (i > 0) return u.substring(0, i).lowercase() + u.substring(i)
        val bare = u.removePrefix("//")
        if (!looksLikeHost(bare)) return u
        // Serveur qui commence par des chiffres (1.2.3.4:8080/…) ou avec un port : presque toujours en http.
        val host = bare.substringBefore('/').substringBefore('?')
        // Port 443 = https ; tout autre port (80, 8000, 8080, 25461…) ou une adresse IP = http.
        return if (host.endsWith(":443")) "https://$bare"
        else if (Regex("""^\d{1,3}(\.\d{1,3}){3}(:\d+)?$""").matches(host) || ':' in host) "http://$bare" else "https://$bare"
    }

    /** Adresse sans http:// : « exemple.com/… », « 1.2.3.4:8080/… », « serveur:8000 ». */
    fun looksLikeHost(u: String): Boolean =
        Regex("""^[\w-]+((\.[\w-]+)+(:\d+)?|:\d+)([/?].*)?$""").matches(u.removePrefix("//"))

    /** Codes courts à taper à la place d'un long lien (listes gratuites iptv-org). */
    val SHORT_CODES = linkedMapOf(
        "dz" to "Algérie", "fr" to "France", "be" to "Belgique", "ch" to "Suisse", "ca" to "Canada",
        "ma" to "Maroc", "tn" to "Tunisie", "uk" to "Royaume-Uni", "ae" to "Émirats", "sa" to "Arabie saoudite",
        "qa" to "Qatar", "eg" to "Égypte", "us" to "USA", "lb" to "Liban", "fra" to "Toutes les chaînes en français",
        "ara" to "Toutes les chaînes en arabe", "eng" to "Toutes les chaînes en anglais",
    )

    /** "ch" -> liste suisse ; "fra" -> chaînes en français ; tout code pays à 2 lettres marche. */
    fun shortCode(text: String): String? {
        val c = text.trim().lowercase().let { if (it == "gb") "uk" else it }
        return when {
            c in setOf("fra", "ara", "eng") -> "https://iptv-org.github.io/iptv/languages/$c.m3u"
            Regex("^[a-z]{2}$").matches(c) -> "https://iptv-org.github.io/iptv/countries/$c.m3u"
            else -> null
        }
    }

    /** Nom court d'un lien pour le menu (le mot de passe d'un serveur n'est jamais affiché). */
    fun label(url: String): String {
        SHORT_CODES.keys.firstOrNull { shortCode(it) == url }?.let { return SHORT_CODES[it]!! }
        val host = url.substringAfter("://").substringBefore('/').substringBefore('?')
        if ("get.php" in url || "player_api.php" in url) {
            val user = Regex("""username=([^&]+)""").find(url)?.groupValues?.get(1).orEmpty()
            return "$host ($user)"
        }
        val file = url.substringBefore('?').trimEnd('/').substringAfterLast('/')
        return if (file.isNotEmpty() && file != host) "$file — $host" else host
    }

    /** Serveur Xtream Codes (adresse + identifiant + mot de passe) -> lien de sa liste M3U. */
    fun xtream(server: String, user: String, pass: String): String? {
        // Sans http(s):// : les serveurs Xtream sont presque toujours en http.
        val raw = clean(server).let { if ("://" in it) it else "http://$it" }
        val s = withScheme(raw).substringBefore("/get.php").substringBefore("/player_api.php").trimEnd('/')
        if (!s.startsWith("http") || user.isBlank() || pass.isBlank()) return null
        fun enc(v: String) = java.net.URLEncoder.encode(v.trim(), "UTF-8")
        return "$s/get.php?username=${enc(user)}&password=${enc(pass)}&type=m3u_plus&output=ts"
    }

    /** Comme VLC : certains serveurs IPTV n'acceptent que lui. */
    const val VLC_AGENT = "VLC/3.0.20 LibVLC/3.0.20"

    /**
     * Lien GitHub copié depuis la page web (github.com/…/blob/…, gist.github.com/…) :
     * il renvoie une page HTML, pas le fichier. On le remplace par le lien du fichier brut.
     */
    fun rawGithub(url: String): String {
        val u = url.trim()
        Regex("""^https?://(www\.)?github\.com/([^/]+)/([^/]+)/(blob|raw)/(.+?)(\?.*)?$""").find(u)?.let { m ->
            val (_, user, repo, _, path) = m.destructured
            return "https://raw.githubusercontent.com/$user/$repo/$path"
        }
        Regex("""^https?://gist\.github\.com/([^/]+)/([0-9a-fA-F]+)/?(\?.*)?$""").find(u)?.let { m ->
            return "https://gist.githubusercontent.com/${m.groupValues[1]}/${m.groupValues[2]}/raw"
        }
        Regex("""^https?://gist\.github\.com/([0-9a-fA-F]+)/?(\?.*)?$""").find(u)?.let { m ->
            return "https://gist.githubusercontent.com/anonymous/${m.groupValues[1]}/raw"
        }
        return u
    }

    /** Comme un navigateur : certains serveurs refusent les applis inconnues. */
    const val USER_AGENT = "Mozilla/5.0 (Linux; Android 10; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    /** Lien direct vers une vidéo (pas une playlist) : .ts, .mp4, .mkv, .flv… */
    /** Nom proposé pour un lien d'une seule chaîne, ex. « Bein Xtra Bein » pour bein-xtra-bein.amagi.tv/playlist.m3u8. */
    fun guessName(url: String): String {
        val path = url.substringAfter("://").substringBefore('?').substringBefore('|').trimEnd('/')
        val host = path.substringBefore('/').substringBefore(':')
        val last = path.substringAfterLast('/', "").substringBeforeLast('.')
        val generic = setOf("", "playlist", "index", "master", "live", "chunklist", "mono", "stream", "video", "manifest", "main", "tracks-v1a1")
        val raw = if (last.lowercase() !in generic && last.any { it.isLetter() }) last
            else host.removePrefix("www.").substringBefore('.')
        return raw.replace(Regex("[-_.]+"), " ").trim().split(' ')
            .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }.ifBlank { host.ifBlank { url } }
    }

    fun isDirectVideo(url: String): Boolean =
        Regex("""\.(ts|mts|m2ts|mp4|mkv|flv|avi|mov|webm)$""", RegexOption.IGNORE_CASE)
            .containsMatchIn(url.substringBefore('|').substringBefore('?').substringBefore('#'))

    /**
     * Adresse à lire comme une playlist HLS : .m3u8 / .m3u, ou sans extension du tout
     * (ex. « …/api/free/tv1 »). Sans cela le lecteur la prend pour un fichier vidéo et échoue.
     */
    fun isHls(url: String): Boolean {
        val path = url.substringBefore('|').substringBefore('?').substringBefore('#')
            .substringAfter("://").substringAfter('/', "")
        val last = path.substringAfterLast('/')
        return Regex("""\.m3u8?$""", RegexOption.IGNORE_CASE).containsMatchIn(last) || '.' !in last
    }

    /** Lien YouTube / Dailymotion (http ou https seulement, vrai domaine, pas « fauxyoutube.com »). */
    fun isWeb(url: String): Boolean {
        val uri = try { java.net.URI(url.substringBefore(ALT).substringBefore('|').trim()) } catch (e: Exception) { return false }
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return false
        val h = uri.host?.lowercase() ?: return false
        fun on(d: String) = h == d || h.endsWith(".$d")
        return on("youtube.com") || h == "youtu.be" || on("dailymotion.com")
    }

    /**
     * Adresses que seul le moteur VLC sait lire : rtmp://, rtsp://, udp://, mms://…
     * et vieux formats (.avi, .wmv, .asf, .rm). On les envoie directement à VLC.
     */
    fun vlcOnly(url: String): Boolean {
        val u = url.substringBefore('|').trim()
        val scheme = u.substringBefore("://", "").lowercase()
        if (scheme.isNotEmpty() && scheme !in setOf("http", "https", "file", "content")) return true
        return Regex("""\.(avi|wmv|asf|rm|rmvb|vob|mpg|mpeg)$""", RegexOption.IGNORE_CASE)
            .containsMatchIn(u.substringBefore('?').substringBefore('#'))
    }

    /** Flux direct .ts (MPEG-TS en direct, comme les box IPTV). */
    fun isTs(url: String): Boolean =
        Regex("""\.(ts|mts|m2ts)$""", RegexOption.IGNORE_CASE)
            .containsMatchIn(url.substringBefore('|').substringBefore('?').substringBefore('#'))

    /** ".../chaine.ts?x=1" -> ".../chaine.m3u8?x=1" : la plupart des serveurs .ts donnent aussi le HLS. */
    fun tsToHls(url: String): String {
        val cut = url.indexOfAny(charArrayOf('?', '#', '|')).let { if (it < 0) url.length else it }
        val path = url.substring(0, cut)
        return Regex("""\.(ts|mts|m2ts)$""", RegexOption.IGNORE_CASE).replace(path, ".m3u8") + url.substring(cut)
    }

    /**
     * Lien copié depuis un message : on enlève ce qui l'entoure (```, guillemets, espaces,
     * retours à la ligne) et on garde seulement l'adresse.
     */
    fun clean(text: String): String =
        Regex("""[a-zA-Z][a-zA-Z0-9+.-]*://[^\s`'"<>]+""").find(text)?.value ?: text.trim().trim('`', '"', '\'').trim()

    /**
     * Film ou épisode (fichier entier, pas un direct) : adresses Xtream /movie/ et /series/, ou
     * fichiers vidéo .mp4 .mkv .avi .mov .webm .m4v. Lus sans reconnexion « direct » et repris
     * là où ils étaient.
     */
    fun isVod(url: String): Boolean {
        val u = url.substringBefore(ALT).substringBefore('|').substringBefore('?').substringBefore('#').lowercase()
        return "/movie/" in u || "/movies/" in u || "/series/" in u ||
            Regex("""\.(mp4|mkv|avi|mov|webm|m4v|wmv|flv|mpg|mpeg|3gp)$""").containsMatchIn(u)
    }

    /**
     * Adresse rendue lisible par le lecteur :
     *  - espaces, accents, lettres arabes… encodés (%20…) : sinon le serveur répond « 400 » ;
     *  - lien Dropbox ou Google Drive de partage (page web) -> lien direct du fichier.
     * Les adresses déjà correctes ne changent pas.
     */
    fun playable(url: String): String {
        var u = url.trim()
        Regex("""^https?://(www\.)?dropbox\.com/(.+?)(\?.*)?$""").find(u)?.let { m ->
            val q = m.groupValues[3].removePrefix("?").split('&').filter { it.isNotEmpty() && !it.startsWith("dl=") && !it.startsWith("raw=") }
            u = "https://www.dropbox.com/" + m.groupValues[2] + "?" + (q + "raw=1").joinToString("&")
        }
        Regex("""^https?://drive\.google\.com/(?:file/d/([\w-]{10,})|open\?id=([\w-]{10,})|uc\?(?:.*&)?id=([\w-]{10,}))""").find(u)?.let { m ->
            val id = m.groupValues.drop(1).first { it.isNotEmpty() }
            u = "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
        }
        return encodeUnsafe(u)
    }

    /** Encode seulement ce qui est interdit dans une adresse (espace, accents, arabe, « " < > »…). */
    fun encodeUnsafe(url: String): String {
        if (!url.startsWith("http", ignoreCase = true)) return url
        val allowed = "-._~:/?#[]@!$&'()*+,;=%"
        if (url.all { it.code in 0x21..0x7e && (it.isLetterOrDigit() || it in allowed) }) return url
        val sb = StringBuilder(url.length + 16)
        var i = 0
        while (i < url.length) {
            val ch = url[i]
            if (ch.code in 0x21..0x7e && (ch.isLetterOrDigit() || ch in allowed)) { sb.append(ch); i++; continue }
            val cp = Character.codePointAt(url, i)
            val n = Character.charCount(cp)
            for (b in url.substring(i, i + n).toByteArray(Charsets.UTF_8)) sb.append('%').append("%02X".format(b.toInt() and 0xff))
            i += n
        }
        return sb.toString()
    }

    fun alternatives(url: String): List<String> = url.split(ALT).map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * "url|Referer=a|User-Agent=b" (notre format) ou "url|User-Agent=b&Referer=a" (format Kodi,
     * valeurs encodées %20…) -> (url, en-têtes).
     */
    fun split(one: String): Pair<String, Map<String, String>> {
        val url = one.substringBefore('|').trim()
        val rest = one.substringAfter('|', "")
        val headers = rest.split(Regex("""\||&(?=(?i:user-agent|referer|referrer|origin|cookie|authorization|accept[\w-]*|x-[\w-]+)=)""")).mapNotNull { h ->
            val i = h.indexOf('=')
            if (i <= 0) null else h.substring(0, i).trim() to decode(h.substring(i + 1).trim())
        }.toMap()
        return url to headers
    }

    private fun decode(v: String): String =
        if ('%' in v) try { java.net.URLDecoder.decode(v.replace("+", "%2B"), "UTF-8") } catch (e: Exception) { v } else v
}
