package com.tvlibre.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Notification sur le téléphone (ou la box) quelques minutes avant chaque match ou grand
 * événement beIN, même appli fermée. Une seule alarme : celle du prochain événement.
 */
object EventAlarms {
    data class Item(val title: String, val channel: String, val url: String, val start: Long)

    private const val CHANNEL = "matchs"
    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')

    fun encode(list: List<Item>): String = list.joinToString("\n") {
        listOf(clean(it.title), clean(it.channel), clean(it.url), it.start.toString()).joinToString("\t")
    }

    fun decode(text: String): List<Item> = text.lineSequence().mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 4) null else f[3].toLongOrNull()?.let { Item(f[0], f[1], f[2], it) }
    }.toList()

    /** Nouvelle liste d'événements (après chaque mise à jour du guide) : 3 jours, 60 au plus. */
    fun plan(ctx: Context, events: List<BigEvents.Event>) {
        val store = ProStore(ctx)
        val now = System.currentTimeMillis()
        store.eventAlarms = if (!store.eventAlerts) emptyList()
        else events.filter { it.prog.start > now }.take(60).map { Item(it.title, it.channel.name, it.channel.url, it.prog.start) }
        arm(ctx)
    }

    /** Programme le réveil du prochain événement (aussi après un redémarrage). */
    fun arm(ctx: Context) {
        val store = ProStore(ctx)
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = alarm(ctx)
        am.cancel(pi)
        val now = System.currentTimeMillis()
        val lead = store.eventLead * 60_000L
        val next = store.eventAlarms.filter { it.start > now }.minOfOrNull { it.start } ?: return
        val at = maxOf(now + 5_000, next - lead)
        try {
            when {
                Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms() -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                Build.VERSION.SDK_INT >= 23 -> am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                else -> am.setExact(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (e: SecurityException) {
            am.set(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun alarm(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 4242, Intent(ctx, EventAlarm::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0),
    )

    /** Notifie les événements qui commencent bientôt, puis programme le suivant. */
    fun fire(ctx: Context) {
        val store = ProStore(ctx)
        val now = System.currentTimeMillis()
        val lead = store.eventLead * 60_000L
        val all = store.eventAlarms
        val due = all.filter { it.start - lead <= now + 60_000 && it.start > now - 15 * 60_000 }
        store.eventAlarms = all.filter { it.start - lead > now + 60_000 }
        if (store.eventAlerts) due.forEach { notify(ctx, it) }
        arm(ctx)
    }

    private fun notify(ctx: Context, e: Item) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Matchs et grands événements", NotificationManager.IMPORTANCE_HIGH))
        }
        val open = PendingIntent.getActivity(
            ctx, e.url.hashCode() xor e.start.toInt(),
            Intent(ctx, ProActivity::class.java)
                .putExtra(ProActivity.EXTRA_OPEN, "play")
                .putExtra(ProActivity.EXTRA_URL, e.url)
                .putExtra(ProActivity.EXTRA_NAME, e.channel)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0),
        )
        val icon = if (BigEvents.isAthletics(e.title)) "🏃 " else "⚽ "
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CHANNEL) else Notification.Builder(ctx).setPriority(Notification.PRIORITY_HIGH)
        val n = b.setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle(icon + e.title)
            .setContentText("${EpgText.hm(e.start)} sur ${e.channel} · touchez pour regarder")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify((e.url + e.start).hashCode(), n) }
    }
}

/** Réveil d'un match bientôt en direct (et redémarrage de l'appareil). */
class EventAlarm : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            EventAlarms.arm(ctx); return
        }
        EventAlarms.fire(ctx)
    }
}
