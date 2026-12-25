package com.tvlibre.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Synchronisation téléphone <-> télé, sans compte, par ntfy.sh (service public et gratuit).
 *
 * Jumelage une seule fois : un appareil affiche un code à 6 chiffres (facile à la télécommande),
 * l'autre le tape. Le code donne l'adresse secrète d'un « canal » commun.
 * Ensuite chaque appareil y dépose tout ce qu'il a (chaînes, playlists, favoris) et lit ce que
 * l'autre a déposé : à l'ouverture, 3 s après chaque ajout, toutes les 5 min. Dans les deux sens.
 * On ne fait qu'additionner : rien n'est jamais effacé.
 *
 * ntfy.sh garde les messages 12 h : chaque appareil redépose donc tout au moins toutes les 6 h
 * tant qu'il est ouvert, et à chaque ouverture.
 */
object Sync {
    private const val NTFY = "https://ntfy.sh/"
    private const val MARK = "#TVLIBRE-SYNC"
    private const val PLAYLIST = "#TVLIBRE-PLAYLIST:"
    private const val FAV = "#TVLIBRE-FAV:"
    private const val MADE = "#TVLIBRE-MADE:"
    private const val PART = "TVL1"
    private const val CHUNK = 3000

    data class Bundle(
        val channels: List<Channel>,
        val playlists: List<String>,
        val favorites: Set<String>,
        /** Mes playlists créées ou ouvertes (📝), par nom. */
        val made: Map<String, List<Channel>> = emptyMap(),
    )

    val EMPTY = Bundle(emptyList(), emptyList(), emptySet())

    /** Réunion des deux côtés : on garde tout, sans doublon (ordre : a puis b). */
    fun merge(a: Bundle, b: Bundle): Bundle = Bundle(
        channels = (a.channels + b.channels).distinctBy { it.url },
        playlists = (a.playlists + b.playlists).distinct(),
        favorites = a.favorites + b.favorites,
        made = (a.made.keys + b.made.keys).associateWith { k -> (a.made[k].orEmpty() + b.made[k].orEmpty()).distinctBy { it.url } },
    )

    /** b contient déjà tout ce qu'a a : rien à envoyer. */
    fun covers(b: Bundle, a: Bundle): Boolean =
        b.channels.map { it.url }.toSet().containsAll(a.channels.map { it.url }) &&
            b.playlists.toSet().containsAll(a.playlists) && b.favorites.containsAll(a.favorites) &&
            a.made.all { (k, v) -> b.made[k].orEmpty().map { it.url }.toSet().containsAll(v.map { it.url }) }

    fun encode(b: Bundle): String = buildString {
        appendLine(MARK)
        b.playlists.forEach { appendLine(PLAYLIST + it) }
        b.favorites.forEach { appendLine(FAV + it) }
        append(M3uParser.write(b.channels))
        b.made.forEach { (name, list) ->
            appendLine()
            appendLine(MADE + name.replace('\n', ' '))
            append(M3uParser.write(list))
        }
    }

    fun decode(text: String): Bundle? {
        if (!text.trimStart().startsWith(MARK)) return null
        val all = text.lines()
        val cut = all.indexOfFirst { it.startsWith(MADE) }.let { if (it < 0) all.size else it }
        val lines = all.subList(0, cut)
        // Après la liste principale : chaque playlist 📝 (« #TVLIBRE-MADE:nom » puis ses chaînes).
        val made = LinkedHashMap<String, List<Channel>>()
        var i = cut
        while (i < all.size) {
            val name = all[i].removePrefix(MADE).trim()
            var j = i + 1
            while (j < all.size && !all[j].startsWith(MADE)) j++
            if (name.isNotEmpty()) made[name] = M3uParser.parse(all.subList(i + 1, j).joinToString("\n"))
            i = j
        }
        return Bundle(
            made = made,
            channels = M3uParser.parse(lines.filterNot { it.startsWith(MARK) || it.startsWith(PLAYLIST) || it.startsWith(FAV) }.joinToString("\n")),
            playlists = lines.filter { it.startsWith(PLAYLIST) }.map { it.removePrefix(PLAYLIST).trim() }.filter { it.isNotEmpty() },
            favorites = lines.filter { it.startsWith(FAV) }.map { it.removePrefix(FAV).trim() }.filter { it.isNotEmpty() }.toSet(),
        )
    }

    // ---- Découpage en messages courts (ntfy : 4 Ko max par message) ----

    private val rnd = java.security.SecureRandom()
    private fun randomId(n: Int, chars: String = "abcdefghijkmnpqrstuvwxyz23456789") =
        (1..n).map { chars[rnd.nextInt(chars.length)] }.joinToString("")

    fun newTopic() = "tvlibre-" + randomId(24)
    fun newPairCode() = (100000 + rnd.nextInt(900000)).toString()
    fun isTopic(t: String) = Regex("""^tvlibre-[a-z0-9]{16,40}$""").matches(t)
    private fun pairTopic(code: String) = "tvlibre-pair-" + code.filter { it.isDigit() }

    /** Texte -> messages d'une ligne « TVL1 lot i n morceau » (gzip + base64). */
    fun toParts(text: String): List<String> {
        val zipped = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.toByteArray()) } }.toByteArray()
        val b64 = B64.encode(zipped)
        val chunks = b64.chunked(CHUNK).ifEmpty { listOf("") }
        val batch = randomId(8)
        return chunks.mapIndexed { i, c -> "$PART $batch ${i + 1} ${chunks.size} $c" }
    }

    /** Messages reçus (dans l'ordre) -> textes des lots complets. */
    fun fromParts(lines: List<String>): List<String> {
        val batches = LinkedHashMap<String, MutableMap<Int, String>>()
        val sizes = HashMap<String, Int>()
        for (line in lines) {
            val p = line.trim().split(' ')
            if (p.size < 4 || p[0] != PART) continue
            val i = p[2].toIntOrNull() ?: continue
            val n = p[3].toIntOrNull() ?: continue
            batches.getOrPut(p[1]) { HashMap() }[i] = p.getOrElse(4) { "" }
            sizes[p[1]] = n
        }
        return batches.mapNotNull { (id, parts) ->
            val n = sizes[id] ?: return@mapNotNull null
            if ((1..n).any { it !in parts }) return@mapNotNull null
            runCatching {
                GZIPInputStream(ByteArrayInputStream(B64.decode((1..n).joinToString("") { parts[it]!! }))).use { it.readBytes() }.toString(Charsets.UTF_8)
            }.getOrNull()
        }
    }

    // ---- Réseau ----

    internal fun post(topic: String, body: String) {
        val con = URL(NTFY + topic).openConnection() as HttpURLConnection
        con.requestMethod = "POST"
        con.doOutput = true
        con.connectTimeout = 15_000
        con.readTimeout = 30_000
        con.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
        con.setRequestProperty("Title", "TV Libre")
        con.outputStream.use { it.write(body.toByteArray()) }
        val code = con.responseCode
        if (code !in 200..299) throw Exception("ntfy $code")
        con.inputStream.close()
    }

    /** Messages encore gardés sur ce canal (du plus ancien au plus récent). */
    internal fun poll(topic: String, since: String): List<String> {
        val con = URL(NTFY + topic + "/raw?poll=1&since=" + URLEncoder.encode(since, "UTF-8")).openConnection() as HttpURLConnection
        con.connectTimeout = 15_000
        con.readTimeout = 30_000
        val code = con.responseCode
        if (code !in 200..299) throw Exception("ntfy $code")
        return con.inputStream.bufferedReader().readLines().filter { it.isNotBlank() }
    }

    /** Appareil qui affiche le code : publie le canal commun sous ce code (valable 30 min). */
    fun publishPair(code: String, topic: String) = post(pairTopic(code), topic)

    /** Appareil qui tape le code : retrouve le canal commun ; null si code inconnu. */
    fun readPair(code: String): String? {
        // ntfy.sh range les messages en mémoire avec ~1 s de retard : on réessaie un peu.
        repeat(4) { i ->
            poll(pairTopic(code), "30m").map { it.trim() }.lastOrNull(::isTopic)?.let { return it }
            if (i < 3) Thread.sleep(1500)
        }
        return null
    }

    /** Dépose tout ce qu'on a sur le canal. */
    fun publish(topic: String, b: Bundle) = toParts(encode(b)).forEach { post(topic, it) }

    /** Tout ce que les appareils ont déposé (réunion). */
    fun read(topic: String): Bundle =
        fromParts(poll(topic, "all")).mapNotNull(::decode).fold(EMPTY) { acc, b -> merge(acc, b) }

    /** Base64 sans dépendance (marche sur Android 5 et dans les tests). */
    object B64 {
        private const val A = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        fun encode(d: ByteArray): String = buildString {
            var i = 0
            while (i < d.size) {
                val b0 = d[i].toInt() and 255
                val b1 = if (i + 1 < d.size) d[i + 1].toInt() and 255 else -1
                val b2 = if (i + 2 < d.size) d[i + 2].toInt() and 255 else -1
                append(A[b0 shr 2])
                append(A[((b0 and 3) shl 4) or (if (b1 < 0) 0 else b1 shr 4)])
                append(if (b1 < 0) '=' else A[((b1 and 15) shl 2) or (if (b2 < 0) 0 else b2 shr 6)])
                append(if (b2 < 0) '=' else A[b2 and 63])
                i += 3
            }
        }
        fun decode(s: String): ByteArray {
            val out = ByteArrayOutputStream()
            var buf = 0
            var bits = 0
            for (ch in s) {
                val v = A.indexOf(ch)
                if (v < 0) continue
                buf = (buf shl 6) or v
                bits += 6
                if (bits >= 8) { bits -= 8; out.write((buf shr bits) and 255) }
            }
            return out.toByteArray()
        }
    }
}
