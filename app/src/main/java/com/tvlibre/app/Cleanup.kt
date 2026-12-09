package com.tvlibre.app

import android.content.Context
import java.io.File

/**
 * Ménage au démarrage, pour les box à petite mémoire :
 *  - APK de mise à jour déjà installés (Android remplace l'ancienne version, rien d'autre à effacer) ;
 *  - anciens moteurs VLC ;
 *  - guides TV (EPG) en cache de plus de 3 jours.
 * Chaînes, playlists, favoris et enregistrements ne sont jamais touchés.
 */
object Cleanup {
    private const val MINUTE = 60_000L

    fun run(ctx: Context, now: Long = System.currentTimeMillis()) {
        // Plus de 10 min : l'installation est faite (ou abandonnée).
        oldFiles(File(ctx.cacheDir, "updates"), now - 10 * MINUTE).forEach { it.delete() }
        ctx.filesDir.listFiles()?.filter { it.isDirectory && it.name.startsWith("vlc-") && it.name != "vlc-${VlcLib.VERSION}" }
            ?.forEach { it.deleteRecursively() }
        oldFiles(File(ctx.cacheDir, "epg"), now - 3 * 24 * 60 * MINUTE).forEach { it.delete() }
    }

    fun oldFiles(dir: File, before: Long): List<File> =
        dir.listFiles()?.filter { it.isFile && it.lastModified() < before }.orEmpty()
}
