package com.tvlibre.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Ouverture animée (18 s) : des téléviseurs arrivent, leurs écrans prennent le drapeau
 * algérien, ils se rejoignent en un seul grand téléviseur au drapeau flottant, puis le nom
 * de l'appli s'écrit. Dessin entièrement fait par l'appli (aucune image).
 */
class IntroView(ctx: Context, private val title: String, private val onEnd: () -> Unit) : View(ctx), Intro {
    companion object {
        const val DURATION = 18_000L
        val GREEN = Color.rgb(0, 98, 51)
        val RED = Color.rgb(210, 16, 52)
        private const val N = 6
    }

    private var start = 0L
    private var ended = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    private val rnd = java.util.Random(7)
    private val stars = List(90) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat(), 0.5f + rnd.nextFloat() * 2f, rnd.nextFloat() * 6f) }
    // Point de départ de chaque téléviseur (hors de l'écran), en fraction de l'écran.
    private val from = List(N) { i -> val a = 2 * PI * i / N + 0.4; floatArrayOf((0.5 + 0.9 * cos(a)).toFloat(), (0.5 + 0.9 * sin(a)).toFloat()) }

    init { setBackgroundColor(Color.rgb(6, 10, 16)) }

    override val duration = DURATION

    override fun skip() { if (!ended) { ended = true; onEnd() } }

    private fun ease(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    private fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start = SystemClock.uptimeMillis()
    }

    override fun onDraw(c: Canvas) {
        val ms = SystemClock.uptimeMillis() - start
        val t = ms / 1000f
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) { postInvalidateOnAnimation(); return }
        val u = min(w, h)

        // Fond : ciel étoilé qui scintille, lueur verte au centre.
        p.shader = RadialGradient(w / 2, h / 2, max(w, h) * 0.7f, intArrayOf(Color.argb(120, 0, 98, 51), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
        stars.forEach { s ->
            p.color = Color.argb((120 + 120 * sin(t * 2 + s[3])).toInt().coerceIn(0, 255), 255, 255, 255)
            c.drawCircle(s[0] * w, s[1] * h, s[2], p)
        }

        val grid = gridRects(w, h, u)
        val merge = ease(seg(t, 7f, 11f))     // fusion des téléviseurs
        val flagOn = ease(seg(t, 3f, 6.5f))   // drapeau qui remplit les écrans
        val big = RectF(w / 2 - u * 0.62f, h / 2 - u * 0.36f - u * 0.06f, w / 2 + u * 0.62f, h / 2 + u * 0.36f - u * 0.06f).let { r ->
            // Le grand téléviseur reste dans l'écran (téléphone en portrait aussi).
            val s = min(1f, (w * 0.92f) / r.width()); val cx = r.centerX(); val cy = r.centerY()
            RectF(cx - r.width() / 2 * s, cy - r.height() / 2 * s, cx + r.width() / 2 * s, cy + r.height() / 2 * s)
        }

        if (merge < 1f) {
            for (i in 0 until N) {
                val arrive = ease(seg(t, i * 0.3f, 1.6f + i * 0.3f))
                val g = grid[i]
                val fx = from[i][0] * w; val fy = from[i][1] * h
                var cx = fx + (g.centerX() - fx) * arrive
                var cy = fy + (g.centerY() - fy) * arrive
                var sw = g.width(); var sh = g.height()
                // Fusion : chaque téléviseur file vers le centre et se fond dans le grand.
                cx += (big.centerX() - cx) * merge; cy += (big.centerY() - cy) * merge
                sw += (big.width() - sw) * merge; sh += (big.height() - sh) * merge
                val r = RectF(cx - sw / 2, cy - sh / 2, cx + sw / 2, cy + sh / 2)
                val alpha = ((1f - merge * 0.85f) * 255 * arrive).toInt()
                val tilt = (1f - arrive) * (if (i % 2 == 0) 25f else -25f)
                c.save(); c.rotate(tilt, r.centerX(), r.centerY())
                drawTv(c, r, alpha, t, flagOn * seg(t, 3f + i * 0.35f, 4.5f + i * 0.35f).let { ease(it) }, i)
                c.restore()
            }
        }
        if (merge > 0f) {
            val a = (255 * merge).toInt()
            val pulse = 1f + 0.015f * sin(t * 3f) * seg(t, 11f, 12f)
            val r = RectF(big.centerX() - big.width() / 2 * pulse, big.centerY() - big.height() / 2 * pulse, big.centerX() + big.width() / 2 * pulse, big.centerY() + big.height() / 2 * pulse)
            // Halo derrière le grand téléviseur.
            p.shader = RadialGradient(r.centerX(), r.centerY(), r.width() * 0.75f, intArrayOf(Color.argb((90 * merge).toInt(), 255, 255, 255), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawCircle(r.centerX(), r.centerY(), r.width() * 0.75f, p); p.shader = null
            drawTv(c, r, a, t, 1f, -1)
        }

        // Nom de l'appli, lettre par lettre, avec un trait vert / blanc / rouge.
        val nameT = seg(t, 12.5f, 15.5f)
        if (nameT > 0f) {
            val shown = (title.length * nameT).toInt().coerceAtMost(title.length)
            text.textSize = u * 0.11f
            text.setShadowLayer(u * 0.02f, 0f, 0f, GREEN)
            val y = min(h - u * 0.08f, big.bottom + u * 0.2f)
            c.drawText(title.substring(0, shown), w / 2, y, text)
            val lw = text.measureText(title) * ease(nameT)
            val ly = y + u * 0.035f
            p.shader = LinearGradient(w / 2 - lw / 2, 0f, w / 2 + lw / 2, 0f, intArrayOf(GREEN, Color.WHITE, RED), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(w / 2 - lw / 2, ly, w / 2 + lw / 2, ly + u * 0.012f), 6f, 6f, p); p.shader = null
        }

        // Fondu final.
        val out = seg(t, 17f, 18f)
        if (out > 0f) { p.color = Color.argb((255 * out).toInt(), 6, 10, 16); c.drawRect(0f, 0f, w, h, p) }

        if (ms >= DURATION) skip() else postInvalidateOnAnimation()
    }

    /** 6 téléviseurs en 3 × 2 autour du centre. */
    private fun gridRects(w: Float, h: Float, u: Float): List<RectF> {
        val tw = min(w / 3.6f, u * 0.42f); val th = tw * 0.62f
        val gx = tw * 0.18f; val gy = th * 0.35f
        val left = w / 2 - (3 * tw + 2 * gx) / 2
        val top = h / 2 - (2 * th + gy) / 2 - u * 0.05f
        return List(N) { i ->
            val col = i % 3; val row = i / 3
            val x = left + col * (tw + gx); val y = top + row * (th + gy)
            RectF(x, y, x + tw, y + th)
        }
    }

    /** Téléviseur : cadre, pied, écran (neige puis drapeau algérien flottant). */
    private fun drawTv(c: Canvas, r: RectF, alpha: Int, t: Float, flag: Float, seed: Int) {
        if (alpha <= 0) return
        val k = r.width()
        // Pied
        p.color = Color.argb(alpha, 40, 46, 56)
        c.drawRect(r.centerX() - k * 0.04f, r.bottom, r.centerX() + k * 0.04f, r.bottom + k * 0.07f, p)
        c.drawRoundRect(RectF(r.centerX() - k * 0.16f, r.bottom + k * 0.06f, r.centerX() + k * 0.16f, r.bottom + k * 0.09f), k * 0.02f, k * 0.02f, p)
        // Cadre
        p.color = Color.argb(alpha, 28, 32, 40)
        c.drawRoundRect(r, k * 0.04f, k * 0.04f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = max(2f, k * 0.008f)
        p.color = Color.argb(alpha, 25, 194, 160)
        c.drawRoundRect(r, k * 0.04f, k * 0.04f, p)
        p.style = Paint.Style.FILL
        val screen = RectF(r.left + k * 0.04f, r.top + k * 0.04f, r.right - k * 0.04f, r.bottom - k * 0.04f)
        c.save(); c.clipRect(screen)
        // Neige (avant le drapeau)
        if (flag < 1f) {
            val n = 60
            val rr = java.util.Random((t * 12).toInt().toLong() * 31 + seed)
            p.color = Color.argb(alpha, 20, 22, 26); c.drawRect(screen, p)
            for (j in 0 until n) {
                val g = 60 + rr.nextInt(180)
                p.color = Color.argb(alpha, g, g, g)
                val x = screen.left + rr.nextFloat() * screen.width(); val y = screen.top + rr.nextFloat() * screen.height()
                c.drawRect(x, y, x + k * 0.03f, y + k * 0.012f, p)
            }
        }
        if (flag > 0f) {
            // Le drapeau se déroule de gauche à droite.
            c.clipRect(screen.left, screen.top, screen.left + screen.width() * flag, screen.bottom)
            drawFlag(c, screen, alpha, t)
        }
        c.restore()
        // Reflet sur l'écran
        p.shader = LinearGradient(screen.left, screen.top, screen.left, screen.bottom, Color.argb((alpha * 0.18f).toInt(), 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(screen.left, screen.top, screen.right, screen.top + screen.height() * 0.4f, p); p.shader = null
    }

    /** Drapeau algérien qui ondule : vert / blanc, croissant et étoile rouges. */
    private fun drawFlag(c: Canvas, s: RectF, alpha: Int, t: Float) {
        val strips = 24
        val sw = s.width() / strips
        val amp = s.height() * 0.035f
        for (i in 0 until strips) {
            val x = s.left + i * sw
            val dy = amp * sin(t * 4f + i * 0.5f)
            val shade = 0.85f + 0.15f * cos(t * 4f + i * 0.5f)
            val base = if (x + sw / 2 < s.centerX()) GREEN else Color.WHITE
            p.color = Color.argb(alpha, (Color.red(base) * shade).toInt(), (Color.green(base) * shade).toInt(), (Color.blue(base) * shade).toInt())
            c.drawRect(x, s.top + dy - amp, x + sw + 1, s.bottom + dy + amp, p)
        }
        val cx = s.centerX(); val cy = s.centerY() + amp * sin(t * 4f + strips / 2 * 0.5f)
        val rOut = s.height() * 0.25f
        // Croissant : grand disque moins un disque décalé vers la droite.
        val moon = Path().apply { addCircle(cx, cy, rOut, Path.Direction.CW) }
        val cut = Path().apply { addCircle(cx + rOut * 0.25f, cy, rOut * 0.8f, Path.Direction.CW) }
        moon.op(cut, Path.Op.DIFFERENCE)
        p.color = Color.argb(alpha, Color.red(RED), Color.green(RED), Color.blue(RED))
        c.drawPath(moon, p)
        c.drawPath(star(cx + rOut * 0.3f, cy, rOut * 0.42f), p)
    }

    private fun star(cx: Float, cy: Float, r: Float): Path = Path().apply {
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) r else r * 0.4f
            val a = -PI / 2 + i * PI / 5 + PI / 10 // pointe vers la gauche, comme sur le drapeau
            val x = cx + (rad * cos(a)).toFloat(); val y = cy + (rad * sin(a)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}
