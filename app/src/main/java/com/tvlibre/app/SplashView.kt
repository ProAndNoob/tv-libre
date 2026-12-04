package com.tvlibre.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Animation d'ouverture (3 s), entièrement dessinée : des télés qui arrivent et se balancent,
 * un terrain de foot avec un ballon qui rebondit sur chaque écran, puis « TV Libre » qui s'allume.
 * Un appui sur une touche ou sur l'écran la passe. [onDone] est appelé à la fin.
 */
class SplashView(context: Context, private val onDone: () -> Unit) : View(context) {
    private var t = 0f // 0 → 1
    private var finished = false
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 3200
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) = finish()
        })
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val path = Path()

    init {
        isFocusable = true
        isClickable = true
        setOnClickListener { finish() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestFocus()
        animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    fun finish() {
        if (finished) return
        finished = true
        animator.removeAllListeners()
        animator.cancel()
        animate().alpha(0f).setDuration(250).withEndAction(onDone).start()
    }

    private fun ease(x: Float) = (1 - cos(PI * x.coerceIn(0f, 1f)).toFloat()) / 2
    private fun seg(a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        // Fond : nuit bleue en dégradé.
        p.shader = LinearGradient(0f, 0f, 0f, h, Color.rgb(8, 14, 40), Color.rgb(20, 40, 90), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        // Faisceaux de projecteurs qui balaient.
        p.color = Color.argb(28, 255, 255, 255)
        for (i in 0..1) {
            val x0 = if (i == 0) w * 0.08f else w * 0.92f
            val sway = sin((t * 4 + i) * PI).toFloat() * w * 0.18f
            path.reset()
            path.moveTo(x0, 0f)
            path.lineTo(w / 2 + sway - w * 0.08f, h)
            path.lineTo(w / 2 + sway + w * 0.08f, h)
            path.close()
            c.drawPath(path, p)
        }

        // Étoiles qui scintillent.
        for (k in 0 until 40) {
            val sx = ((k * 73) % 100) / 100f * w
            val sy = ((k * 37) % 45) / 100f * h
            val tw = 0.5f + 0.5f * sin((t * 6 + k * 0.37f) * PI).toFloat()
            p.color = Color.argb((60 + 160 * tw).toInt(), 255, 255, 255)
            c.drawCircle(sx, sy, h * 0.003f * (1 + tw), p)
        }

        // Tribune : supporters qui sautent et agitent des drapeaux vert-blanc-rouge.
        val standTop = h * 0.66f
        for (k in 0 until 28) {
            val fx = w * (k + 0.5f) / 28f
            val jump = abs(sin((t * 8 + k * 0.45f) * PI).toFloat()) * h * 0.02f
            p.color = Color.rgb(12, 18, 40)
            c.drawCircle(fx, standTop + h * 0.04f - jump, h * 0.018f, p)
            c.drawRect(fx - h * 0.02f, standTop + h * 0.058f - jump, fx + h * 0.02f, h * 0.79f, p)
            if (k % 4 == 1) {
                val wave = sin((t * 10 + k) * PI).toFloat() * h * 0.01f
                p.strokeWidth = h * 0.004f
                c.drawLine(fx + h * 0.02f, standTop + h * 0.05f - jump, fx + h * 0.02f, standTop - h * 0.03f - jump, p)
                val fy = standTop - h * 0.03f - jump
                p.color = Color.rgb(0, 140, 70)
                c.drawRect(fx + h * 0.02f, fy + wave, fx + h * 0.045f, fy + h * 0.03f + wave, p)
                p.color = Color.WHITE
                c.drawRect(fx + h * 0.045f, fy - wave, fx + h * 0.07f, fy + h * 0.03f - wave, p)
                p.color = Color.rgb(210, 16, 52)
                c.drawCircle(fx + h * 0.045f, fy + h * 0.015f, h * 0.006f, p)
            }
        }

        // Pelouse en bas avec bandes.
        val grassTop = h * 0.78f
        for (i in 0 until 10) {
            p.color = if (i % 2 == 0) Color.rgb(28, 120, 52) else Color.rgb(34, 140, 60)
            c.drawRect(w * i / 10f, grassTop, w * (i + 1) / 10f, h, p)
        }
        p.color = Color.argb(200, 255, 255, 255)
        p.style = Paint.Style.STROKE
        p.strokeWidth = h * 0.006f
        c.drawLine(0f, grassTop + h * 0.02f, w, grassTop + h * 0.02f, p)
        c.drawCircle(w / 2, h * 0.93f, h * 0.06f, p)
        p.style = Paint.Style.FILL

        // Trois télés qui arrivent (gauche, bas, droite) puis se balancent.
        val tvW = min(w * 0.24f, h * 0.38f)
        val tvH = tvW * 0.62f
        val centers = listOf(w * 0.2f, w * 0.5f, w * 0.8f)
        centers.forEachIndexed { i, cx0 ->
            val inT = ease(seg(0.05f + i * 0.08f, 0.35f + i * 0.08f))
            val fromX = when (i) { 0 -> -tvW; 2 -> w + tvW; else -> cx0 }
            val fromY = if (i == 1) h + tvH else h * 0.42f
            val cx = fromX + (cx0 - fromX) * inT
            val cy = fromY + (h * 0.42f - fromY) * inT + sin((t * 6 + i) * PI).toFloat() * h * 0.012f
            val angle = sin((t * 5 + i * 0.7f) * PI).toFloat() * 4f
            c.save()
            c.rotate(angle, cx, cy)
            drawTv(c, cx, cy, tvW, tvH, i)
            c.restore()
        }

        // Ballon qui rebondit d'un écran à l'autre.
        val bt = seg(0.35f, 0.8f)
        if (bt > 0f && bt < 1f) {
            val bx = w * 0.12f + (w * 0.76f) * bt
            val bounce = abs(sin(bt * 3 * PI).toFloat())
            val by = h * 0.42f - tvH * 0.15f - bounce * h * 0.22f
            drawBall(c, bx, by, h * 0.045f, bt * 720f)
        }

        // Confettis quand le titre s'allume.
        val ct = seg(0.6f, 1f)
        if (ct > 0f) {
            val colors = intArrayOf(Color.rgb(255, 210, 60), Color.rgb(0, 160, 80), Color.WHITE, Color.rgb(220, 30, 60), Color.rgb(80, 160, 255))
            for (k in 0 until 60) {
                val a = (k * 137.5f) * PI.toFloat() / 180f
                val speed = 0.25f + (k % 7) / 14f
                val cx = w / 2 + cos(a) * w * speed * ct
                val cy = h * 0.22f + sin(a) * h * speed * 0.6f * ct + ct * ct * h * 0.5f
                p.color = colors[k % colors.size]
                c.save()
                c.rotate(ct * 900f + k * 30f, cx, cy)
                c.drawRect(cx - h * 0.008f, cy - h * 0.004f, cx + h * 0.008f, cy + h * 0.004f, p)
                c.restore()
            }
        }

        // Titre « TV Libre » qui grossit puis brille.
        val tt = ease(seg(0.55f, 0.8f))
        if (tt > 0f) {
            val size = h * 0.16f * (0.6f + 0.4f * tt)
            text.textSize = size
            val glow = (0.5f + 0.5f * sin(t * 10 * PI).toFloat())
            text.setShadowLayer(size * 0.25f, 0f, 0f, Color.argb((150 + 100 * glow).toInt(), 255, 210, 60))
            text.color = Color.argb((255 * tt).toInt(), 255, 255, 255)
            c.drawText("TV Libre", w / 2, h * 0.2f + size * 0.35f, text)
            text.clearShadowLayer()
            text.textSize = h * 0.045f
            text.color = Color.argb((220 * tt).toInt(), 255, 210, 60)
            c.drawText("● ON", w / 2, h * 0.2f + size * 0.35f + h * 0.07f, text)
        }
    }

    private fun drawTv(c: Canvas, cx: Float, cy: Float, w: Float, h: Float, i: Int) {
        // Pieds.
        p.color = Color.rgb(40, 40, 50)
        p.strokeWidth = w * 0.03f
        c.drawLine(cx - w * 0.2f, cy + h / 2, cx - w * 0.28f, cy + h / 2 + h * 0.18f, p)
        c.drawLine(cx + w * 0.2f, cy + h / 2, cx + w * 0.28f, cy + h / 2 + h * 0.18f, p)
        // Antennes.
        c.drawLine(cx, cy - h / 2, cx - w * 0.16f, cy - h / 2 - h * 0.28f, p)
        c.drawLine(cx, cy - h / 2, cx + w * 0.16f, cy - h / 2 - h * 0.28f, p)
        // Boîtier.
        p.color = Color.rgb(30, 30, 36)
        rect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        c.drawRoundRect(rect, w * 0.06f, w * 0.06f, p)
        // Écran : petit terrain de foot animé.
        val m = w * 0.06f
        rect.set(cx - w / 2 + m, cy - h / 2 + m, cx + w / 2 - m, cy + h / 2 - m)
        c.save()
        c.clipRect(rect)
        p.color = when (i) { 0 -> Color.rgb(30, 140, 60); 1 -> Color.rgb(36, 150, 66); else -> Color.rgb(28, 130, 56) }
        c.drawRect(rect, p)
        p.color = Color.argb(200, 255, 255, 255)
        p.style = Paint.Style.STROKE
        p.strokeWidth = w * 0.012f
        c.drawLine(rect.centerX(), rect.top, rect.centerX(), rect.bottom, p)
        c.drawCircle(rect.centerX(), rect.centerY(), rect.height() * 0.22f, p)
        c.drawRect(rect.left, rect.centerY() - rect.height() * 0.25f, rect.left + rect.width() * 0.12f, rect.centerY() + rect.height() * 0.25f, p)
        c.drawRect(rect.right - rect.width() * 0.12f, rect.centerY() - rect.height() * 0.25f, rect.right, rect.centerY() + rect.height() * 0.25f, p)
        p.style = Paint.Style.FILL
        // Joueurs (points) qui courent après le ballon.
        val phase = (t * 3 + i * 0.33f) % 1f
        val ballX = rect.left + rect.width() * (0.15f + 0.7f * abs(sin(phase * PI).toFloat()))
        val ballY = rect.centerY() + sin(phase * 4 * PI).toFloat() * rect.height() * 0.2f
        for (k in 0 until 4) {
            p.color = if (k % 2 == 0) Color.rgb(230, 50, 50) else Color.rgb(40, 90, 230)
            val px = ballX + cos((t * 8 + k) * PI).toFloat() * rect.width() * 0.12f * (k + 1) / 2
            val py = ballY + sin((t * 7 + k * 1.3f) * PI).toFloat() * rect.height() * 0.25f
            c.drawCircle(px, py, w * 0.025f, p)
        }
        p.color = Color.WHITE
        c.drawCircle(ballX, ballY, w * 0.018f, p)
        // Reflet de l'écran.
        p.color = Color.argb(40, 255, 255, 255)
        path.reset()
        path.moveTo(rect.left, rect.top)
        path.lineTo(rect.left + rect.width() * 0.45f, rect.top)
        path.lineTo(rect.left + rect.width() * 0.25f, rect.bottom)
        path.lineTo(rect.left, rect.bottom)
        path.close()
        c.drawPath(path, p)
        c.restore()
    }

    private fun drawBall(c: Canvas, x: Float, y: Float, r: Float, rot: Float) {
        p.color = Color.argb(80, 0, 0, 0)
        c.drawOval(x - r, y + r * 1.1f, x + r, y + r * 1.4f, p)
        p.color = Color.WHITE
        c.drawCircle(x, y, r, p)
        p.color = Color.rgb(20, 20, 20)
        c.save()
        c.rotate(rot, x, y)
        // Pentagone central et taches autour.
        path.reset()
        for (k in 0 until 5) {
            val a = (k * 72 - 90) * PI / 180
            val px = x + cos(a).toFloat() * r * 0.38f
            val py = y + sin(a).toFloat() * r * 0.38f
            if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        c.drawPath(path, p)
        for (k in 0 until 5) {
            val a = (k * 72 - 54) * PI / 180
            c.drawCircle(x + cos(a).toFloat() * r * 0.85f, y + sin(a).toFloat() * r * 0.85f, r * 0.2f, p)
        }
        c.restore()
        p.style = Paint.Style.STROKE
        p.strokeWidth = r * 0.06f
        c.drawCircle(x, y, r, p)
        p.style = Paint.Style.FILL
    }
}
