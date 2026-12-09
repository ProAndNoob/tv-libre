package com.tvlibre.app

import java.util.Calendar
import java.util.TimeZone

/**
 * Replay (catch-up) : revoir une émission passée, quand le fournisseur le permet
 * (attributs catchup / catchup-source des listes M3U, ou « tv_archive » des serveurs Xtream).
 * Les formats suivent ceux reconnus par les lecteurs IPTV (Kodi, applis Smarters…).
 */
object Catchup {
    /** Jours gardés par défaut quand la liste annonce le replay sans dire combien. */
    const val DEFAULT_DAYS = 7

    fun days(c: Channel) = if (c.catchupDays > 0) c.catchupDays else DEFAULT_DAYS

    fun has(c: Channel) = c.catchup.isNotEmpty() && c.catchup != "vod" || c.catchupSource.isNotEmpty()

    /** L'émission peut être revue : elle a commencé, et pas trop longtemps avant. */
    fun available(c: Channel, p: Prog, now: Long = System.currentTimeMillis()): Boolean =
        has(c) && p.start < now && p.start >= now - days(c) * 86_400_000L && !p.adult

    /** Adresse du replay de [p] sur [c], ou null si la chaîne n'en a pas. */
    fun url(c: Channel, p: Prog, now: Long = System.currentTimeMillis()): String? {
        if (!has(c)) return null
        val one = c.url.split(StreamUrl.ALT).first().trim() // première adresse si la chaîne en a plusieurs
        val (raw, headers) = StreamUrl.split(one)
        val tail = if ('|' in one) "|" + one.substringAfter('|') else "" // « |Referer=… » gardé à la fin
        val src = c.catchupSource
        val type = c.catchup.ifEmpty { if (src.startsWith("http")) "default" else "append" }
        val built = when (type) {
            "append" -> if (src.isEmpty()) return null else raw + fill(src, p, now)
            "shift", "timeshift" -> raw + (if ('?' in raw) "&" else "?") + "utc=${p.start / 1000}&lutc=${now / 1000}"
            "flussonic", "flussonic-hls", "flussonic-ts", "fs" -> flussonic(raw, p, now)
            else -> if (src.isEmpty()) return null else fill(src, p, now) // default, xc
        }
        return if (headers.isEmpty()) built else built + tail
    }

    /** Flussonic : …/index.m3u8 -> …/index-<début>-<durée>.m3u8 ; …/mpegts -> …/timeshift_abs-<début>.ts */
    fun flussonic(raw: String, p: Prog, now: Long): String {
        val start = p.start / 1000
        val dur = (minOf(p.stop, now) - p.start).coerceAtLeast(60_000) / 1000
        val path = raw.substringBefore('?')
        val query = raw.removePrefix(path)
        val base = path.substringBeforeLast('/')
        val last = path.substringAfterLast('/')
        return when {
            last.endsWith(".m3u8") -> "$base/${last.removeSuffix(".m3u8")}-$start-$dur.m3u8$query"
            last == "mpegts" || last.endsWith(".ts") -> "$base/timeshift_abs-$start.ts$query"
            else -> "$path/timeshift_abs-$start.ts$query"
        }
    }

    // « } » échappé : Android (ICU) refuse une accolade seule, contrairement à Java sur ordinateur
    // (sinon M'toussa TV se fermait dès l'affichage de la liste des chaînes).
    private val token = Regex("""\$?\{([a-z]+)(?::([^\}]*))?\}""", RegexOption.IGNORE_CASE)

    /**
     * Remplit un modèle : {utc} {start} {utcend} {end} {lutc} {now} {timestamp} {offset} {duration}
     * {duration:60} (minutes), {Y} {m} {d} {H} {M} {S} (UTC), {utc:Y-m-d:H-M}, {local:Y-m-d:H-M}…
     */
    fun fill(template: String, p: Prog, now: Long): String {
        val start = p.start / 1000
        val end = p.stop / 1000
        val nowS = now / 1000
        val dur = (p.stop - p.start) / 1000
        return token.replace(template) { m ->
            val name = m.groupValues[1]
            val arg = m.groupValues[2]
            when (name.lowercase()) {
                "utc", "start" -> if (arg.isEmpty()) "$start" else format(p.start, arg, utc = true)
                "utcend", "end" -> if (arg.isEmpty()) "$end" else format(p.stop, arg, utc = true)
                "local" -> format(p.start, arg.ifEmpty { "Y-m-d:H-M" }, utc = false)
                "lutc", "now", "timestamp" -> "$nowS"
                "offset" -> "${nowS - start}"
                "duration" -> arg.toLongOrNull()?.takeIf { it > 0 }?.let { "${dur / it}" } ?: "$dur"
                else -> if (name.length == 1 && arg.isEmpty() && name[0] in "YmdHMS") format(p.start, name, utc = true) else m.value
            }
        }
    }

    /** Date au format « Y-m-d:H-M » (lettres Y m d H M S remplacées). */
    fun format(ms: Long, fmt: String, utc: Boolean): String {
        val cal = Calendar.getInstance(if (utc) TimeZone.getTimeZone("UTC") else TimeZone.getDefault())
        cal.timeInMillis = ms
        fun two(v: Int) = v.toString().padStart(2, '0')
        return buildString {
            for (ch in fmt) append(
                when (ch) {
                    'Y' -> cal.get(Calendar.YEAR).toString()
                    'm' -> two(cal.get(Calendar.MONTH) + 1)
                    'd' -> two(cal.get(Calendar.DAY_OF_MONTH))
                    'H' -> two(cal.get(Calendar.HOUR_OF_DAY))
                    'M' -> two(cal.get(Calendar.MINUTE))
                    'S' -> two(cal.get(Calendar.SECOND))
                    else -> ch.toString()
                },
            )
        }
    }
}
