package com.tvlibre.app

import android.content.Context

/**
 * Serveurs peu utilisés : l'appli note quand une chaîne de chaque serveur est regardée et
 * propose (jamais tout seul) d'effacer ceux qu'on ne regarde pas ou presque.
 *
 * Un serveur ajouté depuis moins de 3 semaines n'est jamais proposé : il n'a pas encore eu le
 * temps de servir. Un serveur gardé (« Garder ») n'est plus proposé pendant 2 mois.
 */
class ServerUsage(ctx: Context) {
    private val sp = ctx.getSharedPreferences("sabeg_usage", Context.MODE_PRIVATE)

    companion object {
        const val DAY = 24 * 3_600_000L
        /** Serveur trop récent pour être jugé. */
        const val GRACE = 21 * DAY
        /** Période regardée pour compter les visionnages. */
        const val WINDOW = 30 * DAY
        /** Tant de visionnages ou moins sur la période : très peu utilisé. */
        const val LOW = 2
        /** « Garder » : plus proposé pendant 2 mois. */
        const val KEEP = 60 * DAY
        /** « Plus tard » ou fenêtre fermée : redemandé au plus une fois par semaine. */
        const val ASK_EVERY = 7 * DAY
        private const val MAX_STAMPS = 20

        /** Listes jamais proposées : la liste intégrée et « Mes liens ». */
        fun tracked(id: String) = id != "integrees" && id != ProStore.LINKS_ID

        /** Visionnages dans la période. */
        fun recent(stamps: List<Long>, now: Long) = stamps.count { now - it in 0..WINDOW }

        /** Peu utilisé : connu depuis assez longtemps, pas gardé, et presque jamais regardé. */
        fun isLow(first: Long, stamps: List<Long>, keptUntil: Long, now: Long): Boolean =
            first > 0 && now - first >= GRACE && keptUntil <= now && recent(stamps, now) <= LOW

        fun decode(s: String): List<Long> = s.split(',').mapNotNull { it.toLongOrNull() }
        fun encode(l: List<Long>): String = l.takeLast(MAX_STAMPS).joinToString(",")
    }

    fun first(id: String) = sp.getLong("first:$id", 0)
    fun stamps(id: String) = decode(sp.getString("plays:$id", "").orEmpty())
    fun keptUntil(id: String) = sp.getLong("kept:$id", 0)

    /** Chaque serveur connu reçoit sa date de départ (les anciens : le jour de cette mise à jour). */
    fun seen(ids: Collection<String>, now: Long = System.currentTimeMillis()) {
        val e = sp.edit()
        ids.filter { tracked(it) && first(it) == 0L }.forEach { e.putLong("first:$it", now) }
        e.apply()
    }

    fun played(id: String, now: Long = System.currentTimeMillis()) {
        if (!tracked(id)) return
        val l = stamps(id)
        // Zapping rapide sur le même serveur : compté une fois toutes les 10 minutes.
        if (l.isNotEmpty() && now - l.last() in 0 until 10 * 60_000L) return
        sp.edit().putString("plays:$id", encode(l + now)).apply()
    }

    fun keep(ids: Collection<String>, now: Long = System.currentTimeMillis()) {
        val e = sp.edit(); ids.forEach { e.putLong("kept:$it", now + KEEP) }; e.apply()
    }

    fun forget(id: String) { sp.edit().remove("first:$id").remove("plays:$id").remove("kept:$id").apply() }

    fun low(ids: Collection<String>, now: Long = System.currentTimeMillis()): List<String> =
        ids.filter { tracked(it) && isLow(first(it), stamps(it), keptUntil(it), now) }

    var askedAt: Long
        get() = sp.getLong("askedAt", 0)
        set(v) = sp.edit().putLong("askedAt", v).apply()

    fun mayAsk(now: Long = System.currentTimeMillis()) = now - askedAt >= ASK_EVERY

    /** Texte court pour l'utilisateur : « jamais regardé » / « regardé 2 fois en 30 jours ». */
    fun label(id: String, now: Long = System.currentTimeMillis()): String {
        val st = stamps(id)
        val n = recent(st, now)
        return when {
            st.isEmpty() -> "jamais regardé"
            n == 0 -> "pas regardé depuis ${(now - st.last()) / DAY} jours"
            n == 1 -> "regardé 1 fois en 30 jours"
            else -> "regardé $n fois en 30 jours"
        }
    }
}
