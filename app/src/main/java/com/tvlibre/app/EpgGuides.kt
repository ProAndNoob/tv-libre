package com.tvlibre.app

/** Guides TV gratuits (sans rien d'Android, pour l'appli et la liste publiée en ligne). */
object EpgGuides {
    private const val BASE = "https://epgshare01.online/epgshare01/epg_ripper_"

    /** Guides gratuits intégrés, choisis selon les pays des chaînes (vérifiés le 08/12/2026). */
    fun builtIn(channels: List<Channel>): List<String> {
        val countries = channels.mapTo(HashSet()) { Countries.of(it) }
        val arab = setOf("dz", "ma", "tn", "sa", "ae", "qa", "eg", "lb", "jo", "kw", "iq", "om", "bh", "ly", "sy", "ps", "ye", "sd")
        return buildList {
            add("FR1") // France (et Canal Algérie, TV5, France 24…)
            if (countries.any { it in arab } || channels.any { "AR" in it.lang }) { add("ALJAZEERA1"); add("AE1"); add("SA2") }
            if ("be" in countries) add("BE2")
            if ("ch" in countries) add("CH1")
            if ("ca" in countries) add("CA2")
            if ("uk" in countries) add("UK1")
        }.map { "$BASE$it.xml.gz" }
    }
}
