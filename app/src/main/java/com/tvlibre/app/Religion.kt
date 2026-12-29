package com.tvlibre.app

/**
 * Chaînes religieuses : seules celles de l'islam restent (demande de l'auteur, 29/12/2026).
 * Les chaînes chrétiennes, juives, hindoues, bouddhistes, sikhes… sont cachées partout,
 * listes ajoutées comprises. Rien n'est supprimé des listes : elles ne sont simplement
 * plus affichées. Les chaînes générales (non religieuses) ne sont jamais touchées.
 *
 * 1. Un nom islamique (Coran, Sunna, Iqraa, Al Majd, Zitouna…) garde toujours la chaîne.
 * 2. Un nom ou une catégorie d'une autre religion (Gospel, Église, KTO, Noursat, Torah…) la cache.
 * 3. Catégorie « religion » d'un pays non musulman (identifiant de guide …​.us, .fr…) : cachée,
 *    car ce sont des chaînes chrétiennes ; dans les pays musulmans elle reste.
 */
object Religion {
    private val islamic = Regex(
        """(quran|qur'?an|coran|kuran|sunn[ae]h?\b|sonnah|islam|muslim|musulman|iqraa|makk?ah|mecque|madinah|médine|azhar|zitoun|huda\s*tv|peace\s*tv|\bmajd\b|al[\s-]?majd|karbala|imam\s|hussein|husayn|al[\s-]?zahra|kawthar|thaqalayn|wesal|safa\s*tv|al[\s-]?rahma|alfath|al[\s-]?resalah|risala|diyanet|minhaj|madani|da'?a?wah|towheed|tawheed|hadeeth|hadith|nabaw|القرآن|قرآن|السنة|إسلام|اسلام|الإسلامي|مكة|الأزهر|الزيتونة|الرسالة|المجد|اقرأ|الهدى|الرحمة|الكوثر|كربلاء|الإمام)""",
        RegexOption.IGNORE_CASE,
    )

    private val otherFaith = Regex(
        """(\bchrist\b|\bchristian(s|ity)?\b|jesus\s*christ|chr[ée]tien|\bcristo\b|cristian|j[ée]sus|jesu\b|gospel|[ée]vang|evangel|[ée]glise|iglesia|church|catholi|cathol|bible|biblique|\bdieu\b|dieutv|holy\s*mass|\bmesse\b|lourdes|(?<!est\s)\bkto\b(?!\s+est)|ktotv|ewtn|\btbn\b|daystar|3abn|(?<![-\w])cbn\b(?!\s*(rio|sp\b|sports))|hope\s*channel|shalom|torah|jewish|\bjuif|judaï|hillsong|\bcross\s*tv|word\s*network|sat[\s-]?7|noursat|nour\s*sat|t[ée]l[ée]\s*lumi|nour\s*mariam|nour\s*al\s*koddass|mariam\s*tv|maria\s*vision|aghapy|al[\s-]?karma|\balmagd|ctv\s*egypt|\bcoptic|\bcopte|logos\s*tv(?!\s*salud)|suboro|koogi|mesat|me\s*sat|charity\s*tv|alkalema|alkeraza|elbeshara|kingdom\s*sat|aramaic|ishtar\s*tv|al[\s-]?waad|nour\s*(el|al)[\s-]*(shabeb|sharq)|abn\s*sat|abnsat|nativity|immaculata|buddh|dhamma|dharma|\bhindu\b|bhakti|aastha|sanskar|\bsikh|gursikh|khalsa|krishna|iskcon|scientolog|jehovah|jw\s*broadcast|mormon|adventist|pentec|apostol|worship|praise\s*him|evangelio|\bfaith\s*(tv|network|life)|faithlife|rh[ée]ma|emci|chretiens|المسيح|الكنيسة|يسوع|الإنجيل|قبطي|نورسات|تيلي\s*لوميير)""",
        RegexOption.IGNORE_CASE,
    )

    private val religiousGroup = Regex("""(relig|spiritu|faith|dini|دين|دينية)""", RegexOption.IGNORE_CASE)

    private val vodGroup = Regex("""film|movie|cin[ée]ma|vod|s[ée]rie|أفلام|فيلم|مسلسل""", RegexOption.IGNORE_CASE)

    /** Pays à majorité musulmane : leurs chaînes de la catégorie « religion » sont gardées. */
    private val muslimCountries = setOf(
        "dz", "ma", "tn", "ly", "eg", "mr", "sd", "so", "dj", "km", "sa", "ae", "qa", "kw", "bh", "om",
        "ye", "iq", "jo", "sy", "lb", "ps", "tr", "ir", "pk", "af", "bd", "id", "my", "bn", "mv", "sn",
        "ml", "ne", "td", "gm", "gn", "az", "uz", "tj", "tm", "kg", "kz", "al", "xk", "ba", "ng",
    )

    private fun country(tvgId: String): String =
        tvgId.substringBefore('@').substringAfterLast('.', "").lowercase()

    /** Vrai pour une chaîne religieuse qui n'est pas de l'islam (à cacher). */
    fun isOtherFaith(c: Channel): Boolean {
        // Films et séries (« Le Seigneur des anneaux », « La Passion du Christ »…) : jamais touchés.
        if (StreamUrl.isVod(c.url) || vodGroup.containsMatchIn(c.group)) return false
        if (islamic.containsMatchIn(c.name)) return false
        if (otherFaith.containsMatchIn(c.name) || otherFaith.containsMatchIn(c.group)) return true
        if (!religiousGroup.containsMatchIn(c.group)) return false
        val cc = country(c.tvgId)
        return cc.length == 2 && cc !in muslimCountries
    }
}
