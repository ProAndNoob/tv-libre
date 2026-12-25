package com.tvlibre.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/** Codes Mondiva à durée : mêmes codes que la page de l'auteur, durée et date infalsifiables, date reculée sans effet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TimeCodesTest {
    private val k = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
    private val hour = 3_600_000L
    private val start = 1_767_225_600_000L + 8735L * hour // 31/12/2026 0h (Algérie)
    private val old = TimeCodes.key

    @Before fun setUp() { TimeCodes.key = k; TimeCodes.netOffset = null }
    @After fun tearDown() { TimeCodes.key = old; TimeCodes.netOffset = null }

    @Test fun sameCodesAsAuthorPage() {
        // Valeurs données par la page « Créer un code Mondiva » avec la même clé d'essai.
        val page = mapOf(
            TimeCodes.Kind.TRIAL to "0660004238240303", TimeCodes.Kind.MONTH1 to "6226993784258709",
            TimeCodes.Kind.MONTH3 to "4460340579177199", TimeCodes.Kind.MONTH6 to "1276202309329944",
            TimeCodes.Kind.YEAR1 to "8586798732503720",
        )
        for ((kind, code) in page) {
            assertEquals(code, TimeCodes.encode(kind, start, 517))
            val c = TimeCodes.decode("${code.substring(0, 4)}-${code.substring(4, 8)}-${code.substring(8, 12)}-${code.substring(12)}")!!
            assertEquals(kind, c.kind); assertEquals(start, c.start); assertEquals(517, c.serial)
        }
    }

    @Test fun durations() {
        val c = { kind: TimeCodes.Kind -> TimeCodes.dateText(TimeCodes.decode(TimeCodes.encode(kind, start, 1))!!.end) }
        assertEquals("01/01/2027 à 0h", c(TimeCodes.Kind.TRIAL))
        assertEquals("31/01/2027 à 0h", c(TimeCodes.Kind.MONTH1))
        assertEquals("31/03/2027 à 0h", c(TimeCodes.Kind.MONTH3))
        assertEquals("30/06/2027 à 0h", c(TimeCodes.Kind.MONTH6))
        assertEquals("31/12/2027 à 0h", c(TimeCodes.Kind.YEAR1))
    }

    @Test fun changedDigitOrOtherKeyRefused() {
        val code = TimeCodes.encode(TimeCodes.Kind.YEAR1, start, 3)
        for (i in code.indices) for (d in '0'..'9') {
            val s = code.substring(0, i) + d + code.substring(i + 1)
            if (s != code) assertNull(s, TimeCodes.decode(s))
        }
        assertNull(TimeCodes.decode(code, "ff" + k.drop(2)))
        assertNull(TimeCodes.decode(code, ""))
        assertNull(TimeCodes.decode("1234-5678-9012"))
    }

    @Test fun deviceDateMovedBackDoesNotExtend() {
        val dir = Files.createTempDirectory("heure").toFile()
        var device = start + 40 * 24 * hour
        val clock = TimeCodes.Clock(dir) { device }
        assertEquals(device, clock.now())
        device = start // date de l'appareil reculée à la main
        assertTrue(clock.now() >= start + 40 * 24 * hour)
        // L'heure d'Internet passe avant celle de l'appareil.
        clock.setNetTime(start + 50 * 24 * hour)
        assertEquals(start + 50 * 24 * hour, clock.now())
        dir.deleteRecursively()
    }

    @Test fun storeActivatedOnlyDuringPeriod() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val store = ProStore(ctx)
        File(store.dir, "heure-vue").delete()
        val now = System.currentTimeMillis()
        val running = TimeCodes.encode(TimeCodes.Kind.MONTH1, now - now % hour - 24 * hour, 9)
        store.codeHash = TimeCodes.PREFIX + running
        assertTrue(store.activated)
        assertNotNull(store.timeCode())

        val ended = TimeCodes.encode(TimeCodes.Kind.TRIAL, now - now % hour - 48 * hour, 9)
        store.codeHash = TimeCodes.PREFIX + ended
        assertFalse(store.activated)
        assertTrue(store.expired())
        assertEquals(TimeCodes.PREFIX + ended, store.codeHash) // gardé pour dire « abonnement terminé »

        val later = TimeCodes.encode(TimeCodes.Kind.TRIAL, now - now % hour + 72 * hour, 9)
        store.codeHash = TimeCodes.PREFIX + later
        assertFalse(store.activated)

        store.codeHash = TimeCodes.PREFIX + "1234567890123456"
        assertFalse(store.activated)
        store.codeHash = ""
    }
}
