package com.tvlibre.app

import android.content.Context
import android.os.Build
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Moteur VLC (secours) téléchargé à part, une seule fois : il pèse ~20 Mo, à lui seul les
 * deux tiers de l'ancien APK. Sans lui l'APK fait quelques Mo, et chaque mise à jour aussi.
 * Il est gardé dans l'appli : les mises à jour suivantes ne le retéléchargent pas.
 */
object VlcLib {
    const val VERSION = "3.6.5"
    private const val ABI = "armeabi-v7a"
    const val URL_ZIP = "https://github.com/ProAndNoob/tv-libre/releases/download/vlc/libvlc-$VERSION-$ABI.zip"
    private val FILES = listOf("libvlc.so", "libvlcjni.so")

    @Volatile private var loaded = false

    /** VLC ne tourne que sur les processeurs ARM (presque toutes les box, Fire TV, téléphones). */
    fun supported(): Boolean = Build.SUPPORTED_ABIS.contains(ABI)

    private fun dir(ctx: Context) = File(ctx.filesDir, "vlc-$VERSION")

    fun ready(ctx: Context): Boolean = loaded || File(dir(ctx), "ok").exists()

    /** Télécharge le moteur (progress en %, -1 si inconnu). Vrai si tout est en place. */
    fun download(ctx: Context, progress: (Int) -> Unit): Boolean {
        if (ready(ctx)) return true
        val d = dir(ctx)
        return runCatching {
            d.deleteRecursively(); d.mkdirs()
            val conn = (URL(URL_ZIP).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", StreamUrl.USER_AGENT)
            }
            val zip = File(d, "vlc.zip")
            try {
                if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    zip.outputStream().use { o ->
                        val buf = ByteArray(65536)
                        var done = 0L
                        var shown = -2
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            o.write(buf, 0, n); done += n
                            val pct = if (total > 0) (done * 100 / total).toInt() else -1
                            if (pct != shown) { shown = pct; progress(pct) }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            unzip(zip, d)
            zip.delete()
            if (FILES.any { File(d, it).length() < 10_000 }) throw Exception("incomplet")
            File(d, "ok").writeText(VERSION)
            true
        }.getOrElse { d.deleteRecursively(); false }
    }

    /** Ne garde que les fichiers attendus, à plat dans [d]. */
    fun unzip(zip: File, d: File) {
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val name = e.name.substringAfterLast('/')
                if (!e.isDirectory && name in FILES) File(d, name).outputStream().use { z.copyTo(it) }
            }
        }
    }

    /**
     * Charge le moteur avant tout appel à LibVLC (sinon LibVLC ferme l'appli faute de
     * bibliothèque). Faux si absent ou abîmé : on le supprime pour le retélécharger.
     */
    @Synchronized
    fun load(ctx: Context): Boolean {
        if (loaded) return true
        if (!supported() || !ready(ctx)) return false
        val d = dir(ctx)
        return try {
            System.loadLibrary("c++_shared")
            System.load(File(d, "libvlc.so").absolutePath)
            System.load(File(d, "libvlcjni.so").absolutePath)
            // Déjà chargé : LibVLC ne doit pas le chercher dans l'APK.
            org.videolan.libvlc.LibVLC::class.java.getDeclaredField("sLoaded").apply { isAccessible = true }.setBoolean(null, true)
            loaded = true
            true
        } catch (e: Throwable) {
            File(d, "ok").delete()
            false
        }
    }
}
