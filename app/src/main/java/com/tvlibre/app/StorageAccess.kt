package com.tvlibre.app

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Films téléchargés sur la box (file:///storage/…, /sdcard/Download/…) : Android demande
 * l'autorisation de lire les vidéos de l'appareil, sinon le lecteur échoue sans rien dire.
 */
object StorageAccess {
    private fun permission() = if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_VIDEO" else android.Manifest.permission.READ_EXTERNAL_STORAGE

    /** Fichier de l'appareil hors des dossiers de l'appli. */
    fun isDeviceFile(a: Activity, url: String): Boolean {
        val u = url.substringBefore(StreamUrl.ALT).trim()
        val path = when {
            u.startsWith("file://") -> u.removePrefix("file://")
            u.startsWith("/storage/") || u.startsWith("/sdcard/") || u.startsWith("/mnt/") -> u
            else -> return false
        }
        return !path.startsWith(a.filesDir.parent ?: a.filesDir.path) && "/Android/data/${a.packageName}" !in path
    }

    /** true : on peut lire tout de suite ; false : l'autorisation est demandée (relancer après). */
    fun ensure(a: Activity, url: String): Boolean {
        if (Build.VERSION.SDK_INT < 23 || !isDeviceFile(a, url)) return true
        if (ContextCompat.checkSelfPermission(a, permission()) == PackageManager.PERMISSION_GRANTED) return true
        ActivityCompat.requestPermissions(a, arrayOf(permission()), 4210)
        return false
    }
}
