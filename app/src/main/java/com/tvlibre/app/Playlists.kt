package com.tvlibre.app

import java.text.Normalizer

/** Une source de chaînes : une playlist M3U et, si besoin, un tri des chaînes à garder. */
data class Source(val url: String, val select: (List<Channel>) -> List<Channel> = { it })

/** Une playlist proposée, faite d'une ou plusieurs sources. */
data class Preset(
    val id: String,
    val label: String,
    val sources: List<Source>,
    val sortGroups: Boolean = true,
) {
    constructor(id: String, label: String, url: String) : this(id, label, listOf(Source(url)))
}

/** Playlists publiques de chaînes gratuites (projet iptv-org, https://github.com/iptv-org/iptv). */
object Playlists {
    private const val IPTV_ORG = "https://iptv-org.github.io/iptv"

    const val MINE_ID = "mes-chaines"

    /** Version cadeau : vide dans la version publique (signature SABEG seulement). */
    const val GIFT_NAME = ""
    const val GIFT_NAME_AR = ""

    /**
     * Langues gardées dans les playlists proposées : français, arabe et anglais seulement.
     * Le sport est gardé dans toutes les langues (sans doublon de langue, voir [oneLanguageEach]).
     */
    /** Langues comprises : français, arabe, anglais et berbère (kabyle, tamazight, chleuh, rifain). */
    val LANGUAGE_URLS = listOf("fra", "ara", "eng", "kab", "ber", "tzm", "zgh", "shi", "rif").map { "$IPTV_ORG/languages/$it.m3u" }

    /** Chaîne de sport (catégorie ou nom) : gardée quelle que soit sa langue. */
    fun isSport(c: Channel): Boolean =
        c.group.contains("sport", ignoreCase = true) || Regex("""\bsports?\b""", RegexOption.IGNORE_CASE).containsMatchIn(c.name)

    /** Copie GitHub brute d'une playlist iptv-org (si le site iptv-org.github.io est injoignable). */
    fun mirror(url: String): String? =
        if (url.startsWith("$IPTV_ORG/")) "https://raw.githubusercontent.com/iptv-org/iptv/gh-pages/" + url.removePrefix("$IPTV_ORG/") else null
    const val TNT_ID = "tnt-france"

    private fun named(group: String, vararg words: String): (List<Channel>) -> List<Channel> = { all ->
        Quality.bestPerChannel(all.filter { c -> words.any { c.name.contains(it, ignoreCase = true) } })
            .map { it.copy(group = group) }
            .sortedBy { it.name }
    }

    private fun allAs(
        group: String,
        firsts: List<List<String>> = emptyList(),
        noGeoBlocked: Boolean = false,
    ): (List<Channel>) -> List<Channel> = { all ->
        Quality.bestPerChannel(all.filter { !noGeoBlocked || !isGeoBlocked(it) }).map { it.copy(group = group) }
            .sortedWith(compareBy({ Ranking.rank(it, firsts) }, { it.name }))
    }

    /** Domaine du flux : "https://live.alarabiya.net/x.m3u8" -> "live.alarabiya.net". */
    fun host(url: String): String = url.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()

    /**
     * Garde seulement les flux servis par la chaîne elle-même (ou son diffuseur officiel),
     * pour écarter les copies pirates qu'on trouve parfois dans les listes publiques.
     */
    private fun official(
        group: String,
        hosts: List<String>,
        exclude: List<String> = emptyList(),
        firsts: List<List<String>> = emptyList(),
    ): (List<Channel>) -> List<Channel> = { all ->
        Quality.bestPerChannel(all.filter { c ->
            val h = host(c.url)
            hosts.any { h == it || h.endsWith(".$it") } && !isGeoBlocked(c) &&
                exclude.none { c.name.contains(it, ignoreCase = true) }
        }).map { it.copy(group = group) }
            .sortedWith(compareBy({ Ranking.rank(it, firsts) }, { it.name }))
    }

    /** Qatar : Qatar TV, Al Rayyan, Al Araby, QBC (Al Jazeera a déjà son groupe). */
    private val qatar = official(
        "Qatar",
        listOf("qatartv.akamaized.net", "qna.org.qa", "kwikmotion.com", "vidgyor.com", "alkassdigital.net"),
        exclude = listOf("jazeera", "quran"),
        firsts = Ranking.QATAR,
    )

    /** MBC : flux officiels de Shahid (la plateforme de MBC), version arabe. */
    private val mbc = official(
        "MBC",
        listOf("shd-gcp-live.edgenextcdn.net"),
        exclude = listOf("persia", "bollywood", "fm", "usa"),
        firsts = Ranking.MBC,
    )

    /** Émirats : chaînes publiques et officielles (Sharjah, Fujairah, Al Arabiya, Sky News Arabia…). */
    private val emirates = official(
        "Émirats",
        listOf(
            "alarabiya.net", "skynewsarabia.com", "kwikmotion.com", "itworkscdn.net",
            "cnbc-live.akamaized.net", "hlspackager.akamaized.net", "cdn-globecast.akamaized.net", "amagi.tv",
        ),
        exclude = listOf("radio", "portrait", "vertical", "mbc", "bein"),
        firsts = Ranking.EMIRATES,
    )

    /** Chaînes bloquées hors de leur pays : elles ne marchent pas depuis l'Algérie. */
    fun isGeoBlocked(c: Channel) = c.name.contains("[Geo-blocked]", ignoreCase = true)

    /**
     * Chaînes de sport gratuites et légales : chaînes publiques (Koweït, Oman, Bahreïn)
     * et chaînes gratuites officielles (beIN SPORTS XTRA, Red Bull TV).
     * beIN Sports (arabe) et Eurosport sont payantes : jamais ajoutées.
     */
    const val SPORT_GROUP = "Sport (gratuit)"
    private val freeSports = listOf(
        "ktvsport", "ktvsportplus", "omansportstv", "bahrainsports1", "bahrainsports2",
        "beinsportsxtra", "redbulltv",
    )

    /** Sport gratuit officiel (chaînes publiques et chaînes gratuites financées par la pub), en tête du sport. */
    const val SPORT_URL = "builtin:sport"
    val SPORT_M3U: String = """#EXTM3U
#EXTINF:-1 group-title="$SPORT_GROUP",beIN SPORTS XTRA
https://bein-xtra-bein.amagi.tv/playlist.m3u8
#EXTINF:-1 group-title="$SPORT_GROUP",KTV Sport
https://kwtspta.cdn.mangomolo.com/sp/smil:sp.stream.smil/chunklist.m3u8
#EXTINF:-1 group-title="$SPORT_GROUP",KTV Sport Plus
https://kwtsplta.cdn.mangomolo.com/spl/smil:spl.stream.smil/chunklist.m3u8
#EXTINF:-1 group-title="$SPORT_GROUP",Africa 24 Sport
https://africa24.vedge.infomaniak.com/livecast/ik:africa24sport/manifest.m3u8
#EXTINF:-1 group-title="$SPORT_GROUP",Eurovision Sport
https://amg26268-amg26268c34-amgplt0018.playout.now3.amagi.tv/ts-us-e2-n1/playlist/amg26268-amg26268c34-amgplt0018/playlist.m3u8
#EXTINF:-1 group-title="$SPORT_GROUP",CBS Sports Golazo
https://dai.google.com/linear/hls/event/7f3Wv6f7QEKfQna22jHqLQ/master.m3u8
#EXTINF:-1 group-title="$SPORT_GROUP",talkSPORT
https://af7a8b4e.wurl.com/master/f36d25e7e52f1ba8d7e56eb859c636563214f541/TEctZ2JfdGFsa1NQT1JUX0hMUw/playlist.m3u8
#EXTINF:-1 group-title="$SPORT_GROUP",Tennis Channel International
https://cdn-uw2-prod.tsv2.amagi.tv/linear/amg01444-tennischannelth-tennischnlintl-lggb/playlist.m3u8
#EXTINF:-1 group-title="$SPORT_GROUP",Fight Network
https://d12a2vxqkkh1bo.cloudfront.net/hls/main.m3u8
#EXTINF:-1 group-title="$SPORT_GROUP",Racer Select
https://amg00378-amg00378c4-freelivesports-emea-5637.playouts.now.amagi.tv/playlist.m3u8
"""

    /** Familles de sport, dans l'ordre d'affichage. */
    val SPORT_FAMILIES: List<Pair<String, Regex>> = listOf(
        "Football" to Regex("""foot|golazo|soccer|\bgoal|kora|كرة""", RegexOption.IGNORE_CASE),
        "Chaînes arabes" to Regex("""\bktv\b|oman|bahrain|dubai|\bad sports|abu dhabi|saudi|\bssc\b|sharjah|qatar|alkass|al kass|عمان|الكويت|دبي""", RegexOption.IGNORE_CASE),
        "Tennis" to Regex("""tennis""", RegexOption.IGNORE_CASE),
        "Basket" to Regex("""\bnba\b|basket""", RegexOption.IGNORE_CASE),
        "Combat" to Regex("""fight|boxing|boxe|\bufc\b|wrestl|\bmma\b|combat|\bwwe\b|karate|judo""", RegexOption.IGNORE_CASE),
        "Moteur" to Regex("""racer|racing|motor|mavtv|\bf1\b|nascar|speed|rally|moto""", RegexOption.IGNORE_CASE),
        "Golf" to Regex("""golf""", RegexOption.IGNORE_CASE),
        "Équitation" to Regex("""equidia|horse|cheval""", RegexOption.IGNORE_CASE),
    )
    const val MULTISPORT = "Multisport"

    fun sportFamily(name: String): String =
        SPORT_FAMILIES.firstOrNull { it.second.containsMatchIn(name) }?.first ?: MULTISPORT

    /**
     * Range les chaînes de sport par famille (« Sport · Football », « Sport · Tennis »…).
     * Aucune chaîne n'est retirée ; les autres chaînes gardent leur place.
     */
    fun sportByFamily(list: List<Channel>): List<Channel> {
        val idx = list.indices.filter { list[it].group == SPORT_GROUP || isSport(list[it]) }
        if (idx.isEmpty()) return list
        val order = SPORT_FAMILIES.map { it.first } + MULTISPORT
        val sorted = idx.map { list[it] }.map { it to sportFamily(it.name) }
            .sortedBy { order.indexOf(it.second) }
            .map { (c, f) -> c.copy(group = "Sport · $f") }
        return list.toMutableList().also { out -> idx.forEachIndexed { i, j -> out[j] = sorted[i] } }
    }

    /** Catégories devinées d'après le nom d'une chaîne ajoutée (après le sport). */
    private val AUTO_GENRES: List<Pair<String, Regex>> = listOf(
        "Religion" to Regex("""quran|qur'an|coran|sunnah|makkah|mecque|madinah|islam|iqraa|القرآن|السنة|church|catholi|ktotv""", RegexOption.IGNORE_CASE),
        "Info" to Regex("""news|info|actu|jazeera|euronews|france ?24|bfm|cnews|lci|cnn|bbc|sky ?news|akhbar|الأخبار|إخبارية""", RegexOption.IGNORE_CASE),
        "Enfants" to Regex("""kids|enfant|junior|cartoon|toon|gulli|baraem|majid|spacetoon|jeem|disney|nickelodeon|أطفال""", RegexOption.IGNORE_CASE),
        "Films" to Regex("""movie|film|cin[eé]|cinema|aflam|أفلام|series|séries|drama|دراما""", RegexOption.IGNORE_CASE),
        "Musique" to Regex("""music|musique|mezzo|trace|mtv|hits|rotana clip|أغاني|radio""", RegexOption.IGNORE_CASE),
        "Documentaires" to Regex("""docu|nature|histoire|history|geo|wild|national geographic|discovery|وثائقي""", RegexOption.IGNORE_CASE),
    )

    /** Marques de chaînes de sport sans le mot « sport » dans le nom. */
    private val SPORT_NAMES = Regex("""\bbein\b|alkass|al kass|\bssc\b|red ?bull|\bespn\b|\bdazn\b|arryadia|الرياضية""", RegexOption.IGNORE_CASE)

    /** Pays deviné d'après l'adresse (.dz, .fr…) ou le nom ; "" si inconnu. */
    fun guessCountry(name: String, url: String): String {
        val host = url.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()
        val tld = host.substringAfterLast('.', "")
        if (tld.length == 2 && tld !in setOf("tv", "io", "me", "co", "cc", "to", "ly", "fm", "gg")) return if (tld == "gb") "uk" else tld
        return Countries.of(Channel(name, url))
    }

    /**
     * Classeur automatique d'une chaîne ajoutée : famille de sport, sinon catégorie
     * (Info, Religion, Enfants…), sinon « [fallback] » ; le pays est mis dans l'identifiant
     * pour le tri par pays. Rien n'est demandé à l'utilisateur.
     */
    fun autoClassify(name: String, url: String, fallback: String): Channel {
        val probe = Channel(name, url, group = fallback)
        val group = when {
            isSport(probe) || SPORT_NAMES.containsMatchIn(name) || SPORT_FAMILIES.any { it.first != "Chaînes arabes" && it.second.containsMatchIn(name) } -> "Sport · " + sportFamily(name)
            else -> AUTO_GENRES.firstOrNull { it.second.containsMatchIn(name) }?.first ?: fallback
        }
        val cc = guessCountry(name, url)
        return probe.copy(group = group, tvgId = if (cc.length == 2) "lien.$cc" else "")
    }

    /** Chaîne de films (souvent en anglais) : sous-titres français ou arabe proposés d'office. */
    fun isMovieChannel(name: String): Boolean =
        Regex("""movie|film|cin[eé]|cinema|aflam|أفلام|سينما|hollywood|series|séries""", RegexOption.IGNORE_CASE).containsMatchIn(name)

    /** Sport où le commentaire compte (auto, tennis, combat, golf…), pas le foot : sous-titres activés. */
    fun wantsSubtitles(name: String): Boolean {
        val c = Channel(name, "")
        if (isFootball(c) || sportFamily(name) == "Football") return false
        return isSport(c) || sportFamily(name) in setOf("Tennis", "Basket", "Combat", "Moteur", "Golf", "Équitation")
    }

    fun freeSport(all: List<Channel>): List<Channel> =
        Quality.bestPerChannel(all.filter { Tnt.key(it.name) in freeSports && !isGeoBlocked(it) })
            .map { it.copy(group = SPORT_GROUP) }
            .sortedWith(compareBy({ freeSports.indexOf(Tnt.key(it.name)) }, { it.name }))

    /**
     * Documentaires et nature : chaînes gratuites officielles (diffusées par Rakuten TV,
     * Samsung TV Plus, Plex…). BBC Earth n'a pas de flux gratuit légal : pas ajoutée.
     */
    const val DOC_GROUP = "Documentaires & nature"
    private val docs = listOf(
        "terramaterwildenglish", "terramaterwild", "adventureearth", "curiositynowen",
        "documentary+", "documentary+international", "autentichistory", "autentictravel",
    )
    private val fastHosts = listOf("amagi.tv", "wurl.tv", "wurl.com", "amazonaws.com")

    fun documentaries(all: List<Channel>): List<Channel> =
        Quality.bestPerChannel(all.filter { c ->
            val h = host(c.url)
            Tnt.key(c.name) in docs && !isGeoBlocked(c) && fastHosts.any { h == it || h.endsWith(".$it") }
        }).map { it.copy(group = DOC_GROUP) }
            .sortedWith(compareBy({ docs.indexOf(Tnt.key(it.name)) }, { it.name }))

    /**
     * Chaînes pour adultes (sexe, XXX, 18+) : interdites partout et pour toujours, dans toutes
     * les versions — playlists proposées, listes et liens ajoutés par l'utilisateur, Xtream,
     * Kodi, zip. Aucun réglage ne peut les autoriser. Nom, catégorie, identifiant et adresse
     * sont vérifiés, en français, anglais et arabe.
     */
    private val adultWords = Regex(
        """(\bxxx|\bxx\b|\bx\s*x\s*x\b|\bjav\b|\bnaughty\b|\bporno?\b|\badult|\b18\s*\+|\+\s*18\b|\b16\s*\+|\+\s*16\b|\b18\s*ans|\bnsfw\b|porn|\bsex|sexe|sexy|\berot|hentai|\bmilf\b|\bnud(e|ist|it)|striptease|camgirl|onlyfans|\bfetish|\bbdsm\b|\bhardcore\b|\bx-?rated|film\s*x\b|films\s*x\b|\bcharme\b|libertin|playboy|hustler|penthouse|brazzers|redlight|private\s*tv|dorcel|vivid|\bhot\s*(tv|club)|blue\s*hustler|pink\s*tv|venus\s*tv|xxl\s*tv|babes|spice\s*tv|سكس|إباحي|اباحي|جنس|للكبار|\+١٨)""",
        RegexOption.IGNORE_CASE,
    )

    /** Texte (nom, titre d'émission, adresse…) à caractère sexuel. */
    fun isAdultText(text: String?): Boolean = !text.isNullOrBlank() && adultWords.containsMatchIn(text)

    fun isAdult(c: Channel): Boolean =
        isAdultText(c.name) || isAdultText(c.group) || isAdultText(c.tvgId) || isAdultUrl(c.url) || isIsrael(c)

    /**
     * Chaînes d'Israël : retirées partout, listes ajoutées comprises (demande de l'auteur,
     * 25/12/2026). Reconnues par le pays (groupe « Israël », « IL | … », identifiant de guide
     * en .il, écriture hébraïque dans le groupe), jamais par un mot du nom seul.
     */
    private val israelGroup = Regex("""(isra[eë]l|ישראל|إسرائيل|اسرائيل|[\u0590-\u05FF]|^\W*il\s*[|:\-]|^\W*il\W*$|\bil\s*\|)""", RegexOption.IGNORE_CASE)
    private val israelPrefix = Regex("""^\W*il\s*[|:]""", RegexOption.IGNORE_CASE)

    fun isIsrael(c: Channel): Boolean =
        israelGroup.containsMatchIn(c.group) || israelPrefix.containsMatchIn(c.name) ||
            c.tvgId.substringBefore('@').lowercase().endsWith(".il")

    /**
     * Adresse pour adultes : seulement le serveur et le nom du fichier. Identifiant, mot de passe
     * (Xtream : …/utilisateur/motdepasse/123.ts, get.php?username=…&password=…) ne sont jamais
     * lus : un mot de passe comme « xxx2024 » ne doit pas faire disparaître un serveur.
     */
    fun isAdultUrl(url: String): Boolean {
        val u = url.substringAfter("://").substringBefore('|').substringBefore('?').substringBefore('#')
        val host = u.substringBefore('/').substringBefore(':')
        val segs = u.substringAfter('/', "").split('/').filter { it.isNotEmpty() }.toMutableList()
        if (segs.isNotEmpty()) segs[segs.size - 1] = segs.last().substringBeforeLast('.')
        val skip = HashSet<Int>()
        // Xtream : …/live|movie|series|timeshift/identifiant/motdepasse/… et …/identifiant/motdepasse/123
        segs.forEachIndexed { i, x -> if (x.lowercase() in setOf("live", "movie", "movies", "series", "timeshift")) { skip += i + 1; skip += i + 2 } }
        if (segs.size >= 3 && segs.last().all { it.isDigit() }) { skip += segs.size - 2; skip += segs.size - 3 }
        val path = segs.filterIndexed { i, x -> i !in skip && x.any { it.isLetter() } }.joinToString(" ")
        return isAdultText(host.replace('.', ' ')) || isAdultText(path)
    }

    fun noAdult(list: List<Channel>): List<Channel> = list.filterNot(::isAdult)

    private val variantTags = Regex(
        """\b(4k|uhd|fhd|hd|sd|hevc|h\.?265|1080p?|720p?|576p?|480p?|360p?|backup|secours|mirror|vip)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** "TF1 FHD (backup)" et "TF1 HD" -> même clé "tf1" ; "France 2" et "France 3" restent différentes. */
    private val bracketTags = Regex("""\(.*?\)|\[.*?]""")
    private val accentMarks = Regex("\\p{M}+")
    private val nonWord = Regex("""[^A-Za-z0-9.]+""")

    fun variantKey(name: String): String {
        val noTags = name.replace(bracketTags, " ")
        val noAccents = Normalizer.normalize(noTags, Normalizer.Form.NFD).replace(accentMarks, "")
        val words = noAccents.split(nonWord).filter { it.isNotEmpty() }
        val kept = words.filterIndexed { i, w -> i == 0 || !variantTags.matches(w) }
        return kept.joinToString("").lowercase().replace(".", "")
    }

    /** Rang de qualité : 4K/UHD 0, FHD/1080 1, HD/720 2, SD/576/480 3, 360 4, HEVC 5, inconnu 6. */
    fun variantRank(name: String): Int {
        val n = name.uppercase()
        fun has(t: String) = Regex("""\b""" + Regex.escape(t) + """P?\b""").containsMatchIn(n)
        return when {
            has("4K") || has("UHD") -> 0
            has("FHD") || has("1080") -> 1
            has("HD") || has("720") -> 2
            has("SD") || has("576") || has("480") -> 3
            has("360") -> 4
            has("HEVC") -> 5
            else -> 6
        }
    }

    /**
     * Playlist ajoutée par l'utilisateur : la même chaîne en plusieurs exemplaires (HD, FHD,
     * secours…) devient une seule ligne, avec tous ses liens rangés du meilleur au moins bon.
     * Le lecteur passe tout seul au lien suivant si l'un ne marche pas.
     */
    fun mergeDuplicates(list: List<Channel>): List<Channel> {
        val groups = LinkedHashMap<String, MutableList<Channel>>()
        list.forEach { c ->
            val k = variantKey(c.name).ifEmpty { c.url }
            groups.getOrPut(k) { mutableListOf() } += c
        }
        return groups.values.map { versions ->
            if (versions.size == 1) versions[0]
            else {
                val sorted = versions.sortedBy { variantRank(it.name) }
                val urls = sorted.flatMap { StreamUrl.alternatives(it.url) }.distinct()
                versions[0].copy(url = urls.joinToString(StreamUrl.ALT), logo = versions.firstOrNull { it.logo.isNotEmpty() }?.logo.orEmpty())
            }
        }
    }

    /** Nettoie une playlist proposée : une seule BFM, pas de doublon dans un même groupe. */
    /**
     * Listes fournies par l'appli seulement (jamais les listes, serveurs et liens ajoutés par
     * l'utilisateur, demande de l'auteur du 29/12/2026) : chaînes religieuses autres que l'islam,
     * chaînes des USA et du Canada hors sport et cinéma, chaînes d'information (sauf Algérie), Pluto TV, cachées.
     */
    /**
     * beIN et Alkass (dossier spécial de SABEG IPTV) : reconnus par le nom, la catégorie ou
     * l'identifiant du guide, toutes écritures (« beIN SPORTS 1 », « BEINSPORTS1 », « bein1 »,
     * « AR| SPORT 1 » rangé dans « BEIN SPORTS », « بي إن سبورت », « Al Kass One », « الكأس »).
     */
    private val beinAlkass = Regex(
        """(?<![a-z])bein(?![a-z])|bein\s*sport|beinsport|bein\s*(max|xtra|movies?|series|drama|gourmet|junior|box|news|nba|premium|ent)|al\s*-?\s*kass|alkass|بي\s*[إا]ن|بين\s*سبورت|الكأس|الكاس""",
        RegexOption.IGNORE_CASE,
    )

    fun isBeinAlkass(c: Channel): Boolean =
        beinAlkass.containsMatchIn(c.name) || beinAlkass.containsMatchIn(c.group) || beinAlkass.containsMatchIn(c.tvgId)

    /** Pluto TV : toutes ses chaînes cachées dans les listes fournies (demande de l'auteur, 29/12/2026). */
    fun isPluto(c: Channel): Boolean =
        c.name.contains("pluto", ignoreCase = true) || c.group.contains("pluto", ignoreCase = true) ||
            host(c.url).let { it == "pluto.tv" || it.endsWith(".pluto.tv") } || c.tvgId.contains("pluto", ignoreCase = true)

    fun trimProvided(list: List<Channel>): List<Channel> =
        list.filterNot { Religion.isOtherFaith(it) || NorthAmerica.isHidden(it) || News.isHidden(it) || isPluto(it) }

    fun cleanUp(list: List<Channel>): List<Channel> =
        oneLanguageEach(onlyOneBfm(trimProvided(noAdult(list))).filterNot(::isPaid))
            .let { if (Quality.both) withHdVersions(it) else it }
            .distinctBy { it.group + "|" + Tnt.key(it.name) + (if (Quality.both) "|" + Quality.isHd(it) else "") }
            .let { if (Quality.both) Quality.sdThenHd(it) else it }

    /** Chaînes payantes (Eurosport, beIN sauf beIN SPORTS XTRA gratuite, DAZN…) : jamais proposées. */
    private val paid = Regex("""eurosport|\bbein\b(?!.*\bxtra\b)|\bdazn\b(?!.*pluto)|rmc\s*sport|canal\s*\+\s*sport|sky\s*sports?\b(?!\s*news)""", RegexOption.IGNORE_CASE)

    fun isPaid(c: Channel): Boolean = paid.containsMatchIn(c.name)

    /** Mots de langue ou de pays retirés du nom pour reconnaître une même chaîne en plusieurs langues. */
    private val LANG_WORDS: Map<String, Int> = buildMap {
        listOf("fr", "french", "francais", "france", "vf").forEach { put(it, 0) }
        listOf("ar", "arabic", "arabe", "arabi").forEach { put(it, 1) }
        listOf("en", "english", "anglais", "uk", "us", "usa").forEach { put(it, 2) }
        listOf(
            "de", "deutsch", "deutschland", "german", "es", "espanol", "spanish", "espana", "latino", "latam",
            "it", "italia", "italiano", "italian", "pt", "portugal", "portugues", "brasil", "br", "tr", "turkce",
            "turkiye", "turkish", "ru", "russian", "russia", "pl", "polska", "polski", "nl", "nederland",
            "ro", "romania", "hu", "magyar", "cz", "cesko", "gr", "hellas", "se", "dk", "no", "fi",
        ).forEach { put(it, 4) }
    }
    private val RES_WORDS = setOf("hd", "fhd", "uhd", "sd", "4k")

    private fun words(name: String): List<String> {
        val noTags = name.replace(Regex("""\(.*?\)|\[.*?]"""), " ")
        val noAccents = Normalizer.normalize(noTags, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return noAccents.lowercase().split(Regex("[^a-z0-9+]+")).filter { it.isNotEmpty() }
    }

    /** "Euronews Français" et "Euronews English" -> "euronews". */
    fun baseName(name: String): String {
        val w = words(name).filter { it !in RES_WORDS }
        // Le premier mot fait toujours partie du nom : "France 24 Arabic" -> "france24", "TR Sport" -> "trsport".
        return (w.take(1) + w.drop(1).filter { it !in LANG_WORDS }).joinToString("")
    }

    /** Rang de langue : 0 français, 1 arabe, 2 anglais, 3 berbère, 4 autre ; null = inconnu. */
    fun langRank(c: Channel): Int? {
        if (c.lang.isNotEmpty()) return c.lang.split(" · ").minOf { l ->
            when (l) { "FR" -> 0; "AR" -> 1; "EN" -> 2; "BER" -> 3; else -> 4 }
        }
        return words(c.name).drop(1).mapNotNull { LANG_WORDS[it] }.minOrNull()
    }

    /**
     * Une même chaîne en plusieurs langues (Euronews, France 24, sport…) : on garde la version
     * française, sinon arabe, sinon anglaise. Les copies de secours et SD/HD de cette langue restent.
     * Une chaîne de langue inconnue n'est jamais retirée.
     */
    fun oneLanguageEach(list: List<Channel>): List<Channel> {
        val best = HashMap<String, Int>()
        val firstLang = HashMap<String, String>()
        val hasUnknown = HashSet<String>()
        list.forEach { c ->
            val k = baseName(c.name)
            val r = langRank(c) ?: run { hasUnknown += k; return@forEach }
            if (r < (best[k] ?: Int.MAX_VALUE)) { best[k] = r; firstLang[k] = c.lang + "|" + words(c.name).drop(1).filter { it in LANG_WORDS } }
        }
        return list.filter { c ->
            val r = langRank(c) ?: return@filter true
            val k = baseName(c.name)
            val b = best[k] ?: return@filter true
            r == b && (r < 4 || k !in hasUnknown && firstLang[k] == c.lang + "|" + words(c.name).drop(1).filter { it in LANG_WORDS })
        }
    }

    /** Pays gardés : monde arabe, Europe, Canada et États-Unis (code pays de l'identifiant iptv-org). */
    private val COUNTRIES = (
        "dz ma tn ly mr eh eg sd sa ae qa kw bh om jo lb sy iq ps ye km dj so ca us " +
            "fr be ch lu mc de at nl it es pt gb uk ie dk se no fi is pl cz sk hu ro bg gr hr si rs ba me mk al " +
            "cy mt ee lv lt ua by md ru tr ad sm va li xk"
        ).split(' ').toSet()

    private val football = Regex(
        """foot|soccer|f[uú]tbol|futebol|calcio|fu(ss|ß)ball|voetbal|\bbola\b|koora|\bgoal|\bliga\b|premier league|serie a|bundesliga|ligue|fifa|uefa|real madrid|bar[cç]a|\bmutv\b|chelsea|liverpool|\blfc\b|juventus|\bmilan\b|\binter\b|\bpsg\b|benfica|porto|galatasaray|fenerbah|be[sş]ikta|\bajax\b|bayern""",
        RegexOption.IGNORE_CASE,
    )

    fun isFootball(c: Channel): Boolean = football.containsMatchIn(c.name)

    /** "CNN.us@SD" -> "us" ; "" si inconnu. */
    fun country(c: Channel): String = c.tvgId.substringBefore('@').substringAfterLast('.', "").lowercase()

    /**
     * Moins de chaînes de pays lointains (Inde, Afrique de l'Ouest, Amérique latine, Asie…) :
     * gardées seulement si c'est du football. Pays inconnu (chaînes intégrées) : gardée.
     */
    fun interestingCountry(c: Channel): Boolean {
        val cc = country(c)
        return cc.isEmpty() || cc in COUNTRIES || isFootball(c)
    }

    /** Identifiant stable d'une chaîne (catégorie + nom), pour les chaînes supprimées par l'utilisateur. */
    fun channelKey(c: Channel): String = c.group + "|" + Tnt.key(c.name)

    /** Groupes où chaque chaîne a toujours sa version HD (en plus du sport). */
    val HD_GROUPS = setOf("TNT France", "Algérie")

    /**
     * TNT France, chaînes algériennes et sport : si une chaîne n'a pas de version HD dans la liste,
     * on ajoute « Nom HD » (même flux) : le lecteur y prend toujours la meilleure qualité du flux
     * (HD, Full HD ou 4K selon ce que la chaîne diffuse).
     */
    fun withHdVersions(list: List<Channel>): List<Channel> {
        val hasHd = list.filter { Quality.isHd(it) }.map { it.group + "|" + Tnt.key(it.name) }.toHashSet()
        return list.flatMap { c ->
            val k = c.group + "|" + Tnt.key(c.name)
            if ((c.group in HD_GROUPS || isSport(c)) && !Quality.isHd(c) && k !in hasHd) {
                hasHd += k
                listOf(c, c.copy(name = c.name.replace(Regex("""\s+SD\b""", RegexOption.IGNORE_CASE), "") + " HD"))
            } else listOf(c)
        }
    }

    /** Une seule chaîne BFM : BFM TV (les autres BFM sont retirées de toutes les listes). */
    fun onlyOneBfm(list: List<Channel>): List<Channel> {
        val first = list.firstOrNull { Tnt.key(it.name) == "bfmtv" }?.group
        return list.filter { c ->
            val k = Tnt.key(c.name)
            !k.startsWith("bfm") || (k == "bfmtv" && c.group == first)
        }
    }

    /**
     * Chaînes algériennes : liste intégrée à l'appli (EPTV, Ennahar, Echorouk, El Bilad…),
     * avec des adresses de secours. Les chaînes qui ne répondent pas depuis la connexion
     * de l'utilisateur sont retirées au chargement.
     */
    const val ALGERIA_URL = "builtin:algerie"
    /**
     * Sources testées le 01/12/2026 par une vraie lecture (playlist + segment vidéo) :
     *  - Canal Algérie : CDN Redge (vérifié, son AAC).
     *  - Amou Yazid : serveur de la chaîne (vérifié, son AAC).
     *  - Echorouk / Ennahar : CDN officiel dzsecurity, joignable seulement depuis l'Algérie
     *    (impossible à tester d'ici : l'appli vérifie depuis la connexion de l'utilisateur).
     *  - Relais iptv-curated en dernier recours : il est passé derrière une protection
     *    Cloudflare, il ne répond plus aux lecteurs depuis l'étranger.
     * Les chaînes qui ne répondent pas chez l'utilisateur sont retirées au chargement.
     */
    private const val RELAY = "https://algerian-tv-relay-2026.espiiem.chatgpt.site/api"
    private const val DZSEC = "http://hls-distrib-rlb1.dzsecurity.net/live"
    private const val ECHO = "https://echorouk-live-tv.dzsecurity.net/echo"
    private const val ECHO_REF = "|Referer=https://echorouk.dzsecurity.net/embed/echorouk.php"
    private const val NAHAR = "https://ennahar-live.dzsecurity.net/fullres/EnnaharTV_First"

    /**
     * Uniquement des flux directs (comme une télé), jamais de vidéo YouTube.
     * playlist.m3u8 (plusieurs qualités, s'adapte à la connexion) avant chunks.m3u8 (pleine qualité seule).
     */
    private val algeria: List<Pair<String, List<String>>> = listOf(
        "Programme National (TV1)" to listOf("$RELAY/free/tv1"),
        "Canal Algérie (TV2)" to listOf(
            "https://r.eu.cdn-redge.media/livehls/oeu/mt/live/canal_algerie/live.livx/playlist.m3u8",
            "$RELAY/free/tv2",
        ),
        "A3 (TV3)" to listOf("$RELAY/free/tv3"),
        "Tamazight (TV4)" to listOf("$RELAY/free/tv4"),
        "Coran (TV5)" to listOf("$RELAY/free/tv5"),
        "El Maarifa (TV7)" to listOf("$RELAY/free/tv7"),
        "AL24 News" to listOf("https://cdn.live.easybroadcast.io/abr_corp/66_al24_u4yga6h/playlist.m3u8", "$RELAY/free/al24"),
        "Ennahar TV" to listOf("$NAHAR/playlist.m3u8$ECHO_REF", "$NAHAR/chunks.m3u8$ECHO_REF", "$DZSEC/EnnaharTV/playlist.m3u8", "$RELAY/free/ennahar"),
        "Echorouk TV" to listOf("$ECHO/EchoroukTV/playlist.m3u8$ECHO_REF", "$ECHO/EchoroukTV/chunks.m3u8$ECHO_REF", "$DZSEC/EchoroukTV/playlist.m3u8", "$RELAY/echorouk/tv/live.m3u8"),
        "Echorouk News" to listOf("$ECHO/EchoroukNews/playlist.m3u8$ECHO_REF", "$ECHO/EchoroukNews/chunks.m3u8$ECHO_REF", "$DZSEC/EchoroukNews/playlist.m3u8", "$RELAY/echorouk/news/live.m3u8"),
        "El Bilad" to listOf("$RELAY/free/elbilad"),
        "El Heddaf TV" to listOf("https://live.elheddaftv.com:8081/elheddaftv/index.m3u8", "$RELAY/free/elheddaf"),
        "Amou Yazid TV" to listOf("http://mkstream.servehttp.com:1940/AmouYazid/ay1/playlist.m3u8", "$RELAY/free/amouyazid"),
    )
    /** Identifiants iptv-org des chaînes algériennes (pour le logo). */
    private val ALGERIA_IDS = mapOf(
        "Programme National (TV1)" to "TV1.dz",
        "Canal Algérie (TV2)" to "TV2.dz",
        "A3 (TV3)" to "TV3.dz",
        "Tamazight (TV4)" to "TV4.dz",
        "Coran (TV5)" to "TV5.dz",
        "El Maarifa (TV7)" to "TV7.dz",
        "AL24 News" to "AL24News.dz",
        "Ennahar TV" to "EnnaharTV.dz",
        "Echorouk TV" to "EchoroukTV.dz",
        "Echorouk News" to "EchoroukNews.dz",
        "El Bilad" to "ElBiladTV.dz",
        "El Heddaf TV" to "ElHeddafTV.dz",
        "Amou Yazid TV" to "AmouYazidTV.dz",
    )

    /** Logos PNG de la base iptv-org (data/logos.csv). */
    private val ALGERIA_LOGOS = mapOf(
        "TV1.dz" to "https://i.imgur.com/F0DOrxX.png",
        "TV2.dz" to "https://i.imgur.com/VEb631f.png",
        "TV3.dz" to "https://i.imgur.com/EQTGCbm.png",
        "TV4.dz" to "https://i.imgur.com/BZvdjBN.png",
        "TV5.dz" to "https://i.imgur.com/zQr0SDM.png",
        "TV7.dz" to "https://i.imgur.com/40rR4hD.png",
        "AL24News.dz" to "https://i.imgur.com/vyVEXYL.png",
        "EnnaharTV.dz" to "https://i.imgur.com/C0TCA1s.png",
        "EchoroukTV.dz" to "https://i.imgur.com/33rf7KV.png",
        "EchoroukNews.dz" to "https://i.imgur.com/TNtjYcw.png",
        "ElBiladTV.dz" to "https://i.imgur.com/7c1JjCd.png",
        "ElHeddafTV.dz" to "https://i.imgur.com/cDkIDIA.png",
        "AmouYazidTV.dz" to "https://i.imgur.com/L8UPGPC.png",
    )

    val ALGERIA_M3U: String = buildString {
        appendLine("#EXTM3U")
        algeria.forEach { (name, urls) ->
            val id = ALGERIA_IDS[name].orEmpty()
            val logo = ALGERIA_LOGOS[id].orEmpty()
            appendLine("#EXTINF:-1 tvg-id=\"$id\" tvg-logo=\"$logo\" group-title=\"Algérie\",$name")
            appendLine(urls.joinToString(StreamUrl.ALT))
        }
    }

    /**
     * Directs gratuits sur les chaînes YouTube / Dailymotion officielles des télés
     * (repris de la liste Free-TV/IPTV, en français, arabe et anglais seulement).
     * Ils s'ouvrent dans l'appli YouTube.
     */
    const val WEB_URL = "builtin:web"
    const val WEB_GROUP = "YouTube en direct"
    private val web = listOf(
        "franceinfo · FR" to "https://www.youtube.com/c/franceinfo/live",
        "France 24 · FR" to "https://www.youtube.com/c/FRANCE24/live",
        "Euronews Français · FR" to "https://www.youtube.com/euronewsfr/live",
        "Africanews · FR" to "https://www.youtube.com/c/Africanewsfr/live",
        "France Inter · FR" to "https://www.youtube.com/c/FranceInter/live",
        "L'Équipe · FR" to "https://www.youtube.com/@lequipe/live",
        "CNews · FR" to "https://www.dailymotion.com/video/x3b68jn",
        "France 24 العربية · AR" to "https://www.youtube.com/c/FRANCE24Arabic/live",
        "Sky News · EN" to "https://www.youtube.com/channel/UCoMdktPbSTixAyNGwb-UYkQ/live",
        "France 24 English · EN" to "https://www.youtube.com/c/france24english/live",
        "Euronews English · EN" to "https://www.youtube.com/euronews/live",
        "Africanews · EN" to "https://www.youtube.com/africanews/live",
        "TRT World · EN" to "https://www.youtube.com/channel/UC7fWeaHhqgM4Ry-RMpM2YYw/live",
        "NHK World Japan · EN" to "https://www.youtube.com/channel/UCSPEjw8F2nQDtmUKPFNF7_A/live",
        "CNA · EN" to "https://www.youtube.com/channel/UC83jt4dlz1Gjl58fzQrrKZg/live",
        "ABC News Australia · EN" to "https://www.youtube.com/@abcnewsaustralia/live",
        "CNBC · EN" to "https://www.youtube.com/c/CNBC/live",
        "CTV News · EN" to "https://www.youtube.com/c/CTVNews/live",
        "WION · EN" to "https://www.youtube.com/channel/UC_gUM8rL-Lrg6O3adPW9K1g/live",
    )
    val WEB_M3U: String = buildString {
        appendLine("#EXTM3U")
        web.forEach { (name, url) -> appendLine("#EXTINF:-1 group-title=\"$WEB_GROUP\",$name"); appendLine(url) }
    }

    /** Groupes intégrés à l'appli (gardés par le filtre de langue). */
    val BUILTIN_GROUPS = setOf("Algérie", WEB_GROUP, SPORT_GROUP)

    /**
     * Xumo Play : chaînes gratuites officielles (financées par la pub, flux CloudFront de Xumo),
     * liste tenue par apsattv.com. Testée le 01/12/2026 : 22 chaînes sur 25 lues.
     */
    const val XUMO_URL = "https://www.apsattv.com/xumo.m3u"
    const val XUMO_PREFIX = "Xumo"
    private val notFrArEn = Regex("""telemundo|estrella|noticias|español|espanol|latino|canela|filmex|americatev|caso cerrado|cine rom|lucha|kocowa|korean""", RegexOption.IGNORE_CASE)
    private val paidBrands = Regex("""bein""", RegexOption.IGNORE_CASE)

    /** Garde Xumo en anglais seulement (pas d'espagnol), sans beIN ; catégories « Xumo – News »… */
    fun xumo(all: List<Channel>): List<Channel> = all
        .filter { c -> !c.group.contains("Latino", true) && !notFrArEn.containsMatchIn(c.name) && !paidBrands.containsMatchIn(c.name) }
        .map { c ->
            val cat = c.group.substringAfter(':', "").trim().ifEmpty { "Divers" }
            // Les [PLACEHOLDER] de la pub sont encodés : sinon certaines connexions refusent l'adresse.
            c.copy(group = "$XUMO_PREFIX – $cat", url = c.url.replace("[", "%5B").replace("]", "%5D"))
        }

    /** Chaînes de la liste iptv-org déjà présentes dans la liste intégrée (ou douteuses). */
    private val algeriaDup = listOf("tv2", "tv4", "al24news", "elheddaftv", "elwataniatv", "niledrama", "amouyazidtv")

    private fun algeriaExtras(all: List<Channel>): List<Channel> =
        allAs("Algérie")(all.filter { Tnt.key(it.name) !in algeriaDup && !Tnt.isRestream(it) })

    /** Vidéos de test publiques (pour essayer le lecteur, et pour la vérification Google Play). */
    const val DEMO_URL = "demo:tests"
    const val DEMO_M3U = """#EXTM3U
#EXTINF:-1 group-title="Démo",Vidéo de test 1 (HLS)
https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8
#EXTINF:-1 group-title="Démo",Vidéo de test 2 (HLS)
https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8
"""
    private val demo = Preset("demo", "Démo (vidéos de test)", DEMO_URL)

    /** Version Google Play (WITH_PRESETS = false) : aucune chaîne fournie, seulement la démo. */
    val presets: List<Preset> = if (!BuildConfig.WITH_PRESETS) listOf(demo) else listOf(
        Preset(
            MINE_ID, "Mes chaînes",
            listOf(
                Source("$IPTV_ORG/countries/fr.m3u") { Tnt.select(it).map { c -> c.copy(group = "TNT France") } },
                Source(ALGERIA_URL),
                Source("$IPTV_ORG/countries/dz.m3u", ::algeriaExtras),
                Source("$IPTV_ORG/countries/tn.m3u", allAs("Tunisie", Ranking.TUNISIA)),
                Source("$IPTV_ORG/countries/ma.m3u", allAs("TNT Maroc", Ranking.MOROCCO)),
                Source("$IPTV_ORG/countries/sa.m3u", named("La Mecque - Coran & Sunnah", "quran", "qur'an", "coran", "sunnah", "makkah", "mecque", "madinah")),
                Source("$IPTV_ORG/categories/news.m3u", named("Al Jazeera", "jazeera")),
                Source("$IPTV_ORG/categories/news.m3u", named("Euronews", "euronews")),
                Source("$IPTV_ORG/countries/qa.m3u", qatar),
                Source("$IPTV_ORG/countries/ae.m3u", mbc),
                Source("$IPTV_ORG/countries/eg.m3u", mbc),
                Source("$IPTV_ORG/countries/ae.m3u", emirates),
                Source("$IPTV_ORG/countries/ch.m3u", allAs("Suisse", Ranking.SWITZERLAND)),
                Source("$IPTV_ORG/countries/be.m3u", allAs("Belgique", Ranking.BELGIUM, noGeoBlocked = true)),
                Source("$IPTV_ORG/countries/ca.m3u", allAs("Canada", Ranking.CANADA, noGeoBlocked = true)),
                Source("$IPTV_ORG/countries/de.m3u", ::documentaries),
                Source("$IPTV_ORG/countries/us.m3u", ::documentaries),
                Source(SPORT_URL),
                Source("$IPTV_ORG/countries/kw.m3u", ::freeSport),
                Source("$IPTV_ORG/countries/om.m3u", ::freeSport),
                Source("$IPTV_ORG/countries/bh.m3u", ::freeSport),
                Source("$IPTV_ORG/countries/us.m3u", ::freeSport),
                Source("$IPTV_ORG/countries/at.m3u", ::freeSport),
                Source(WEB_URL),
            ),
            sortGroups = false,
        ),
        Preset(TNT_ID, "TNT France", listOf(Source("$IPTV_ORG/countries/fr.m3u", Tnt::select))),
        Preset("fr", "France (toutes)", "$IPTV_ORG/countries/fr.m3u"),
        Preset("dz", "Algérie", listOf(Source(ALGERIA_URL), Source("$IPTV_ORG/countries/dz.m3u", ::algeriaExtras)), sortGroups = false),
        Preset("ma", "Maroc", "$IPTV_ORG/countries/ma.m3u"),
        Preset("tn", "Tunisie", "$IPTV_ORG/countries/tn.m3u"),
        Preset("ara", "Langue arabe", "$IPTV_ORG/languages/ara.m3u"),
        Preset("fra", "Langue française", "$IPTV_ORG/languages/fra.m3u"),
        Preset("web", WEB_GROUP, WEB_URL),
        // Xumo : chaînes américaines gratuites, lisibles seulement avec un VPN réglé sur les USA.
        Preset("xumo", "Xumo (VPN USA)", listOf(Source(XUMO_URL, ::xumo))),
        // Canada : chaînes en français et en anglais ; celles marquées [Geo-blocked] demandent un VPN Canada.
        Preset("ca", "Canada", listOf(Source("$IPTV_ORG/countries/ca.m3u", allAs("Canada", Ranking.CANADA)))),
        Preset("news", "Infos (monde)", "$IPTV_ORG/categories/news.m3u"),
        Preset("sports", "Sport (gratuit)", listOf(Source(SPORT_URL), Source("$IPTV_ORG/categories/sports.m3u"))),
        Preset("kids", "Enfants", "$IPTV_ORG/categories/kids.m3u"),
    )

    /**
     * Ordre des catégories de « Mes chaînes » : les chaînes arabes regroupées par pays, sans les
     * disperser — Algérie d'abord, puis Tunisie, Émirats, les autres pays arabes, et le Maroc en dernier.
     */
    val MINE_ORDER = listOf(
        "TNT France", "Algérie", "Tunisie", "Émirats", "MBC", "Qatar", "Al Jazeera",
        "La Mecque - Coran & Sunnah", "TNT Maroc",
    )

    /** Range les chaînes par catégorie selon [MINE_ORDER] (les autres suivent, dans leur ordre d'origine). */
    fun arrange(list: List<Channel>, order: List<String> = MINE_ORDER): List<Channel> {
        val firstSeen = list.map { it.group }.distinct().withIndex().associate { it.value to it.index }
        return list.sortedBy { c -> order.indexOf(c.group).let { if (it >= 0) it else order.size + (firstSeen[c.group] ?: 0) } }
    }

    /** Playlist au premier lancement ("" = aucune : la personne ajoute la sienne). */
    val default: String = if (BuildConfig.WITH_PRESETS) MINE_ID else ""

    /** Retrouve une playlist par son id (ou par son ancienne URL). */
    fun find(key: String): Preset? =
        presets.firstOrNull { it.id == key } ?: presets.firstOrNull { it.sources.size == 1 && it.sources[0].url == key }
}

/** Met en tête les chaînes publiques de chaque pays, dans l'ordre habituel. */
object Ranking {
    val ALGERIA = listOf(
        listOf("programme national", "el djazairia one", "tv1", "entv", "algerie 1", "eptv 1"),
        listOf("canal algerie", "canal algérie", "tv2"),
        listOf("a3", "algerie 3", "tv3"),
        listOf("tamazight", "tv4"),
        listOf("coran", "quran", "tv5"),
    )
    val TUNISIA = listOf(listOf("wataniya 1", "watania 1", "el watania 1"), listOf("wataniya 2", "watania 2", "el watania 2"))
    val MOROCCO = listOf(
        listOf("al aoula", "alaoula"), listOf("2m"), listOf("arryadia", "arriadia"), listOf("athaqafia", "assaqafia"),
        listOf("al maghribia", "almaghribia"), listOf("assadissa", "mohammed vi"), listOf("tamazight"), listOf("laayoune"),
    )
    val SWITZERLAND = listOf(listOf("rts 1", "rts un"), listOf("rts 2", "rts deux"), listOf("srf 1"), listOf("srf zwei", "srf 2"), listOf("rsi la 1", "rsi"))
    val BELGIUM = listOf(listOf("la une"), listOf("tipik"), listOf("la trois"), listOf("rtl tvi"), listOf("een"), listOf("canvas"))
    val CANADA = listOf(listOf("ici tele", "ici télé", "radio-canada"), listOf("cbc"), listOf("tele-quebec", "télé-québec"), listOf("tva"), listOf("tv5", "unis"))

    val QATAR = listOf(listOf("qatar television", "qatar tv"), listOf("al rayyan"), listOf("al araby", "alaraby"), listOf("qbc"))
    val MBC = listOf(listOf("mbc 1"), listOf("mbc masr"), listOf("mbc drama"), listOf("mbc 4"), listOf("mbc 5"))
    val EMIRATES = listOf(listOf("sharjah tv"), listOf("fujairah"), listOf("al arabiya", "alarabiya"), listOf("sky news arabia"))

    fun rank(c: Channel, firsts: List<List<String>>): Int {
        val n = c.name.lowercase()
        val i = firsts.indexOfFirst { words -> words.any { w -> Regex("""(^|\W)${Regex.escape(w)}(\W|$)""").containsMatchIn(n) } }
        return if (i >= 0) i else firsts.size
    }
}

/** Chaînes de la TNT française, dans l'ordre de la télécommande. */
object Tnt {
    private val channels = listOf(
        "TF1", "France 2", "France 3", "France 4", "France 5", "M6", "Arte", "LCP", "Public Sénat",
        "W9", "TMC", "TFX", "Gulli", "BFM TV", "CNews", "LCI", "franceinfo", "CStar", "T18", "Novo19",
        "TF1 Séries Films", "L'Équipe", "6ter", "RMC Story", "RMC Découverte", "RMC Life", "Chérie 25",
        "Canal+", "Paris Première", "C8", "NRJ 12", "France 24",
    )
    private val aliases = mapOf("franceinfo" to listOf("franceinfo", "franceinfotv", "franceinfo:"))
    private val order: Map<String, Int> = channels.mapIndexed { i, n -> key(n) to i }.toMap()

    /** "France 2 (1080p) [Geo-blocked]" -> "france2" */
    fun key(name: String): String {
        val noTags = name.replace(Regex("""\(.*?\)|\[.*?]"""), " ")
        val noAccents = Normalizer.normalize(noTags, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return noAccents.lowercase().replace(Regex("[^a-z0-9+]"), "")
            .removeSuffix("hd").removeSuffix("fhd")
    }

    private fun rank(c: Channel): Int? {
        val k = key(c.name)
        order[k]?.let { return it }
        if (k == "franceinfotv") return order["franceinfo"]
        // Éditions régionales de France 3 (France 3 Alpes, Bretagne…)
        if (k.startsWith("france3")) return order["france3"]
        return null
    }

    /** Copies non officielles (serveurs à adresse IP, proxys) : écartées. */
    fun isRestream(c: Channel): Boolean {
        val h = Playlists.host(c.url)
        return Regex("""^\d+\.\d+\.\d+\.\d+$""").matches(h) ||
            listOf("proxy", "filegear", "freem3u").any { it in c.url.lowercase() }
    }

    fun select(all: List<Channel>): List<Channel> =
        Quality.bestPerChannel(all.filter { rank(it) != null && !isRestream(it) })
            .map { it.copy(group = "TNT") }
            .sortedWith(compareBy({ rank(it) }, { it.name }))
}

/** Garde la meilleure qualité quand une chaîne existe en plusieurs versions (1080p, 720p, 480p…). */
object Quality {
    enum class Mode(val label: String) { SD("SD"), AUTO("Auto"), HD("HD") }

    /** Mode choisi par l'utilisateur (SD = bas débit, HD = meilleure qualité, Auto = selon la connexion). */
    @Volatile var mode: Mode = Mode.SD

    fun height(name: String): Int =
        Regex("""(\d{3,4})p""").find(name)?.groupValues?.get(1)?.toIntOrNull()
            ?: when {
                Regex("""\b(4K|UHD)\b""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> 2160
                Regex("""\bFHD\b""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> 1080
                Regex("""\bHD\b""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> 720
                else -> 0
            }

    /** true : garder une version SD et une version HD de chaque chaîne (au choix dans la liste). */
    @Volatile var both: Boolean = false

    fun isHd(c: Channel) = height(c.name) >= 720

    /**
     * Le lecteur force la meilleure qualité (HD) mais l'image s'arrête pour charger : la connexion
     * ne suit pas. On laisse alors le lecteur choisir la qualité selon le débit (il remonte tout
     * seul quand la connexion le permet). Rien ne change si la qualité n'était pas forcée.
     */
    fun easeOff(p: androidx.media3.common.Player) {
        val now = p.trackSelectionParameters
        if (!now.forceHighestSupportedBitrate) return
        p.trackSelectionParameters = now.buildUpon().setForceHighestSupportedBitrate(false).build()
    }

    /** SD = la plus légère connue sous 720p ; HD = la meilleure à partir de 720p. */
    private fun sdAndHd(versions: List<Channel>): List<Channel> {
        val sd = versions.filter { height(it.name) in 1..719 }.minByOrNull { height(it.name) }
        val hd = versions.filter { isHd(it) }.maxByOrNull { height(it.name) }
        return listOfNotNull(sd, hd).ifEmpty { listOf(versions.first()) }
    }

    fun bestPerChannel(list: List<Channel>): List<Channel> =
        list.groupBy { Tnt.key(it.name) + "|" + it.tvgId.substringBefore('@') }
            .values.flatMap { versions ->
                val picks = if (both) sdAndHd(versions)
                else listOf(
                    when (mode) {
                        // SD : la plus petite version connue (480p, 576p…), sinon celle qui existe.
                        Mode.SD -> versions.minBy { height(it.name).let { h -> if (h == 0) 9999 else h } }
                        else -> versions.maxBy { height(it.name) }
                    }
                )
                withBackups(picks, versions)
            }

    /**
     * Les autres versions d'une chaîne deviennent des adresses de secours : si la version
     * choisie ne marche pas, la chaîne reste dans la liste et le lecteur essaie la suivante.
     */
    fun withBackups(picks: List<Channel>, versions: List<Channel>): List<Channel> {
        val others = versions.filter { v -> picks.none { it.url == v.url } }
            .sortedByDescending { height(it.name) }.map { it.url }
        if (others.isEmpty()) return picks
        return picks.map { p -> p.copy(url = (listOf(p.url) + others).distinct().joinToString(StreamUrl.ALT)) }
    }

    /** Dans chaque groupe : d'abord toutes les chaînes SD, puis toutes les HD (ordre gardé). */
    fun sdThenHd(list: List<Channel>): List<Channel> =
        list.map { it.group }.distinct().flatMap { g ->
            val inGroup = list.filter { it.group == g }
            inGroup.filterNot { isHd(it) } + inGroup.filter { isHd(it) }
        }
}
