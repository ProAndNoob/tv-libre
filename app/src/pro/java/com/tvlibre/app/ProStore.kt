package com.tvlibre.app

import android.content.Context
import java.io.File

/**
 * M'toussa TV : playlists de l'utilisateur et réglages propres au lecteur (groupes, verrou,
 * enregistrements programmés…). Tout est gardé après les mises à jour.
 */
class ProStore(private val ctx: Context) {
    private val sp = ctx.getSharedPreferences("sabeg", Context.MODE_PRIVATE)
    val dir: File = File(ctx.filesDir, "sabeg").apply { mkdirs() }

    /** Une playlist : lien M3U/Xtream/serveur, liste intégrée TV Libre ou fichier gardé sur l'appareil. */
    data class Playlist(
        val id: String,
        val name: String,
        val url: String,
        val epg: String = "",
        /** Mise à jour automatique : toutes les N heures (0 = seulement à la demande). */
        val autoHours: Int = 12,
        val enabled: Boolean = true,
    ) {
        val isFile get() = url.startsWith(FILE)
        val isXtream get() = Xtream.fromUrl(url) != null
    }

    companion object {
        const val FILE = "file:"
        const val TV_LIBRE_LOCAL = "http://127.0.0.1:8089/tvlibre.m3u"
        const val LINKS_ID = "liens"
        /** Listes ajoutées depuis « Chercher de nouvelles listes » (catalogue sur GitHub). */
        const val CATALOGUE_PREFIX = "cat"

        private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').trim()

        fun encode(list: List<Playlist>): String = list.joinToString("\n") {
            listOf(clean(it.id), clean(it.name), clean(it.url), clean(it.epg), it.autoHours.toString(), if (it.enabled) "1" else "0").joinToString("\t")
        }

        fun decode(text: String): List<Playlist> = text.lineSequence().mapNotNull { line ->
            val f = line.split('\t')
            if (f.size < 6 || f[0].isBlank() || f[2].isBlank()) null
            else Playlist(f[0], f[1], f[2], f[3], f[4].toIntOrNull() ?: 12, f[5] == "1")
        }.toList()

        private val schemeTypo = Regex("""^(h+t+p*s?|ht+p+s?|rtmps?|rtsp|udp|rtp|mms|srt)\s*[:;.,]*\s*/+""", RegexOption.IGNORE_CASE)

        /**
         * Adresse tapée ou collée -> adresse propre, sans rien refuser : espaces, guillemets,
         * « http//», « htp:/ », « HTTPS;// », barres inversées, adresse IP ou domaine sans
         * http(s)://, avec ou sans port, codes courts (dz, fr, ara…).
         */
        fun normalize(raw: String): String {
            var u = raw.trim().trim('`', '"', '\'', '<', '>', '(', ')', '[', ']', '«', '»').trim()
            StreamUrl.shortCode(u)?.let { return it }
            u = u.replace(Regex("""\s+"""), "").replace('\\', '/')
            schemeTypo.find(u)?.let { m ->
                val sch = m.groupValues[1].lowercase()
                val fixed = if (sch.startsWith("h")) (if (sch.endsWith("s")) "https" else "http") else sch
                u = fixed + "://" + u.substring(m.range.last + 1)
            }
            u = u.trimEnd('.', ',', ';')
            return StreamUrl.withScheme(u.removePrefix("//"))
        }

        /** http <-> https (serveur qui ne répond que sur l'un des deux, ou certificat périmé). */
        fun otherScheme(url: String): String? = when {
            url.startsWith("https://", true) -> "http://" + url.substring(8)
            url.startsWith("http://", true) -> "https://" + url.substring(7)
            else -> null
        }

        /** Nom lisible d'un lien (serveur, fichier). */
        fun guessName(url: String): String {
            Xtream.fromUrl(url)?.let { return Playlists.host(it.server) }
            if (url.startsWith(FILE)) return url.substringAfterLast('/').substringBeforeLast('.')
            if (url == TV_LIBRE_LOCAL) return "TV Libre"
            Playlists.find(url)?.let { return it.label }
            val host = Playlists.host(url)
            val file = url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
            return if (file.isNotBlank() && file.length < 30 && file != host) "$host · $file" else host.ifBlank { url.take(40) }
        }
    }

    var playlists: List<Playlist>
        get() = decode(sp.getString("playlists", null) ?: defaults()).let { l -> if (BuildConfig.LOCKED) l.filter(::isProvided) else l }
        set(v) {
            sp.edit().putString("playlists", encode(v.distinctBy { it.id })).apply()
            // Films / Séries (écran commun avec TV Libre) : il cherche les serveurs ici.
            Prefs(ctx).userPlaylists = v.filter { it.enabled && it.url.startsWith("http") }.map { it.url }
        }

    /**
     * Mondiva IPTV Pro : seulement les listes fournies avec l'appli (intégrée, catalogue gratuit).
     * Rien de ce qui vient d'ailleurs (TV Libre, fichier, lien, QR code) n'y entre.
     */
    fun isProvided(p: Playlist) = p.id == "integrees" || p.id.startsWith(CATALOGUE_PREFIX)

    /**
     * Mondiva : enlève tout ce qui n'est pas fourni (anciennes versions : import TV Libre, liens,
     * fichiers, guides ajoutés). Fait à chaque ouverture ; rien à faire la plupart du temps.
     */
    fun purgeForeign() {
        if (!BuildConfig.LOCKED) return
        val raw = decode(sp.getString("playlists", null) ?: defaults())
        val keep = raw.filter(::isProvided)
        raw.filterNot(::isProvided).forEach { p ->
            cacheFile(p.id).delete()
            if (p.isFile) File(p.url.removePrefix(FILE)).delete()
        }
        if (keep.size != raw.size || !sp.contains("playlists")) playlists = keep
        File(dir, "liens-source.m3u").delete()
        File(dir, "videos").deleteRecursively()
        Prefs(ctx).let { pr -> if (pr.epgUrls.isNotEmpty()) pr.epgUrls = emptyList() }
    }

    /** Première ouverture : les chaînes de TV Libre (sur cet appareil) et la liste intégrée. */
    private fun defaults(): String = encode(
        if (BuildConfig.LOCKED) listOf(Playlist("integrees", "Chaînes libres (intégrées)", Playlists.MINE_ID, autoHours = 24))
        else listOf(
            Playlist("tvlibre", "TV Libre (mes chaînes, mes serveurs)", TV_LIBRE_LOCAL, autoHours = 6),
            Playlist("integrees", "Chaînes libres (intégrées)", Playlists.MINE_ID, autoHours = 24),
        )
    )

    /**
     * Listes gratuites ajoutées toutes seules (installation neuve comme mise à jour) : chaque
     * adresse une seule fois. Une liste effacée par l'utilisateur ne revient jamais, rien n'est
     * retiré. Renvoie le nombre de listes ajoutées.
     */
    @Synchronized fun addFreeLists(entries: List<Pair<String, String>>): Int {
        val offered = sp.getStringSet("autoOffered", emptySet())!!.toSet()
        val have = playlists.map { it.url }.toSet()
        val removed = syncRemoved
        val fresh = entries.filter { (n, u) ->
            u.startsWith("http") && u !in offered && u !in have && u !in removedUrls &&
                ChannelSync.hash(u) !in removed && !Playlists.isAdultText(n) && !Playlists.isAdultUrl(u)
        }.distinctBy { it.second }
        if (fresh.isNotEmpty()) {
            val base = newId()
            playlists = playlists + fresh.mapIndexed { i, (n, u) -> Playlist(CATALOGUE_PREFIX + base + "a" + i, n, u, autoHours = 24) }
        }
        sp.edit().putStringSet("autoOffered", offered + entries.map { it.second }).apply()
        return fresh.size
    }

    fun newId(): String = "p" + System.currentTimeMillis().toString(36)

    @Synchronized fun add(p: Playlist) {
        if (BuildConfig.LOCKED && !isProvided(p)) return
        playlists = playlists.filter { it.url != p.url || p.url.startsWith(FILE) } + p
        // Effacé autrefois puis rajouté à la main : il revient.
        if (p.url in removedUrls) removedUrls = removedUrls - p.url
    }
    @Synchronized fun update(p: Playlist) { playlists = playlists.map { if (it.id == p.id) p else it } }
    @Synchronized fun remove(id: String) {
        val p = playlists.firstOrNull { it.id == id }
        p?.takeIf { it.isFile }?.let { File(it.url.removePrefix(FILE)).delete() }
        playlists = playlists.filter { it.id != id }
        cacheFile(id).delete()
        // Effacé par moi : l'import automatique depuis TV Libre ne le remet pas.
        if (p != null && !p.isFile) removedUrls = removedUrls + p.url
        removedIds = removedIds + id
    }

    /** Serveurs effacés (adresses) : jamais réimportés de TV Libre. */
    var removedUrls: Set<String>
        get() = sp.getStringSet("removedUrls", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("removedUrls", v).apply()

    /** Listes effacées (identifiants, ex. listes 📝 venues de TV Libre) : jamais réimportées. */
    var removedIds: Set<String>
        get() = sp.getStringSet("removedIds", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("removedIds", v).apply()

    /**
     * Fichier reçu (du téléphone) : déplacé dans l'appli sans le lire en entier en mémoire
     * (listes très grosses) ; un .zip / .gz est d'abord décompressé.
     */
    fun adoptFile(name: String, received: File): Playlist {
        val id = newId()
        val f = File(dir, "$id-source.m3u")
        val head = ByteArray(2)
        val n = received.inputStream().use { it.read(head) }
        val packed = n == 2 && ((head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) || (head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte()))
        if (packed) { f.writeText(Archive.text(received.readBytes())); received.delete() }
        else if (!received.renameTo(f)) { received.copyTo(f, overwrite = true); received.delete() }
        return Playlist(id, name, FILE + f.absolutePath, autoHours = 0).also { add(it) }
    }

    // ---------- Chaînes de chaque playlist (copie sur l'appareil : ouverture immédiate) ----------

    fun cacheFile(id: String) = File(dir, "$id.m3u")
    fun cached(id: String): List<Channel> = runCatching {
        val f = cacheFile(id)
        if (!f.exists()) emptyList() else f.bufferedReader().useLines { lines -> M3uParser.parseLines(lines.map { it.removePrefix("\uFEFF") }) }
    }.getOrElse { e -> Guard.record(ctx, "copie de la playlist $id", e); emptyList() }
    fun saveCache(id: String, list: List<Channel>) {
        runCatching {
            val tmp = File(dir, "$id.m3u.tmp")
            tmp.bufferedWriter().use { M3uParser.writeTo(it, list) }
            if (!tmp.renameTo(cacheFile(id))) { cacheFile(id).delete(); tmp.renameTo(cacheFile(id)) }
        }.onFailure { Guard.record(ctx, "copie de la playlist $id", it) }
        sp.edit().putLong("loaded:$id", System.currentTimeMillis()).apply()
    }
    fun loadedAt(id: String): Long = sp.getLong("loaded:$id", 0)

    /** Dernier essai de chargement (réussi ou non) : une liste en panne n'est pas réessayée sans arrêt. */
    fun triedAt(id: String): Long = sp.getLong("tried:$id", 0)
    fun setTried(id: String, t: Long) { sp.edit().putLong("tried:$id", t).apply() }

    /** Dernière erreur d'une playlist (vide : chargée). */
    fun lastError(id: String): String = sp.getString("err:$id", "").orEmpty()
    fun setLastError(id: String, e: String) = sp.edit().putString("err:$id", e).apply()

    /** Guides annoncés par la playlist (url-tvg). */
    fun headerEpg(id: String): List<String> = sp.getString("epg:$id", "").orEmpty().split('\n').filter { it.isNotBlank() }
    fun setHeaderEpg(id: String, v: List<String>) = sp.edit().putString("epg:$id", v.distinct().joinToString("\n")).apply()

    /** Liens seuls (une chaîne par lien) : gardés dans la playlist « Mes liens ». */
    fun addSingle(name: String, url: String) {
        if (BuildConfig.LOCKED) return
        val file = File(dir, "liens-source.m3u")
        val old = runCatching { M3uParser.parse(file.readText()) }.getOrDefault(emptyList())
        file.writeText(M3uParser.write((old + Channel(name, url, group = "Mes liens")).distinctBy { it.url }))
        if (playlists.none { it.id == LINKS_ID }) playlists = listOf(Playlist(LINKS_ID, "Mes liens", FILE + file.absolutePath, autoHours = 0)) + playlists
    }

    /** Fichier choisi par l'utilisateur : copié dans l'appli (il reste même si l'original est effacé). */
    fun addFile(name: String, text: String): Playlist {
        val id = newId()
        val f = File(dir, "$id-source.m3u")
        f.writeText(text)
        return Playlist(id, name, FILE + f.absolutePath, autoHours = 0).also { add(it) }
    }

    /** Résultat d'un transfert depuis TV Libre. */
    data class Merged(val added: Int, val filesUpdated: Int, val total: Int)

    /**
     * Ajoute tout ce qui vient de TV Libre : chaque serveur / Xtream / lien de playlist devient
     * une playlist (déjà là : gardée telle quelle), mes liens et mes playlists 📝 deviennent des
     * fichiers (mis à jour à chaque transfert). Rien n'est retiré, rien n'est filtré sauf l'adulte.
     */
    @Synchronized fun merge(d: Transfer.Data): Merged {
        if (BuildConfig.LOCKED) return Merged(0, 0, playlists.size)
        val old = playlists
        // Ce que j'ai effacé dans M'toussa TV n'est jamais remis.
        val known = old.map { it.url }.toHashSet().apply { addAll(removedUrls) }
        val goneIds = removedIds
        val fresh = mutableListOf<Playlist>()
        for (it in d.playlists) {
            val url = it.url.trim()
            if (url.isEmpty() || Playlists.isAdultUrl(url) || Playlists.isAdultText(it.name)) continue
            if (!known.add(url)) continue
            val name = it.name.ifBlank { guessName(url) }
            fresh += Playlist("tl" + (url.hashCode().toLong() and 0xffffffffL).toString(36), name, url, autoHours = if (Xtream.fromUrl(url) != null) 12 else 24)
        }
        var updated = 0
        for (it in d.files) {
            if (Playlists.isAdultText(it.name)) continue
            val id0 = "tlf" + (it.name.hashCode().toLong() and 0xffffffffL).toString(36)
            if (id0 in goneIds) continue
            val id = "tlf" + (it.name.hashCode().toLong() and 0xffffffffL).toString(36)
            val f = File(dir, "$id-source.m3u")
            val text = M3uParser.write(Playlists.noAdult(M3uParser.parse(it.m3u)))
            if (!f.exists() || f.readText() != text) {
                f.writeText(text); updated++
                sp.edit().remove("loaded:$id").apply()
            }
            if (old.none { p -> p.id == id } && fresh.none { p -> p.id == id }) fresh += Playlist(id, it.name, FILE + f.absolutePath, autoHours = 0)
        }
        // Le passage par 127.0.0.1 (copie aplatie) n'est plus utile : désactivé, pas effacé.
        val now = (old + fresh).map { p -> if (p.url == TV_LIBRE_LOCAL && (d.playlists.isNotEmpty() || d.files.isNotEmpty())) p.copy(enabled = false) else p }
        if (fresh.isNotEmpty() || now != old) playlists = now
        if (d.epg.isNotEmpty()) Prefs(ctx).let { pr -> pr.epgUrls = (pr.epgUrls + d.epg).distinct() }
        return Merged(fresh.count { !it.isFile }, updated, now.size)
    }

    // ---------- Groupes ----------

    var groupOrder: List<String>
        get() = sp.getString("groupOrder", "").orEmpty().split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("groupOrder", v.distinct().joinToString("\n")).apply()

    var hiddenGroups: Set<String>
        get() = sp.getStringSet("hiddenGroups", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("hiddenGroups", v).apply()

    var lockedGroups: Set<String>
        get() = sp.getStringSet("lockedGroups", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("lockedGroups", v).apply()

    // ---------- Synchro téléphone <-> box (Mondiva) ----------

    var syncTopic: String
        get() = sp.getString("syncTopic", "").orEmpty()
        set(v) = sp.edit().putString("syncTopic", v).apply()
    var syncStamp: Long
        get() = sp.getLong("syncStamp", 0)
        set(v) = sp.edit().putLong("syncStamp", v).apply()
    var syncDigest: String
        get() = sp.getString("syncDigest", "").orEmpty()
        set(v) = sp.edit().putString("syncDigest", v).apply()
    var syncSentAt: Long
        get() = sp.getLong("syncSentAt", 0)
        set(v) = sp.edit().putLong("syncSentAt", v).apply()
    var syncAt: Long
        get() = sp.getLong("syncAt", 0)
        set(v) = sp.edit().putLong("syncAt", v).apply()
    /** Empreintes des listes effacées sur l'autre appareil. */
    var syncRemoved: Set<String>
        get() = sp.getStringSet("syncRemoved", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("syncRemoved", v).apply()

    /** Ordre des favoris (adresses), choisi par l'utilisateur. */
    var favOrder: List<String>
        get() = sp.getString("favOrder", "").orEmpty().split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("favOrder", v.distinct().joinToString("\n")).apply()
    /** Dossier de chaque favori (Français, Arabe, Sport, Cinéma) : adresse → clé du dossier. */
    var favFolders: Map<String, String>
        get() = FavFolders.decode(sp.getString("favFolders", "").orEmpty())
        set(v) = sp.edit().putString("favFolders", FavFolders.encode(v)).apply()
    /** Listes de favoris écrites par l'utilisateur et dossiers renommés : clé → nom. */
    var favNames: Map<String, String>
        get() = FavFolders.decodeNames(sp.getString("favNames", "").orEmpty())
        set(v) = sp.edit().putString("favNames", FavFolders.encodeNames(v)).apply()

    // ---------- Activation ----------

    /** Empreinte du code d'activation tapé (gardée après les mises à jour). */
    // Écrit tout de suite sur le disque, en deux endroits (réglages + fichier) : l'activation
    // tient même si la box ferme l'appli juste après, et après chaque mise à jour.
    private val activationFile get() = File(dir, "activation")

    var codeHash: String
        get() = sp.getString("codeHash", "").orEmpty().takeIf { knownCode(it) }
            ?: runCatching { activationFile.readText().trim() }.getOrDefault("")
        set(v) {
            sp.edit().putString("codeHash", v).commit()
            runCatching { if (v.isEmpty()) activationFile.delete() else activationFile.writeText(v) }
        }

    val activated: Boolean get() = codeHash.let { knownCode(it) && !expired(it) }

    /** Code sans limite (empreinte) ou code Mondiva à durée (« t: » + 16 chiffres). */
    private fun knownCode(h: String) =
        if (h.startsWith(TimeCodes.PREFIX)) timeCode(h) != null else SabegCodes.knownHash(h)

    fun timeCode(h: String = codeHash): TimeCodes.Code? =
        if (h.startsWith(TimeCodes.PREFIX)) TimeCodes.decode(h.removePrefix(TimeCodes.PREFIX)) else null

    /** Heure fiable pour les codes à durée (la date de l'appareil peut être changée à la main). */
    val clock by lazy { TimeCodes.Clock(dir) }

    /** Code à durée pas encore commencé ou déjà fini. */
    fun expired(h: String = codeHash): Boolean {
        val c = timeCode(h) ?: return false
        val now = clock.now()
        return now < c.start - 3_600_000L || now >= c.end
    }

    /** Identifiant de cet appareil pour la limite de 5 appareils par code (tiré une fois). */
    val deviceId: String
        get() {
            val f = File(dir, "appareil")
            val known = sp.getString("deviceId", "").orEmpty().ifEmpty { runCatching { f.readText().trim() }.getOrDefault("") }
            if (Regex("^[a-z0-9]{16}$").matches(known)) return known
            val chars = "abcdefghijkmnpqrstuvwxyz23456789"
            val rnd = java.security.SecureRandom()
            val id = (1..16).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
            sp.edit().putString("deviceId", id).commit()
            runCatching { f.writeText(id) }
            return id
        }

    /** Dernière déclaration de cet appareil sur le canal du code (ms). */
    var seatDeclared: Long
        get() = sp.getLong("seatDeclared", 0L)
        set(v) = sp.edit().putLong("seatDeclared", v).apply()

    // ---------- Contrôle parental ----------

    var pin: String
        get() = sp.getString("pin", "") ?: ""
        set(v) = sp.edit().putString("pin", v).apply()

    // ---------- Lecture ----------

    /** Ouvrir directement la dernière chaîne au lancement (comme les box TV). */
    var startOnLast: Boolean
        get() = sp.getBoolean("startOnLast", true)
        set(v) = sp.edit().putBoolean("startOnLast", v).apply()

    /**
     * Dernière chaîne ouverte au lancement qui n'a jamais donné d'image : au prochain lancement on
     * ouvre la liste au lieu de la relancer (sinon écran noir à chaque ouverture).
     */
    var lastPlayOk: Boolean
        get() = sp.getBoolean("lastPlayOk", true)
        set(v) = sp.edit().putBoolean("lastPlayOk", v).apply()

    /** Rangement automatique (groupes fusionnés et ordonnés, chaînes par nom) ou ordre des serveurs. */
    var tidy: Boolean
        get() = sp.getBoolean("tidy", true)
        set(v) = sp.edit().putBoolean("tidy", v).apply()

    /**
     * Même chaîne sur plusieurs serveurs : une seule ligne affichée, les autres serveurs servent
     * de secours (lien suivant si le premier ne marche pas). Rien n'est effacé.
     */
    /** Chaînes qui ne marchent pas : masquées (vérifiées en arrière-plan, remises quand elles remarchent). */
    var hideDead: Boolean
        get() = sp.getBoolean("hideDead", true)
        set(v) = sp.edit().putBoolean("hideDead", v).apply()

    var hideDuplicates: Boolean
        get() = sp.getBoolean("hideDuplicates", true)
        set(v) = sp.edit().putBoolean("hideDuplicates", v).apply()

    var showNumbers: Boolean
        get() = sp.getBoolean("showNumbers", true)
        set(v) = sp.edit().putBoolean("showNumbers", v).apply()

    /** Haut/bas en plein écran : chaîne suivante (true) ou précédente (false). */
    var upIsNext: Boolean
        get() = sp.getBoolean("upIsNext", true)
        set(v) = sp.edit().putBoolean("upIsNext", v).apply()

    /** Groupe affiché la dernière fois. */
    var lastGroup: String
        get() = sp.getString("lastGroup", "") ?: ""
        set(v) = sp.edit().putString("lastGroup", v).apply()

    /** Chaînes du multi-écran (adresses), 4 au plus. */
    var multi: List<String>
        get() = sp.getString("multi", "").orEmpty().split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("multi", v.take(4).joinToString("\n")).apply()

    // ---------- Enregistrements programmés ----------

    var schedules: List<Recorder.Job>
        get() = Recorder.decode(sp.getString("schedules", "").orEmpty())
        set(v) = sp.edit().putString("schedules", Recorder.encode(v)).apply()

    // ---------- Grands événements beIN ----------

    /** Matchs et grands événements beIN : fenêtre à l'ouverture et notification avant le début. */
    var eventAlerts: Boolean
        get() = sp.getBoolean("eventAlerts", true)
        set(v) = sp.edit().putBoolean("eventAlerts", v).apply()

    var notifAsked: Boolean
        get() = sp.getBoolean("notifAsked", false)
        set(v) = sp.edit().putBoolean("notifAsked", v).apply()

    /** Minutes avant le début pour la notification. */
    var eventLead: Int
        get() = sp.getInt("eventLead", 15)
        set(v) = sp.edit().putInt("eventLead", v).apply()

    /** Événements dont la notification est programmée (titre, chaîne, adresse, début). */
    var eventAlarms: List<EventAlarms.Item>
        get() = EventAlarms.decode(sp.getString("eventAlarms", "").orEmpty())
        set(v) = sp.edit().putString("eventAlarms", EventAlarms.encode(v)).apply()
}
