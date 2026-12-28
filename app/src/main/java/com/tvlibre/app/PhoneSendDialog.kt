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
        var relay: PhoneRelay? = null
        val deliver: (PhoneSend.Item) -> Unit = { item ->
            a.runOnUiThread {
                if (!a.isFinishing) {
                    val line = runCatching { onItem(item) }.getOrElse { e -> Guard.record(a, "envoi du téléphone", e); "⚠ ${e.message ?: "erreur"}" }
                    log.text = (line + "\n" + log.text).take(2000)
                    relay?.ack(line)
                }
            }
        }
        val dir = File(a.filesDir, "recus")
        // Par Internet : marche même si le téléphone ne peut pas joindre la box sur le Wi-Fi.
        val relayNow = PhoneRelay(dir, PhoneRelay.savedKey(a), deliver).also { it.start() }
        relay = relayNow
        // Même Wi-Fi : sans limite de taille (gros fichiers TS).
        val send = PhoneSend(dir, export, deliver)
        val lan = send.start()
        if (BuildConfig.DEBUG) android.util.Log.i("TVLibreTelephone", "${lan ?: "-"} ${relayNow.url}")
        val side = (minOf(a.resources.displayMetrics.widthPixels, a.resources.displayMetrics.heightPixels) * (if (isTv(a)) 0.50 else 0.42)).toInt()
        fun qrBlock(caption: String, link: String, under: String) = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), 0, dp(8), 0)
            addView(TextView(a).apply { text = caption; textSize = 16f; setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER })
            addView(ImageView(a).apply { setImageBitmap(QrCode.bitmap(link, side)); setBackgroundColor(Color.WHITE); adjustViewBounds = true }, LinearLayout.LayoutParams(side, side))
            addView(TextView(a).apply { text = under; textSize = 12f; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(side, -2))
        }
        val codes = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            // Un seul QR code (par Internet) : il marche aussi sur le même Wi-Fi, sans taille limite.
            addView(qrBlock("📱 Scannez avec le téléphone", relayNow.url,
                "Lien M3U, compte Xtream ou fichiers (même gros). La page affiche « ✅ Box prête » puis « Reçu par la box »."))
        }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(4), dp(16), 0)
            addView(log) // ce qui arrive, en premier (bien visible)
            addView(codes)
            addView(TextView(a).apply {
                textSize = 13f
                text = "Visez le QR code avec l'appareil photo du téléphone, puis touchez le lien. Laissez cette fenêtre ouverte pendant l'envoi : " +
                    "c'est toujours le même QR code, vous pouvez garder la page en favori sur le téléphone." +
                    (if (lan != null) "\nAutre moyen, sur le même Wi-Fi seulement : tapez $lan" else "")
                setPadding(0, dp(6), 0, 0)
            })
        }
        AlertDialog.Builder(a).setTitle(title)
            .setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Fermer", null)
            .setOnDismissListener { send.stop(); relayNow.stop() }
            .show()
            // La box ne se met pas en veille tant que la fenêtre est ouverte (sinon plus rien n'arrive).
            .window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
