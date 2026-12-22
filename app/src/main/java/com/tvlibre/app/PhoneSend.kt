package com.tvlibre.app

import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/**
 * Envoi depuis le téléphone par QR code (comme les applis de box) : la box affiche un QR code,
 * le téléphone le scanne avec son appareil photo et ouvre une page web servie par la box (même
 * Wi-Fi). Sur cette page : liens M3U, comptes Xtream, et fichiers M3U / TS (plusieurs, même très
 * gros) envoyés directement à la box. Rien ne passe par Internet.
 *
 * Seul celui qui a scanné le QR code peut envoyer : l'adresse contient un code secret tiré au hasard.
 */
class PhoneSend(
    /** Dossier où les fichiers reçus sont écrits. */
    private val dir: File,
    /** Liste des chaînes de la box, à récupérer sur le téléphone (null : pas proposé). */
    private val export: (() -> String)? = null,
    /** Appelé (hors du fil principal) pour chaque envoi reçu. */
    private val onItem: (Item) -> Unit,
) {
    sealed class Item {
        /** Un ou plusieurs liens (M3U, chaîne, code Xtream collé…), tels que tapés. */
        data class Link(val text: String, val name: String) : Item()
        data class Xtream(val server: String, val user: String, val pass: String, val name: String) : Item()
        data class Upload(val file: File, val name: String) : Item()
    }

    val token: String = (1..10).map { ALPHABET.random() }.joinToString("")
    @Volatile private var server: ServerSocket? = null
    @Volatile var port: Int = 0
        private set

    /** Démarre le petit serveur ; renvoie l'adresse à mettre dans le QR code (null : pas de réseau). */
    fun start(host: String? = lanIp()): String? {
        if (server == null) {
            val s = (FIRST_PORT until FIRST_PORT + 20).firstNotNullOfOrNull { p ->
                runCatching { ServerSocket(p) }.getOrNull()
            } ?: return null
            server = s
            port = s.localPort
            thread(name = "envoi-telephone", isDaemon = true) {
                while (!s.isClosed) {
                    val client = runCatching { s.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) { runCatching { client.use { handle(it) } } }
                }
            }
        }
        return host?.let { "http://$it:$port/$token/" }
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    private class Request(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: InputStream) {
        val length: Long get() = headers["content-length"]?.trim()?.toLongOrNull() ?: -1
    }

    private fun handle(sock: Socket) {
        sock.soTimeout = 15_000
        val input = BufferedInputStream(sock.getInputStream(), 1 shl 16)
        val out = sock.getOutputStream()
        // Chrome essaie souvent d'abord en https:// : on ferme tout de suite (sinon page blanche
        // qui tourne sans fin) et il repasse aussitôt en http://.
        input.mark(1)
        val first = input.read()
        if (first < 'A'.code || first > 'Z'.code) return
        input.reset()
        val req = readRequest(input) ?: return
        sock.soTimeout = 60_000
        val parts = req.path.trim('/').split('/')
        if (parts.firstOrNull() != token) { reply(out, 404, "text/plain", "Code périmé : scannez à nouveau le QR code affiché sur la télé."); return }
        val route = parts.drop(1).joinToString("/")
        when {
            req.method == "GET" && route.isEmpty() -> reply(out, 200, "text/html", page(export != null))
            req.method == "GET" && route == "chaines.m3u" && export != null ->
                reply(out, 200, "audio/x-mpegurl", runCatching { export!!.invoke() }.getOrDefault("#EXTM3U\n"), "attachment; filename=\"chaines-box.m3u\"")
            req.method == "POST" && route == "lien" -> {
                val f = form(readSmall(req))
                val text = f["texte"].orEmpty().trim()
                if (text.isEmpty()) return json(out, false, "Lien vide")
                if (Playlists.isAdultUrl(text) || Playlists.isAdultText(f["nom"].orEmpty())) return json(out, false, "⛔ Contenu pour adultes interdit")
                onItem(Item.Link(text, f["nom"].orEmpty().trim()))
                json(out, true, "✅ Reçu par la box")
            }
            req.method == "POST" && route == "xtream" -> {
                val f = form(readSmall(req))
                val s = f["serveur"].orEmpty().trim(); val u = f["id"].orEmpty().trim(); val p = f["mdp"].orEmpty().trim()
                if (s.isEmpty() || u.isEmpty() || p.isEmpty()) return json(out, false, "Serveur, identifiant et mot de passe sont nécessaires")
                onItem(Item.Xtream(s, u, p, f["nom"].orEmpty().trim()))
                json(out, true, "✅ Compte Xtream reçu par la box")
            }
            (req.method == "PUT" || req.method == "POST") && route == "fichier" -> receiveFile(req, out)
            else -> reply(out, 404, "text/plain", "Page introuvable")
        }
    }

    private fun receiveFile(req: Request, out: OutputStream) {
        val name = safeName(req.query["nom"].orEmpty())
        val len = req.length
        if (len < 0) return json(out, false, "Taille du fichier inconnue")
        if (len == 0L) return json(out, false, "Fichier vide")
        if (Playlists.isAdultText(name)) return json(out, false, "⛔ Contenu pour adultes interdit")
        dir.mkdirs()
        // On garde toujours 30 Mo libres sur la box.
        if (dir.usableSpace in 1 until len + 30_000_000L) {
            drain(req.body, len)
            return json(out, false, "Pas assez de place sur la box (${len / 1_000_000} Mo demandés, ${dir.usableSpace / 1_000_000} Mo libres)")
        }
        val f = freeFile(dir, name)
        val tmp = File(dir, f.name + ".part")
        try {
            tmp.outputStream().use { o ->
                val buf = ByteArray(1 shl 16)
                var left = len
                while (left > 0) {
                    val r = req.body.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (r < 0) break
                    o.write(buf, 0, r)
                    left -= r
                }
                if (left > 0) throw java.io.IOException("Envoi interrompu")
            }
            if (!tmp.renameTo(f)) throw java.io.IOException("Écriture impossible")
        } catch (e: Exception) {
            tmp.delete()
            runCatching { json(out, false, "Envoi interrompu, réessayez") }
            return
        }
        onItem(Item.Upload(f, name))
        json(out, true, "✅ ${f.name} reçu (${human(len)})")
    }

    private fun readRequest(input: InputStream): Request? {
        val head = StringBuilder()
        var last4 = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            head.append(b.toChar())
            last4 = (last4 shl 8) or b
            if (last4 == 0x0d0a0d0a) break
            if (head.length > 32_000) return null
        }
        val lines = String(head.toString().toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8).split("\r\n")
        val first = lines[0].split(' ')
        if (first.size < 2) return null
        val headers = lines.drop(1).filter { ':' in it }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val target = first[1]
        return Request(first[0].uppercase(), target.substringBefore('?'), form(target.substringAfter('?', "")), headers, input)
    }

    private fun readSmall(req: Request): String {
        val len = req.length.coerceIn(0, 200_000).toInt()
        val buf = ByteArray(len)
        var off = 0
        while (off < len) { val r = req.body.read(buf, off, len - off); if (r < 0) break; off += r }
        return String(buf, 0, off, Charsets.UTF_8)
    }

    private fun drain(input: InputStream, len: Long) {
        val buf = ByteArray(1 shl 16); var left = len
        while (left > 0) { val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (r < 0) break; left -= r }
    }

    private fun json(out: OutputStream, ok: Boolean, msg: String) =
        reply(out, if (ok) 200 else 400, "application/json", "{\"ok\":$ok,\"msg\":\"${jsonText(msg)}\"}")

    private fun reply(out: OutputStream, code: Int, type: String, body: String, disposition: String? = null) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val status = when (code) { 200 -> "OK"; 400 -> "Bad Request"; else -> "Not Found" }
        val head = "HTTP/1.1 $code $status\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
            (disposition?.let { "Content-Disposition: $it\r\n" } ?: "") + "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.UTF_8)); out.write(bytes); out.flush()
    }

    companion object {
        const val FIRST_PORT = 8095
        private val ALPHABET = ('a'..'z') + ('0'..'9')

        private fun jsonText(v: String) = buildString {
            for (ch in v) when {
                ch == '"' || ch == '\\' -> append('\\').append(ch)
                ch < ' ' -> append(String.format("\\u%04x", ch.code))
                else -> append(ch)
            }
        }

        fun form(s: String): Map<String, String> = s.split('&').filter { '=' in it }.associate {
            dec(it.substringBefore('=')) to dec(it.substringAfter('='))
        }

        private fun dec(v: String) = runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)

        /** « film.ts », sinon « film (2).ts »… : jamais un fichier déjà reçu écrasé. */
        fun freeFile(dir: File, name: String): File {
            var f = File(dir, name)
            var n = 2
            val base = name.substringBeforeLast('.')
            while (f.exists()) { f = File(dir, base + " ($n)" + name.substring(base.length)); n++ }
            return f
        }

        /** Nom de fichier sans chemin ni caractère interdit. */
        fun safeName(raw: String): String {
            val n = raw.substringAfterLast('/').substringAfterLast('\\').replace(Regex("""[^\p{L}\p{N} ._()\-]"""), "_").trim().trimStart('.')
            return n.take(80).ifBlank { "fichier.m3u" }
        }

        fun human(n: Long): String = when {
            n >= 1_000_000_000 -> String.format(java.util.Locale.FRANCE, "%.1f Go", n / 1e9)
            n >= 1_000_000 -> "${n / 1_000_000} Mo"
            else -> "${(n / 1000).coerceAtLeast(1)} Ko"
        }

        /** Adresse de la box sur le Wi-Fi / câble. */
        fun lanIp(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()

        /** Fichier reçu : vidéo (.ts, .mp4…) ou liste de chaînes ? Regarde le contenu, pas seulement le nom. */
        fun isVideo(f: File): Boolean {
            val head = ByteArray(189)
            val n = runCatching { f.inputStream().use { it.read(head) } }.getOrDefault(0)
            // Flux MPEG-TS : octet 0x47 tous les 188 octets.
            if (n >= 189 && head[0] == 0x47.toByte() && head[188] == 0x47.toByte()) return true
            val text = n > 0 && String(head, 0, n, Charsets.ISO_8859_1).trimStart('\uFEFF', ' ', '\r', '\n', '\t').let {
                it.startsWith("#EXT", true) || it.startsWith("{") || it.startsWith("[") || it.startsWith("http", true) || it.startsWith("PK") || it.startsWith("\u001f\u008b")
            }
            return !text && StreamUrl.isDirectVideo(f.name)
        }

        /** Page web affichée sur le téléphone. */
        fun page(withExport: Boolean): String = """
<!doctype html><html lang="fr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Envoyer à la box</title>
<style>
body{font-family:system-ui,sans-serif;background:#101418;color:#eee;margin:0;padding:16px;max-width:640px;margin:auto}
h1{font-size:20px;margin:4px 0 14px}h2{font-size:16px;margin:0 0 8px;color:#7fd1ff}
.c{background:#1c232b;border-radius:12px;padding:14px;margin-bottom:14px}
input,textarea{width:100%;box-sizing:border-box;padding:11px;margin:4px 0 8px;border-radius:8px;border:1px solid #3a4652;background:#0d1115;color:#fff;font-size:16px}
textarea{min-height:90px}
button,.b{display:block;width:100%;padding:13px;border:0;border-radius:8px;background:#1e88e5;color:#fff;font-size:16px;font-weight:bold;text-align:center;text-decoration:none}
.m{margin-top:8px;font-size:14px;white-space:pre-wrap}.ok{color:#7ee07e}.ko{color:#ff8a80}
.f{font-size:14px;margin:6px 0}progress{width:100%;height:14px}
</style></head><body>
<h1>📺 Envoyer à la box</h1>
<div class="c"><h2>🔗 Lien M3U ou code</h2>
<textarea id="t" placeholder="Collez un ou plusieurs liens M3U, un lien de chaîne, ou le message de votre fournisseur (Xtream / Smarters)"></textarea>
<input id="tn" placeholder="Nom (facultatif)">
<button onclick="lien()">Envoyer le lien</button><div id="tm" class="m"></div></div>
<div class="c"><h2>🔑 Compte Xtream</h2>
<input id="xs" placeholder="Serveur (ex. http://serveur.com:8080)" autocapitalize="off" autocorrect="off">
<input id="xu" placeholder="Identifiant" autocapitalize="off" autocorrect="off">
<input id="xp" placeholder="Mot de passe" autocapitalize="off" autocorrect="off">
<input id="xn" placeholder="Nom (facultatif)">
<button onclick="xt()">Envoyer le compte</button><div id="xm" class="m"></div></div>
<div class="c"><h2>📄 Fichiers M3U ou TS</h2>
<input id="fi" type="file" multiple>
<button onclick="up()">Envoyer les fichiers</button><div id="fl"></div></div>
${if (withExport) """<div class="c"><h2>📥 Chaînes de la box</h2><a class="b" href="chaines.m3u" download>Télécharger sur le téléphone</a></div>""" else ""}
<script>
function msg(id,ok,t){var e=document.getElementById(id);e.className='m '+(ok?'ok':'ko');e.textContent=t}
function post(path,data,id,done){var x=new XMLHttpRequest();x.open('POST',path);x.setRequestHeader('Content-Type','application/x-www-form-urlencoded');
x.onload=function(){var r={ok:false,msg:'Erreur'};try{r=JSON.parse(x.responseText)}catch(e){}msg(id,r.ok,r.msg);if(r.ok&&done)done()};
x.onerror=function(){msg(id,false,'La box ne répond plus : même Wi-Fi ? QR code encore affiché ?')};x.send(new URLSearchParams(data).toString())}
function v(i){return document.getElementById(i).value}
function lien(){if(!v('t').trim())return msg('tm',false,'Collez un lien');post('lien',{texte:v('t'),nom:v('tn')},'tm',function(){document.getElementById('t').value=''})}
function xt(){post('xtream',{serveur:v('xs'),id:v('xu'),mdp:v('xp'),nom:v('xn')},'xm')}
function up(){var fs=Array.prototype.slice.call(document.getElementById('fi').files);if(!fs.length)return;var l=document.getElementById('fl');l.innerHTML='';
var rows=fs.map(function(f){var d=document.createElement('div');d.className='f';d.innerHTML='<div></div><progress max="100" value="0"></progress>';d.firstChild.textContent=f.name;l.appendChild(d);return d});
(function next(i){if(i>=fs.length)return;var f=fs[i],d=rows[i],p=d.lastChild,x=new XMLHttpRequest();
x.open('PUT','fichier?nom='+encodeURIComponent(f.name));x.upload.onprogress=function(e){if(e.lengthComputable)p.value=e.loaded*100/e.total};
x.onload=function(){var r={ok:false,msg:'Erreur'};try{r=JSON.parse(x.responseText)}catch(e){}p.value=100;d.firstChild.textContent=r.msg;d.firstChild.className=r.ok?'ok':'ko';next(i+1)};
x.onerror=function(){d.firstChild.textContent=f.name+' : envoi interrompu';d.firstChild.className='ko';next(i+1)};x.send(f)})(0)}
</script></body></html>
"""
    }
}
