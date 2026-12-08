package com.tvlibre.app

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Code d'activation demandé à la première ouverture (codes donnés par l'auteur de l'appli).
 * Code = 10 chiffres « SSSS-CCCCCC » : numéro + contrôle calculé avec un secret
 * (HMAC-SHA256, voir generer-codes.py). Un code marche sur plusieurs télés et box.
 * Le secret n'est pas dans le code source : il vient du secret GitHub TVLIBRE_CODE_SECRET.
 */
object Activation {
    fun digits(s: String) = s.filter { it in '0'..'9' }

    fun check(secret: String, serial: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
        val d = mac.doFinal(("TVL$serial").toByteArray())
        val n = ((d[0].toLong() and 0xFF) shl 24) or ((d[1].toLong() and 0xFF) shl 16) or ((d[2].toLong() and 0xFF) shl 8) or (d[3].toLong() and 0xFF)
        return (n % 1_000_000).toString().padStart(6, '0')
    }

    fun make(secret: String, number: Int): String {
        val serial = number.toString().padStart(4, '0')
        return "$serial-${check(secret, serial)}"
    }

    fun valid(secret: String, code: String): Boolean {
        val c = digits(code)
        return c.length == 10 && check(secret, c.take(4)) == c.drop(4)
    }

    /** Sans secret (version compilée ailleurs que sur GitHub) : pas de code demandé. */
    fun needed(secret: String) = secret.isNotBlank()
}
