package com.tvlibre.app

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Envoi depuis le téléphone par Internet (ntfy.sh, service public gratuit), pour les box que le
 * téléphone ne peut pas joindre sur le Wi-Fi (box sur câble, réseau invité, Wi-Fi qui isole les
 * appareils…). Le QR code ouvre notre page « Envoyer à la box » (docs/envoi.html, en français) avec
 * un canal secret tiré au hasard : lien M3U, compte Xtream ou fichiers, sans limite de taille.
 * La page envoie par ppng.io (piping server, fait pour les navigateurs : le téléphone envoie, la box
 * reçoit en même temps, rien n'est gardé), car ntfy.sh refuse les envois venant d'une autre page web.
 * La box répond « reçu » sur ntfy.sh « canal-ok », que la page lit. Le canal ntfy.sh reste écouté
 * aussi (envois faits avec l'appli ntfy ou curl).
 */
class PhoneRelay(private val dir: File, private val key: String = newKey(), private val onItem: (PhoneSend.Item) -> Unit) {
    val topic: String = "tvlibre-envoi-$key"
    /** Adresse mise dans le QR code : la page en français, avec la clé après « # » (jamais envoyée au site). */
    val url: String get() = "$PAGE#k=$key"

    /** Réponse à la page du téléphone : « ✅ Reçu par la box : … ». */
    fun ack(text: String) {
        if (!running) return
        thread(isDaemon = true) {
            runCatching {
                val con = URL("$NTFY$topic-ok").openConnection() as HttpURLConnection
                con.requestMethod = "POST"
                con.doOutput = true
                con.connectTimeout = 15_000
                con.readTimeout = 30_000
                con.outputStream.use { it.write(text.take(300).toByteArray()) }
                con.responseCode
                con.disconnect()
            }
        }
    }

    @Volatile private var running = false
    /** Messages déjà traités. */
    private val seen = HashSet<String>()
    /** Seuls les messages envoyés après l'ouverture de la fenêtre comptent. */
    private var since = (System.currentTimeMillis() / 1000 - 10).toString()

    /** Connexion du récepteur ppng.io en cours (coupée à la fermeture de la fenêtre). */
    @Volatile private var pipe: HttpURLConnection? = null

    fun start() {
        if (running) return
        running = true
        thread(name = "envoi-ppng", isDaemon = true) {
            while (running) {
                val ok = runCatching { receivePipe() }.getOrDefault(false)
                if (running && !ok) Thread.sleep(3_000)
            }
        }
        // « Box prête » pour la page du téléphone (elle l'affiche en haut), redit chaque minute.
        thread(name = "envoi-pret", isDaemon = true) {
            var n = 0
            while (running && n++ < 180) { // 3 h au plus (ntfy.sh limite les messages par jour)
                ack(READY)
                var t = 0
                while (running && t < 60) { Thread.sleep(1_000); t++ }
            }
        }
        thread(name = "envoi-internet", isDaemon = true) {
            while (running) {
                runCatching { poll() }
                Thread.sleep(3_000)
            }
        }
    }

    fun stop() {
        running = false
        runCatching { pipe?.disconnect() }
    }

    /** Attend un envoi de la page sur ppng.io : fichier (nom dans Content-Disposition) ou texte. */
    private fun receivePipe(): Boolean {
        val con = URL("$PIPE$topic").openConnection() as HttpURLConnection
        pipe = con
        con.connectTimeout = 15_000
        // Attente limitée puis nouvelle connexion : une connexion restée muette trop longtemps est
        // souvent coupée sans prévenir par la box Internet (la box ne recevrait plus rien).
        con.readTimeout = WAIT_MS
        try {
            val code = try { con.responseCode } catch (e: java.net.SocketTimeoutException) { return true }
            if (code !in 200..299) return false
            val file = fileName(con.getHeaderField("Content-Disposition"))
            if (file != null) {
                val name = PhoneSend.safeName(file)
                if (Playlists.isAdultText(name)) { con.inputStream.close(); return true }
                dir.mkdirs()
                val f = PhoneSend.freeFile(dir, name)
                val tmp = File(dir, f.name + ".part")
                try {
                    con.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o, 1 shl 16) } }
                    if (!tmp.renameTo(f)) throw java.io.IOException("écriture")
                } catch (e: Exception) { tmp.delete(); return false }
                onItem(PhoneSend.Item.Upload(f, name))
            } else {
                val body = con.inputStream.bufferedReader().use { r ->
                    val b = CharArray(1 shl 20); var n = 0
                    while (n < b.size) { val k = r.read(b, n, b.size - n); if (k < 0) break; n += k }
                    String(b, 0, n)
                }
                val (title, text) = splitTitle(body)
                if (text.isNotEmpty() && !Playlists.isAdultUrl(text)) onItem(PhoneSend.Item.Link(text, title))
            }
            return true
        } finally {
            pipe = null
            con.disconnect()
        }
    }

    private fun poll() {
        val con = URL("$NTFY$topic/json?poll=1&since=$since").openConnection() as HttpURLConnection
        con.connectTimeout = 15_000
        con.readTimeout = 30_000
        if (con.responseCode !in 200..299) return
        val lines = con.inputStream.bufferedReader().use { it.readLines() }
        for (line in lines) {
            if (!running) return
            val m = parse(line) ?: continue
            if (!seen.add(m.id)) continue
            since = m.id
            handle(m)
        }
    }

    private fun handle(m: Message) {
        val att = m.attachmentUrl
        if (att != null) {
            val name = PhoneSend.safeName(m.attachmentName.ifBlank { att.substringAfterLast('/') })
            if (Playlists.isAdultText(name)) return
            dir.mkdirs()
            val f = PhoneSend.freeFile(dir, name)
            val tmp = File(dir, f.name + ".part")
            try {
                val con = URL(att).openConnection() as HttpURLConnection
                con.connectTimeout = 15_000
                con.readTimeout = 60_000
                con.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o, 1 shl 16) } }
                if (!tmp.renameTo(f)) throw java.io.IOException("écriture")
            } catch (e: Exception) { tmp.delete(); return }
            onItem(PhoneSend.Item.Upload(f, name))
            return
        }
        val text = m.text.trim()
        if (text.isEmpty() || Playlists.isAdultUrl(text)) return
        onItem(PhoneSend.Item.Link(text, m.title.trim()))
    }

    data class Message(val id: String, val text: String, val title: String, val attachmentUrl: String?, val attachmentName: String)

    companion object {
        const val NTFY = "https://ntfy.sh/"
        const val PIPE = "https://ppng.io/"
        /** Message « box prête » sur le canal de réponse (la page ne le compte pas comme un reçu). */
        const val READY = "@pret"
        /** Attente d'un envoi sur ppng.io avant de se reconnecter (et silence permis pendant un envoi). */
        const val WAIT_MS = 40_000
        /** Première ligne « #NOM: … » mise par la page quand un nom est donné au lien. */
        const val TITLE = "#NOM:"

        /** Nom de fichier d'un en-tête Content-Disposition (filename*=UTF-8'' ou filename="…"). */
        fun fileName(cd: String?): String? {
            if (cd.isNullOrBlank()) return null
            Regex("""filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)""").find(cd)?.let {
                return runCatching { java.net.URLDecoder.decode(it.groupValues[1].trim().replace("+", "%2B"), "UTF-8") }.getOrNull()?.takeIf { n -> n.isNotBlank() }
            }
            return Regex("""filename\s*=\s*"?([^";]+)"?""").find(cd)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
        }

        /** Texte envoyé par la page -> (nom, liens). */
        fun splitTitle(body: String): Pair<String, String> {
            val t = body.trim()
            if (!t.startsWith(TITLE)) return "" to t
            val nl = t.indexOf('\n')
            return if (nl < 0) t.removePrefix(TITLE).trim() to "" else t.substring(TITLE.length, nl).trim() to t.substring(nl + 1).trim()
        }
        /** Page « Envoyer à la box » du dépôt (docs/envoi.html), servie en https par raw.githack.com. */
        const val PAGE = "https://raw.githack.com/ProAndNoob/tv-libre/main/docs/envoi.html"
        private val ALPHABET = ('a'..'z') + ('0'..'9')

        /** Clé secrète tirée au hasard (12 lettres/chiffres : QR code moins dense, plus facile à lire). */
        fun newKey(): String {
            val r = java.security.SecureRandom()
            return (1..12).map { ALPHABET[r.nextInt(ALPHABET.size)] }.joinToString("")
        }

        /** Clé gardée par la box : le même QR code (et la page gardée en favori) sert à chaque fois. */
        fun savedKey(ctx: android.content.Context): String {
            val p = ctx.getSharedPreferences("envoi_telephone", android.content.Context.MODE_PRIVATE)
            p.getString("cle", null)?.takeIf { Regex("[a-z0-9]{12}").matches(it) }?.let { return it }
            return newKey().also { p.edit().putString("cle", it).apply() }
        }

        /** Une ligne de ntfy.sh (/json) -> message ; null pour les lignes « open », « keepalive »… */
        fun parse(line: String): Message? = runCatching {
            if (line.isBlank()) return null
            val o = org.json.JSONObject(line)
            if (o.optString("event") != "message") return null
            val att = o.optJSONObject("attachment")
            Message(
                id = o.getString("id"),
                text = o.optString("message"),
                title = o.optString("title"),
                attachmentUrl = att?.optString("url")?.takeIf { it.startsWith("http") },
                attachmentName = att?.optString("name").orEmpty(),
            )
        }.getOrNull()
    }
}
