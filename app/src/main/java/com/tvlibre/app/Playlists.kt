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
    const val TNT_ID = "tnt-france"

    private fun named(group: String, vararg words: String): (List<Channel>) -> List<Channel> = { all ->
        Quality.bestPerChannel(all.filter { c -> words.any { c.name.contains(it, ignoreCase = true) } })
            .map { it.copy(group = group) }
            .sortedBy { it.name }
    }

    private fun allAs(group: String, firsts: List<List<String>> = emptyList()): (List<Channel>) -> List<Channel> = { all ->
        Quality.bestPerChannel(all).map { it.copy(group = group) }
            .sortedWith(compareBy({ Ranking.rank(it, firsts) }, { it.name }))
    }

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
                Source("$IPTV_ORG/countries/dz.m3u", allAs("Algérie", Ranking.ALGERIA)),
                Source("$IPTV_ORG/countries/tn.m3u", allAs("Tunisie", Ranking.TUNISIA)),
                Source("$IPTV_ORG/countries/ma.m3u", allAs("TNT Maroc", Ranking.MOROCCO)),
                Source("$IPTV_ORG/countries/sa.m3u", named("La Mecque - Coran & Sunnah", "quran", "qur'an", "coran", "sunnah", "makkah", "mecque", "madinah")),
                Source("$IPTV_ORG/categories/news.m3u", named("Al Jazeera", "jazeera")),
                Source("$IPTV_ORG/categories/news.m3u", named("Euronews", "euronews")),
                Source("$IPTV_ORG/countries/ch.m3u", allAs("Suisse", Ranking.SWITZERLAND)),
                Source("$IPTV_ORG/countries/be.m3u", allAs("Belgique", Ranking.BELGIUM)),
                Source("$IPTV_ORG/countries/ca.m3u", allAs("Canada", Ranking.CANADA)),
            ),
            sortGroups = false,
        ),
        Preset(TNT_ID, "TNT France", listOf(Source("$IPTV_ORG/countries/fr.m3u", Tnt::select))),
        Preset("fr", "France (toutes)", "$IPTV_ORG/countries/fr.m3u"),
        Preset("dz", "Algérie", "$IPTV_ORG/countries/dz.m3u"),
        Preset("ma", "Maroc", "$IPTV_ORG/countries/ma.m3u"),
        Preset("tn", "Tunisie", "$IPTV_ORG/countries/tn.m3u"),
        Preset("ara", "Langue arabe", "$IPTV_ORG/languages/ara.m3u"),
        Preset("fra", "Langue française", "$IPTV_ORG/languages/fra.m3u"),
        Preset("news", "Infos (monde)", "$IPTV_ORG/categories/news.m3u"),
        Preset("sports", "Sport (gratuit)", "$IPTV_ORG/categories/sports.m3u"),
        Preset("kids", "Enfants", "$IPTV_ORG/categories/kids.m3u"),
    )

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
        "Canal+", "Paris Première", "C8", "NRJ 12", "BFM Business", "France 24",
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

    fun select(all: List<Channel>): List<Channel> =
        Quality.bestPerChannel(all.filter { rank(it) != null })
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

    fun bestPerChannel(list: List<Channel>): List<Channel> =
        list.groupBy { Tnt.key(it.name) + "|" + it.tvgId.substringBefore('@') }
            .values.map { versions ->
                when (mode) {
                    // SD : la plus petite version connue (480p, 576p…), sinon celle qui existe.
                    Mode.SD -> versions.minBy { height(it.name).let { h -> if (h == 0) 9999 else h } }
                    else -> versions.maxBy { height(it.name) }
                }
            }
}
