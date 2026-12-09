package com.tvlibre.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlin.concurrent.thread

/**
 * Service discret qui garde la liste TiviMate disponible sur la box, même TV Libre fermée,
 * et la tient à jour toute seule (démarré à l'allumage de la box).
 */
class TiviMateService : Service() {
    @Volatile private var running = true
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private val wake = Object()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        val ctx = applicationContext
        runCatching { TiviMate.serve { TiviMateList.text(ctx) } }
        // Nouvelle playlist ajoutée dans TV Libre : téléchargée tout de suite.
        listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "userPlaylists") synchronized(wake) { wake.notifyAll() }
        }.also { getSharedPreferences("tvlibre", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(it) }
        thread(isDaemon = true, name = "tivimate-refresh") {
            while (running) {
                if (TiviMateList.age(ctx) > TiviMateList.MAX_AGE || TiviMateList.listsChanged(ctx)) runCatching { TiviMateList.refresh(ctx) }
                synchronized(wake) { runCatching { wake.wait(30 * 60_000L) } }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        running = false
        listener?.let { getSharedPreferences("tvlibre", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(it) }
        synchronized(wake) { wake.notifyAll() }
        super.onDestroy()
    }

    private fun startAsForeground() {
        val id = "tivimate"
        if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
                NotificationChannel(id, getString(R.string.tm_channel), NotificationManager.IMPORTANCE_MIN),
            )
        }
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, id) else Notification.Builder(this)
        val n = b.setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.tm_channel))
            .setContentText(getString(R.string.tm_running))
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(7, n)
    }

    companion object {
        fun start(ctx: Context) {
            runCatching {
                val i = Intent(ctx, TiviMateService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            }
        }
    }
}

/** À l'allumage de la box : la liste TiviMate redevient disponible toute seule. */
class TiviMateBoot : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (Prefs(ctx).tivimateAuto) TiviMateService.start(ctx)
    }
}
