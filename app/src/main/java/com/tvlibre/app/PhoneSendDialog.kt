package com.tvlibre.app

import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import java.io.File

/**
 * Fenêtre « Envoyer depuis mon téléphone » : QR code à scanner, adresse à taper si besoin, et
 * la liste de ce qui arrive. Le petit serveur s'arrête quand la fenêtre se ferme.
 */
object PhoneSendDialog {
    fun show(a: Activity, title: String, export: (() -> String)?, onItem: (PhoneSend.Item) -> String) {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val log = TextView(a).apply { textSize = 15f; setTextColor(Color.rgb(126, 224, 126)) }
        val send = PhoneSend(File(a.filesDir, "recus"), export) { item ->
            a.runOnUiThread {
                if (a.isFinishing) return@runOnUiThread
                val line = runCatching { onItem(item) }.getOrElse { e -> Guard.record(a, "envoi du téléphone", e); "⚠ ${e.message ?: "erreur"}" }
                log.text = (line + "\n" + log.text).take(2000)
            }
        }
        val url = send.start()
        if (url == null) {
            AlertDialog.Builder(a).setTitle(title)
                .setMessage("La box n'est reliée à aucun Wi-Fi ni câble réseau. Branchez-la au même Wi-Fi que le téléphone, puis réessayez.")
                .setPositiveButton(R.string.ok, null).show()
            return
        }
        if (BuildConfig.DEBUG) android.util.Log.i("TVLibreTelephone", url)
        val side = (minOf(a.resources.displayMetrics.widthPixels, a.resources.displayMetrics.heightPixels) * 0.55).toInt()
        val qr = ImageView(a).apply {
            setImageBitmap(QrCode.bitmap(url, side))
            setBackgroundColor(Color.WHITE)
            adjustViewBounds = true
        }
        val help = TextView(a).apply {
            textSize = 15f
            text = "1. Téléphone sur le même Wi-Fi que la box.\n" +
                "2. Ouvrez l'appareil photo et visez ce QR code, puis touchez le lien.\n" +
                "3. Sur la page : collez un lien M3U, un compte Xtream, ou choisissez des fichiers M3U / TS (plusieurs, même gros).\n\n" +
                "Sans QR code, tapez dans le navigateur du téléphone :\n$url\n\n" +
                "Laissez cette fenêtre ouverte pendant l'envoi."
        }
        val right = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, 0, 0)
            addView(log) // ce qui arrive, en premier (bien visible)
            addView(help)
        }
        val wide = a.resources.displayMetrics.widthPixels > a.resources.displayMetrics.heightPixels
        val box = LinearLayout(a).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(qr, LinearLayout.LayoutParams(side, side))
            addView(right, LinearLayout.LayoutParams(if (wide) 0 else -1, -2, 1f))
        }
        AlertDialog.Builder(a).setTitle(title)
            .setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Fermer", null)
            .setOnDismissListener { send.stop() }
            .show()
    }
}
