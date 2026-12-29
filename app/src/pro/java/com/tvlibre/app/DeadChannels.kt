package com.tvlibre.app

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Chaînes qui ne marchent pas : vérifiées en arrière-plan depuis la connexion de l'utilisateur,
 * masquées (jamais effacées) et remises toutes seules dès qu'elles marchent à nouveau.
 *
 * Un serveur entier qui ne répond pas (coupure, serveur saturé, connexion Internet tombée) ne
 * fait pas disparaître ses chaînes : seules les chaînes mortes alors que leur serveur répond
 * sont masquées.
 */
object DeadChannels {
    /** Résultat d'une vérification : quand, et morte ou non. */
    data class Entry(val at: Long, val dead: Boolean)

    private val map = ConcurrentHashMap<String, Entry>()
    @Volatile private var loadedFrom: File? = null

    /** Chaîne qui marche : revérifiée après 3 jours. Chaîne morte : réessayée après 8 h. */
    const val ALIVE_AGAIN = 3 * 24 * 3_600_000L
    const val DEAD_AGAIN = 8 * 3_600_000L

    /** Au moins tant de chaînes d'un même serveur vérifiées avant de juger le serveur. */
    const val SERVER_SAMPLE = 6
    /** Plus de tant d'échecs sur un serveur : le serveur est en panne, pas ses chaînes. */
    const val SERVER_DOWN_RATE = 0.85

    fun isDead(url: String): Boolean = map[url]?.dead == true
    fun deadCount(): Int = map.values.count { it.dead }
    fun deadUrls(): Set<String> = map.filterValues { it.dead }.keys.toHashSet()

    /** Seules les adresses http(s) sont vérifiées (rtmp://, udp://, fichiers : jamais jugés). */
    fun checkable(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")

    /** À vérifier maintenant ? */
    fun due(url: String, now: Long): Boolean {
        if (!checkable(url)) return false
        val e = map[url] ?: return true
        return now - e.at > if (e.dead) DEAD_AGAIN else ALIVE_AGAIN
    }

    /** Serveur (machine) d'une adresse : les vérifications d'un même serveur se font une par une. */
    fun host(url: String): String = url.substringAfter("://").substringBefore('/').substringAfterLast('@').lowercase()

    /**
     * Ce qu'on retient des résultats d'un serveur. Trop d'échecs d'un coup : le serveur ou la
     * connexion est en panne, on ne note que les chaînes qui ont marché (les autres gardent leur
     * état d'avant). Renvoie le nombre de chaînes dont l'état visible a changé.
     */
    fun record(results: Map<String, Boolean>, now: Long, serverSeen: Int = results.size, serverFailed: Int = results.count { !it.value }): Int {
        val serverDown = serverSeen >= SERVER_SAMPLE && serverFailed >= serverSeen * SERVER_DOWN_RATE
        var changed = 0
        for ((url, works) in results) {
            if (!works && serverDown) continue
            val old = map[url]?.dead == true
            map[url] = Entry(now, !works)
            if (old != !works) changed++
        }
        return changed
    }

    /** Remettre toutes les chaînes (bouton des réglages) : elles seront revérifiées. */
    fun clear() { map.clear() }

    /** Une chaîne qui vient de marcher à l'écran n'est plus jamais masquée tant qu'elle marche. */
    fun works(url: String, now: Long = System.currentTimeMillis()) {
        if (map[url]?.dead != false) map[url] = Entry(now, false)
    }

    private fun file(dir: File) = File(dir, "chaines-mortes.txt")

    @Synchronized fun load(dir: File) {
        val f = file(dir)
        if (loadedFrom == f) return
        loadedFrom = f
        map.clear()
        runCatching {
            if (f.exists()) f.forEachLine { line ->
                val parts = line.split('\t')
                if (parts.size == 3) parts[1].toLongOrNull()?.let { map[parts[2]] = Entry(it, parts[0] == "1") }
            }
        }
    }

    @Synchronized fun save(dir: File) {
        runCatching {
            val tmp = File(dir, "chaines-mortes.txt.tmp")
            tmp.bufferedWriter().use { w -> for ((u, e) in map) { w.write(if (e.dead) "1" else "0"); w.write("\t"); w.write(e.at.toString()); w.write("\t"); w.write(u); w.write("\n") } }
            if (!tmp.renameTo(file(dir))) { file(dir).delete(); tmp.renameTo(file(dir)) }
        }
    }

    /** Pour les tests. */
    internal fun reset() { map.clear(); loadedFrom = null }
}
