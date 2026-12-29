package com.tvlibre.app

/**
 * Chaînes des États-Unis et du Canada (françaises comprises) : cachées partout, sauf le sport
 * et le cinéma / les films (demande de l'auteur, 29/12/2026, pour avoir moins de chaînes). Rien n'est effacé des listes
 * ni des serveurs : elles ne sont simplement plus affichées. Films et séries ne sont pas touchés.
 * Pays reconnu par l'identifiant de guide (….us, ….ca), le nom de catégorie (« USA », « Canada »)
 * ou le préfixe des serveurs (« US | », « CA: »…).
 */
object NorthAmerica {
    private val prefix = Regex("""^\W*(us|usa|ca|can|canada)\s*[|:\-]""", RegexOption.IGNORE_CASE)
    private val sport = Regex(
        """sport|\bespn|\btsn\b|\brds\b|\bnba\b|\bnfl\b|\bnhl\b|\bmlb\b|\bmls\b|\bufc\b|\bwwe\b|\bpga\b|golf|tennis|racing|nascar|\bf1\b|formula|boxing|\bfight|wrestl|olymp|\bdazn\b|\bbein\b|\bacc\s*network|\bsec\s*network|big\s*ten|stadium|\bhockey|baseball|basket|\bgolazo|\btudn\b|motor|\bnbc\s*sports|\bcbs\s*sports""",
        RegexOption.IGNORE_CASE,
    )
    private val vodGroup = Regex("""film|movie|cin[ée]ma|vod|s[ée]rie|أفلام|فيلم|مسلسل""", RegexOption.IGNORE_CASE)

    private val movies = Regex(
        """movie|film|cin[ée]ma|cinema|\bhbo\b|cinemax|showtime|starz|\bamc\b|\btcm\b|\bepix\b|\bmgm\b|hallmark|lifetime\s*movie|\bfxm\b|super\s*[ée]cran|crave|hollywood|western|thriller|action\b|horror|\bscreen\b""",
        RegexOption.IGNORE_CASE,
    )

    fun isMovies(c: Channel): Boolean = movies.containsMatchIn(c.name) || movies.containsMatchIn(c.group)

    fun isSport(c: Channel): Boolean =
        Playlists.isSport(c) || Playlists.isFootball(c) || sport.containsMatchIn(c.name) || sport.containsMatchIn(c.group)

    /** Vrai pour une chaîne américaine ou canadienne qui n'est ni du sport ni du cinéma (à cacher). */
    fun isHidden(c: Channel): Boolean {
        if (StreamUrl.isVod(c.url) || vodGroup.containsMatchIn(c.group)) return false
        val us = Countries.of(c) in setOf("us", "ca") || prefix.containsMatchIn(c.name) || prefix.containsMatchIn(c.group)
        return us && !isSport(c) && !isMovies(c)
    }
}
