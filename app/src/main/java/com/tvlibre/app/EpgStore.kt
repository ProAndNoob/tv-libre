package com.tvlibre.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Téléchargement et stockage du guide des programmes.
 * Les guides (souvent gros) sont gardés en cache 12 h ; seules les chaînes de la liste
 * affichée sont gardées en mémoire.
 */
object EpgStore {
    private const val MAX_AGE = 12 * 3_600_000L
    private const val BASE = "https://epgshare01.online/epgshare01/epg_ripper_"

    /** Guides gratuits intégrés, choisis selon les pays des chaînes (vérifiés le 08/12/2026). */
    fun builtIn(channels: List<Channel>): List<String> {
        val countries = channels.mapTo(HashSet()) { Countries.of(it) }
        val arab = setOf("dz", "ma", "tn", "sa", "ae", "qa", "eg", "lb", "jo", "kw", "iq", "om", "bh", "ly", "sy", "ps", "ye", "sd")
        return buildList {
            add("FR1") // France (et Canal Algérie, TV5, France 24…)
            if (countries.any { it in arab } || channels.any { "AR" in it.lang }) { add("ALJAZEERA1"); add("AE1"); add("SA2") }
            if ("be" in countries) add("BE2")
            if ("ch" in countries) add("CH1")
            if ("ca" in countries) add("CA2")
            if ("uk" in countries) add("UK1")
        }.map { "$BASE$it.xml.gz" }
    }

    /** Tous les guides à lire pour cette liste : les miens, ceux de la playlist, du serveur Xtream, intégrés. */
    fun sources(prefs: Prefs, playlistKey: String, channels: List<Channel>): List<String> = buildList {
        addAll(prefs.epgUrls)
        val preset = Playlists.find(playlistKey) != null
        if (!preset && "iptv-org" !in playlistKey) addAll(prefs.epgHeader)
        Xtream.fromUrl(playlistKey)?.let { add(Xtream.epgUrl(it)) }
        if (prefs.epgBuiltIn) addAll(builtIn(channels))
    }.map { it.trim() }.filter { it.startsWith("http") }.distinct()

    val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private val lock = Mutex()
    @Volatile var busy = false
        private set
    @Volatile var lastError: String = ""
        private set

    private fun notifyAll() = main.post { listeners.forEach { it() } }

    private fun dataFile(ctx: Context) = File(ctx.filesDir, "epg.tsv")
    private fun cacheDir(ctx: Context) = File(ctx.cacheDir, "epg").apply { mkdirs() }
    private fun sp(ctx: Context) = ctx.getSharedPreferences("epg", Context.MODE_PRIVATE)

    /** Guide déjà enregistré sur l'appareil (affiché tout de suite, sans Internet). */
    suspend fun loadSaved(ctx: Context) = withContext(Dispatchers.IO) {
        Epg.shiftMs = Prefs(ctx).epgShiftHours * 3_600_000L
        if (Epg.data.isNotEmpty()) return@withContext
        val f = dataFile(ctx)
        // (Un guide plus récent a pu arriver pendant la lecture : on ne l'écrase pas.)
        if (f.exists()) runCatching { f.bufferedReader().useLines { Epg.read(it) } }.getOrNull()?.let { if (Epg.data.isEmpty()) Epg.data = it }
        if (Epg.data.isNotEmpty()) notifyAll()
    }

    /**
     * Met le guide à jour pour [channels] si besoin (autre liste, autres guides, plus de 12 h),
     * ou tout de suite si [force]. Renvoie le nombre de chaînes qui ont un programme.
     */
    suspend fun refresh(ctx: Context, channels: List<Channel>, sources: List<String>, force: Boolean = false): Int = withContext(Dispatchers.IO) {
        lock.withLock {
            loadSaved(ctx)
            val wanted = Epg.wanted(channels)
            val sig = (sources.joinToString("\n") + "#" + wanted.sorted().joinToString(",").hashCode()).hashCode().toString()
            val sp = sp(ctx)
            val fresh = System.currentTimeMillis() - sp.getLong("time", 0) < MAX_AGE
            if (!force && fresh && sp.getString("sig", "") == sig && Epg.data.isNotEmpty()) return@withLock countFor(channels)
            if (sources.isEmpty() || wanted.isEmpty()) {
                Epg.data = emptyMap(); dataFile(ctx).delete(); sp.edit().putString("sig", sig).apply(); notifyAll()
                return@withLock 0
            }
            busy = true
            notifyAll()
            try {
                val now = System.currentTimeMillis()
                val from = now - (if (channels.any { Catchup.has(it) }) 8 * 86_400_000L else 6 * 3_600_000L)
                val to = now + 4 * 86_400_000L
                val out = HashMap<String, MutableList<Prog>>()
                val owners = HashMap<String, String>()
                val errors = mutableListOf<String>()
                for (src in sources) {
                    try {
                        val file = cached(ctx, src, force)
                        open(file).reader(Charsets.UTF_8).buffered(1 shl 16).use { r ->
                            Epg.parse(r, wanted, from, to, out, owners, src)
                        }
                    } catch (e: Throwable) {
                        if (e is OutOfMemoryError) System.gc()
                        errors += (e.message ?: e.javaClass.simpleName)
                    }
                }
                val data = Epg.finish(out)
                // Rien lu (pas d'Internet…) : on garde l'ancien guide plutôt que de l'effacer.
                if (data.isNotEmpty() || errors.isEmpty()) {
                    Epg.data = data
                    dataFile(ctx).bufferedWriter().use { Epg.write(data, it) }
                    sp.edit().putString("sig", sig).putLong("time", now).apply()
                }
                lastError = errors.firstOrNull().orEmpty()
                countFor(channels)
            } finally {
                busy = false
                notifyAll()
            }
        }
    }

    fun countFor(channels: List<Channel>) = channels.count { Epg.progs(it).isNotEmpty() }

    /** Fichier du guide en cache (téléchargé de nouveau après 12 h). */
    private fun cached(ctx: Context, url: String, force: Boolean): File {
        val f = File(cacheDir(ctx), url.hashCode().toUInt().toString(16) + ".epg")
        if (!force && f.exists() && f.length() > 0 && System.currentTimeMillis() - f.lastModified() < MAX_AGE) return f
        val tmp = File(f.path + ".part")
        download(url, tmp)
        if (!tmp.renameTo(f)) { tmp.copyTo(f, true); tmp.delete() }
        return f
    }

    private fun download(url: String, to: File) {
        var current = URL(url)
        repeat(5) {
            val conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", StreamUrl.USER_AGENT)
            }
            try {
                when (conn.responseCode) {
                    in 200..299 -> {
                        conn.inputStream.use { inp -> to.outputStream().use { out -> inp.copyTo(out, 1 shl 16) } }
                        return
                    }
                    in 300..399 -> current = URL(current, conn.getHeaderField("Location"))
                    else -> throw Exception("HTTP ${conn.responseCode}")
                }
            } finally {
                conn.disconnect()
            }
        }
        throw Exception("Trop de redirections")
    }

    /** Ouvre le guide, compressé (.gz, .zip) ou non. */
    fun open(file: File): InputStream = Archive.stream(BufferedInputStream(file.inputStream(), 1 shl 16))
}
