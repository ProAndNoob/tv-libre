package com.tvlibre.app

/**
 * Chaînes d'information (tous pays) : cachées dans les listes fournies par l'appli
 * (demande de l'auteur, 29/12/2026 : « Je ne veux pas les chaînes d'information »).
 * Seulement les chaînes consacrées à l'info, jamais une chaîne générale qui a un journal.
 * Le sport (beIN Sports News, Sky Sports News…) n'est pas touché. Les listes de
 * l'utilisateur non plus.
 */
object News {
    /** Chaînes d'info algériennes gardées (« Les informations algérienne gardez-les », 29/12/2026). */
    const val keepAlgeria = true

    private val group = Regex("""(^|\W)(news|info|infos|information|actualit[ée]s?|noticias|nachrichten|أخبار|اخبار|إخبارية|اخبارية)(\W|$)""", RegexOption.IGNORE_CASE)
    private val name = Regex(
        """\bnews\b|\bnewsmax\b|\bnewsnation\b|franceinfo|france\s*info|france\s*24|\bbfm|\bcnews\b|\blci\b|euronews|al[\s-]?jazeera|الجزيرة|al[\s-]?arabiya|العربية|al[\s-]?hadath|الحدث|sky\s*news|\bcnn\b|\bcnbc\b|\bmsnbc\b|\bfox\s*news|bbc\s*(world|news|arabic)|\brt\s*(news|arabic|france|en\s*fran)|\btrt\s*world|\bdw\b|deutsche\s*welle|\bi24|\bnhk\s*world|\bcgtn\b|\bal\s*mayadeen|الميادين|\bal[\s-]?ghad\b|asharq|الشرق|\bmedi\s*1\s*news|\bnews\s*24|\b24\s*news|\bel\s*bilad\b|\bennahar\b(?!\s*laki)|echorouk\s*news|\bdzair\s*news|\bal\s*24\b|\bal24\b|اخبار|أخبار|الإخبارية|الاخبارية""",
        RegexOption.IGNORE_CASE,
    )

    private val docs = Regex("""docu|وثائقي|kids|children|أطفال""", RegexOption.IGNORE_CASE)

    fun isHidden(c: Channel): Boolean {
        if (StreamUrl.isVod(c.url) || NorthAmerica.isSport(c) || NorthAmerica.isMovies(c) || docs.containsMatchIn(c.name)) return false
        if (!(name.containsMatchIn(c.name) || group.containsMatchIn(c.group))) return false
        return !(keepAlgeria && Countries.of(c) == "dz")
    }
}
