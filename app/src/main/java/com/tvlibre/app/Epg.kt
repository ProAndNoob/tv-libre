package com.tvlibre.app

import java.io.Reader
import java.text.Normalizer
import java.util.Calendar
import java.util.TimeZone

/** Un programme du guide (heures en millisecondes, UTC). */
data class Prog(val start: Long, val stop: Long, val title: String, val desc: String = "") {
    /** Programme pour adultes : jamais affiché, et la lecture est coupée. */
    val adult: Boolean get() = title == Epg.ADULT
    fun isOn(t: Long) = t in start until stop
}

/**
 * Guide des programmes (EPG) au format XMLTV, comme dans les lecteurs IPTV avancés.
 * Partie sans Android : lecture du XMLTV, rapprochement avec les chaînes, recherche de
 * l'émission en cours / suivante. Le téléchargement et le stockage sont dans EpgStore.
 */
object Epg {
    const val ADULT = "\u0000adulte"

    /** Classification du guide réservée aux adultes : « -18 » (CSA), 18+, X, R18, NC-17. */
    private val adultRating = Regex("""<rating[^>]*>\s*<value>\s*(-\s*18|18\s*\+?|\+\s*18|X{1,3}|R18|NC-17|FSK\s*18|PEGI\s*18)\s*</value>""", RegexOption.IGNORE_CASE)

    /** Programmes par clé de chaîne ("id:tf1.fr" ou "n:tf1"), triés par heure. */
    @Volatile var data: Map<String, List<Prog>> = emptyMap()

    /** Décalage choisi par l'utilisateur (heures du guide en avance / en retard). */
    @Volatile var shiftMs: Long = 0

    // ---------- Rapprochement chaîne <-> guide ----------

    private val qualityWords = Regex("""\b(uhd|fhd|hd|sd|hq|4k|8k|\d{3,4}p|hevc|h265|h264|backup|geo-blocked|not 24/7)\b""")

    /** Nom simplifié : « France 2 HD (720p) » -> « france2 ». */
    private val marks = Regex("\\p{Mn}+")
    private val brackets = Regex("""\(.*?\)|\[.*?]""")

    fun norm(name: String): String {
        var s = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).replace(marks, "")
        s = s.replace(brackets, " ")
        s = s.replace('+', 'p') // Canal+ -> canalp (garde la différence avec « Canal »)
        s = s.replace(qualityWords, " ")
        return s.filter { it.isLetterOrDigit() }
    }

    /** Identifiant tvg-id simplifié : « TF1.fr@SD » -> « tf1.fr ». */
    fun normId(id: String): String = id.trim().substringBefore('@').lowercase()

    /** Nom contenu dans un identifiant : « France.2.fr » / « EN:.MBC.1.sa » / « TF1.fr@HD » -> « france2 ». */
    fun idStem(id: String): String {
        var s = id.trim().substringBefore('@')
        s = s.replace(Regex("""^[A-Za-z]{2}:\.?"""), "") // préfixe de langue « EN:. »
        s = s.replace(Regex("""\.([A-Za-z]{2}\d?|net|com|org|int)$"""), "") // suffixe « .fr », « .ca2 », « .net »
        return norm(s.replace('.', ' ').replace('_', ' '))
    }

    /** Clés possibles d'une chaîne de la playlist, de la plus sûre à la moins sûre. */
    fun keysFor(name: String, tvgId: String): List<String> = buildList {
        if (tvgId.isNotBlank()) add("id:" + normId(tvgId))
        norm(name).takeIf { it.isNotEmpty() }?.let { add("n:$it") }
        if (tvgId.isNotBlank()) idStem(tvgId).takeIf { it.isNotEmpty() }?.let { add("n:$it") }
    }.distinct()

    fun keysFor(c: Channel) = keysFor(c.name, c.tvgId)

    /** Les clés recherchées pour une liste de chaînes (on ne garde du guide que celles-là). */
    fun wanted(channels: Collection<Channel>): Set<String> = channels.flatMapTo(HashSet()) { keysFor(it) }

    fun progs(name: String, tvgId: String): List<Prog> {
        val d = data
        if (d.isEmpty()) return emptyList()
        for (k in keysFor(name, tvgId)) d[k]?.let { return it }
        return emptyList()
    }

    fun progs(c: Channel) = progs(c.name, c.tvgId)

    /** Programmes avec le décalage choisi. */
    fun shifted(list: List<Prog>): List<Prog> =
        if (shiftMs == 0L) list else list.map { it.copy(start = it.start + shiftMs, stop = it.stop + shiftMs) }

    fun nowNext(name: String, tvgId: String, t: Long = System.currentTimeMillis()): Pair<Prog?, Prog?> {
        val list = progs(name, tvgId)
        if (list.isEmpty()) return null to null
        val tt = t - shiftMs
        var i = lowerBound(list, tt)
        val now = list.getOrNull(i)?.takeIf { it.isOn(tt) }
        if (now != null) i++
        val next = list.getOrNull(i)?.takeIf { it.start >= tt }
        fun s(p: Prog?) = p?.let { if (shiftMs == 0L) it else it.copy(start = it.start + shiftMs, stop = it.stop + shiftMs) }
        return s(now) to s(next)
    }

    fun nowNext(c: Channel, t: Long = System.currentTimeMillis()) = nowNext(c.name, c.tvgId, t)

    /** Premier programme qui finit après [t]. */
    fun lowerBound(list: List<Prog>, t: Long): Int {
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].stop <= t) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** Titre à afficher (programme adulte masqué). */
    fun title(p: Prog?): String = when {
        p == null -> ""
        p.adult -> "—"
        else -> p.title
    }

    /** Avancement du programme en cours, de 0 à 100. */
    fun progress(p: Prog, t: Long = System.currentTimeMillis()): Int =
        if (p.stop <= p.start) 0 else (((t - p.start) * 100) / (p.stop - p.start)).toInt().coerceIn(0, 100)

    /** Recherche : chaînes dont l'émission en cours ou suivante contient le texte. */
    fun matches(c: Channel, q: String, t: Long = System.currentTimeMillis()): Boolean {
        val (n, x) = nowNext(c, t)
        return listOfNotNull(n, x).any { !it.adult && it.title.contains(q, ignoreCase = true) }
    }

    // ---------- Lecture XMLTV ----------

    /** "20261208183000 +0100" -> millisecondes UTC (sans fuseau : UTC). */
    fun parseTime(s: String): Long? {
        val t = s.trim()
        val digits = t.takeWhile { it.isDigit() }
        if (digits.length < 12) return null
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(
            digits.substring(0, 4).toInt(), digits.substring(4, 6).toInt() - 1, digits.substring(6, 8).toInt(),
            digits.substring(8, 10).toInt(), digits.substring(10, 12).toInt(),
            if (digits.length >= 14) digits.substring(12, 14).toInt() else 0,
        )
        var ms = cal.timeInMillis
        val tz = Regex("""([+-])(\d{2}):?(\d{2})""").find(t.substring(digits.length))
        if (tz != null) {
            val off = (tz.groupValues[2].toInt() * 60 + tz.groupValues[3].toInt()) * 60_000L
            ms -= if (tz.groupValues[1] == "+") off else -off
        }
        return ms
    }

    private val entity = Regex("""&(#x[0-9a-fA-F]+|#\d+|amp|lt|gt|quot|apos);""")

    fun decode(s: String): String {
        var t = s
        if ("<![CDATA[" in t) t = t.replace("<![CDATA[", "").replace("]]>", "")
        if ('&' !in t) return t.trim()
        return entity.replace(t) { m ->
            val e = m.groupValues[1]
            when {
                e == "amp" -> "&"; e == "lt" -> "<"; e == "gt" -> ">"; e == "quot" -> "\""; e == "apos" -> "'"
                e.startsWith("#x") -> e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
                else -> e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
            }
        }.trim()
    }

    /** Valeur d'un attribut dans une balise ouvrante. */
    fun attr(tag: String, name: String): String? {
        var from = 0
        while (true) {
            val i = tag.indexOf(name, from)
            if (i < 0) return null
            from = i + name.length
            if (i > 0 && !tag[i - 1].isWhitespace()) continue
            var j = from
            while (j < tag.length && tag[j].isWhitespace()) j++
            if (j >= tag.length || tag[j] != '=') continue
            j++
            while (j < tag.length && tag[j].isWhitespace()) j++
            if (j >= tag.length) return null
            val q = tag[j]
            if (q != '"' && q != '\'') continue
            val end = tag.indexOf(q, j + 1)
            if (end < 0) return null
            return decode(tag.substring(j + 1, end))
        }
    }

    /** Textes des sous-éléments <name …>texte</name> (ex. plusieurs <title lang="…">). */
    fun children(xml: String, name: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        var from = 0
        while (true) {
            val i = xml.indexOf("<$name", from)
            if (i < 0) break
            val after = xml.getOrNull(i + name.length + 1)
            if (after != null && after != '>' && after != ' ' && after != '/' && !after.isWhitespace()) { from = i + 1; continue }
            val close = xml.indexOf('>', i)
            if (close < 0) break
            if (xml[close - 1] == '/') { from = close + 1; continue }
            val end = xml.indexOf("</$name>", close)
            if (end < 0) break
            out += (attr(xml.substring(i, close), "lang") ?: "") to decode(xml.substring(close + 1, end))
            from = end
        }
        return out
    }

    /** Texte préféré : français, puis arabe, anglais, puis le premier. */
    fun preferred(list: List<Pair<String, String>>): String {
        if (list.isEmpty()) return ""
        for (l in listOf("fr", "ar", "en")) list.firstOrNull { it.first.lowercase().startsWith(l) && it.second.isNotBlank() }?.let { return it.second }
        return list.first().second
    }

    /**
     * Lit un fichier XMLTV en continu (même très gros) et ajoute à [out] les programmes des
     * chaînes recherchées ([wanted], voir [wanted]), entre [from] et [to].
     * [owners] retient quel guide a déjà rempli chaque chaîne (le premier guide gagne).
     */
    fun parse(
        reader: Reader,
        wanted: Set<String>,
        from: Long,
        to: Long,
        out: MutableMap<String, MutableList<Prog>>,
        owners: MutableMap<String, String> = HashMap(),
        source: String = "",
    ): Int {
        val idKeys = HashMap<String, List<String>>() // id du guide -> clés de nos chaînes
        fun keysOfId(id: String, names: List<String> = emptyList()): List<String> = idKeys.getOrPut(id) {
            buildList {
                add("id:" + normId(id))
                names.forEach { n -> norm(n).takeIf { it.isNotEmpty() }?.let { add("n:$it") } }
                val stem = idStem(id)
                if (stem.isNotEmpty()) add("n:$stem")
                // « AlJazeera.Arabic » = la chaîne « Al Jazeera » des listes.
                if (stem.endsWith("arabic") && stem.length > 8) add("n:" + stem.removeSuffix("arabic"))
            }.distinct().filter { it in wanted }
        }

        val buf = StringBuilder()
        val chunk = CharArray(65536)
        var pos = 0
        var eof = false
        var count = 0
        val fc = Finder("<channel")
        val fp = Finder("<programme")
        fun drop(k: Int) { buf.delete(0, k); pos = maxOf(0, pos - k); fc.shift(k); fp.shift(k) }
        while (true) {
            // Évite que le tampon grossisse : on jette ce qui est déjà lu.
            if (pos > 1_000_000) drop(pos)
            // Prochaine balise utile : <channel …> ou <programme …>.
            val ch = fc.find(buf, pos)
            val pr = fp.find(buf, pos)
            val start = when {
                ch < 0 -> pr
                pr < 0 -> ch
                else -> minOf(ch, pr)
            }
            val isProg = start >= 0 && start == pr
            val endTag = if (isProg) "</programme>" else "</channel>"
            // Fin de la balise ouvrante, puis fin de l'élément (ou balise fermée « … /> »).
            val gt = if (start >= 0) buf.indexOf(">", start) else -1
            val stop = when {
                gt < 0 -> -1
                buf[gt - 1] == '/' -> gt + 1
                else -> buf.indexOf(endTag, gt).let { if (it < 0) -1 else it + endTag.length }
            }
            if (stop < 0) {
                if (eof) break
                // Garde la fin du tampon (balise coupée) et lit la suite.
                drop(if (start >= 0) start else maxOf(pos, buf.length - 16))
                val n = reader.read(chunk)
                if (n < 0) eof = true else buf.appendRange(chunk, 0, n)
                continue
            }
            val el = buf.substring(start, stop)
            pos = stop
            val open = buf.substring(start, gt + 1)
            if (!isProg) {
                if (open.startsWith("<channels")) continue
                val id = attr(open, "id") ?: continue
                idKeys.remove(id)
                keysOfId(id, children(el, "display-name").map { it.second })
            } else {
                val id = attr(open, "channel") ?: continue
                val cand = keysOfId(id)
                if (cand.isEmpty()) continue
                // Une chaîne déjà remplie par un autre guide (ou une autre entrée) n'est pas mélangée ;
                // la chaîne est prise au premier programme (pas à une simple déclaration sans programmes).
                // (Dans un même guide, « France.2.fr » et « France.2..fr » se complètent.)
                val me = source + "|" + idStem(id)
                val keys = cand.filter { k -> owners[k].let { it == null || it == me } }
                if (keys.isEmpty()) continue
                val s = attr(open, "start")?.let(::parseTime) ?: continue
                val e = attr(open, "stop")?.let(::parseTime) ?: (s + 30 * 60_000L)
                if (e <= from || s >= to || e <= s) continue
                val titles = children(el, "title")
                var title = preferred(titles)
                val desc = preferred(children(el, "desc")).take(400)
                val sub = preferred(children(el, "sub-title"))
                if (titles.any { Playlists.isAdultText(it.second) } || Playlists.isAdultText(desc) || Playlists.isAdultText(sub) ||
                    children(el, "category").any { Playlists.isAdultText(it.second) } || adultRating.containsMatchIn(el)) title = ADULT
                val p = Prog(s, e, title.ifBlank { "?" }, if (sub.isNotBlank() && title != ADULT) "$sub — $desc".trimEnd(' ', '—') else desc)
                keys.forEach { owners[it] = me; out.getOrPut(it) { mutableListOf() } += p }
                count++
            }
        }
        return count
    }

    /** Recherche d'une balise sans relire tout le tampon à chaque fois. */
    private class Finder(val tag: String) {
        var idx = -1
        var scanned = 0
        fun find(buf: StringBuilder, pos: Int): Int {
            if (idx >= pos) return idx
            idx = buf.indexOf(tag, maxOf(pos, scanned - tag.length))
            // Rien trouvé : la prochaine recherche reprend seulement sur la suite lue.
            scanned = if (idx < 0) buf.length else 0
            return idx
        }
        fun shift(n: Int) {
            idx = if (idx >= n) idx - n else -1
            scanned = maxOf(0, scanned - n)
        }
    }

    /** Trie et retire les doublons / chevauchements de chaque chaîne. */
    fun finish(map: Map<String, MutableList<Prog>>): Map<String, List<Prog>> = map.mapValues { (_, l) ->
        val sorted = l.sortedBy { it.start }
        val res = ArrayList<Prog>(sorted.size)
        for (p in sorted) {
            val last = res.lastOrNull()
            if (last != null && p.start < last.stop) {
                if (p.start == last.start) continue // même programme en double
                res[res.size - 1] = last.copy(stop = p.start) // chevauchement : le précédent s'arrête
            }
            res += p
        }
        res
    }

    // ---------- Stockage compact (fichier texte) ----------

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    fun write(map: Map<String, List<Prog>>, out: Appendable) {
        for ((k, list) in map) {
            out.append("K\t").append(clean(k)).append('\n')
            for (p in list) out.append(p.start.toString()).append('\t').append(p.stop.toString()).append('\t')
                .append(clean(p.title)).append('\t').append(clean(p.desc)).append('\n')
        }
    }

    fun read(lines: Sequence<String>): Map<String, List<Prog>> {
        val map = HashMap<String, MutableList<Prog>>()
        var cur: MutableList<Prog>? = null
        for (line in lines) {
            if (line.startsWith("K\t")) { cur = map.getOrPut(line.substring(2)) { mutableListOf() }; continue }
            val f = line.split('\t', limit = 4)
            if (f.size < 3) continue
            val s = f[0].toLongOrNull() ?: continue
            val e = f[1].toLongOrNull() ?: continue
            cur?.add(Prog(s, e, f[2], f.getOrElse(3) { "" }))
        }
        return map
    }
}

/** Textes du guide (heures locales de l'appareil). */
object EpgText {
    private val hmFormat = ThreadLocal.withInitial { java.text.SimpleDateFormat("HH:mm", java.util.Locale.FRANCE) }
    private val dayFormat = ThreadLocal.withInitial { java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.FRANCE) }

    fun hm(ms: Long): String = hmFormat.get()!!.format(java.util.Date(ms))
    fun day(ms: Long): String = dayFormat.get()!!.format(java.util.Date(ms))
    fun span(p: Prog) = "${hm(p.start)} – ${hm(p.stop)}"

    /** « ▶ 20:00 Journal  ·  20:45 Météo » */
    fun line(now: Prog?, next: Prog?): String = listOfNotNull(
        now?.let { "▶ ${hm(it.start)} ${Epg.title(it)}" },
        next?.let { "${hm(it.start)} ${Epg.title(it)}" },
    ).joinToString("   ·   ")

    /** « encore 25 min » */
    fun left(p: Prog, t: Long = System.currentTimeMillis()): String {
        val min = ((p.stop - t) / 60_000).coerceAtLeast(0)
        return if (min >= 60) "encore ${min / 60} h ${(min % 60).toString().padStart(2, '0')}" else "encore $min min"
    }
}
