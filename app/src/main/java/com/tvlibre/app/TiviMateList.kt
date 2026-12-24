package com.tvlibre.app

import android.content.Context
import java.io.File

/**
 * La liste complète envoyée à TiviMate : mes liens, Mes chaînes, mes playlists créées 📝 et
 * toutes mes playlists / serveurs Xtream. La partie téléchargée est gardée sur la box et
 * rafraîchie toutes les 6 h ; mes ajouts sont relus à chaque demande de TiviMate, donc tout
 * ajout dans TV Libre apparaît dans TiviMate à sa prochaine mise à jour.
 * Rien n'est retiré, sauf les chaînes adultes (interdites partout) et celles que j'ai
 * supprimées moi-même dans TV Libre.
 */
object TiviMateList {
    const val MAX_AGE = 6 * 3_600_000L

    private fun dir(ctx: Context) = File(ctx.filesDir, "tivimate").apply { mkdirs() }
    private fun mineFile(ctx: Context) = File(dir(ctx), "mes-chaines.m3u")
    private fun listsFile(ctx: Context) = File(dir(ctx), "mes-playlists.m3u")
    private fun epgFile(ctx: Context) = File(dir(ctx), "guides.txt")
    private fun doneFile(ctx: Context) = File(dir(ctx), "lists-of.txt")

    /** Âge de la partie téléchargée (ms), ou très grand si jamais faite. */
    fun age(ctx: Context): Long = mineFile(ctx).takeIf { it.exists() }?.let { System.currentTimeMillis() - it.lastModified() } ?: Long.MAX_VALUE

    /** Les playlists ont changé depuis le dernier téléchargement. */
    fun listsChanged(ctx: Context): Boolean =
        doneFile(ctx).takeIf { it.exists() }?.readText() != Prefs(ctx).userPlaylists.joinToString("\n")

    /** Télécharge Mes chaînes et toutes mes playlists (à appeler hors du fil principal). */
    @Synchronized
    fun refresh(ctx: Context) {
        val prefs = Prefs(ctx)
        val msg = ctx.getString(R.string.not_playlist)
        val playlists = prefs.userPlaylists
        // Liste demandée par TiviMate : mes ajouts d'abord, puis Mes chaînes, puis mes playlists.
        if (BuildConfig.WITH_PRESETS) {
            val mine = Loader.collect(Playlists.MINE_ID, playlists, emptyList(), msg)
            // Pas de réseau : on garde l'ancienne copie.
            if (mine.channels.isNotEmpty()) mineFile(ctx).writeText(M3uParser.write(mine.channels)) else mineFile(ctx).setLastModified(System.currentTimeMillis())
        }
        val urls = playlists.filter { it.startsWith("http") }
        if (urls.isNotEmpty()) {
            // Toutes mes playlists en même temps (8 à la fois), chacune au plus 2 min :
            // un serveur lent ou mort ne bloque plus les autres.
            // Petite mémoire (box) : 2 à la fois, sinon une très grosse liste ferme l'appli.
            val pool = java.util.concurrent.Executors.newFixedThreadPool(if (Runtime.getRuntime().maxMemory() < 400_000_000L) 2 else 8)
            try {
                val jobs = urls.map { u -> pool.submit<Loader.Collected> { Loader.collect(u, playlists, emptyList(), msg) } }
                val got = jobs.mapNotNull { runCatching { it.get(120, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull() }
                val channels = got.flatMap { it.channels }.distinctBy { it.url }
                if (channels.isNotEmpty()) {
                    listsFile(ctx).writeText(M3uParser.write(Playlists.sportByFamily(channels)))
                    epgFile(ctx).writeText(got.flatMap { it.headerEpg }.filter { "iptv-org" !in it }.distinct().joinToString("\n"))
                }
            } finally {
                pool.shutdownNow()
            }
        } else listsFile(ctx).delete()
        doneFile(ctx).writeText(playlists.joinToString("\n"))
    }

    private fun read(f: File) = if (f.exists()) M3uParser.parse(f.readText()) else emptyList()

    /** Toutes les chaînes et les guides, tels qu'ils sont maintenant. */
    fun build(ctx: Context): Pair<List<Channel>, List<String>> {
        val prefs = Prefs(ctx)
        val links = prefs.userChannels
        val made = MadePlaylists(ctx.filesDir).let { m ->
            m.names().flatMap { n -> m.read(n).map { c -> if (c.group == "Autres") c.copy(group = n) else c } }
        }
        val hidden = prefs.notShown
        val linkUrls = links.map { it.url }.toHashSet()
        // Liste affichée en dernier dans TV Libre : déjà sur la box, envoyée tout de suite elle aussi.
        val shown = runCatching { M3uParser.parse(prefs.cachedPlaylist.orEmpty()) }.getOrDefault(emptyList())
        val all = Playlists.noAdult(links + read(mineFile(ctx)) + made + read(listsFile(ctx)) + shown)
            .filterNot { it.url !in linkUrls && Playlists.channelKey(it) in hidden }
            .distinctBy { it.url }
        val header = epgFile(ctx).takeIf { it.exists() }?.readLines().orEmpty()
        val epg = (listOf(TiviMate.ONLINE_EPG) + prefs.epgUrls + header + prefs.userPlaylists.mapNotNull { Xtream.fromUrl(it)?.let(Xtream::epgUrl) } +
            EpgGuides.builtIn(all)).map { it.trim() }.filter { it.startsWith("http") }.distinct()
        return all to epg
    }

    fun text(ctx: Context): String = build(ctx).let { (all, epg) -> TiviMate.write(all, epg) }
}
