package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class VlcLibTest {
    @Test
    fun unzipKeepsOnlyVlcLibrariesFlat() {
        val tmp = createTempDir("vlc")
        val zip = File(tmp, "v.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            for ((name, body) in listOf("libvlc.so" to "A", "jni/armeabi-v7a/libvlcjni.so" to "B", "evil.sh" to "C")) {
                z.putNextEntry(ZipEntry(name)); z.write(body.toByteArray()); z.closeEntry()
            }
        }
        val out = File(tmp, "out").apply { mkdirs() }
        VlcLib.unzip(zip, out)
        assertEquals("A", File(out, "libvlc.so").readText())
        assertEquals("B", File(out, "libvlcjni.so").readText())
        assertFalse(File(out, "evil.sh").exists())
        tmp.deleteRecursively()
    }

    @Test
    fun urlMatchesWorkflowName() {
        assertEquals(
            "https://github.com/ProAndNoob/tv-libre/releases/download/vlc/libvlc-3.6.5-armeabi-v7a.zip",
            VlcLib.URL_ZIP
        )
    }
}

class CleanupTest {
    @Test
    fun onlyOldFilesAreListed() {
        val d = kotlin.io.path.createTempDirectory("c").toFile()
        val old = File(d, "old.apk").apply { writeText("x"); setLastModified(1_000) }
        val fresh = File(d, "new.apk").apply { writeText("x") }
        val got = Cleanup.oldFiles(d, System.currentTimeMillis() - 600_000)
        assertEquals(listOf(old), got)
        assertFalse(got.contains(fresh))
        d.deleteRecursively()
    }
}
