package com.tvlibre.app

import java.text.Normalizer

/**
 * Grands événements sportifs en direct sur les chaînes beIN Sports (d'après le guide TV) :
 * matchs de foot, athlétisme et autres grandes compétitions. Partie sans Android.
 */
object BigEvents {
    data class Event(val channel: Channel, val prog: Prog) {
        val title: String get() = prog.title
        val athletics: Boolean get() = isAthletics(prog.title + " " + prog.desc)
        fun live(now: Long) = prog.isOn(now)
    }

    private fun plain(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(marks, "")

    /**
     * Chaîne beIN Sports (beIN, bein sport 1 HD, بي ان سبورت…). Appelé pour des dizaines de milliers
     * de chaînes : simples recherches de texte, sans expression régulière ni normalisation.
     */
    fun isBein(c: Channel): Boolean {
        val n = (c.name + " " + c.tvgId).lowercase()
        if (n.contains("بي ان") || n.contains("بي إن")) return true
        val i = n.indexOf("be")
        if (i < 0) return false
        val tight = n.replace(" ", "").replace("-", "").replace("_", "").replace(".", "")
        if (!tight.contains("bein")) return false
        return !tight.contains("beinmovies") && !tight.contains("beindrama") && !tight.contains("beinseries") &&
            !tight.contains("beingiz") && !tight.contains("beinbox")
    }

    private val replay = Regex(
        "\\b(replay|rediff|rediffusion|highlights?|resume|resumes|magazine|best of|classic|archive|recap|preview|avant-match|apres-match|studio|analyse|news|journal|talk|reportage|documentaire)\\b|\\(r\\)|اعادة|إعادة|ملخص|استوديو|تحليل|برنامج|أهداف|اهداف",
    )
    private val liveWord = Regex("\\b(live|direct|en direct|en vivo)\\b|مباشر|بث حي|\\blive:")
    private val versus = Regex("\\s(vs\\.?|v|x|-|–|—|×|contre)\\s|\\sضد\\s")
    private val athleticsWords = Regex(
        "athleti|athlé|ألعاب القوى|العاب القوى|diamond league|ligue de diamant|marathon|sprint|decathlon|heptathlon|saut en|lancer du|relais|400m|100m|200m|800m|1500m|5000m|10000m|meeting",
    )
    private val bigWords = Regex(
        "champions league|ligue des champions|europa|coupe du monde|world cup|كأس العالم|دوري أبطال|euro 20|can 20|africa cup|coupe d'afrique|كأس أمم|olymp|أولمب|final|نهائي|grand prix|roland|wimbledon|us open|open d'australie|nba|super bowl|mondial|championnat du monde|world championship|clasico|كلاسيكو|derby|ديربي",
    )

    private val nonWord = Regex("\\W+")
    private val marks = Regex("\\p{Mn}+")

    fun isAthletics(text: String): Boolean = athleticsWords.containsMatchIn(plain(text))

    /** Événement en direct à ne pas rater (et pas une rediffusion, un résumé ou une émission). */
    fun isEvent(p: Prog): Boolean {
        if (p.adult || p.title.isBlank()) return false
        val t = plain(p.title)
        if (replay.containsMatchIn(t)) return false
        val d = plain(p.desc)
        return versus.containsMatchIn(" $t ") || liveWord.containsMatchIn(t) || isAthletics(t) ||
            bigWords.containsMatchIn(t) || (liveWord.containsMatchIn(d) && !replay.containsMatchIn(d))
    }

    /**
     * Événements en cours ou qui commencent dans [hours] heures, triés par heure (athlétisme d'abord à heure égale).
     * Le même match sur plusieurs chaînes ou serveurs n'est montré qu'une fois.
     */
    fun find(channels: List<Channel>, progs: (Channel) -> List<Prog>, now: Long, hours: Int = 24): List<Event> {
        val until = now + hours * 3_600_000L
        val seen = HashSet<String>()
        val out = ArrayList<Event>()
        for (c in channels) {
            if (!isBein(c) || Playlists.isAdult(c)) continue
            for (p in progs(c)) {
                if (p.stop <= now || p.start > until || !isEvent(p)) continue
                if (seen.add(plain(p.title).replace(nonWord, "") + "|" + p.start / 60_000)) out += Event(c, p)
            }
        }
        return out.sortedWith(compareBy<Event>({ !it.live(now) }, { it.prog.start }, { !it.athletics }))
    }
}
