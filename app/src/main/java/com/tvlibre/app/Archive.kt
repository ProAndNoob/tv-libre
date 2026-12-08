package com.tvlibre.app

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** Playlists envoyées dans un fichier .zip ou .gz : on les extrait (toutes les listes du zip). */
object Archive {
    /** Flux décompressé (.gz, .zip -> premier fichier) ou tel quel : pour les gros guides XMLTV. */
    fun stream(input: java.io.InputStream): java.io.InputStream {
        val s = if (input.markSupported()) input else java.io.BufferedInputStream(input)
        s.mark(4)
        val b0 = s.read()
        val b1 = s.read()
        s.reset()
        return when {
            b0 == 0x1f && b1 == 0x8b -> stream(java.io.BufferedInputStream(GZIPInputStream(s, 1 shl 16)))
            b0 == 'P'.code && b1 == 'K'.code -> {
                val zip = ZipInputStream(s)
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (!e.isDirectory && !e.name.startsWith("__MACOSX")) return java.io.BufferedInputStream(zip)
                }
                zip
            }
            else -> s
        }
    }

    fun text(bytes: ByteArray): String = when {
        // "PK" : fichier zip -> toutes les listes (.m3u, .m3u8, .txt…) mises bout à bout.
        bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() -> {
            val out = StringBuilder()
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name.lowercase()
                    if (e.isDirectory || name.startsWith("__macosx")) continue
                    val data = zip.readBytes()
                    if (Regex("""\.(m3u8?|txt|json|zip|gz)$""").containsMatchIn(name) || name.substringAfterLast('/').indexOf('.') < 0) {
                        // Liste JSON dans le zip : convertie en M3U pour se mettre bout à bout avec les autres.
                        val t = text(data)
                        out.append(if (JsonPlaylist.looksLikeJson(t)) M3uParser.write(JsonPlaylist.parse(t)) else t).append('\n')
                    }
                }
            }
            out.toString()
        }
        // 1F 8B : fichier .gz
        bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte() ->
            text(GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() })
        // Fichiers enregistrés par le Bloc-notes de Windows (UTF-16) ou avec une marque BOM.
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        else -> String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
    }
}
