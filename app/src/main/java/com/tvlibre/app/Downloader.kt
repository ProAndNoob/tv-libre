package com.tvlibre.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.appcompat.app.AlertDialog

/**
 * Mise à jour par l'appli Downloader (Fire TV, box Android) : l'adresse de la nouvelle version
 * est copiée, puis Downloader s'ouvre ; il suffit de coller l'adresse (ou de la taper) et « Go ».
 * Sans Downloader : l'adresse s'affiche, et on peut l'ouvrir dans le navigateur.
 */
object Downloader {
    const val PACKAGE = "com.esaba.downloader"
    const val TV_LIBRE_URL = "https://github.com/ProAndNoob/tv-libre/releases/download/latest/TVLibre.apk"
    const val PRO_URL = "https://github.com/ProAndNoob/tv-libre/releases/download/lecteur/Lecteur.apk"

    /** Code court de Downloader (aftv.news) pour TV Libre : plus simple à taper à la télécommande. */
    private fun codeLine(url: String) = if (url == TV_LIBRE_URL) "Code Downloader : 5082500\n\n" else ""

    fun open(a: Activity, url: String) {
        runCatching {
            (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("lien", url))
        }
        val pm = a.packageManager
        val launch = runCatching { pm.getLeanbackLaunchIntentForPackage(PACKAGE) ?: pm.getLaunchIntentForPackage(PACKAGE) }.getOrNull()
        if (launch != null) {
            AlertDialog.Builder(a)
                .setTitle("📥 Downloader")
                .setMessage(codeLine(url) + "L'adresse est aussi copiée. Dans Downloader, collez-la (ou tapez-la) puis « Go » :\n\n$url")
                .setPositiveButton("Ouvrir Downloader") { _, _ -> runCatching { a.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return
        }
        AlertDialog.Builder(a)
            .setTitle("📥 Downloader n'est pas installé")
            .setMessage("Installez Downloader depuis la boutique de la box, puis tapez le code ou l'adresse :\n\n" + codeLine(url) + url)
            .setPositiveButton("Ouvrir dans le navigateur") { _, _ ->
                runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            .setNegativeButton(R.string.ok, null)
            .show()
    }
}
