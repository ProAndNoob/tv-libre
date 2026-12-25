package com.tvlibre.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Enregistreur (magnétoscope) : copie le flux d'une chaîne dans un fichier .ts, tout de
 * suite ou à l'heure d'une émission du guide. Flux HLS (.m3u8, y compris chiffrés AES-128)
 * et flux directs (.ts, http). Les fichiers se relisent dans « Enregistrements ».
 */
object Recorder {
    /** Un enregistrement (programmé ou en cours). Heures en ms. */
    data class Job(val id: String, val channel: String, val url: String, val title: String, val start: Long, val stop: Long)

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')
    fun encode(list: List<Job>) = list.joinToString("\n") {
        listOf(clean(it.id), clean(it.channel), clean(it.url), clean(it.title), it.start.toString(), it.stop.toString()).joinToString("\t")
    }
    fun decode(text: String): List<Job> = text.lineSequence().mapNotNull { l ->
        val f = l.split('\t')
        if (f.size < 6) null else {
            val a = f[4].toLongOrNull(); val b = f[5].toLongOrNull()
            if (a == null || b == null) null else Job(f[0], f[1], f[2], f[3], a, b)
        }
    }.toList()

    /** Enregistrements en cours : id -> drapeau d'arrêt. */
    val running = ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicBoolean>()

    fun folder(ctx: Context): File =
        (ctx.getExternalFilesDir("Enregistrements") ?: File(ctx.filesDir, "Enregistrements")).apply { mkdirs() }

    fun files(ctx: Context): List<File> =
        folder(ctx).listFiles()?.filter { it.isFile && it.length() > 0 }?.sortedByDescending { it.lastModified() }.orEmpty()

    fun fileName(job: Job): String {
        val d = java.text.SimpleDateFormat("yyyy-MM-dd HH'h'mm", java.util.Locale.FRANCE).format(java.util.Date(job.start))
        val base = (job.channel + if (job.title.isNotBlank()) " - " + job.title else "").replace(Regex("""[\\/:*?"<>|\n\t]"""), " ").trim().take(80)
        return "$base ($d).ts"
    }

    // ---------- Copie du flux (sans Android : testée sur ordinateur) ----------

    fun interface Fetch { fun get(url: String, headers: Map<String, String>): ByteArray }

    val http = Fetch { url, headers ->
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 20_000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: StreamUrl.VLC_AGENT)
            headers.filterKeys { !it.equals("User-Agent", true) }.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
            // Un flux vidéo sans fin (lien Xtream sans extension) n'est pas une playlist : on ne le garde pas en mémoire.
            if (c.contentType?.startsWith("video/", true) == true) throw NotPlaylist()
            c.inputStream.use { s ->
                val o = java.io.ByteArrayOutputStream()
                val buf = ByteArray(65536)
                while (true) {
                    val n = s.read(buf); if (n < 0) break
                    o.write(buf, 0, n)
                    if (o.size() > 8_000_000) throw NotPlaylist()
                }
                o.toByteArray()
            }
        } finally { c.disconnect() }
    }

    /** Réponse qui n'est pas une playlist HLS (flux direct) : enregistrée telle quelle. */
    class NotPlaylist : Exception("flux direct")

    /** Lit une playlist HLS : segments, clé, durée cible, fin. */
    class Media(
        val segments: List<Seg>,
        val target: Int,
        val ended: Boolean,
        val init: String?,
    )
    data class Seg(val url: String, val seq: Long, val keyUrl: String?, val iv: ByteArray?)

    fun isPlaylist(body: ByteArray) = String(body, 0, minOf(body.size, 200), Charsets.UTF_8).trimStart('﻿', ' ', '\r', '\n').startsWith("#EXTM3U")

    /** Variante de meilleure qualité d'une playlist « maître » ; null si c'est déjà une playlist de segments. */
    fun bestVariant(base: String, text: String): String? {
        val lines = text.lines().map { it.trim() }
        var best: String? = null
        var bestBw = -1L
        lines.forEachIndexed { i, l ->
            if (l.startsWith("#EXT-X-STREAM-INF", true)) {
                val bw = Regex("""BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE).find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0
                val uri = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                if (uri != null && bw > bestBw) { bestBw = bw; best = resolve(base, uri) }
            }
        }
        return best
    }

    fun resolve(base: String, uri: String): String = try { URL(URL(base), uri).toString() } catch (e: Exception) { uri }

    fun parseMedia(base: String, text: String): Media {
        val segs = mutableListOf<Seg>()
        var seq = 0L
        var target = 6
        var ended = false
        var keyUrl: String? = null
        var iv: ByteArray? = null
        var init: String? = null
        for (raw in text.lines()) {
            val l = raw.trim()
            when {
                l.isEmpty() -> {}
                l.startsWith("#EXT-X-MEDIA-SEQUENCE:", true) -> seq = l.substringAfter(':').trim().toLongOrNull() ?: 0
                l.startsWith("#EXT-X-TARGETDURATION:", true) -> target = l.substringAfter(':').trim().toDoubleOrNull()?.toInt()?.coerceIn(1, 30) ?: 6
                l.startsWith("#EXT-X-ENDLIST", true) -> ended = true
                l.startsWith("#EXT-X-MAP:", true) -> Regex("""URI="([^"]+)"""").find(l)?.let { init = resolve(base, it.groupValues[1]) }
                l.startsWith("#EXT-X-KEY:", true) -> {
                    val method = Regex("""METHOD=([A-Z0-9-]+)""", RegexOption.IGNORE_CASE).find(l)?.groupValues?.get(1)?.uppercase()
                    if (method == "AES-128") {
                        keyUrl = Regex("""URI="([^"]+)"""").find(l)?.let { resolve(base, it.groupValues[1]) }
                        iv = Regex("""IV=0[xX]([0-9a-fA-F]+)""").find(l)?.groupValues?.get(1)?.let { hex(it) }
                    } else { keyUrl = null; iv = null }
                }
                l.startsWith("#") -> {}
                else -> { segs += Seg(resolve(base, l), seq, keyUrl, iv); seq++ }
            }
        }
        return Media(segs, target, ended, init)
    }

    private fun hex(s: String): ByteArray {
        val h = s.padStart(32, '0').takeLast(32)
        return ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun seqIv(seq: Long) = ByteArray(16).also { b -> for (i in 0 until 8) b[15 - i] = (seq shr (8 * i)).toByte() }

    /**
     * Copie [fullUrl] dans [out] jusqu'à [stopAt] ou jusqu'à ce que [stop] soit levé.
     * Renvoie le nombre d'octets écrits.
     */
    fun record(fullUrl: String, out: OutputStream, stopAt: Long, stop: () -> Boolean, fetch: Fetch = http, sleep: (Long) -> Unit = { Thread.sleep(it) }, now: () -> Long = System::currentTimeMillis): Long {
        val alts = StreamUrl.alternatives(fullUrl)
        var lastError: Exception? = null
        for (alt in alts) {
            val (url, headers) = StreamUrl.split(alt)
            try {
                if (!url.startsWith("http", true)) throw Exception("Format non enregistrable")
                return if (StreamUrl.isHls(url)) {
                    try { recordHls(url, headers, out, stopAt, stop, fetch, sleep, now) } catch (e: NotPlaylist) { recordDirect(url, headers, out, stopAt, stop, now) }
                } else recordDirect(url, headers, out, stopAt, stop, now)
            } catch (e: Exception) { lastError = e }
        }
        throw lastError ?: Exception("Aucun lien")
    }

    private fun recordHls(url0: String, headers: Map<String, String>, out: OutputStream, stopAt: Long, stop: () -> Boolean, fetch: Fetch, sleep: (Long) -> Unit, now: () -> Long): Long {
        var url = url0
        var body = fetch.get(url, headers)
        if (!isPlaylist(body)) { out.write(body); return body.size.toLong() } // fichier direct
        bestVariant(url, String(body, Charsets.UTF_8))?.let { url = it; body = fetch.get(url, headers) }
        val done = LinkedHashSet<Long>()
        val keys = HashMap<String, ByteArray>()
        var written = 0L
        var initDone = false
        var failures = 0
        while (!stop() && now() < stopAt) {
            val media = parseMedia(url, String(body, Charsets.UTF_8))
            if (!initDone && media.init != null) { val b = fetch.get(media.init, headers); out.write(b); written += b.size; initDone = true }
            // Premier passage d'un direct : on part des 3 derniers segments (comme un lecteur).
            val todo = if (done.isEmpty() && !media.ended) media.segments.takeLast(3) else media.segments.filter { it.seq !in done }
            for (s in todo) {
                if (stop() || now() >= stopAt) break
                try {
                    var data = fetch.get(s.url, headers)
                    if (s.keyUrl != null) {
                        val key = keys.getOrPut(s.keyUrl) { fetch.get(s.keyUrl, headers) }
                        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
                        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(s.iv ?: seqIv(s.seq)))
                        data = c.doFinal(data)
                    }
                    out.write(data); written += data.size; failures = 0
                } catch (e: Exception) {
                    if (++failures > 20) throw e
                }
                done += s.seq
                while (done.size > 2000) done.remove(done.first())
            }
            out.flush()
            if (media.ended) break
            sleep((media.target * 1000L / 2).coerceIn(1000, 10_000))
            body = try { fetch.get(url, headers).also { failures = 0 } } catch (e: Exception) {
                if (++failures > 20) throw e
                body
            }
        }
        return written
    }

    private fun recordDirect(url: String, headers: Map<String, String>, out: OutputStream, stopAt: Long, stop: () -> Boolean, now: () -> Long): Long {
        var written = 0L
        var tries = 0
        while (!stop() && now() < stopAt && tries < 30) {
            val c = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 20_000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: StreamUrl.VLC_AGENT)
                headers.filterKeys { !it.equals("User-Agent", true) }.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
                val len = c.contentLengthLong
                var got = 0L
                c.inputStream.use { s ->
                    val buf = ByteArray(65536)
                    while (!stop() && now() < stopAt) {
                        val n = s.read(buf); if (n < 0) break
                        out.write(buf, 0, n); written += n; got += n
                    }
                }
                if (len > 0 && got >= len) break // fichier complet (film) : pas de deuxième copie
            } catch (e: Exception) {
                if (written == 0L && tries > 2) throw e
            } finally { c.disconnect() }
            tries++
            if (!stop() && now() < stopAt) Thread.sleep(2000) // coupure : on reprend
        }
        return written
    }

    // ---------- Programmation ----------

    /** Programme le réveil de chaque enregistrement à venir (après un redémarrage aussi). */
    fun armAll(ctx: Context) {
        val store = ProStore(ctx)
        val now = System.currentTimeMillis()
        val keep = store.schedules.filter { it.stop > now }
        if (keep.size != store.schedules.size) store.schedules = keep
        keep.forEach { arm(ctx, it) }
    }

    fun schedule(ctx: Context, job: Job) {
        val store = ProStore(ctx)
        store.schedules = store.schedules.filter { it.id != job.id } + job
        if (job.start <= System.currentTimeMillis() + 5_000) RecordService.start(ctx, job) else arm(ctx, job)
    }

    fun cancel(ctx: Context, job: Job) {
        val store = ProStore(ctx)
        store.schedules = store.schedules.filter { it.id != job.id }
        (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(alarmIntent(ctx, job))
        running[job.id]?.set(true)
    }

    private fun alarmIntent(ctx: Context, job: Job): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, job.id.hashCode(),
            Intent(ctx, RecordAlarm::class.java).putExtra("id", job.id),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0),
        )

    private fun arm(ctx: Context, job: Job) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val at = job.start - 60_000 // une minute avant : on ne rate pas le début
        val pi = alarmIntent(ctx, job)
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
}

/** Heure d'un enregistrement programmé : on démarre l'enregistreur. */
class RecordAlarm : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            Recorder.armAll(ctx); return
        }
        val id = intent.getStringExtra("id") ?: return
        val job = ProStore(ctx).schedules.firstOrNull { it.id == id } ?: return
        if (job.stop > System.currentTimeMillis()) RecordService.start(ctx, job)
    }
}

/** Service au premier plan : l'enregistrement continue écran éteint ou appli fermée. */
class RecordService : Service() {
    companion object {
        private const val CHANNEL = "enregistrements"

        fun start(ctx: Context, job: Recorder.Job) {
            val i = Intent(ctx, RecordService::class.java).putExtra("id", job.id)
            try {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (e: Exception) {
                android.widget.Toast.makeText(ctx, "Enregistrement impossible : ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }

        fun stop(ctx: Context, id: String) { Recorder.running[id]?.set(true) }
    }

    private val threads = ConcurrentHashMap<String, Thread>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        showNotification()
        val id = intent?.getStringExtra("id")
        val job = id?.let { i -> ProStore(this).schedules.firstOrNull { it.id == i } }
        if (job == null || threads.containsKey(job.id)) { stopIfIdle(); return START_NOT_STICKY }
        val flag = java.util.concurrent.atomic.AtomicBoolean(false)
        Recorder.running[job.id] = flag
        val t = Thread {
            val file = File(Recorder.folder(this), Recorder.fileName(job))
            // Box ou téléphone en veille : l'enregistrement continue.
            val wl = runCatching {
                (getSystemService(POWER_SERVICE) as android.os.PowerManager).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "mtoussa:rec:${job.id}")
                    .apply { acquire((job.stop - System.currentTimeMillis() + 120_000).coerceAtLeast(60_000)) }
            }.getOrNull()
            @Suppress("DEPRECATION")
            val wifi = runCatching {
                (applicationContext.getSystemService(WIFI_SERVICE) as android.net.wifi.WifiManager)
                    .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "mtoussa:rec:${job.id}").apply { acquire() }
            }.getOrNull()
            try {
                // À la suite (appli relancée pendant l'enregistrement) : ce qui est déjà enregistré est gardé.
                java.io.FileOutputStream(file, true).buffered(1 shl 16).use { out ->
                    Recorder.record(job.url, out, job.stop, { flag.get() })
                }
            } catch (e: Throwable) {
                android.os.Handler(mainLooper).post {
                    android.widget.Toast.makeText(this, "⏺ ${job.channel} : ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                }
            } finally {
                runCatching { if (wl?.isHeld == true) wl.release() }
                runCatching { if (wifi?.isHeld == true) wifi.release() }
                if (file.length() == 0L) file.delete()
                Recorder.running.remove(job.id)
                val store = ProStore(this)
                store.schedules = store.schedules.filter { it.id != job.id }
                threads.remove(job.id)
                android.os.Handler(mainLooper).post { showNotification(); stopIfIdle() }
            }
        }
        threads[job.id] = t
        t.start()
        showNotification()
        return START_NOT_STICKY
    }

    private fun stopIfIdle() {
        if (threads.isEmpty()) {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
            stopSelf()
        }
    }

    private fun showNotification() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Enregistrements", NotificationManager.IMPORTANCE_LOW))
        }
        val names = ProStore(this).schedules.filter { it.id in threads.keys }.joinToString(", ") { it.channel }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, ProActivity::class.java).putExtra(ProActivity.EXTRA_OPEN, "recordings"),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0),
        )
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        val n = b.setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("⏺ Enregistrement en cours")
            .setContentText(names.ifBlank { getString(R.string.app_name) })
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            // Android 14+ : type « usage spécial » (pas la limite de 6 h par jour du type « synchronisation »).
            when {
                Build.VERSION.SDK_INT >= 34 -> startForeground(7, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                Build.VERSION.SDK_INT >= 29 -> startForeground(7, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                else -> startForeground(7, n)
            }
        } catch (e: Exception) {
            // Refusé par Android : arrêt propre au lieu d'une fermeture de l'appli.
            Guard.record(this, "enregistrement", e)
            Recorder.running.values.forEach { it.set(true) }
            stopSelf()
        }
    }

    /** Durée permise dépassée (Android 15) : on arrête proprement, sinon Android ferme l'appli. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Recorder.running.values.forEach { it.set(true) }
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        Recorder.running.values.forEach { it.set(true) }
        super.onDestroy()
    }
}
