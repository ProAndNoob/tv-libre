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
 * Signe de téléchargement : barre de niveau qui se remplit + pourcentage, en haut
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

    /**
     * Barre de niveau (comme une jauge) : toujours pleine à hauteur du pourcentage, jamais
     * l'animation qui « ondule » sans fin. Pourcentage inconnu : la barre avance doucement.
     */
    fun levelBar(ctx: Context, heightPx: Int): ProgressBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        isIndeterminate = false
        val r = heightPx / 2f
        val track = GradientDrawable().apply { cornerRadius = r; setColor(0x33FFFFFF) }
        val fill = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF19C2A0.toInt(), 0xFF5BE38C.toInt())).apply { cornerRadius = r }
        progressDrawable = android.graphics.drawable.LayerDrawable(arrayOf(track, android.graphics.drawable.ClipDrawable(fill, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL))).apply {
            setId(0, android.R.id.background); setId(1, android.R.id.progress)
        }
    }

    /** Avancement affiché quand le serveur ne donne pas la taille : la barre monte sans jamais finir seule. */
    private var guess = 0
    private var guessTitle = ""

    private fun show(a: Activity) {
        val s = state ?: return
        if (a.isFinishing) return
        val content = a.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout ?: return
        var box = content.findViewWithTag<LinearLayout>(TAG)
        if (box == null) {
            box = LinearLayout(a).apply {
                tag = TAG
                orientation = LinearLayout.VERTICAL
                setPadding(dp(a, 16), dp(a, 10), dp(a, 16), dp(a, 12))
                background = GradientDrawable().apply { cornerRadius = dp(a, 12).toFloat(); setColor(0xE6161C25.toInt()); setStroke(dp(a, 1), 0x3319C2A0) }
                elevation = dp(a, 12).toFloat()
                isFocusable = false
                addView(TextView(a).apply { setTextColor(Color.WHITE); textSize = 15f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = dp(a, 300) })
                val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(levelBar(a, dp(a, 10)), LinearLayout.LayoutParams(dp(a, 220), dp(a, 10)))
                row.addView(TextView(a).apply { setTextColor(0xFF5BE38C.toInt()); textSize = 15f; setTypeface(typeface, android.graphics.Typeface.BOLD); minWidth = dp(a, 56); gravity = Gravity.END })
                addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(a, 8) })
                addView(TextView(a).apply { setTextColor(0xFFB0B8C4.toInt()); textSize = 12f; maxLines = 1; visibility = View.GONE })
            }
            content.addView(box, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(a, 24), dp(a, 40), 0) })
            Anim.fadeIn(box, 200)
        }
        box.bringToFront()
        if (s.title != guessTitle) { guessTitle = s.title; guess = 0 }
        // Taille inconnue : la barre avance un peu à chaque nouvelle (jamais au-delà de 90 %).
        val pct = when {
            s.done -> 100
            s.pct >= 0 -> s.pct
            else -> { guess = (guess + (90 - guess) / 6).coerceAtMost(90); guess }
        }
        (box.getChildAt(0) as TextView).text = s.title
        val row = box.getChildAt(1) as LinearLayout
        (row.getChildAt(0) as ProgressBar).apply { isIndeterminate = false; progress = pct }
        (row.getChildAt(1) as TextView).text = if (s.done) (if (s.text.startsWith("❌")) "❌" else "✅") else "$pct %"
        (box.getChildAt(2) as TextView).apply {
            val t = if (s.done) s.text.removePrefix("✅ ").removePrefix("❌ ") else s.text.takeIf { it != "…" && !it.endsWith(" %") }.orEmpty()
            text = t
            visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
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
                .setProgress(if (s.done) 0 else 100, s.pct.coerceAtLeast(0), false)
                .build()
            nm.notify(notifId, n)
        }
    }
}
