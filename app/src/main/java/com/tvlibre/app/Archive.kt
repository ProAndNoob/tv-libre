package com.tvlibre.app

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** Playlists envoyées dans un fichier .zip ou .gz : on les extrait (toutes les listes du zip). */
object Archive {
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
                    if (Regex("""\.(m3u8?|txt)$""").containsMatchIn(name) || name.substringAfterLast('/').indexOf('.') < 0) {
                        out.append(text(data)).append('\n')
                    } else if (name.endsWith(".zip") || name.endsWith(".gz")) {
                        out.append(text(data)).append('\n')
                    }
                }
            }
            out.toString()
        }
        // 1F 8B : fichier .gz
        bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte() ->
            text(GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() })
        else -> String(bytes, Charsets.UTF_8)
    }
}
