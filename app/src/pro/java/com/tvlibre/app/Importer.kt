package com.tvlibre.app

import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * Récupère les playlists et serveurs de l'utilisateur dans un fichier de sauvegarde
 * (TiviMate, Smarters, autre lecteur) : archive .zip/.gz, base SQLite, JSON ou texte.
 * On cherche les liens de listes (M3U, get.php…) et les accès Xtream (serveur + identifiant
 * + mot de passe), pour les ajouter comme playlists. Rien n'est envoyé ailleurs.
 */
object Importer {
    /** Un élément trouvé : lien de playlist (ou de serveur Xtream) et nom proposé. */
    data class Found(val url: String, val name: String)

    fun scan(bytes: ByteArray, tmpDir: File): List<Found> {
        val out = LinkedHashMap<String, Found>()
        scanInto(bytes, tmpDir, out, 0)
        return out.values.toList()
    }

    private fun add(out: MutableMap<String, Found>, url: String, name: String = "") {
        val u = url.trim().trimEnd('.', ',', ';', ')', ']', '}', '"', '\'')
        if (!u.startsWith("http", true)) return
        val key = Xtream.fromUrl(u)?.let { Xtream.m3uUrl(it) } ?: u
        if (!looksLikePlaylist(key)) return
        if (key !in out) out[key] = Found(key, name.ifBlank { ProStore.guessName(key) })
    }

    /** Lien de liste de chaînes (pas une image, une page, un logo…). */
    fun looksLikePlaylist(url: String): Boolean {
        val u = url.lowercase().substringBefore('#')
        val path = u.substringBefore('?')
        if (Regex("""\.(png|jpe?g|gif|svg|webp|ico|css|js|html?|php\?.*epg)$""").containsMatchIn(path)) return false
        if (Regex("""\.(xml|xmltv)(\.gz)?$""").containsMatchIn(path) || "xmltv.php" in u) return false
        // (Un lien de chaîne Xtream …/live/u/p/1.ts donne le serveur entier : il est transformé en get.php avant.)
        return "get.php" in u || "player_api.php" in u ||
            Regex("""\.(m3u|m3u_plus)$""").containsMatchIn(path) || "type=m3u" in u
    }

    private fun scanInto(bytes: ByteArray, tmpDir: File, out: MutableMap<String, Found>, depth: Int) {
        if (depth > 3 || bytes.isEmpty()) return
        when {
            // .zip (sauvegarde de lecteur)
            bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() -> {
                ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        if (!e.isDirectory) scanInto(z.readBytes(), tmpDir, out, depth + 1)
                    }
                }
            }
            // .gz
            bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte() ->
                scanInto(GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }, tmpDir, out, depth + 1)
            // Base SQLite (lecteurs Android)
            String(bytes, 0, minOf(16, bytes.size), Charsets.ISO_8859_1).startsWith("SQLite format 3") -> scanSqlite(bytes, tmpDir, out)
            else -> scanText(String(bytes, Charsets.UTF_8), out)
        }
    }

    /** Texte, JSON, XML : liens, puis accès Xtream écrits en clair (serveur / identifiant / mot de passe). */
    fun scanText(text: String, out: MutableMap<String, Found>) {
        // Le fichier est déjà une playlist : on la garde entière comme fichier.
        Regex("""https?://[^\s"'<>\\]+""").findAll(text.replace("\\/", "/")).forEach { add(out, it.value) }
        // JSON : {"url":"http://serveur:8080","username":"u","password":"p", "name": "…"}
        val obj = Regex("""\{[^{}]{0,2000}\}""")
        obj.findAll(text.replace("\\/", "/")).forEach { m -> fromFields(m.value)?.let { (u, n) -> add(out, u, n) } }
    }

    private fun field(block: String, keys: List<String>): String? {
        for (k in keys) {
            Regex("""(?<![A-Za-z_])"?$k"?\s*[:=]\s*"([^"]*)"""", RegexOption.IGNORE_CASE).find(block)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    private fun fromFields(block: String): Pair<String, String>? {
        val server = field(block, listOf("server", "url", "host", "portal", "dns", "server_url", "serverUrl")) ?: return null
        val user = field(block, listOf("username", "user", "login", "user_name", "userName")) ?: return null
        val pass = field(block, listOf("password", "pass", "pwd")) ?: return null
        val name = field(block, listOf("name", "title", "playlist_name", "playlistName")).orEmpty()
        val s = StreamUrl.withScheme(server)
        if (!s.startsWith("http")) return null
        return Xtream.m3uUrl(Xtream.Code(Xtream.base(s), user, pass)) to name
    }

    private fun scanSqlite(bytes: ByteArray, tmpDir: File, out: MutableMap<String, Found>) {
        val f = File(tmpDir, "import-${System.nanoTime()}.db")
        try {
            f.writeBytes(bytes)
            val db = android.database.sqlite.SQLiteDatabase.openDatabase(f.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
            db.use { d ->
                val tables = d.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
                    buildList { while (c.moveToNext()) add(c.getString(0)) }
                }
                for (t in tables) {
                    runCatching {
                        d.rawQuery("SELECT * FROM \"${t.replace("\"", "")}\" LIMIT 5000", null).use { c ->
                            val cols = c.columnNames.map { it.lowercase() }
                            fun col(vararg names: String) = cols.indexOfFirst { it in names }
                            val iServer = col("server", "url", "host", "portal", "dns", "server_url", "address")
                            val iUser = col("username", "user", "login", "user_name")
                            val iPass = col("password", "pass", "pwd")
                            val iName = col("name", "title", "playlist_name")
                            while (c.moveToNext()) {
                                val values = (0 until c.columnCount).map { i -> runCatching { c.getString(i) }.getOrNull().orEmpty() }
                                val name = if (iName >= 0) values[iName] else ""
                                if (iServer >= 0 && iUser >= 0 && iPass >= 0 && values[iUser].isNotBlank() && values[iPass].isNotBlank()) {
                                    val s = StreamUrl.withScheme(values[iServer])
                                    if (s.startsWith("http")) add(out, Xtream.m3uUrl(Xtream.Code(Xtream.base(s), values[iUser], values[iPass])), name)
                                }
                                values.forEach { v ->
                                    if ("http" in v) Regex("""https?://[^\s"'<>]+""").findAll(v).forEach { add(out, it.value, name) }
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // Base illisible : on cherche quand même les liens dans le fichier brut.
            scanText(String(bytes, Charsets.ISO_8859_1), out)
        } finally {
            f.delete(); File(f.path + "-journal").delete()
        }
    }
}
