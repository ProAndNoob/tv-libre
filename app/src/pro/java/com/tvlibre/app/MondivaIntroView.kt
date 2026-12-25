package com.tvlibre.app

import android.content.Context
import android.graphics.Bitmap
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Ouverture de Mondiva IPTV Pro (20 s), façon générique de Coupe du monde :
 *  0 – 5,5 s   un mur d'écrans s'allume, chacun avec le drapeau d'un pays, la caméra plonge dedans ;
 *  5,5 – 11 s  stade de nuit, supporters qui chantent et agitent leurs drapeaux, le tireur s'élance ;
 *  11 – 16 s   tir, le ballon file en pleine lucarne, le gardien plonge du mauvais côté : « BUT ! »,
 *              confettis, feux d'artifice, le stade explose ;
 *  16 – 20 s   ballon entouré des drapeaux du monde, puis le nom de l'appli.
 * Tout est dessiné par l'appli (aucune image, aucune vraie personne) et la musique (ambiance Ramadan, oud, qanoun, ney, darbouka)
 * est jouée par [MondivaMusic] : l'APK ne grossit presque pas.
 */
class MondivaIntroView(ctx: Context, private val title: String, private val onEnd: () -> Unit) : View(ctx), Intro {
    companion object {
        const val DURATION = 20_000L
        private const val KICK = 11.2f      // le pied touche le ballon
        private const val GOAL = 12.2f      // le ballon est dans le filet
        val GOLD = Color.rgb(246, 196, 64)
        val NAVY = Color.rgb(6, 12, 34)
    }

    override val duration = DURATION
    private var start = 0L
    private var ended = false
    private val music = MondivaMusic()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    private val rnd = java.util.Random(2026)
    private val flags = Flags.ALL
    private val path = Path()

    // Ordre d'allumage des écrans du mur.
    private val wallOrder = (0 until 32).shuffled(java.util.Random(5))

    /** Supporter : x, y (fractions de l'écran), taille, couleur maillot, peau, phase, bras levés, drapeau. */
    private class Fan(val x: Float, val y: Float, val s: Float, val shirt: Int, val skin: Int, val ph: Float, val arms: Boolean, val flag: Int)
    private val fans = ArrayList<Fan>()
    private val flashes = List(40) { floatArrayOf(rnd.nextFloat(), 0.14f + rnd.nextFloat() * 0.34f, rnd.nextFloat() * 10f) }
    private val confetti = List(140) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat(), 0.4f + rnd.nextFloat(), rnd.nextFloat() * 6.3f, rnd.nextInt(6).toFloat()) }
    private val confettiColors = intArrayOf(GOLD, Color.WHITE, Color.rgb(0, 150, 80), Color.rgb(220, 30, 50), Color.rgb(40, 110, 230), Color.rgb(255, 140, 0))

    private var stadium: Bitmap? = null

    init {
        setBackgroundColor(NAVY)
        val shirts = intArrayOf(Color.rgb(0, 122, 61), Color.WHITE, Color.rgb(206, 17, 38), Color.rgb(250, 210, 0), Color.rgb(30, 90, 200),
            Color.rgb(255, 120, 0), Color.rgb(120, 190, 240), Color.rgb(20, 20, 20), Color.rgb(0, 150, 80), Color.rgb(200, 0, 60))
        val skins = intArrayOf(Color.rgb(241, 194, 150), Color.rgb(198, 134, 90), Color.rgb(141, 85, 54), Color.rgb(224, 172, 120), Color.rgb(90, 56, 37))
        // Tribunes derrière le but : 9 rangées, les plus proches en bas (plus grands).
        for (row in 0 until 9) {
            val y = 0.20f + row * 0.034f
            val s = 0.010f + row * 0.0011f
            val n = 34 + row * 2
            for (i in 0 until n) {
                val x = (i + 0.5f + (rnd.nextFloat() - 0.5f) * 0.6f) / n
                fans += Fan(x, y + (rnd.nextFloat() - 0.5f) * 0.01f, s, shirts[rnd.nextInt(shirts.size)], skins[rnd.nextInt(skins.size)],
                    rnd.nextFloat() * 6.3f, rnd.nextInt(3) == 0, if (rnd.nextInt(16) == 0) rnd.nextInt(flags.size) else -1)
            }
        }
    }

    override fun skip() {
        if (ended) return
        ended = true
        music.stop()
        onEnd()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start = SystemClock.uptimeMillis()
        if (!ended) music.play { SystemClock.uptimeMillis() - start }
    }

    override fun onDetachedFromWindow() { music.stop(); super.onDetachedFromWindow() }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) music.stop()
    }

    private fun ease(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    private fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
    private fun argb(a: Float, c: Int) = Color.argb((a.coerceIn(0f, 1f) * Color.alpha(c)).toInt(), Color.red(c), Color.green(c), Color.blue(c))

    override fun onDraw(c: Canvas) {
        val ms = SystemClock.uptimeMillis() - start
        val t = ms / 1000f
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) { postInvalidateOnAnimation(); return }
        val u = min(w, h)

        if (t < 5.7f) drawWall(c, t, w, h, u)
        if (t >= 5.2f) {
            c.saveLayerAlpha(0f, 0f, w, h, (255 * seg(t, 5.2f, 5.8f)).toInt())
            drawStadium(c, t, w, h, u)
            c.restore()
        }
        // Éclair blanc au passage dans l'écran.
        val flash = 1f - abs(t - 5.45f) / 0.35f
        if (flash > 0f) { p.color = argb(flash, Color.WHITE); c.drawRect(0f, 0f, w, h, p) }
        if (t >= 15.6f) drawLogo(c, t, w, h, u)

        val out = seg(t, 19.3f, 20f)
        if (out > 0f) { p.color = argb(out, NAVY); c.drawRect(0f, 0f, w, h, p) }

        if (ms >= DURATION) skip() else postInvalidateOnAnimation()
    }

    // ───────────────────────── 1. Mur d'écrans ─────────────────────────

    private fun drawWall(c: Canvas, t: Float, w: Float, h: Float, u: Float) {
        p.shader = RadialGradient(w / 2, h / 2, max(w, h) * 0.75f, intArrayOf(Color.rgb(24, 40, 90), NAVY), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
        val cols = if (w >= h) 8 else 4
        val rows = 32 / cols
        val gap = u * 0.018f
        val cw = min((w * 0.94f - gap * (cols - 1)) / cols, ((h * 0.86f - gap * (rows - 1)) / rows) * 1.5f)
        val ch = cw / 1.5f
        val left = w / 2 - (cols * cw + (cols - 1) * gap) / 2
        val top = h / 2 - (rows * ch + (rows - 1) * gap) / 2
        // Caméra : lent travelling puis plongée dans l'écran du centre (drapeau algérien).
        val zoom = 1f + 0.06f * seg(t, 0f, 3.6f) + 9f * ease(seg(t, 3.8f, 5.5f)).let { it * it }
        val target = (rows / 2 - 1) * cols + cols / 2 - 1
        val tx = left + (target % cols) * (cw + gap) + cw / 2
        val ty = top + (target / cols) * (ch + gap) + ch / 2
        val pull = ease(seg(t, 3.6f, 5f))
        c.save()
        c.translate(w / 2, h / 2)
        c.scale(zoom, zoom)
        c.translate(-(w / 2 + (tx - w / 2) * pull), -(h / 2 + (ty - h / 2) * pull))
        for (k in 0 until 32) {
            val col = k % cols; val row = k / cols
            val x = left + col * (cw + gap); val y = top + row * (ch + gap)
            val on = ease(seg(t, 0.25f + wallOrder.indexOf(k) * 0.085f, 0.55f + wallOrder.indexOf(k) * 0.085f))
            val r = RectF(x, y, x + cw, y + ch)
            // Cadre de l'écran
            p.color = Color.rgb(14, 18, 28); c.drawRoundRect(r, cw * 0.05f, cw * 0.05f, p)
            if (on <= 0f) continue
            val sc = 0.9f + 0.1f * on
            val s = RectF(r.centerX() - cw * 0.46f * sc, r.centerY() - ch * 0.44f * sc, r.centerX() + cw * 0.46f * sc, r.centerY() + ch * 0.44f * sc)
            // Lueur de l'écran allumé
            p.color = argb(0.25f * on, Color.rgb(120, 170, 255)); c.drawRoundRect(RectF(r.left - gap * 0.3f, r.top - gap * 0.3f, r.right + gap * 0.3f, r.bottom + gap * 0.3f), cw * 0.06f, cw * 0.06f, p)
            c.save(); c.clipRect(s)
            val f = if (k == target) 0 else (k * 7 + 3) % flags.size
            Flags.draw(c, flags[f], s, p, path)
            wave(c, s, t + k * 0.37f)
            if (on < 1f) { p.color = argb(1f - on, Color.WHITE); c.drawRect(s, p) }
            c.restore()
        }
        c.restore()
        // Vignettage
        p.shader = RadialGradient(w / 2, h / 2, max(w, h) * 0.7f, intArrayOf(Color.TRANSPARENT, Color.argb(170, 0, 0, 0)), floatArrayOf(0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
    }

    /** Reflets qui passent sur un drapeau pour le faire flotter. */
    private fun wave(c: Canvas, s: RectF, t: Float) {
        val period = s.width() * 0.6f
        val off = (t * period * 1.3f) % period
        p.shader = LinearGradient(s.left - off, s.top, s.left - off + period, s.top + s.height() * 0.3f,
            intArrayOf(Color.argb(70, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(60, 255, 255, 255), Color.argb(0, 0, 0, 0), Color.argb(70, 0, 0, 0)),
            null, Shader.TileMode.REPEAT)
        c.drawRect(s, p); p.shader = null
    }

    // ───────────────────────── 2. Stade, tir, but ─────────────────────────

    private fun goalRect(w: Float, h: Float) = RectF(w * 0.34f, h * 0.43f, w * 0.66f, h * 0.585f)

    /** Fond fixe du stade (ciel, toit, tribunes, pelouse), dessiné une seule fois. */
    private fun stadiumBitmap(w: Int, h: Int): Bitmap {
        stadium?.let { if (it.width == w && it.height == h) return it }
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        val c = Canvas(b)
        val fw = w.toFloat(); val fh = h.toFloat()
        val q = Paint(Paint.ANTI_ALIAS_FLAG)
        q.shader = LinearGradient(0f, 0f, 0f, fh * 0.5f, Color.rgb(4, 8, 26), Color.rgb(24, 34, 70), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, fw, fh, q); q.shader = null
        // Toit et pylônes d'éclairage
        q.color = Color.rgb(30, 34, 46)
        c.drawRect(0f, fh * 0.1f, fw, fh * 0.17f, q)
        for (x in listOf(0.08f, 0.92f)) {
            q.color = Color.rgb(40, 44, 58); c.drawRect(fw * x - fw * 0.006f, fh * 0.02f, fw * x + fw * 0.006f, fh * 0.17f, q)
            q.color = Color.rgb(230, 235, 255); c.drawRoundRect(RectF(fw * x - fw * 0.045f, fh * 0.0f, fw * x + fw * 0.045f, fh * 0.05f), 6f, 6f, q)
        }
        // Tribunes (gradins)
        for (row in 0 until 10) {
            val y = fh * (0.17f + row * 0.034f)
            q.color = if (row % 2 == 0) Color.rgb(22, 30, 52) else Color.rgb(28, 38, 64)
            c.drawRect(0f, y, fw, y + fh * 0.034f, q)
        }
        // Panneaux le long du terrain
        q.color = Color.rgb(10, 40, 110); c.drawRect(0f, fh * 0.505f, fw, fh * 0.535f, q)
        // Pelouse rayée en perspective
        val horizon = fh * 0.535f
        for (i in 0 until 12) {
            val y0 = horizon + (fh - horizon) * (i / 12f) * (i / 12f)
            val y1 = horizon + (fh - horizon) * ((i + 1) / 12f) * ((i + 1) / 12f)
            q.color = if (i % 2 == 0) Color.rgb(34, 128, 52) else Color.rgb(40, 146, 60)
            c.drawRect(0f, y0, fw, y1 + 1, q)
        }
        // Lignes : surface de réparation et point de penalty
        val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.argb(210, 255, 255, 255); strokeWidth = max(2f, fw * 0.003f) }
        val g = goalRect(fw, fh)
        c.drawLine(0f, g.bottom, fw, g.bottom, lp)
        val box = Path().apply { moveTo(fw * 0.14f, g.bottom); lineTo(fw * 0.02f, fh * 0.80f); lineTo(fw * 0.98f, fh * 0.80f); lineTo(fw * 0.86f, g.bottom) }
        c.drawPath(box, lp)
        val six = Path().apply { moveTo(fw * 0.28f, g.bottom); lineTo(fw * 0.25f, fh * 0.64f); lineTo(fw * 0.75f, fh * 0.64f); lineTo(fw * 0.72f, g.bottom) }
        c.drawPath(six, lp)
        q.color = Color.WHITE; c.drawOval(RectF(fw * 0.494f, fh * 0.735f, fw * 0.506f, fh * 0.745f), q)
        // Lumière des projecteurs sur la pelouse
        q.shader = RadialGradient(fw / 2, fh * 0.75f, fw * 0.6f, Color.argb(60, 255, 255, 230), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, horizon, fw, fh, q); q.shader = null
        stadium = b
        return b
    }

    private fun drawStadium(c: Canvas, t: Float, w: Float, h: Float, u: Float) {
        // Petite secousse de caméra au but.
        val shake = if (t in GOAL..GOAL + 0.6f) (1f - (t - GOAL) / 0.6f) * u * 0.008f else 0f
        c.save()
        c.translate(shake * sin(t * 90f), shake * cos(t * 77f))
        c.drawBitmap(stadiumBitmap(width, height), 0f, 0f, null)

        // Faisceaux des projecteurs
        for (x in listOf(0.08f, 0.92f)) {
            path.reset(); path.moveTo(w * x - w * 0.04f, h * 0.05f); path.lineTo(w * x + w * 0.04f, h * 0.05f)
            path.lineTo(w * 0.5f + (x - 0.5f) * w * 0.2f + w * 0.2f, h); path.lineTo(w * 0.5f + (x - 0.5f) * w * 0.2f - w * 0.2f, h); path.close()
            p.shader = LinearGradient(0f, 0f, 0f, h, Color.argb(55, 255, 255, 235), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawPath(path, p); p.shader = null
        }

        // Écran géant du stade : les drapeaux défilent.
        val big = RectF(w * 0.4f, h * 0.025f, w * 0.6f, h * 0.135f)
        p.color = Color.rgb(12, 14, 20); c.drawRoundRect(RectF(big.left - u * 0.008f, big.top - u * 0.008f, big.right + u * 0.008f, big.bottom + u * 0.008f), 8f, 8f, p)
        c.save(); c.clipRect(big)
        if (t < GOAL) Flags.draw(c, flags[((t * 2.5f).toInt()) % flags.size], big, p, path)
        else {
            p.color = if (((t - GOAL) * 6).toInt() % 2 == 0) GOLD else Color.rgb(220, 30, 50); c.drawRect(big, p)
            text.textSize = big.height() * 0.6f; text.color = Color.WHITE; text.clearShadowLayer()
            c.drawText("BUT !", big.centerX(), big.centerY() + text.textSize * 0.35f, text)
        }
        c.restore()

        // Supporters
        val excited = if (t < GOAL) 0.35f + 0.4f * seg(t, 9f, KICK) else 1f
        val hype = 1f + 2.2f * ease(seg(t, GOAL, GOAL + 0.4f))
        for (f in fans) {
            val sz = f.s * h
            val jump = abs(sin(t * (5f + hype) + f.ph)) * sz * 0.9f * excited
            val x = f.x * w; val y = f.y * h - jump
            p.color = f.shirt
            c.drawRoundRect(RectF(x - sz * 0.55f, y - sz * 0.2f, x + sz * 0.55f, y + sz * 1.3f), sz * 0.3f, sz * 0.3f, p)
            p.color = f.skin; c.drawCircle(x, y - sz * 0.55f, sz * 0.38f, p)
            if (f.arms || t > GOAL) {
                line.strokeWidth = sz * 0.26f; line.color = f.skin
                val swing = sin(t * 9f + f.ph) * sz * 0.35f
                c.drawLine(x - sz * 0.45f, y, x - sz * 0.8f + swing, y - sz * 1.2f, line)
                c.drawLine(x + sz * 0.45f, y, x + sz * 0.8f + swing, y - sz * 1.2f, line)
            }
            if (f.flag >= 0) {
                // Drapeau agité au bout d'un bâton
                val a = sin(t * 4f + f.ph) * 0.35f
                val px = x + sz * 0.7f; val py = y - sz * 2.6f
                line.strokeWidth = sz * 0.12f; line.color = Color.rgb(200, 200, 200)
                c.drawLine(x + sz * 0.6f, y, px, py, line)
                c.save(); c.rotate(a * 30f, px, py)
                val fr = RectF(px, py, px + sz * 2.6f, py + sz * 1.7f)
                c.clipRect(fr)
                Flags.draw(c, flags[f.flag], fr, p, path)
                wave(c, fr, t + f.ph)
                c.restore()
            }
        }
        // Flashs des appareils photo
        for (fl in flashes) {
            val on = sin(t * 3f + fl[2] * 7f)
            if (on > 0.93f || (t > GOAL && on > 0.75f)) {
                p.color = Color.argb(230, 255, 255, 255); c.drawCircle(fl[0] * w, fl[1] * h, u * 0.004f, p)
                p.color = Color.argb(60, 255, 255, 255); c.drawCircle(fl[0] * w, fl[1] * h, u * 0.012f, p)
            }
        }

        drawGoal(c, t, w, h, u)
        drawKeeper(c, t, w, h, u)
        drawBallAndShooter(c, t, w, h, u)
        c.restore()

        if (t >= GOAL) drawCelebration(c, t, w, h, u)
    }

    private fun drawGoal(c: Canvas, t: Float, w: Float, h: Float, u: Float) {
        val g = goalRect(w, h)
        val depth = g.height() * 0.35f
        // Le filet gonfle là où le ballon entre (en haut à droite).
        val bulge = if (t >= GOAL) sin(min(1f, (t - GOAL) / 0.5f) * PI.toFloat()) * depth * 0.6f * (1f - seg(t, GOAL + 0.5f, GOAL + 1.2f) * 0.6f) else 0f
        p.color = Color.argb(70, 0, 0, 0)
        c.drawRect(g.left + depth * 0.4f, g.top + depth * 0.3f, g.right - depth * 0.4f, g.bottom, p)
        line.color = Color.argb(150, 255, 255, 255); line.strokeWidth = max(1f, u * 0.0016f)
        val bx = g.left + g.width() * 0.86f; val by = g.top + g.height() * 0.18f
        for (i in 0..18) {
            val x = g.left + g.width() * i / 18f
            path.reset(); path.moveTo(x, g.top)
            val d = bulge * max(0f, 1f - abs(x - bx) / (g.width() * 0.35f))
            path.quadTo(x + d * 0.3f, by - d * 0.5f, x, g.bottom); c.drawPath(path, line)
        }
        for (j in 0..10) {
            val y = g.top + g.height() * j / 10f
            path.reset(); path.moveTo(g.left, y)
            val d = bulge * max(0f, 1f - abs(y - by) / (g.height() * 0.6f))
            path.quadTo(bx, y - d, g.right, y); c.drawPath(path, line)
        }
        // Poteaux et barre
        line.color = Color.WHITE; line.strokeWidth = max(3f, u * 0.009f)
        c.drawLine(g.left, g.bottom, g.left, g.top, line); c.drawLine(g.left, g.top, g.right, g.top, line); c.drawLine(g.right, g.top, g.right, g.bottom, line)
    }

    /** Gardien : se balance, puis plonge à gauche au moment du tir. */
    private fun drawKeeper(c: Canvas, t: Float, w: Float, h: Float, u: Float) {
        val g = goalRect(w, h)
        val s = g.height() * 0.62f
        val dive = ease(seg(t, KICK + 0.05f, KICK + 0.65f))
        val sway = if (dive == 0f) sin(t * 3f) * g.width() * 0.04f else 0f
        val x = g.centerX() + sway - dive * g.width() * 0.3f
        val y = g.bottom - s * 0.05f - dive * s * 0.25f
        c.save(); c.rotate(-80f * dive, x, y - s * 0.5f)
        val kit = Color.rgb(250, 200, 30)
        line.strokeWidth = s * 0.13f
        line.color = Color.rgb(30, 30, 30); c.drawLine(x - s * 0.1f, y - s * 0.4f, x - s * 0.18f, y, line); c.drawLine(x + s * 0.1f, y - s * 0.4f, x + s * 0.18f, y, line)
        p.color = kit; c.drawRoundRect(RectF(x - s * 0.18f, y - s * 0.82f, x + s * 0.18f, y - s * 0.36f), s * 0.06f, s * 0.06f, p)
        line.color = kit
        val armUp = 0.3f + 0.7f * dive
        c.drawLine(x - s * 0.16f, y - s * 0.76f, x - s * 0.42f, y - s * (0.55f + 0.5f * armUp), line)
        c.drawLine(x + s * 0.16f, y - s * 0.76f, x + s * 0.42f, y - s * (0.55f + 0.5f * armUp), line)
        p.color = Color.rgb(198, 134, 90); c.drawCircle(x, y - s * 0.95f, s * 0.12f, p)
        c.restore()
    }

    /** Tireur vu de dos (maillot bleu nuit et or, n° 10) et trajectoire du ballon. */
    private fun drawBallAndShooter(c: Canvas, t: Float, w: Float, h: Float, u: Float) {
        val g = goalRect(w, h)
        val spot = floatArrayOf(w * 0.5f, h * 0.74f)
        val target = floatArrayOf(g.left + g.width() * 0.86f, g.top + g.height() * 0.2f)
        val r0 = u * 0.022f
        // Ballon
        val fly = seg(t, KICK, GOAL)
        val bx: Float; val by: Float; val br: Float
        val e = 1f - (1f - fly) * (1f - fly)
        if (t < KICK) { bx = spot[0]; by = spot[1] - r0; br = r0 }
        else if (t < GOAL) {
            bx = spot[0] + (target[0] - spot[0]) * e
            by = spot[1] - r0 + (target[1] - spot[1] + r0) * e - sin(fly * PI.toFloat()) * h * 0.08f
            br = r0 * (1f - 0.62f * e)
        } else {
            val d = seg(t, GOAL, GOAL + 0.8f)
            bx = target[0] + g.width() * 0.04f * d; by = target[1] + g.height() * 0.6f * d * d; br = r0 * 0.38f
        }
        // Traînée lumineuse
        if (t in KICK..GOAL + 0.2f) {
            for (i in 1..10) {
                val tt = seg(t - i * 0.03f, KICK, GOAL); if (tt <= 0f) break
                val q = 1f - (1f - tt) * (1f - tt)
                val x = spot[0] + (target[0] - spot[0]) * q
                val y = spot[1] - r0 + (target[1] - spot[1] + r0) * q - sin(tt * PI.toFloat()) * h * 0.08f
                p.color = Color.argb(120 - i * 11, 255, 230, 140); c.drawCircle(x, y, r0 * (1f - 0.62f * q) * (1f - i * 0.07f), p)
            }
        }
        val behindPlayer = t < KICK + 0.15f
        if (!behindPlayer) drawShooter(c, t, w, h, u)
        // Ombre puis ballon
        p.color = Color.argb(90, 0, 0, 0)
        if (t < GOAL) {
            val gy = spot[1] + (g.bottom - spot[1]) * e
            c.drawOval(RectF(bx - br, gy - br * 0.22f, bx + br, gy + br * 0.22f), p)
        }
        drawBall(c, bx, by, br, if (t < KICK) 0f else (t - KICK) * 900f)
        if (behindPlayer) drawShooter(c, t, w, h, u)
    }

    private fun drawShooter(c: Canvas, t: Float, w: Float, h: Float, u: Float) {
        // Élan : de la gauche vers le ballon, frappe à KICK, puis célébration bras en l'air.
        val run = ease(seg(t, 8.6f, KICK))
        val s = h * 0.34f
        var x = w * 0.36f + (w * 0.465f - w * 0.36f) * run
        var y = h * 1.02f + (h * 0.94f - h * 1.02f) * run
        val celebrate = seg(t, GOAL + 0.2f, GOAL + 0.8f)
        if (t > GOAL) { x += (w * 0.62f - x) * ease(celebrate); y += (h * 0.98f - y) * ease(celebrate) }
        val running = t in 8.6f..KICK
        val cyc = if (running) sin(t * 14f) else 0f
        val kick = if (t in KICK - 0.25f..KICK + 0.4f) sin(seg(t, KICK - 0.25f, KICK + 0.4f) * PI.toFloat()) else 0f
        val bob = abs(cyc) * s * 0.03f
        y -= bob
        val skin = Color.rgb(170, 110, 72)
        val navy = Color.rgb(18, 34, 92)
        line.strokeCap = Paint.Cap.ROUND
        // Jambes (chaussettes blanches, crampons noirs)
        line.strokeWidth = s * 0.075f
        val hipL = floatArrayOf(x - s * 0.07f, y - s * 0.42f); val hipR = floatArrayOf(x + s * 0.07f, y - s * 0.42f)
        val footL = floatArrayOf(x - s * 0.1f + cyc * s * 0.08f, y - abs(min(0f, cyc)) * s * 0.06f)
        val footR = floatArrayOf(x + s * 0.1f - cyc * s * 0.08f + kick * s * 0.12f, y - max(0f, cyc) * s * 0.06f - kick * s * 0.2f)
        for ((hip, foot) in listOf(hipL to footL, hipR to footR)) {
            line.color = skin; c.drawLine(hip[0], hip[1], (hip[0] + foot[0]) / 2, (hip[1] + foot[1]) / 2, line)
            line.color = Color.WHITE; c.drawLine((hip[0] + foot[0]) / 2, (hip[1] + foot[1]) / 2, foot[0], foot[1], line)
            p.color = Color.rgb(20, 20, 20); c.drawOval(RectF(foot[0] - s * 0.05f, foot[1] - s * 0.025f, foot[0] + s * 0.05f, foot[1] + s * 0.025f), p)
        }
        // Short
        p.color = Color.WHITE; c.drawRoundRect(RectF(x - s * 0.15f, y - s * 0.52f, x + s * 0.15f, y - s * 0.36f), s * 0.03f, s * 0.03f, p)
        // Maillot
        val body = RectF(x - s * 0.17f, y - s * 0.88f, x + s * 0.17f, y - s * 0.5f)
        p.shader = LinearGradient(body.left, 0f, body.right, 0f, intArrayOf(navy, Color.rgb(40, 70, 170), navy), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(body, s * 0.07f, s * 0.07f, p); p.shader = null
        p.color = GOLD; c.drawRect(body.left, body.bottom - s * 0.035f, body.right, body.bottom - s * 0.015f, p)
        text.textSize = s * 0.16f; text.color = GOLD; text.setShadowLayer(s * 0.01f, 0f, s * 0.005f, Color.BLACK)
        c.drawText("10", x, y - s * 0.6f, text); text.clearShadowLayer()
        // Bras : balancés pendant la course, en l'air après le but
        line.strokeWidth = s * 0.06f
        val up = ease(celebrate)
        for (side in listOf(-1f, 1f)) {
            val sx = x + side * s * 0.16f; val sy = y - s * 0.84f
            val ex = sx + side * s * (0.1f + 0.08f * up) + (if (running) side * cyc * s * 0.05f else 0f)
            val ey = sy + s * 0.3f * (1f - up) - s * 0.36f * up
            line.color = navy; c.drawLine(sx, sy, (sx + ex) / 2, (sy + ey) / 2, line)
            line.color = skin; c.drawLine((sx + ex) / 2, (sy + ey) / 2, ex, ey, line)
        }
        // Tête (cheveux noirs, vue de dos)
        p.color = skin; c.drawRect(x - s * 0.035f, y - s * 0.93f, x + s * 0.035f, y - s * 0.86f, p)
        p.color = Color.rgb(25, 18, 14); c.drawCircle(x, y - s * 1.0f, s * 0.085f, p)
    }

    /** Ballon blanc à pentagones noirs, qui tourne. */
    private fun drawBall(c: Canvas, x: Float, y: Float, r: Float, rot: Float) {
        p.color = Color.WHITE; c.drawCircle(x, y, r, p)
        c.save(); c.clipPath(Path().apply { addCircle(x, y, r, Path.Direction.CW) }); c.rotate(rot, x, y)
        p.color = Color.rgb(25, 25, 30)
        c.drawPath(polygon(x, y, r * 0.36f, 5, -90f), p)
        for (i in 0 until 5) {
            val a = (-90f + i * 72f) * PI.toFloat() / 180f
            c.drawPath(polygon(x + cos(a) * r * 0.95f, y + sin(a) * r * 0.95f, r * 0.32f, 5, i * 72f + 90f), p)
        }
        c.restore()
        p.shader = RadialGradient(x - r * 0.35f, y - r * 0.35f, r * 1.4f, Color.TRANSPARENT, Color.argb(110, 0, 0, 0), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, p); p.shader = null
    }

    private fun polygon(cx: Float, cy: Float, r: Float, n: Int, startDeg: Float) = Path().apply {
        for (i in 0 until n) {
            val a = (startDeg + i * 360f / n) * PI.toFloat() / 180f
            if (i == 0) moveTo(cx + cos(a) * r, cy + sin(a) * r) else lineTo(cx + cos(a) * r, cy + sin(a) * r)
        }
        close()
    }

    /** « BUT ! », confettis et feux d'artifice. */
    private fun drawCelebration(c: Canvas, t: Float, w: Float, h: Float, u: Float) {
        val d = t - GOAL
        // Éclair
        if (d < 0.25f) { p.color = argb(0.6f * (1f - d / 0.25f), Color.WHITE); c.drawRect(0f, 0f, w, h, p) }
        // Feux d'artifice
        for (k in 0 until 5) {
            val t0 = 0.2f + k * 0.55f
            val e = d - t0
            if (e !in 0f..1.6f) continue
            val cx = w * (0.15f + 0.7f * ((k * 37) % 10) / 9f); val cy = h * (0.1f + 0.12f * (k % 3))
            val col = confettiColors[k % confettiColors.size]
            val rad = u * 0.2f * ease(e / 0.9f)
            val a = 1f - seg(e, 0.6f, 1.6f)
            for (i in 0 until 24) {
                val ang = i * PI.toFloat() * 2 / 24
                val px = cx + cos(ang) * rad; val py = cy + sin(ang) * rad + e * e * u * 0.05f
                p.color = argb(a, col); c.drawCircle(px, py, u * 0.006f, p)
                p.color = argb(a * 0.35f, col); c.drawCircle(cx + cos(ang) * rad * 0.8f, cy + sin(ang) * rad * 0.8f + e * e * u * 0.05f, u * 0.004f, p)
            }
        }
        // Confettis qui tombent
        for (cf in confetti) {
            val y = ((cf[1] - 1.1f) + d * 0.35f * cf[2]) * h
            if (y < -20 || y > h) continue
            val x = cf[0] * w + sin(d * 3f + cf[3]) * u * 0.03f
            p.color = confettiColors[cf[4].toInt()]
            c.save(); c.rotate((d * 300f * cf[2] + cf[3] * 57f) % 360f, x, y)
            c.drawRect(x - u * 0.008f, y - u * 0.004f * abs(cos(d * 8f + cf[3])), x + u * 0.008f, y + u * 0.004f * abs(cos(d * 8f + cf[3])) + 1f, p)
            c.restore()
        }
        // « BUT ! » qui rebondit
        val inT = seg(d, 0.1f, 0.6f)
        val outT = seg(t, 15.4f, 16f)
        if (inT > 0f && outT < 1f) {
            val bounce = if (inT < 1f) 1f + 0.35f * sin(inT * PI.toFloat()) * (1f - inT) else 1f + 0.03f * sin(d * 6f)
            val size = u * 0.24f * ease(inT) * bounce
            text.textSize = max(1f, size)
            val y = h * 0.36f
            text.color = argb(1f - outT, Color.rgb(60, 20, 0)); text.clearShadowLayer()
            c.drawText("BUT !", w / 2 + size * 0.03f, y + size * 0.05f, text)
            text.shader = LinearGradient(0f, y - size * 0.8f, 0f, y, Color.rgb(255, 240, 160), GOLD, Shader.TileMode.CLAMP)
            text.alpha = (255 * (1f - outT)).toInt()
            c.drawText("BUT !", w / 2, y, text)
            text.shader = null; text.alpha = 255
        }
    }

    // ───────────────────────── 3. Logo ─────────────────────────

    private fun drawLogo(c: Canvas, t: Float, w: Float, h: Float, u: Float) {
        val a = seg(t, 15.6f, 16.4f)
        p.color = argb(a * 0.9f, NAVY); c.drawRect(0f, 0f, w, h, p)
        p.shader = RadialGradient(w / 2, h * 0.4f, u * 0.6f, Color.argb((a * 140).toInt(), 40, 90, 200), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
        val cx = w / 2; val cy = h * 0.4f
        val br = u * 0.13f * ease(seg(t, 15.8f, 16.6f))
        // Anneau des drapeaux du monde qui tourne autour du ballon.
        val n = 16
        val ring = u * 0.27f
        val spin = t * 25f
        for (i in 0 until n) {
            val show = ease(seg(t, 16f + i * 0.05f, 16.4f + i * 0.05f))
            if (show <= 0f) continue
            val ang = (spin + i * 360f / n) * PI.toFloat() / 180f
            val fx = cx + cos(ang) * ring * (0.6f + 0.4f * show); val fy = cy + sin(ang) * ring * 0.62f * (0.6f + 0.4f * show)
            val fw = u * 0.075f; val fh = fw * 0.66f
            val r = RectF(fx - fw / 2, fy - fh / 2, fx + fw / 2, fy + fh / 2)
            c.save(); c.clipRect(r)
            Flags.draw(c, flags[(i * 5 + 2) % flags.size], r, p, path)
            if (show < 1f) { p.color = argb(1f - show, NAVY); c.drawRect(r, p) }
            c.restore()
        }
        if (br > 1f) {
            p.color = Color.argb((a * 90).toInt(), 255, 220, 120); c.drawCircle(cx, cy, br * 1.25f, p)
            drawBall(c, cx, cy, br, t * 60f)
        }
        // Nom de l'appli
        val nameT = ease(seg(t, 16.6f, 17.6f))
        if (nameT > 0f) {
            val main = title.removeSuffix(" Pro").removeSuffix(" IPTV").trim().ifEmpty { title }
            val rest = title.removePrefix(main).trim()
            text.textSize = u * 0.14f * (0.85f + 0.15f * nameT)
            val y = min(h - u * 0.2f, cy + ring * 0.62f + u * 0.2f)
            text.alpha = 255
            text.setShadowLayer(u * 0.02f, 0f, 0f, Color.argb((nameT * 200).toInt(), 246, 196, 64))
            text.shader = LinearGradient(0f, y - text.textSize, 0f, y, Color.WHITE, GOLD, Shader.TileMode.CLAMP)
            text.color = Color.WHITE
            c.save(); c.clipRect(0f, 0f, w / 2 + (w / 2) * nameT, h)
            c.drawText(main.uppercase(), cx, y, text)
            c.restore()
            text.shader = null; text.clearShadowLayer()
            if (rest.isNotEmpty()) {
                text.textSize = u * 0.06f
                text.color = argb(seg(t, 17.3f, 18f), Color.rgb(200, 215, 255))
                text.letterSpacing = 0.3f
                c.drawText(rest.uppercase(), cx, y + u * 0.09f, text)
                text.letterSpacing = 0f
            }
            // Trait doré qui s'étire sous le nom
            val lw = w * 0.42f * ease(seg(t, 17f, 18f))
            p.shader = LinearGradient(cx - lw / 2, 0f, cx + lw / 2, 0f, intArrayOf(Color.TRANSPARENT, GOLD, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawRect(cx - lw / 2, y + u * 0.13f, cx + lw / 2, y + u * 0.135f, p); p.shader = null
        }
    }
}

/** Ouverture animée commune : SABEG IPTV ([IntroView]) ou Mondiva IPTV Pro ([MondivaIntroView]). */
interface Intro {
    val duration: Long
    fun skip()
}
