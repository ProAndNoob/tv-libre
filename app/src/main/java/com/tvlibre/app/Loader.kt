package com.tvlibre.app

import java.net.HttpURLConnection
import java.net.URL

/**
 * Téléchargement et préparation des playlists, sans rien d'Android : utilisé par l'appli et
 * par la compilation GitHub qui publie la liste en ligne pour TiviMate.
 */
object Loader {
    private const val ALL_MINE = MainActivity.ALL_MINE

    /** Résultat d'un chargement : chaînes, erreurs, guides annoncés, lien d'une seule chaîne. */
    class Collected(val channels: List<Channel>, val errors: List<String>, val headerEpg: List<String>, val singleStream: Boolean)

    /** Télécharge et prépare les chaînes d'une playlist (à appeler hors du fil principal). */
    fun collect(key: String, userPlaylists: List<String>, userChannels: List<Channel>, notPlaylist: String, progress: ((Int) -> Unit)? = null): Collected = try {
        collectUnsafe(key, userPlaylists, userChannels, notPlaylist, progress)
    } catch (e: Throwable) {
        // Jamais de plantage de l'appli à cause d'un serveur : la liste est seulement marquée en erreur.
        Collected(emptyList(), listOf(problem(e)), emptyList(), false)
    }

    /** Message court pour une erreur de serveur (mémoire, pile, réseau…). */
    fun problem(e: Throwable): String = when (e) {
        is OutOfMemoryError, is TooBig -> TooBig().message!!
        is StackOverflowError -> "Réponse du serveur illisible"
        is java.net.UnknownHostException -> "Serveur introuvable (adresse morte)"
        is java.net.SocketTimeoutException -> "Le serveur ne répond pas"
        else -> e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }

    /**
     * Télécharge chaque source ; pour « tous mes serveurs », plusieurs à la fois (2 sur une petite
     * box, 4 sinon) avec l'avancement en %. L'ordre des sources est gardé.
     */
    private fun <T> mapSources(sources: List<Source>, parallel: Boolean, progress: ((Int) -> Unit)?, one: (Source) -> List<T>): List<List<T>> {
        if (!parallel || sources.size < 2) return sources.mapIndexed { i, s -> one(s).also { progress?.invoke((i + 1) * 100 / sources.size) } }
        val threads = if (Runtime.getRuntime().maxMemory() < 400_000_000L) 2 else 4
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
        val done = java.util.concurrent.atomic.AtomicInteger()
        try {
            val jobs = sources.map { s -> pool.submit<List<T>> { try { one(s) } finally { progress?.invoke(done.incrementAndGet() * 100 / sources.size) } } }
            return jobs.map { j -> try { j.get() } catch (e: Exception) { emptyList() } }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun collectUnsafe(key: String, userPlaylists: List<String>, userChannels: List<Channel>, notPlaylist: String, progress: ((Int) -> Unit)?): Collected {
        val preset = Playlists.find(key)
        val sources = preset?.sources ?: if (key == ALL_MINE) userPlaylists.filter { it.startsWith("http") }.map { Source(it) } else listOf(Source(key))
        val errors = mutableListOf<String>()
        val headerEpg = mutableListOf<String>()
        var singleStream = false
        val result = run {
                val downloaded = java.util.Collections.synchronizedMap(mutableMapOf<String, List<Channel>>()) // une seule fois par URL
                val perSource = mapSources(sources, key == ALL_MINE, progress) { src ->
                    try {
                        src.select(downloaded.getOrPut(src.url) {
                            // Code Smarters / Xtream : si la liste M3U (get.php) est bloquée ou vide,
                            // on prend les chaînes par l'API des applis Smarters (player_api.php).
                            val code = if (preset == null && ("get.php" in src.url || "player_api.php" in src.url)) Xtream.fromUrl(src.url) else null
                            if (code != null) {
                                val m3u = try { if ("get.php" in src.url) M3uParser.parse(download(src.url)) else emptyList() } catch (e: Exception) { emptyList() }
                                return@getOrPut m3u.ifEmpty { Xtream.liveChannels(code) { download(it) } }
                            }
                            val text = download(src.url)
                            if (preset == null) synchronized(headerEpg) { headerEpg += M3uParser.epgUrls(text) }
                            if (preset == null) {
                                val head = text.trimStart().take(300).lowercase()
                                // Lien d'une seule chaîne (.m3u8 HLS) : on la lit directement.
                                if ("#ext-x-" in text.take(20_000).lowercase() && "#extinf:-1" !in text.take(20_000).lowercase()) throw IsStream()
                                if (head.startsWith("<!doctype") || head.startsWith("<html")) throw Exception(notPlaylist)
                            }
                            M3uParser.parse(text)
                        }).let {
                            // Toutes mes playlists ensemble : les listes iptv-org gardent le tri des langues.
                            if (key == ALL_MINE && ("/iptv/" in src.url || "iptv-org" in src.url)) onlyAllowedLanguages(it, downloaded) else it
                        }
                    } catch (e: IsStream) {
                        singleStream = true
                        emptyList()
                    } catch (e: Throwable) {
                        // Serveur mort, trop lent, réponse énorme ou illisible : cette liste seulement est en erreur.
                        synchronized(errors) { errors += problem(e) }
                        emptyList()
                    }
                }
                // Tous mes serveurs : une seule liste, catégories fusionnées et rangées, doublons regroupés.
                if (key == ALL_MINE) return Collected(SportLanguages.trim(ServerMerge.merge(perSource)), errors, headerEpg, singleStream)
                perSource.flatten().let { if (preset != null) Playlists.cleanUp(if (preset.id == "demo") it else onlyAllowedLanguages(it, downloaded)) else Playlists.mergeDuplicates(Playlists.noAdult(
                    // Liste iptv-org (pays, langue, catégorie) : seulement français, arabe, anglais, berbère ; le sport est gardé.
                    if ("/iptv/" in key || "iptv-org" in key) onlyAllowedLanguages(it, downloaded) else it
                )) }
                    .let { if (preset?.id == Playlists.MINE_ID) userChannels + Playlists.arrange(it) else it }
                    // Classeur automatique : chaque chaîne de sport va dans sa famille (rien n'est retiré).
                    .let { Playlists.sportByFamily(it) }
                    // Sport en plusieurs langues : seulement FR et EN (et arabe) affichés.
                    .let { SportLanguages.trim(it) }
        }
        return Collected(result, errors, headerEpg, singleStream)
    }


    /**
     * Garde seulement les chaînes en français, arabe ou anglais (listes de langues iptv-org).
     * Les chaînes intégrées à l'appli sont toujours gardées. Sans réseau : rien n'est retiré.
     */
    /** Listes de langues gardées 1 h : plusieurs playlists à la suite ne les retéléchargent pas. */
    private val langCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Channel>>>()

    private fun languageList(u: String): List<Channel> {
        val now = System.currentTimeMillis()
        langCache[u]?.takeIf { now - it.first < 3_600_000L }?.let { return it.second }
        return M3uParser.parse(download(u)).also { langCache[u] = now to it }
    }

    fun onlyAllowedLanguages(list: List<Channel>, downloaded: MutableMap<String, List<Channel>>): List<Channel> {
        // Une liste de langue introuvable (ex. pas de chaîne rifaine) ne bloque pas les autres.
        val byLang = Playlists.LANGUAGE_URLS.mapNotNull { u ->
            runCatching { u to downloaded.getOrPut(u) { languageList(u) } }.getOrNull()
        }.toMap()
        // Sans réseau : rien n'est retiré.
        if (byLang.keys.none { it.endsWith("/fra.m3u") || it.endsWith("/ara.m3u") || it.endsWith("/eng.m3u") }) return list
        val allowed = byLang.values.flatten()
        // Langues de chaque chaîne (par adresse ou par identifiant), pour les afficher dans la liste.
        val langOfUrl = HashMap<String, MutableSet<String>>()
        val langOfId = HashMap<String, MutableSet<String>>()
        byLang.forEach { (u, chans) ->
            val code = u.substringAfterLast('/').substringBefore('.')
            chans.forEach { ch ->
                langOfUrl.getOrPut(StreamUrl.split(ch.url).first) { mutableSetOf() } += code
                ch.tvgId.substringBefore('@').takeIf { it.isNotEmpty() }?.let { langOfId.getOrPut(it) { mutableSetOf() } += code }
            }
        }
        val urls = allowed.map { StreamUrl.split(it.url).first }.toHashSet()
        val ids = allowed.map { it.tvgId.substringBefore('@') }.filter { it.isNotEmpty() }.toHashSet()
        return list.filter { c ->
            c.group in Playlists.BUILTIN_GROUPS && (c.tvgId.isEmpty() || c.tvgId.endsWith(".dz")) ||
                Playlists.isSport(c) || // le sport est gardé dans toutes les langues
                c.tvgId.startsWith("XUMO_") || // Xumo : chaînes américaines en anglais
                StreamUrl.split(c.url).first in urls || c.tvgId.substringBefore('@') in ids
        }.map { c ->
            val codes = langOfUrl[StreamUrl.split(c.url).first].orEmpty() + langOfId[c.tvgId.substringBefore('@')].orEmpty() +
                (if (c.tvgId.startsWith("XUMO_")) setOf("en") else emptySet())
            if (codes.isEmpty()) c else c.copy(lang = Lang.label(codes))
        }
    }


    /** Si iptv-org.github.io ne répond pas (réseau, blocage), on prend la copie GitHub brute. */
    fun download(url: String): String = try {
        downloadOnce(url)
    } catch (e: Exception) {
        val mirror = Playlists.mirror(url) ?: throw e
        downloadOnce(mirror)
    }

    private fun downloadOnce(url: String): String {
        if (url == Playlists.DEMO_URL) return Playlists.DEMO_M3U
        if (url == Playlists.ALGERIA_URL) return Playlists.ALGERIA_M3U
        if (url == Playlists.WEB_URL) return Playlists.WEB_M3U
        if (url == Playlists.SPORT_URL) return Playlists.SPORT_M3U
        // Serveur qui refuse le navigateur : on réessaie en se présentant comme VLC.
        return try {
            downloadAs(url, StreamUrl.USER_AGENT)
        } catch (e: HttpError) {
            if (e.code in 400..499) downloadAs(url, StreamUrl.VLC_AGENT) else throw e
        }
    }

    class HttpError(val code: Int) : Exception("HTTP $code")
    /** L'adresse donne une vidéo (flux en direct), pas une liste de chaînes. */
    class IsStream : Exception("flux vidéo")
    /** Réponse trop grande pour la mémoire de l'appareil (la box ne plante plus, la liste est ignorée). */
    class TooBig : Exception("Liste trop grande pour la mémoire de cette box")
    class TooSlow : Exception("Le serveur ne répond pas (trop lent)")

    /** Plus de 3 min pour une liste : serveur qui envoie au compte-gouttes, abandonné. */
    private const val MAX_MILLIS = 180_000L

    /** Plafond d'une liste selon la mémoire de l'appareil (petite box : plus petit). */
    private fun maxBytes(): Long = (Runtime.getRuntime().maxMemory() / 8).coerceIn(12_000_000L, 80_000_000L)

    /** Mémoire encore libre pour l'appli. */
    private fun freeMemory(): Long = Runtime.getRuntime().let { it.maxMemory() - (it.totalMemory() - it.freeMemory()) }

    private fun downloadAs(url: String, agent: String): String {
        var current = URL(StreamUrl.rawGithub(url))
        repeat(5) { // suit les redirections, y compris http <-> https
            val conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", agent)
            }
            try {
                when (conn.responseCode) {
                    in 200..299 -> {
                        val type = conn.contentType.orEmpty().lowercase()
                        if (type.startsWith("video/") || type.startsWith("audio/") || "mp2t" in type) throw IsStream()
                        // Lecture limitée (taille selon la mémoire, 3 min) : un flux en direct ne finit jamais,
                        // et une réponse énorme ne doit pas remplir la mémoire (sinon l'appli se ferme).
                        val limit = maxBytes()
                        val start = System.currentTimeMillis()
                        val bytes = conn.inputStream.use { s ->
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(65536)
                            var first = -1
                            while (true) {
                                val n = s.read(buf); if (n < 0) break
                                if (first < 0 && n > 0) first = buf[0].toInt() and 0xff
                                out.write(buf, 0, n)
                                // Pas du texte au début (octet 0x47 = paquet MPEG-TS) : c'est une vidéo.
                                if (out.size() >= 188 && first == 0x47) throw IsStream()
                                val text = first == '#'.code || first == '{'.code || first == '['.code || first == '<'.code || first == 0x1f || first == 'P'.code
                                if (out.size() > limit) throw if (text) TooBig() else IsStream()
                                if (out.size() > 4_000_000 && freeMemory() < out.size() * 4L) throw TooBig()
                                if (System.currentTimeMillis() - start > MAX_MILLIS) throw TooSlow()
                            }
                            out.toByteArray()
                        }
                        return Archive.text(bytes) // .zip / .gz extraits
                    }
                    in 300..399 -> current = URL(current, conn.getHeaderField("Location"))
                    else -> throw HttpError(conn.responseCode)
                }
            } finally {
                conn.disconnect()
            }
        }
        throw Exception("Trop de redirections")
    }

}
