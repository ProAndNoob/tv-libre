package com.tvlibre.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.SvgDecoder
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Chargeur d'images partagé pour les logos des chaînes :
 *  - lit aussi les logos SVG (Wikimedia…), que Coil ne sait pas afficher seul ;
 *  - se présente comme un navigateur, car certains hébergeurs refusent les autres clients.
 */
class TvLibreApp : Application(), ImageLoaderFactory {

    private var resumed: android.app.Activity? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        Guard.install(this)
        // Rappels d'émissions : vérifiés toutes les 30 s tant que l'appli est ouverte.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: android.app.Activity) {
                resumed = a; DownloadNotice.current = a; DownloadNotice.onResumed(a); checkReminders(); AppInstaller.resume(a)
                // Retour dans l'appli (la box la garde ouverte des jours) : on regarde aussi s'il y a du nouveau.
                if (System.currentTimeMillis() - lastCheck > 10 * 60_000L) handler.postDelayed({ checkUpdate() }, 5_000)
            }
            override fun onActivityPaused(a: android.app.Activity) { if (resumed === a) resumed = null; if (DownloadNotice.current === a) DownloadNotice.current = null }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityStarted(a: android.app.Activity) {}
            override fun onActivityStopped(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        handler.post(tick)
        // Mise à jour en ligne : affichée sur l'écran en cours (même pendant une chaîne).
        handler.postDelayed(updateTick, if (BuildConfig.DEBUG) 20_000L else 60_000L)
        // Box à petite mémoire : on ne garde rien d'inutile.
        Thread { runCatching { Cleanup.run(this) } }.start()
    }

    private val tick = object : Runnable {
        override fun run() {
            checkReminders()
            handler.postDelayed(this, 30_000)
        }
    }

    private val updateTick = object : Runnable {
        override fun run() {
            checkUpdate()
            handler.postDelayed(this, 30 * 60_000L)
        }
    }

    private var updateShownAt = 0L
    private var lastCheck = 0L

    /**
     * Nouvelle version en ligne : fenêtre « Mise à jour disponible » par-dessus l'écran regardé
     * (la chaîne continue). OK = installation directe. Reproposée toutes les 3 h si « Plus tard ».
     */
    /** [manual] : demandé dans les réglages (toujours une réponse : à jour, erreur ou mise à jour). */
    fun checkUpdate(manual: Boolean = false) {
        if (!BuildConfig.WITH_PRESETS || resumed == null) return
        if (!manual && System.currentTimeMillis() - updateShownAt < 3_600_000L) return
        lastCheck = System.currentTimeMillis()
        val pro = BuildConfig.APPLICATION_ID == "com.tvlibre.player"
        // Version d'essai (jamais publiée) : serveur de mise à jour de l'essai automatique.
        val test = if (BuildConfig.DEBUG) runCatching { java.io.File(filesDir, "update-base.txt").readText().trim() }.getOrNull() else null
        val base = test?.takeIf { it.startsWith("http") } ?: ("https://github.com/ProAndNoob/tv-libre/releases/download/" + if (pro) "lecteur" else "latest")
        Thread {
            val got = runCatching { Loader.download("$base/version.txt").trim().lines().first().trim().toInt() }
            val latest = got.getOrNull()
            if (latest == null || latest <= BuildConfig.VERSION_CODE) {
                if (manual) handler.post {
                    resumed?.let { a ->
                        val msg = if (latest == null) "Impossible de joindre le serveur des mises à jour : ${got.exceptionOrNull()?.message ?: ""}"
                        else "Vous avez déjà la dernière version (${BuildConfig.VERSION_NAME})."
                        android.widget.Toast.makeText(a, msg, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
                return@Thread
            }
            handler.post {
                val a = resumed ?: return@post
                if (a.isFinishing) return@post
                updateShownAt = System.currentTimeMillis()
                val name = if (pro) "SABEG TV Pro" else "TV Libre"
                runCatching {
                    androidx.appcompat.app.AlertDialog.Builder(a)
                        .setTitle("⬆ Mise à jour de $name")
                        .setMessage("Une nouvelle version est prête (petit fichier). Vos chaînes, serveurs et réglages sont gardés.")
                        .setPositiveButton("Installer maintenant") { _, _ -> AppInstaller.install(a, "$base/" + if (pro) "Lecteur.apk" else "TVLibre.apk", name) }
                        .setNeutralButton("📥 Par Downloader") { _, _ -> Downloader.open(a, if (pro) Downloader.PRO_URL else Downloader.TV_LIBRE_URL) }
                        .setNegativeButton("Plus tard", null)
                        .show()
                }
            }
        }.start()
    }

    private fun checkReminders() {
        val a = resumed ?: return
        val prefs = Prefs(this)
        val all = prefs.reminders
        if (all.isEmpty()) return
        val (due, keep) = Reminders.split(all, System.currentTimeMillis())
        if (keep.size != all.size) prefs.reminders = keep
        val r = due.firstOrNull() ?: return
        // L'émission commence : on propose de la regarder.
        androidx.appcompat.app.AlertDialog.Builder(a)
            .setTitle("🔔 " + r.title)
            .setMessage(getString(R.string.reminder_now, r.channel, EpgText.hm(r.start)))
            .setPositiveButton(R.string.watch_live) { _, _ ->
                val list = Current.channels
                val i = list.indexOfFirst { it.url == r.url }
                a.startActivity(
                    if (i >= 0) PlayerActivity.intent(a, list, i)
                    else PlayerActivity.intent(a, listOf(Channel(r.channel, r.url, tvgId = r.tvgId)), 0),
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    override fun newImageLoader(): ImageLoader {
        val client = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("User-Agent", StreamUrl.USER_AGENT)
                        .build(),
                )
            }
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(client)
            .components { add(SvgDecoder.Factory()) }
            // Logos gardés au plus 30 Mo sur la box.
            .diskCache { coil.disk.DiskCache.Builder().directory(cacheDir.resolve("image_cache")).maxSizeBytes(30L * 1024 * 1024).build() }
            .crossfade(true)
            .build()
    }
}
