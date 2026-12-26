package com.tvlibre.app

import java.security.MessageDigest

/**
 * Mondiva IPTV Pro : téléphone et box gérés ensemble (favoris, chaînes masquées ou effacées,
 * groupes masqués et leur ordre, listes effacées), par ntfy.sh comme la synchro de TV Libre.
 *
 * Aucun serveur, aucun lien de playlist ne passe : seulement des noms de chaînes et de groupes,
 * et l'empreinte (SHA-256) des listes effacées. On ne peut donc rien ajouter par ce chemin.
 * Le dernier appareil modifié gagne (heure du changement).
 */
object ChannelSync {
    private const val MARK = "#MONDIVA-GESTION 1"

    data class State(
        val stamp: Long,
        val device: String,
        val favorites: Set<String>,
        val favOrder: List<String>,
        val hidden: Set<String>,
        val deleted: Set<String>,
        val hiddenGroups: Set<String>,
        val groupOrder: List<String>,
        /** Empreintes des listes effacées. */
        val removed: Set<String>,
        /** Dossier de chaque favori (adresse → fr, ar, sport, cinema). */
        val favFolders: Map<String, String> = emptyMap(),
        /** Listes de favoris écrites par l'utilisateur : clé → nom. */
        val favNames: Map<String, String> = emptyMap(),
    )

    fun hash(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.trim().toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    private fun clean(s: String) = s.replace('\n', ' ').replace('\t', ' ')

    fun encode(s: State): String = buildString {
        appendLine(MARK)
        appendLine("stamp\t${s.stamp}")
        appendLine("device\t${clean(s.device)}")
        s.favorites.forEach { appendLine("fav\t${clean(it)}") }
        s.favOrder.forEach { appendLine("favorder\t${clean(it)}") }
        s.hidden.forEach { appendLine("hide\t${clean(it)}") }
        s.deleted.forEach { appendLine("del\t${clean(it)}") }
        s.hiddenGroups.forEach { appendLine("hidegroup\t${clean(it)}") }
        s.groupOrder.forEach { appendLine("grouporder\t${clean(it)}") }
        s.removed.forEach { appendLine("removed\t${clean(it)}") }
        s.favFolders.forEach { (url, k) -> appendLine("favdir\t${clean(k)}\t${clean(url)}") }
        s.favNames.forEach { (k, n) -> appendLine("favname\t${clean(k)}\t${clean(n)}") }
    }

    fun decode(text: String): State? {
        val lines = text.lines()
        if (lines.firstOrNull()?.trim() != MARK) return null
        val m = HashMap<String, MutableList<String>>()
        for (l in lines.drop(1)) {
            val i = l.indexOf('\t')
            if (i <= 0) continue
            m.getOrPut(l.substring(0, i)) { mutableListOf() } += l.substring(i + 1)
        }
        fun all(k: String) = m[k].orEmpty()
        val stamp = all("stamp").firstOrNull()?.toLongOrNull() ?: return null
        return State(
            stamp, all("device").firstOrNull().orEmpty(),
            all("fav").toSet(), all("favorder"), all("hide").toSet(), all("del").toSet(),
            all("hidegroup").toSet(), all("grouporder"),
            all("removed").filter { Regex("^[0-9a-f]{32}$").matches(it) }.toSet(),
            FavFolders.decode(all("favdir").joinToString("\n")),
            FavFolders.decodeNames(all("favname").joinToString("\n")),
        )
    }

    /** Contenu seul (sans heure ni appareil) : sert à voir si quelque chose a changé ici. */
    fun digest(s: State): String = hash(encode(s.copy(stamp = 0, device = "")))

    fun publish(topic: String, s: State) = Sync.toParts(encode(s)).forEach { Sync.post(topic, it) }

    /** Dernier état déposé par l'un des appareils (null : rien encore). */
    fun latest(topic: String): State? =
        Sync.fromParts(Sync.poll(topic, "all")).mapNotNull(::decode).maxByOrNull { it.stamp }
}
