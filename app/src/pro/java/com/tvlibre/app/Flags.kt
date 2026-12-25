package com.tvlibre.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Drapeaux du monde, dessinés en formes simples (aucune image) pour l'ouverture de Mondiva.
 * Israël n'en fait pas partie (choix de l'auteur, comme partout dans l'appli).
 */
object Flags {
    /** Pièce d'un drapeau : bandes verticales / horizontales (poids), puis emblèmes. */
    class Flag(val name: String, val vertical: Boolean, val bands: IntArray, val weights: FloatArray? = null, val marks: List<Mark> = emptyList())

    sealed class Mark {
        class Disc(val color: Int, val x: Float, val y: Float, val r: Float) : Mark()
        class Star(val color: Int, val x: Float, val y: Float, val r: Float) : Mark()
        class Crescent(val color: Int, val x: Float, val y: Float, val r: Float, val toRight: Boolean = true) : Mark()
        class Cross(val color: Int, val x: Float, val y: Float, val t: Float, val nordic: Boolean) : Mark()
        class Diamond(val color: Int, val sx: Float, val sy: Float) : Mark()
        class Triangle(val color: Int, val depth: Float) : Mark()
        class Box(val color: Int, val l: Float, val t: Float, val r: Float, val b: Float) : Mark()
        class Zigzag(val color: Int, val x: Float, val teeth: Int) : Mark()
    }

    private fun c(hex: Long) = hex.toInt() or 0xFF000000.toInt()
    private val GREEN = c(0x006233); private val RED = c(0xD21034); private val WHITE = Color.WHITE
    private val BLUE = c(0x0055A4); private val YELLOW = c(0xFCD116); private val BLACK = c(0x111111)

    private fun v(name: String, vararg b: Int, w: FloatArray? = null, m: List<Mark> = emptyList()) = Flag(name, true, b, w, m)
    private fun hz(name: String, vararg b: Int, w: FloatArray? = null, m: List<Mark> = emptyList()) = Flag(name, false, b, w, m)

    val ALL: List<Flag> = listOf(
        v("Algérie", GREEN, WHITE, m = listOf(Mark.Crescent(RED, 0.5f, 0.5f, 0.25f), Mark.Star(RED, 0.56f, 0.5f, 0.1f))),
        v("France", c(0x0055A4), WHITE, c(0xEF4135)),
        hz("Brésil", c(0x009C3B), m = listOf(Mark.Diamond(c(0xFFDF00), 0.42f, 0.4f), Mark.Disc(c(0x002776), 0.5f, 0.5f, 0.2f))),
        hz("Maroc", c(0xC1272D), m = listOf(Mark.Star(c(0x006233), 0.5f, 0.5f, 0.22f))),
        hz("Argentine", c(0x74ACDF), WHITE, c(0x74ACDF), m = listOf(Mark.Disc(c(0xF6B40E), 0.5f, 0.5f, 0.09f))),
        hz("Allemagne", BLACK, c(0xDD0000), c(0xFFCE00)),
        hz("Tunisie", c(0xE70013), m = listOf(Mark.Disc(WHITE, 0.5f, 0.5f, 0.25f), Mark.Crescent(c(0xE70013), 0.5f, 0.5f, 0.19f), Mark.Star(c(0xE70013), 0.55f, 0.5f, 0.09f))),
        v("Italie", c(0x009246), WHITE, c(0xCE2B37)),
        hz("Espagne", c(0xAA151B), c(0xF1BF00), c(0xAA151B), w = floatArrayOf(1f, 2f, 1f)),
        v("Sénégal", c(0x00853F), YELLOW, c(0xE31B23), m = listOf(Mark.Star(c(0x00853F), 0.5f, 0.5f, 0.14f))),
        hz("Japon", WHITE, m = listOf(Mark.Disc(c(0xBC002D), 0.5f, 0.5f, 0.3f))),
        v("Portugal", c(0x046A38), c(0xDA291C), w = floatArrayOf(2f, 3f), m = listOf(Mark.Disc(c(0xFFE900), 0.4f, 0.5f, 0.2f), Mark.Disc(c(0xDA291C), 0.4f, 0.5f, 0.13f))),
        hz("Égypte", c(0xCE1126), WHITE, BLACK, m = listOf(Mark.Disc(c(0xC09300), 0.5f, 0.5f, 0.08f))),
        v("Belgique", BLACK, c(0xFDDA24), c(0xEF3340)),
        hz("Palestine", BLACK, WHITE, c(0x007A3D), m = listOf(Mark.Triangle(c(0xCE1126), 0.4f))),
        hz("Pays-Bas", c(0xAE1C28), WHITE, c(0x21468B)),
        v("Cameroun", c(0x007A5E), c(0xCE1126), c(0xFCD116), m = listOf(Mark.Star(c(0xFCD116), 0.5f, 0.5f, 0.12f))),
        hz("Turquie", c(0xE30A17), m = listOf(Mark.Crescent(WHITE, 0.4f, 0.5f, 0.25f, toRight = true), Mark.Star(WHITE, 0.55f, 0.5f, 0.1f))),
        hz("Suède", c(0x006AA7), m = listOf(Mark.Cross(c(0xFECC00), 0.37f, 0.5f, 0.2f, nordic = true))),
        v("Mexique", c(0x006847), WHITE, c(0xCE1126), m = listOf(Mark.Disc(c(0x8C6239), 0.5f, 0.5f, 0.11f))),
        hz("Arabie saoudite", c(0x006C35), m = listOf(Mark.Box(WHITE, 0.25f, 0.62f, 0.75f, 0.67f))),
        v("Côte d'Ivoire", c(0xF77F00), WHITE, c(0x009E60)),
        hz("Colombie", c(0xFCD116), c(0x003893), c(0xCE1126), w = floatArrayOf(2f, 1f, 1f)),
        hz("Qatar", c(0x8A1538), m = listOf(Mark.Box(WHITE, 0f, 0f, 0.3f, 1f), Mark.Zigzag(WHITE, 0.3f, 9))),
        hz("Suisse", c(0xDA291C), m = listOf(Mark.Cross(WHITE, 0.5f, 0.5f, 0.12f, nordic = false))),
        hz("Ghana", c(0xCE1126), c(0xFCD116), c(0x006B3F), m = listOf(Mark.Star(BLACK, 0.5f, 0.5f, 0.13f))),
        v("Irlande", c(0x169B62), WHITE, c(0xFF883E)),
        hz("Danemark", c(0xC8102E), m = listOf(Mark.Cross(WHITE, 0.37f, 0.5f, 0.14f, nordic = true))),
        v("Nigeria", c(0x008751), WHITE, c(0x008751)),
        hz("Angleterre", WHITE, m = listOf(Mark.Cross(c(0xCE1124), 0.5f, 0.5f, 0.18f, nordic = false))),
        v("Mali", c(0x14B53A), c(0xFCD116), c(0xCE1126)),
        hz("États-Unis", c(0xB22234), WHITE, c(0xB22234), WHITE, c(0xB22234), WHITE, c(0xB22234), m = listOf(Mark.Box(c(0x3C3B6E), 0f, 0f, 0.42f, 0.57f))),
        hz("Ukraine", c(0x0057B7), c(0xFFD700)),
        hz("Pologne", WHITE, c(0xDC143C)),
        hz("Grèce", c(0x0D5EAF), WHITE, c(0x0D5EAF), WHITE, c(0x0D5EAF), WHITE, c(0x0D5EAF), WHITE, c(0x0D5EAF), m = listOf(Mark.Box(c(0x0D5EAF), 0f, 0f, 0.37f, 0.56f), Mark.Cross(WHITE, 0.185f, 0.28f, 0.11f, nordic = false))),
        v("Guinée", c(0xCE1126), c(0xFCD116), c(0x009460)),
    )

    fun draw(cv: Canvas, f: Flag, r: RectF, p: Paint, path: Path) {
        val n = f.bands.size
        val total = f.weights?.sum() ?: n.toFloat()
        var pos = 0f
        for (i in 0 until n) {
            val wgt = (f.weights?.get(i) ?: 1f) / total
            p.color = f.bands[i]
            if (f.vertical) cv.drawRect(r.left + r.width() * pos, r.top, r.left + r.width() * (pos + wgt) + 1f, r.bottom, p)
            else cv.drawRect(r.left, r.top + r.height() * pos, r.right, r.top + r.height() * (pos + wgt) + 1f, p)
            pos += wgt
        }
        val w = r.width(); val h = r.height()
        for (m in f.marks) when (m) {
            is Mark.Disc -> { p.color = m.color; cv.drawCircle(r.left + w * m.x, r.top + h * m.y, h * m.r, p) }
            is Mark.Star -> { p.color = m.color; cv.drawPath(star(r.left + w * m.x, r.top + h * m.y, h * m.r, path), p) }
            is Mark.Crescent -> {
                val cx = r.left + w * m.x; val cy = r.top + h * m.y; val rr = h * m.r
                path.reset(); path.addCircle(cx, cy, rr, Path.Direction.CW)
                val cut = Path().apply { addCircle(cx + rr * 0.25f, cy, rr * 0.8f, Path.Direction.CW) }
                path.op(cut, Path.Op.DIFFERENCE)
                p.color = m.color; cv.drawPath(path, p)
            }
            is Mark.Cross -> {
                p.color = m.color
                val cx = r.left + w * m.x; val cy = r.top + h * m.y; val t = h * m.t
                if (m.nordic) {
                    cv.drawRect(cx - t / 2, r.top, cx + t / 2, r.bottom, p); cv.drawRect(r.left, cy - t / 2, r.right, cy + t / 2, p)
                } else {
                    val arm = if (m.x == 0.5f && m.y == 0.5f && f.name == "Suisse") h * 0.32f else min(w, h) * 2f
                    cv.drawRect(cx - t / 2, maxOf(r.top, cy - arm), cx + t / 2, minOf(r.bottom, cy + arm), p)
                    val armX = if (f.name == "Suisse") arm else if (f.name == "Grèce") w * 0.185f else w
                    cv.drawRect(maxOf(r.left, cx - armX), cy - t / 2, minOf(r.right, cx + armX), cy + t / 2, p)
                }
            }
            is Mark.Diamond -> {
                path.reset(); val cx = r.centerX(); val cy = r.centerY()
                path.moveTo(cx - w * m.sx, cy); path.lineTo(cx, cy - h * m.sy); path.lineTo(cx + w * m.sx, cy); path.lineTo(cx, cy + h * m.sy); path.close()
                p.color = m.color; cv.drawPath(path, p)
            }
            is Mark.Triangle -> {
                path.reset(); path.moveTo(r.left, r.top); path.lineTo(r.left + w * m.depth, r.centerY()); path.lineTo(r.left, r.bottom); path.close()
                p.color = m.color; cv.drawPath(path, p)
            }
            is Mark.Box -> { p.color = m.color; cv.drawRect(r.left + w * m.l, r.top + h * m.t, r.left + w * m.r, r.top + h * m.b, p) }
            is Mark.Zigzag -> {
                path.reset(); val x = r.left + w * m.x; val tooth = h / m.teeth
                path.moveTo(x, r.top)
                for (i in 0 until m.teeth) { path.lineTo(x + w * 0.08f, r.top + tooth * (i + 0.5f)); path.lineTo(x, r.top + tooth * (i + 1)) }
                path.close()
                p.color = m.color; cv.drawPath(path, p)
            }
        }
    }

    private fun star(cx: Float, cy: Float, r: Float, path: Path): Path {
        path.reset()
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) r else r * 0.4f
            val a = -PI / 2 + i * PI / 5
            val x = cx + (rad * cos(a)).toFloat(); val y = cy + (rad * sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }
}
