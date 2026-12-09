package com.tvlibre.app

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Envoi de toutes les chaînes vers TiviMate (ou tout autre lecteur IPTV qui lit une adresse M3U).
 *
 * TV Libre écrit une seule playlist M3U (chaînes, logos, catégories, replay, en-têtes des
 * serveurs) avec en tête l'adresse des guides TV (url-tvg), puis la sert sur l'appareil :
 *   http://127.0.0.1:8089/tvlibre.m3u   (TiviMate sur le même boîtier)
 *   http://<adresse du boîtier>:8089/tvlibre.m3u   (TiviMate sur un autre appareil du même Wi-Fi)
 * Rien n'est effacé ni changé dans TV Libre.
 */
object TiviMate {
    const val FILE = "tvlibre.m3u"

    /** « Mes chaînes » publiée en ligne chaque jour : TiviMate la charge seul, sans TV Libre. */
    const val ONLINE = "https://github.com/ProAndNoob/tv-libre/releases/download/chaines/tvlibre.m3u"

    /** Guide TV fait pour cette liste (mêmes identifiants que les chaînes) : rempli dans TiviMate. */
    const val ONLINE_EPG = "https://github.com/ProAndNoob/tv-libre/releases/download/chaines/tvlibre-epg.xml.gz"

    /** Identifiant de guide de la chaîne (tvg-id, sinon tiré du nom) : le même dans la liste et le guide. */
    fun epgId(c: Channel): String = c.tvgId.trim().ifEmpty { Epg.norm(c.name).ifEmpty { "chaine" } + ".tvlibre" }
    private const val FIRST_PORT = 8089

    @Volatile private var body: () -> String = { "#EXTM3U\n" }
    @Volatile private var server: ServerSocket? = null
    @Volatile var port: Int = 0
        private set

    /** Playlist au format lu par TiviMate (en-têtes navigateur / site en #EXTVLCOPT). */
    fun write(channels: List<Channel>, epg: List<String>): String = buildString {
        fun q(v: String) = v.replace("\"", "'").replace('\n', ' ')
        append("#EXTM3U")
        if (epg.isNotEmpty()) append(" url-tvg=\"${q(epg.joinToString(","))}\"")
        append('\n')
        for (c in channels) {
            val (url, headers) = StreamUrl.split(c.url)
            append("#EXTINF:-1")
            append(" tvg-id=\"${q(epgId(c))}\"")
            append(" tvg-name=\"${q(c.name)}\"")
            if (c.logo.isNotEmpty()) append(" tvg-logo=\"${q(c.logo)}\"")
            append(" group-title=\"${q(c.group)}\"")
            if (c.catchup.isNotEmpty()) {
                append(" catchup=\"${q(c.catchup)}\" catchup-days=\"${c.catchupDays}\"")
                if (c.catchupSource.isNotEmpty()) append(" catchup-source=\"${q(c.catchupSource)}\"")
            }
            append(',').append(c.name.replace('\n', ' ')).append('\n')
            var other = false
            headers.forEach { (k, v) ->
                when {
                    k.equals("User-Agent", true) -> append("#EXTVLCOPT:http-user-agent=$v\n")
                    k.equals("Referer", true) || k.equals("Referrer", true) -> append("#EXTVLCOPT:http-referrer=$v\n")
                    else -> other = true
                }
            }
            // Autres en-têtes (Origin, Cookie…) : gardés à la façon « adresse|Nom=valeur ».
            append(if (other) c.url else url).append('\n')
        }
    }

    /** Guide XMLTV des chaînes : pour chaque chaîne, ses programmes trouvés dans les guides gratuits. */
    fun xmltv(channels: List<Channel>, progsOf: (Channel) -> List<Prog>, out: Appendable) {
        fun x(v: String) = v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        val fmt = java.text.SimpleDateFormat("yyyyMMddHHmmss Z", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv generator-info-name=\"TV Libre\">\n")
        val withProgs = channels.groupBy { epgId(it) }.mapNotNull { (id, list) ->
            list.firstNotNullOfOrNull { c -> progsOf(c).takeIf { it.isNotEmpty() } }?.let { Triple(id, list.first(), it) }
        }
        for ((id, c, _) in withProgs) {
            out.append("<channel id=\"${x(id)}\"><display-name>${x(c.name)}</display-name>")
            if (c.logo.isNotEmpty()) out.append("<icon src=\"${x(c.logo)}\"/>")
            out.append("</channel>\n")
        }
        for ((id, _, progs) in withProgs) {
            for (p in progs) {
                // Programme adulte : jamais montré.
                val title = if (p.adult) "—" else p.title
                out.append("<programme start=\"${fmt.format(java.util.Date(p.start))}\" stop=\"${fmt.format(java.util.Date(p.stop))}\" channel=\"${x(id)}\">")
                out.append("<title lang=\"fr\">${x(title)}</title>")
                if (!p.adult && p.desc.isNotBlank()) out.append("<desc lang=\"fr\">${x(p.desc)}</desc>")
                out.append("</programme>\n")
            }
        }
        out.append("</tv>\n")
    }

    /** Met la playlist à disposition ; renvoie le port utilisé. */
    fun serve(m3u: String): Int = serve { m3u }

    /** Liste recalculée à chaque demande de TiviMate (toujours à jour). */
    @Synchronized
    fun serve(provider: () -> String): Int {
        body = provider
        server?.takeIf { !it.isClosed }?.let { return port }
        var s: ServerSocket? = null
        for (p in FIRST_PORT until FIRST_PORT + 20) {
            s = runCatching { ServerSocket(p, 16, InetAddress.getByName("0.0.0.0")) }.getOrNull()
            if (s != null) { port = p; break }
        }
        val srv = s ?: throw Exception("port")
        server = srv
        thread(isDaemon = true, name = "tivimate") {
            while (!srv.isClosed) {
                val sock = runCatching { srv.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { answer(sock) }
            }
        }
        return port
    }

    private fun answer(sock: Socket) = runCatching {
        sock.use { s ->
            s.soTimeout = 15_000
            val reader = s.getInputStream().bufferedReader()
            val first = reader.readLine().orEmpty()
            while (true) { val l = reader.readLine() ?: break; if (l.isEmpty()) break }
            val head = first.startsWith("HEAD ")
            val data = runCatching { body() }.getOrElse { "#EXTM3U\n" }.toByteArray(Charsets.UTF_8)
            val out = s.getOutputStream()
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: audio/x-mpegurl; charset=utf-8\r\n" +
                "Content-Disposition: inline; filename=\"$FILE\"\r\nContent-Length: ${data.size}\r\n" +
                "Cache-Control: no-cache\r\nConnection: close\r\n\r\n").toByteArray())
            if (!head) out.write(data)
            out.flush()
        }
    }

    fun localUrl() = "http://127.0.0.1:$port/$FILE"

    /** Adresse du boîtier sur le Wi-Fi / câble (pour TiviMate sur un autre appareil), ou null. */
    fun lanUrl(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()?.let { "http://$it:$port/$FILE" }
}
