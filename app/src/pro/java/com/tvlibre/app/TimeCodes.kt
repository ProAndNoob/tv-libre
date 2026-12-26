package com.tvlibre.app

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Codes Mondiva à durée limitée (24 h d'essai, 1, 3, 6 mois, 1 an), faits par l'auteur seul sur
 * son téléphone (page « Créer un code Mondiva », gardée à part, jamais dans le dépôt).
 *
 * Code = 16 chiffres = un nombre de 53 bits :
 *  - 24 bits bas : signature (HMAC-SHA256 avec la clé de l'appli) ;
 *  - 29 bits hauts : durée (3 bits) + heure de début (16 bits, heures depuis le 1/1/2026 UTC)
 *    + numéro tiré au hasard (10 bits), masqués pour que les codes ne se ressemblent pas.
 * La clé vient de la clé de signature des APK (secret GitHub), jamais du dépôt.
 * La durée et la date de début sont dans le code : impossible de les changer sans la clé.
 */
object TimeCodes {
    /** Clé (64 caractères hexadécimaux), vide = codes à durée refusés. Remplaçable pour les essais. */
    @Volatile var key: String = BuildConfig.TIME_KEY

    const val PREFIX = "t:"
    private const val EPOCH = 1_767_225_600_000L // 2026-01-01 00:00 UTC
    private const val HOUR = 3_600_000L
    /** Algérie : UTC+1 toute l'année (pas d'heure d'été). */
    val ALGERIA: TimeZone = TimeZone.getTimeZone("GMT+01:00")

    enum class Kind(val id: Int, val label: String, val months: Int, val hours: Int) {
        TRIAL(1, "Essai 24 h", 0, 24),
        MONTH1(2, "1 mois", 1, 0),
        MONTH3(3, "3 mois", 3, 0),
        MONTH6(4, "6 mois", 6, 0),
        YEAR1(5, "1 an", 12, 0);
        companion object { fun of(id: Int) = values().firstOrNull { it.id == id } }
    }

    data class Code(val kind: Kind, val start: Long, val end: Long, val serial: Int)

    fun isTimeCode(digits: String) = digits.length == 16

    private fun hmac(k: String, data: ByteArray): ByteArray {
        val raw = k.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(raw, "HmacSHA256")) }.doFinal(data)
    }

    private fun tagOf(k: String, payload: Int): Int {
        val h = hmac(k, byteArrayOf('T'.code.toByte(), (payload ushr 24).toByte(), (payload ushr 16).toByte(), (payload ushr 8).toByte(), payload.toByte()))
        return ((h[0].toInt() and 255) shl 16) or ((h[1].toInt() and 255) shl 8) or (h[2].toInt() and 255)
    }

    private fun maskOf(k: String, tag: Int): Int {
        val h = hmac(k, byteArrayOf('M'.code.toByte(), (tag ushr 16).toByte(), (tag ushr 8).toByte(), tag.toByte()))
        val v = ((h[0].toInt() and 255) shl 24) or ((h[1].toInt() and 255) shl 16) or ((h[2].toInt() and 255) shl 8) or (h[3].toInt() and 255)
        return v ushr 3 // 29 bits
    }

    /** Fin de l'abonnement : début + durée (mois du calendrier, heure d'Algérie). */
    fun endOf(kind: Kind, start: Long): Long {
        if (kind.months == 0) return start + kind.hours * HOUR
        val c = Calendar.getInstance(ALGERIA).apply { timeInMillis = start }
        val day = c.get(Calendar.DAY_OF_MONTH)
        c.set(Calendar.DAY_OF_MONTH, 1)
        c.add(Calendar.MONTH, kind.months)
        c.set(Calendar.DAY_OF_MONTH, minOf(day, c.getActualMaximum(Calendar.DAY_OF_MONTH)))
        return c.timeInMillis
    }

    /** Lit un code de 16 chiffres. null : code faux (ou appli sans clé). */
    fun decode(code: String, k: String = key): Code? {
        val d = SabegCodes.digits(code)
        if (!isTimeCode(d) || k.length != 64) return null
        val n = d.toLongOrNull() ?: return null
        if (n >= (1L shl 53)) return null
        val tag = (n and 0xFFFFFF).toInt()
        val payload = ((n ushr 24).toInt()) xor maskOf(k, tag)
        if (tagOf(k, payload) != tag) return null
        val kind = Kind.of(payload ushr 26) ?: return null
        val start = EPOCH + ((payload ushr 10) and 0xFFFF) * HOUR
        return Code(kind, start, endOf(kind, start), payload and 1023)
    }

    /** Fabrique un code (pour les essais ; la page de l'auteur fait la même chose). */
    fun encode(kind: Kind, start: Long, serial: Int, k: String = key): String {
        val hours = ((start - EPOCH) / HOUR).toInt()
        require(hours in 0..0xFFFF && serial in 0..1023)
        val payload = (kind.id shl 26) or (hours shl 10) or serial
        val tag = tagOf(k, payload)
        val n = ((payload xor maskOf(k, tag)).toLong() shl 24) or tag.toLong()
        return n.toString().padStart(16, '0')
    }

    // ---------- Heure fiable (date de l'appareil changée à la main) ----------

    /**
     * Heure retenue : celle d'Internet quand on l'a, sinon celle de l'appareil, mais jamais avant la
     * plus grande heure déjà vue (reculer la date de l'appareil ne rallonge rien).
     */
    /** Heure Internet - heure de l'appareil, connue depuis l'ouverture de l'appli (null = pas encore). */
    @Volatile var netOffset: Long? = null

    class Clock(private val dir: File, private val device: () -> Long = System::currentTimeMillis) {
        private val file get() = File(dir, "heure-vue")

        var lastSeen: Long
            get() = runCatching { file.readText().trim().toLong() }.getOrDefault(0L)
            private set(v) { runCatching { file.writeText(v.toString()) } }

        val hasNetTime get() = netOffset != null

        fun setNetTime(net: Long) { netOffset = net - device() }

        fun now(): Long {
            val t = netOffset?.let { device() + it } ?: maxOf(device(), lastSeen)
            if (t > lastSeen) lastSeen = t
            return t
        }
    }

    /** Heure d'Internet (en-tête Date d'un serveur sûr), null sans Internet. */
    fun netTime(): Long? {
        for (u in listOf("https://ntfy.sh/", "https://github.com/", "https://www.google.com/")) {
            val t = runCatching {
                val con = URL(u).openConnection() as HttpURLConnection
                con.requestMethod = "HEAD"; con.connectTimeout = 6000; con.readTimeout = 6000
                con.instanceFollowRedirects = false
                try { con.responseCode; con.getHeaderFieldDate("Date", 0L) } finally { con.disconnect() }
            }.getOrDefault(0L)
            if (t > EPOCH) return t
        }
        return null
    }

    /** Date lisible, heure d'Algérie : 25/12/2026 à 21h. */
    fun dateText(t: Long): String {
        val c = Calendar.getInstance(ALGERIA).apply { timeInMillis = t }
        return "%02d/%02d/%d à %dh%s".format(c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1, c.get(Calendar.YEAR),
            c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE).let { if (it == 0) "" else "%02d".format(it) })
    }
}
