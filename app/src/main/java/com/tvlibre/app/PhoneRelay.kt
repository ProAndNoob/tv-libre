package com.tvlibre.app

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Envoi depuis le téléphone par Internet (ntfy.sh, service public gratuit), pour les box que le
 * téléphone ne peut pas joindre sur le Wi-Fi (box sur câble, réseau invité, Wi-Fi qui isole les
 * appareils…). Le QR code ouvre la page ntfy.sh d'un canal secret tiré au hasard : on y colle un
 * lien M3U ou le message Xtream du fournisseur, ou on joint un fichier (15 Mo au plus). La box lit
 * ce canal toutes les 3 s tant que la fenêtre est ouverte. Les messages s'effacent seuls (ntfy.sh).
 */
class PhoneRelay(private val dir: File, private val onItem: (PhoneSend.Item) -> Unit) {
    val topic: String = "tvlibre-envoi-" + (1..16).map { ALPHABET.random() }.joinToString("")
    val url: String get() = NTFY + topic

    @Volatile private var running = false
    /** Messages déjà traités. */
    private val seen = HashSet<String>()
    /** Seuls les messages envoyés après l'ouverture de la fenêtre comptent. */
    private var since = (System.currentTimeMillis() / 1000 - 10).toString()

    fun start() {
        if (running) return
        running = true
        thread(name = "envoi-internet", isDaemon = true) {
            while (running) {
                runCatching { poll() }
                Thread.sleep(3_000)
            }
        }
    }

    fun stop() { running = false }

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
        private val ALPHABET = ('a'..'z') + ('0'..'9')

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
