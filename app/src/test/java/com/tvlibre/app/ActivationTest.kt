package com.tvlibre.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivationTest {
    private val secret = "0123456789abcdef0123456789abcdef"

    @Test fun codesValides() {
        for (n in listOf(0, 1, 42, 9999)) {
            val c = Activation.make(secret, n)
            assertTrue(c, Activation.valid(secret, c))
            assertTrue(Activation.valid(secret, " " + c.replace("-", " ") + " ")) // tapé avec des espaces
            assertTrue(Activation.valid(secret, Activation.digits(c)))
        }
    }

    @Test fun codesFaux() {
        val c = Activation.digits(Activation.make(secret, 7))
        val wrong = c.dropLast(1) + ((c.last() - '0' + 1) % 10)
        assertFalse(Activation.valid(secret, wrong))
        assertFalse(Activation.valid(secret, "1234"))
        assertFalse(Activation.valid(secret, ""))
        assertFalse(Activation.valid("autre-secret", c))
    }

    // Même résultat que generer-codes.py (Python) pour ce secret de test.
    @Test fun memeCalculQueLeScript() = assertEquals(PY, Activation.make(secret, 12))

    companion object { const val PY = "0012-147126" }
}
