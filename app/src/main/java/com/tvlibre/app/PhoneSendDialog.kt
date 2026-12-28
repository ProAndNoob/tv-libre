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
        // Un seul QR code, grand, noir sur blanc : il marche par Internet et aussi sur le même Wi-Fi,
        // sans taille limite (deux codes côte à côte gênaient le téléphone, qui ne savait lequel lire).
        val dm = a.resources.displayMetrics
        val tv = isTv(a)
        val side = (minOf(dm.widthPixels, dm.heightPixels) * (if (tv) 0.62 else 0.80)).toInt()
        val qr = ImageView(a).apply {
            setImageBitmap(QrCode.bitmap(relayNow.url, side))
            setBackgroundColor(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER // taille exacte : pas de flou
        }
        val texts = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(if (tv) dp(20) else 0, dp(4), 0, 0)
            addView(log) // ce qui arrive, en premier (bien visible)
            addView(TextView(a).apply {
                text = "📱 Visez ce QR code avec l'appareil photo du téléphone, puis touchez le lien."
                textSize = if (tv) 20f else 17f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            addView(TextView(a).apply {
                textSize = 15f
                text = "Sur la page du téléphone : « ✅ Box prête », puis lien M3U, compte Xtream ou fichiers (même gros), et « Reçu par la box ».\n\n" +
                    "Laissez cette fenêtre ouverte pendant l'envoi. C'est toujours le même QR code : vous pouvez garder la page en favori sur le téléphone."
                setPadding(0, dp(8), 0, dp(8))
            })
            if (lan != null) addView(TextView(a).apply {
                textSize = 12f
                text = "Autre moyen, même Wi-Fi seulement : tapez $lan"
                setPadding(0, dp(8), 0, 0)
            })
        }
        val box = LinearLayout(a).apply {
            orientation = if (tv) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = if (tv) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(4), dp(16), 0)
            addView(qr, LinearLayout.LayoutParams(side, side))
            addView(texts, if (tv) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(a).setTitle(title)
            .setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Fermer", null)
            .setOnDismissListener { send.stop(); relayNow.stop() }
            .show()
            .window?.let { w ->
                // La box ne se met pas en veille tant que la fenêtre est ouverte (sinon plus rien n'arrive).
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                // Fenêtre large sur la télé : le QR code et le texte côte à côte.
                if (tv) w.setLayout((dm.widthPixels * 0.92).toInt(), android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
            }
    }
}
