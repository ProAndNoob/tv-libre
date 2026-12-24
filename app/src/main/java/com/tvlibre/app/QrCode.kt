package com.tvlibre.app

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** QR code (bibliothèque ZXing) : cases noires / blanches, puis image affichée sur la télé. */
object QrCode {
    /**
     * Correction « L » : moins de cases, donc des cases plus grosses à l'écran, lues de plus loin
     * par l'appareil photo (l'écran d'une télé ne se salit pas). Marge blanche de 4 cases (norme).
     */
    /** Cases du QR code, marge comprise : [y][x] = true pour une case noire. */
    fun matrix(text: String): Array<BooleanArray> {
        val hints = mapOf(EncodeHintType.MARGIN to 4, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.CHARACTER_SET to "UTF-8")
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        return Array(m.height) { y -> BooleanArray(m.width) { x -> m.get(x, y) } }
    }

    /** Image du QR code, [size] pixels de côté environ (cases nettes, sans flou). */
    fun bitmap(text: String, size: Int): android.graphics.Bitmap {
        val m = matrix(text)
        val n = m.size
        val cell = (size / n).coerceAtLeast(2)
        val px = IntArray(n * cell * n * cell)
        for (y in 0 until n * cell) for (x in 0 until n * cell) {
            px[y * n * cell + x] = if (m[y / cell][x / cell]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        return android.graphics.Bitmap.createBitmap(px, n * cell, n * cell, android.graphics.Bitmap.Config.ARGB_8888)
    }
}
