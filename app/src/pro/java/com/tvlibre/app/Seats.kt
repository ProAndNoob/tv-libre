package com.tvlibre.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Un code d'activation = 5 appareils au plus (box, télé, téléphone, tablette) du même foyer.
 *
 * Sans compte ni serveur à nous : chaque appareil activé dépose « SEAT1 <appareil> <réseau> »
 * sur un canal ntfy.sh propre au code (nom tiré de l'empreinte du code : sans le code, on ne le
 * trouve pas). ntfy.sh garde les messages 12 h, donc chaque appareil se redéclare toutes les 4 h.
 * Le réseau est l'adresse IP publique (la box Internet), brouillée avant d'être envoyée.
 *
 * - Activation : refusée si 5 autres appareils sont déjà là, ou si les appareils déjà là sont tous
 *   sur un autre réseau Internet que celui-ci.
 * - Chaque ouverture : au-delà de 5 appareils, les derniers arrivés perdent l'activation.
 * - Sans Internet à l'ouverture, l'appli marche quand même (rien n'est retiré sur un doute).
 */
object Seats {
    /**
     * Places d'un code : [total] appareils, dont au plus [tv] box/télés et [phone] téléphones
     * ou tablettes (-1 = sans limite par sorte). SABEG IPTV : 5 appareils. Mondiva IPTV Pro :
     * 2 box/télés + 1 téléphone (demande de l'auteur, 25/12/2026).
     */
    data class Limits(val total: Int, val tv: Int = -1, val phone: Int = -1) {
        fun of(kind: String) = if (kind == PHONE) phone else tv
        /** Phrase pour l'écran : « 5 appareils » ou « 2 box/télés et 1 téléphone ». */
        fun text() = if (tv < 0 && phone < 0) "$total appareils"
            else "$tv box/télé${if (tv > 1) "s" else ""} et $phone téléphone${if (phone > 1) "s" else ""}"
    }

    const val TV = "t"
    const val PHONE = "p"
    val SABEG = Limits(5)
    val MONDIVA = Limits(3, tv = 2, phone = 1)
    val limits: Limits get() = if (BuildConfig.RELEASE_TAG == "mondiva") MONDIVA else SABEG
    val MAX: Int get() = limits.total
    const val EVERY_MS = 4 * 3600_000L
    private const val NTFY = "https://ntfy.sh/"

    /** [kind] : TV (box, télé) ou PHONE ; anciens messages sans sorte = TV. */
    data class Seat(val device: String, val net: String, val first: Long, val last: Long, val kind: String = TV)

    sealed class Verdict {
        object Ok : Verdict()
        object Full : Verdict()
        object OtherNetwork : Verdict()
    }

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    fun topic(codeHash: String) = "sabeg-act-" + sha("seats:$codeHash").take(24)
    fun netId(codeHash: String, ip: String) = sha("net:$codeHash:${ip.trim()}").take(12)

    fun line(device: String, net: String, kind: String = TV) = "SEAT1 $device $net $kind"

    /** Messages ntfy (une ligne JSON chacun) → un appareil par identifiant, réseau le plus récent. */
    fun parse(jsonLines: List<String>): List<Seat> {
        val map = LinkedHashMap<String, Seat>()
        for (l in jsonLines) {
            val o = runCatching { JSONObject(l) }.getOrNull() ?: continue
            if (o.optString("event") != "message") continue
            val p = o.optString("message").trim().split(' ')
            if (p.size < 3 || p[0] != "SEAT1" || p[1].isBlank()) continue
            val t = o.optLong("time")
            val kind = if (p.getOrNull(3) == PHONE) PHONE else TV
            val old = map[p[1]]
            map[p[1]] = if (old == null) Seat(p[1], p[2], t, t, kind)
            else Seat(p[1], if (t >= old.last) p[2] else old.net, minOf(old.first, t), maxOf(old.last, t), if (t >= old.last) kind else old.kind)
        }
        return map.values.toList()
    }

    /** Ce nouvel appareil peut-il être activé ? */
    fun canJoin(seats: List<Seat>, me: String, myNet: String, myKind: String = TV, lim: Limits = limits): Verdict {
        val others = seats.filter { it.device != me }
        if (others.isEmpty()) return Verdict.Ok
        if (others.size >= lim.total) return Verdict.Full
        val perKind = lim.of(myKind)
        if (perKind >= 0 && others.count { it.kind == myKind } >= perKind) return Verdict.Full
        if (myNet.isNotEmpty() && others.none { it.net == myNet }) return Verdict.OtherNetwork
        return Verdict.Ok
    }

    /** Appareil déjà activé : garde-t-il sa place ? (les 5 premiers arrivés la gardent) */
    fun keeps(seats: List<Seat>, me: String, now: Long, myKind: String = TV, lim: Limits = limits): Boolean {
        val all = if (seats.any { it.device == me }) seats else seats + Seat(me, "", now, now, myKind)
        // Les premiers arrivés gardent leur place, dans la limite du total et de chaque sorte.
        var total = 0
        val byKind = HashMap<String, Int>()
        for (s in all.sortedWith(compareBy({ it.first }, { it.device }))) {
            val k = byKind[s.kind] ?: 0
            val perKind = lim.of(s.kind)
            val fits = total < lim.total && (perKind < 0 || k < perKind)
            if (s.device == me) return fits
            if (fits) { total++; byKind[s.kind] = k + 1 }
        }
        return true
    }

    // ---- Réseau ----

    /** Où sont rangées les places (ntfy.sh ; remplacé par un faux dans les essais). */
    interface Backend {
        fun read(codeHash: String): List<Seat>
        fun declare(codeHash: String, device: String, net: String, kind: String = TV)
        fun publicIp(): String
    }

    object Ntfy : Backend {
        override fun read(codeHash: String) = readNtfy(codeHash)
        override fun declare(codeHash: String, device: String, net: String, kind: String) = declareNtfy(codeHash, device, net, kind)
        override fun publicIp() = ipOnline()
    }

    @Volatile var backend: Backend = Ntfy

    fun read(codeHash: String) = backend.read(codeHash)
    fun declare(codeHash: String, device: String, net: String, kind: String = TV) = backend.declare(codeHash, device, net, kind)
    fun publicIp() = backend.publicIp()

    private fun readNtfy(codeHash: String): List<Seat> {
        val con = URL(NTFY + topic(codeHash) + "/json?poll=1&since=12h").openConnection() as HttpURLConnection
        con.connectTimeout = 15_000
        con.readTimeout = 30_000
        val code = con.responseCode
        if (code !in 200..299) throw Exception("ntfy $code")
        return parse(con.inputStream.bufferedReader().readLines().filter { it.isNotBlank() })
    }

    private fun declareNtfy(codeHash: String, device: String, net: String, kind: String) {
        val con = URL(NTFY + topic(codeHash)).openConnection() as HttpURLConnection
        con.requestMethod = "POST"
        con.doOutput = true
        con.connectTimeout = 15_000
        con.readTimeout = 30_000
        con.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
        con.outputStream.use { it.write(line(device, net, kind).toByteArray()) }
        val code = con.responseCode
        if (code !in 200..299) throw Exception("ntfy $code")
        con.inputStream.close()
    }

    /** Adresse IP publique (celle de la box Internet). Vide si on n'arrive pas à la savoir. */
    private fun ipOnline(): String {
        val ipv4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
        fun get(u: String): String? = runCatching {
            val con = URL(u).openConnection() as HttpURLConnection
            con.connectTimeout = 10_000
            con.readTimeout = 10_000
            if (con.responseCode !in 200..299) null else con.inputStream.bufferedReader().readText()
        }.getOrNull()
        get("https://api.ipify.org")?.trim()?.takeIf { ipv4.matches(it) }?.let { return it }
        get("https://www.cloudflare.com/cdn-cgi/trace")?.lineSequence()
            ?.firstOrNull { it.startsWith("ip=") }?.removePrefix("ip=")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        get("https://ipv4.icanhazip.com")?.trim()?.takeIf { ipv4.matches(it) }?.let { return it }
        return ""
    }
}
