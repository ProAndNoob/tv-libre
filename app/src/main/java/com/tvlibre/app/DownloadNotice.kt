package com.tvlibre.app

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Signe de téléchargement, comme sur la télé et Internet : ⬇ + barre + pourcentage, en haut
 * à droite de l'écran regardé (box sans volet de notifications) et dans les notifications
 * d'Android. À la fin : ✅ quelques secondes, puis il disparaît.
 * Pour : mise à jour, chargement d'une liste ou d'un serveur Xtream, envoi vers TiviMate /
 * M'toussa TV.
 */
object DownloadNotice {
    private const val CHANNEL = "telechargements"
    private const val TAG = "tvlibre-telechargement"
    private val main = Handler(Looper.getMainLooper())

    /** Activité affichée (donnée par TvLibreApp). */
    @Volatile var current: Activity? = null

    private data class State(val title: String, val pct: Int, val done: Boolean, val text: String)
    private var state: State? = null
    private var notifId = 4100

    /** Début ou avancement ([pct] de 0 à 100, -1 = sans pourcentage connu). */
    fun progress(ctx: Context, title: String, pct: Int = -1) = post(ctx.applicationContext, State(title, pct, false, if (pct >= 0) "$pct %" else "…"))

    /** Fin : ✅ [text] (ou ❌ si [ok] est faux). */
    fun done(ctx: Context, title: String, text: String, ok: Boolean = true) =
        post(ctx.applicationContext, State(title, 100, true, (if (ok) "✅ " else "❌ ") + text))

    private var asked = false

    private fun post(app: Context, s: State) {
        main.post {
            // Android 13+ : autorisation des notifications demandée une seule fois.
            if (!asked && Build.VERSION.SDK_INT >= 33) {
                asked = true
                val a = current
                val sp = app.getSharedPreferences("tvlibre", Context.MODE_PRIVATE)
                if (a != null && !sp.getBoolean("notifAsked", false)) {
                    sp.edit().putBoolean("notifAsked", true).apply()
                    runCatching { androidx.core.app.ActivityCompat.requestPermissions(a, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4101) }
                }
            }
            state = s
            current?.let { show(it) }
            notify(app, s)
            if (s.done) main.postDelayed({ if (state === s) { state = null; current?.let { hide(it) } } }, 6000)
        }
    }

    /** À chaque écran ouvert : le signe suit. */
    fun onResumed(a: Activity) { main.post { if (state != null) show(a) else hide(a) } }

    private fun dp(a: Activity, v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), a.resources.displayMetrics).toInt()

    private fun show(a: Activity) {
        val s = state ?: return
        if (a.isFinishing) return
        val content = a.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout ?: return
        var box = content.findViewWithTag<LinearLayout>(TAG)
        if (box == null) {
            box = LinearLayout(a).apply {
                tag = TAG
                orientation = LinearLayout.VERTICAL
                setPadding(dp(a, 14), dp(a, 8), dp(a, 14), dp(a, 10))
                background = GradientDrawable().apply { cornerRadius = dp(a, 10).toFloat(); setColor(0xE0202830.toInt()) }
                elevation = dp(a, 12).toFloat()
                isFocusable = false
                addView(TextView(a).apply { setTextColor(Color.WHITE); textSize = 15f; maxLines = 2 })
                addView(ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }, LinearLayout.LayoutParams(dp(a, 220), dp(a, 8)).apply { topMargin = dp(a, 6) })
            }
            content.addView(box, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(a, 24), dp(a, 40), 0) })
        }
        box.bringToFront()
        (box.getChildAt(0) as TextView).text = (if (s.done) "" else "⬇ ") + s.title + "\n" + s.text
        (box.getChildAt(1) as ProgressBar).apply {
            isIndeterminate = !s.done && s.pct < 0
            progress = if (s.done) 100 else s.pct.coerceAtLeast(0)
        }
        box.visibility = View.VISIBLE
    }

    private fun hide(a: Activity) {
        a.findViewById<ViewGroup>(android.R.id.content)?.findViewWithTag<View>(TAG)?.let { (it.parent as? ViewGroup)?.removeView(it) }
    }

    private fun notify(app: Context, s: State) {
        runCatching {
            val nm = NotificationManagerCompat.from(app)
            if (!nm.areNotificationsEnabled()) return
            if (Build.VERSION.SDK_INT >= 26) {
                (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                    .createNotificationChannel(NotificationChannel(CHANNEL, "Téléchargements", NotificationManager.IMPORTANCE_LOW))
            }
            val n = NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(if (s.done) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_sys_download)
                .setContentTitle(s.title)
                .setContentText(s.text)
                .setOnlyAlertOnce(true)
                .setOngoing(!s.done)
                .setAutoCancel(s.done)
                .setProgress(if (s.done) 0 else 100, s.pct.coerceAtLeast(0), !s.done && s.pct < 0)
                .build()
            nm.notify(notifId, n)
        }
    }
}
