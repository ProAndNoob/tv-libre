package com.tvlibre.app

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Mise à jour (ou installation de M'toussa TV) depuis l'appli, sans Downloader :
 *  1. autorisation « installer des applis inconnues » (une seule fois) ;
 *  2. téléchargement avec le pourcentage ;
 *  3. installation par le service d'installation d'Android (PackageInstaller), qui marche
 *     sur Fire TV et les box où l'ancienne méthode (ouvrir le fichier .apk) ne faisait rien ;
 *  4. si Android refuse : ancienne méthode, puis message clair (Downloader + code).
 * Le fichier téléchargé est effacé dès que l'installation est faite (place sur la box).
 */
object AppInstaller {
    /** Installation en attente de l'autorisation : reprise au retour dans l'appli. */
    @Volatile private var pending: Pair<String, String>? = null

    /** [apkUrl] à télécharger et installer ; [name] : nom de l'appli dans les messages. */
    fun install(a: Activity, apkUrl: String, name: String) {
        if (Build.VERSION.SDK_INT >= 26 && !a.packageManager.canRequestPackageInstalls()) {
            pending = apkUrl to name
            askPermission(a)
            return
        }
        pending = null
        // Fenêtre avec une barre de niveau qui se remplit (et le pourcentage), jamais un cercle qui tourne.
        val d = a.resources.displayMetrics.density
        val label = android.widget.TextView(a).apply { text = a.getString(R.string.update_progress, 0); textSize = 16f }
        val bar = DownloadNotice.levelBar(a, (12 * d).toInt())
        val box = android.widget.LinearLayout(a).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt(), (8 * d).toInt())
            addView(label)
            addView(bar, android.widget.LinearLayout.LayoutParams(-1, (12 * d).toInt()).apply { topMargin = (12 * d).toInt() })
        }
        val dialog = AlertDialog.Builder(a)
            .setTitle("⬆ $name")
            .setView(box)
            .setCancelable(false)
            .show()
        Thread {
            DownloadNotice.progress(a, name, 0)
            val file = runCatching { download(a, apkUrl) { pct -> DownloadNotice.progress(a, name, pct); a.runOnUiThread { label.text = a.getString(R.string.update_progress, pct); bar.progress = pct } } }
            file.onSuccess { DownloadNotice.done(a, name, "Téléchargé. Installation…") }.onFailure { DownloadNotice.done(a, name, "Téléchargement échoué", ok = false) }
            a.runOnUiThread {
                runCatching { dialog.dismiss() }
                val f = file.getOrNull()
                if (f == null) {
                    explain(a, a.getString(R.string.install_download_failed, file.exceptionOrNull()?.message ?: ""))
                } else {
                    Thread {
                        val ok = runCatching { session(a, f) }.isSuccess
                        if (!ok) a.runOnUiThread { viewIntent(a, f) }
                    }.start()
                }
            }
        }.start()
    }

    /** À appeler dans onResume : reprend l'installation si l'autorisation vient d'être donnée. */
    fun resume(a: Activity) {
        val p = pending ?: return
        if (Build.VERSION.SDK_INT < 26 || a.packageManager.canRequestPackageInstalls()) install(a, p.first, p.second)
    }

    private fun askPermission(a: Activity) {
        Toast.makeText(a, R.string.update_allow, Toast.LENGTH_LONG).show()
        val tries = listOf(
            Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")),
            Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
            Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS),
        )
        for (i in tries) {
            try { a.startActivity(i); return } catch (_: Exception) {}
        }
        explain(a, a.getString(R.string.install_allow_manual))
    }

    fun download(ctx: Context, apkUrl: String, progress: (Int) -> Unit): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, apkUrl.substringAfterLast('/'))
        val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", StreamUrl.USER_AGENT)
        }
        try {
            if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(65536)
                    var done = 0L
                    var shown = -1
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        o.write(buf, 0, n); done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else -1
                        if (pct != shown && pct >= 0) { shown = pct; progress(pct) }
                    }
                }
            }
            if (total > 0 && out.length() != total) throw Exception("fichier incomplet")
        } finally {
            conn.disconnect()
        }
        if (out.length() < 1_000_000) throw Exception("fichier trop petit")
        return out
    }

    /** Installation par PackageInstaller : Android affiche sa fenêtre « Installer ». */
    private fun session(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setSize(apk.length())
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            apk.inputStream().use { input ->
                s.openWrite("app.apk", 0, apk.length()).use { out ->
                    input.copyTo(out, 65536)
                    s.fsync(out)
                }
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val back = PendingIntent.getBroadcast(
                ctx, id, Intent(ctx, InstallResult::class.java).putExtra("apk", apk.absolutePath), flags
            )
            s.commit(back.intentSender)
        }
    }

    /** Ancienne méthode : ouvrir le fichier .apk avec l'installateur. */
    fun viewIntent(ctx: Context, apk: File) {
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
            val i = Intent(if (Build.VERSION.SDK_INT >= 24) Intent.ACTION_INSTALL_PACKAGE else Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (e: Exception) {
            if (ctx is Activity) explain(ctx, ctx.getString(R.string.update_no_browser))
            else Toast.makeText(ctx, R.string.update_no_browser, Toast.LENGTH_LONG).show()
        }
    }

    fun explain(a: Activity, text: String) {
        if (a.isFinishing) return
        AlertDialog.Builder(a).setTitle("⬆").setMessage(text).setPositiveButton(R.string.ok, null).show()
    }
}

/** Réponse d'Android à l'installation. */
class InstallResult : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val apk = intent.getStringExtra("apk")?.let { File(it) }
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                try {
                    ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    apk?.let { AppInstaller.viewIntent(ctx, it) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> apk?.delete()
            PackageInstaller.STATUS_FAILURE_ABORTED -> {} // « Annuler » appuyé
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                Toast.makeText(ctx, ctx.getString(R.string.install_failed, msg), Toast.LENGTH_LONG).show()
                // Dernière chance : l'installateur classique.
                apk?.takeIf { it.exists() }?.let { AppInstaller.viewIntent(ctx, it) }
            }
        }
    }
}
