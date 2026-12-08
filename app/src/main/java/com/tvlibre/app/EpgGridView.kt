package com.tvlibre.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Grille du guide TV : chaînes à gauche, émissions sur une ligne de temps.
 * Télécommande : ▲▼ chaînes, ◀▶ émissions, OK = regarder, OK long = menu,
 * ⏪ ⏩ = jour précédent / suivant, Page/Chaîne ± = page. Au doigt : glisser, toucher.
 */
class EpgGridView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    var onSelect: (Channel, Prog?) -> Unit = { _, _ -> }
    var onPick: (Int, Prog?) -> Unit = { _, _ -> }
    var onMenu: (Int, Prog?) -> Unit = { _, _ -> }

    private var channels: List<Channel> = emptyList()
    private var progs: Array<List<Prog>?> = emptyArray()

    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private val rowH = 58 * dp
    private val headerH = 30 * dp
    private val chanW get() = min(210 * dp, width * 0.3f)
    private val spanMin get() = if (width / dp >= 900) 150 else if (width / dp >= 600) 120 else 90
    private val pxPerMs get() = (width - chanW) / (spanMin * 60_000f)
    private val windowEnd get() = windowStart + spanMin * 60_000L

    private val halfHour = 30 * 60_000L
    var windowStart = floor30(System.currentTimeMillis())
        private set
    private var selTime = System.currentTimeMillis()
    var selRow = 0
        private set
    private var scrollPx = 0f

    private val bg = Paint().apply { color = 0xFF0F1115.toInt() }
    private val cell = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1B1F28.toInt() }
    private val cellNow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF263042.toInt() }
    private val cellSel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4F8CFF.toInt() }
    private val chanBg = Paint().apply { color = 0xFF181B22.toInt() }
    private val chanSel = Paint().apply { color = 0xFF2B3550.toInt() }
    private val nowLine = Paint().apply { color = 0xFFFF4D4D.toInt(); strokeWidth = 2 * dp }
    private val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE8EAF0.toInt(); textSize = 15 * sp }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9AA1B2.toInt(); textSize = 12 * sp }
    private val rect = RectF()

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun setChannels(list: List<Channel>, keepRow: Boolean = false) {
        channels = list
        progs = arrayOfNulls(list.size)
        if (!keepRow) { selRow = 0; scrollPx = 0f } else selRow = selRow.coerceIn(0, max(0, list.size - 1))
        invalidate()
        notifySelect()
    }

    /** Le guide a été mis à jour. */
    fun refresh() {
        progs = arrayOfNulls(channels.size)
        invalidate()
        notifySelect()
    }

    fun goNow() {
        val now = System.currentTimeMillis()
        windowStart = floor30(now) - (if (now - floor30(now) < 10 * 60_000) halfHour else 0)
        selTime = now
        invalidate()
        notifySelect()
    }

    fun selectRow(i: Int) {
        selRow = i.coerceIn(0, max(0, channels.size - 1))
        ensureVisible()
        invalidate()
        notifySelect()
    }

    private fun floor30(t: Long): Long {
        val local = t + java.util.TimeZone.getDefault().getOffset(t)
        return t - Math.floorMod(local, halfHour)
    }

    private fun progsOf(i: Int): List<Prog> =
        progs.getOrNull(i) ?: Epg.shifted(Epg.progs(channels[i])).also { if (i < progs.size) progs[i] = it }

    fun selected(): Prog? = if (channels.isEmpty()) null else progsOf(selRow).firstOrNull { it.isOn(selTime) }

    private fun notifySelect() {
        channels.getOrNull(selRow)?.let { onSelect(it, selected()) }
    }

    private val visibleRows get() = max(1, ((height - headerH) / rowH).toInt())

    private fun ensureVisible() {
        val top = selRow * rowH
        val area = height - headerH
        if (top < scrollPx) scrollPx = top
        if (top + rowH > scrollPx + area) scrollPx = top + rowH - area
        clampScroll()
    }

    private fun clampScroll() {
        val maxScroll = max(0f, channels.size * rowH - (height - headerH))
        scrollPx = scrollPx.coerceIn(0f, maxScroll)
    }

    private fun clampWindow() {
        val now = System.currentTimeMillis()
        windowStart = windowStart.coerceIn(floor30(now - 8 * 86_400_000L), floor30(now + 4 * 86_400_000L))
    }

    /** Garde l'émission choisie visible dans la fenêtre de temps. */
    private fun followTime() {
        if (selTime < windowStart) windowStart = floor30(selTime)
        if (selTime >= windowEnd) windowStart = floor30(selTime) - halfHour
        clampWindow()
    }

    // ---------- Dessin ----------

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        val cw = chanW
        val ppm = pxPerMs
        val now = System.currentTimeMillis()

        // Lignes des chaînes
        canvas.save()
        canvas.clipRect(0f, headerH, width.toFloat(), height.toFloat())
        val first = max(0, (scrollPx / rowH).toInt())
        var i = first
        while (i < channels.size) {
            val y = headerH + i * rowH - scrollPx
            if (y > height) break
            val c = channels[i]
            // Case de la chaîne : numéro + nom
            canvas.drawRect(0f, y, cw, y + rowH - 2 * dp, if (i == selRow) chanSel else chanBg)
            val label = TextUtils.ellipsize("${i + 1}  ${c.name}", title, cw - 16 * dp, TextUtils.TruncateAt.END).toString()
            canvas.drawText(label, 8 * dp, y + rowH / 2 + title.textSize / 3, title)

            val list = progsOf(i)
            val sel = if (i == selRow) list.firstOrNull { it.isOn(selTime) } else null
            var drawn = false
            var k = Epg.lowerBound(list, windowStart)
            while (k < list.size && list[k].start < windowEnd) {
                val p = list[k]
                val x0 = cw + max(0f, (p.start - windowStart) * ppm)
                val x1 = cw + min(width - cw, (p.stop - windowStart) * ppm)
                if (x1 > x0 + 1) {
                    drawn = true
                    rect.set(x0 + 1 * dp, y, x1 - 1 * dp, y + rowH - 2 * dp)
                    canvas.drawRoundRect(rect, 4 * dp, 4 * dp, if (p === sel) cellSel else if (p.isOn(now)) cellNow else cell)
                    val w = rect.width() - 12 * dp
                    if (w > 12 * dp) {
                        val t = TextUtils.ellipsize(Epg.title(p), title, w, TextUtils.TruncateAt.END).toString()
                        canvas.drawText(t, rect.left + 6 * dp, y + rowH * 0.42f, title)
                        val time = TextUtils.ellipsize(EpgText.span(p) + if (Catchup.available(c, p, now) && p.stop <= now) "  ⏪" else "", small, w, TextUtils.TruncateAt.END).toString()
                        canvas.drawText(time, rect.left + 6 * dp, y + rowH * 0.78f, small)
                    }
                }
                k++
            }
            if (!drawn) {
                rect.set(cw + 1 * dp, y, width - 1 * dp, y + rowH - 2 * dp)
                canvas.drawRoundRect(rect, 4 * dp, 4 * dp, if (i == selRow) cellSel else cell)
                canvas.drawText(context.getString(R.string.guide_no_prog), rect.left + 6 * dp, y + rowH / 2 + small.textSize / 3, small)
            }
            i++
        }
        canvas.restore()

        // En-tête : jour + heures
        canvas.drawRect(0f, 0f, width.toFloat(), headerH, chanBg)
        canvas.drawText(EpgText.day(max(windowStart, selTime.coerceAtMost(windowEnd))), 8 * dp, headerH * 0.68f, small)
        var t = floor30(windowStart)
        while (t < windowEnd) {
            val x = cw + (t - windowStart) * ppm
            if (x >= cw) {
                canvas.drawLine(x, headerH * 0.6f, x, headerH, small)
                canvas.drawText(EpgText.hm(t), x + 4 * dp, headerH * 0.68f, small)
            }
            t += halfHour
        }
        // Trait rouge : maintenant
        if (now in windowStart until windowEnd) {
            val x = cw + (now - windowStart) * ppm
            canvas.drawLine(x, 0f, x, height.toFloat(), nowLine)
        }
    }

    // Trait « maintenant » et couleurs remis à jour chaque minute.
    private val tick = object : Runnable {
        override fun run() { invalidate(); postDelayed(this, 60_000) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postDelayed(tick, 60_000)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        ensureVisible()
    }

    // ---------- Télécommande ----------

    private var longPressed = false

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (channels.isEmpty()) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { if (selRow == 0) return false; moveRow(-1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (selRow >= channels.size - 1) return true; moveRow(1); return true }
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { moveRow(-visibleRows); return true }
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { moveRow(visibleRows); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { moveProg(-1); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { moveProg(1); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { moveDay(-1); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { moveDay(1); return true }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { onMenu(selRow, selected()); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.repeatCount == 0) { longPressed = false; event.startTracking() }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            longPressed = true
            if (channels.isNotEmpty()) onMenu(selRow, selected())
            return true
        }
        return super.onKeyLongPress(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (!longPressed && !event.isCanceled && channels.isNotEmpty()) onPick(selRow, selected())
            longPressed = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun moveRow(delta: Int) {
        selRow = (selRow + delta).coerceIn(0, channels.size - 1)
        ensureVisible()
        invalidate()
        notifySelect()
    }

    private fun moveProg(dir: Int) {
        val list = progsOf(selRow)
        val cur = list.firstOrNull { it.isOn(selTime) }
        if (dir < 0) {
            val boundary = cur?.start ?: selTime
            val prev = list.lastOrNull { it.stop <= boundary }
            selTime = when {
                // Trou dans le guide : on recule d'une demi-heure dans le vide.
                prev == null || boundary - prev.stop > halfHour -> boundary - halfHour
                prev.start >= windowStart -> prev.start
                // Longue émission : la fenêtre recule d'une demi-heure à la fois.
                else -> (windowStart - 1).coerceIn(prev.start, prev.stop - 1)
            }
        } else {
            val boundary = cur?.stop ?: (selTime + 1)
            val next = list.firstOrNull { it.start >= boundary }
            selTime = when {
                next != null && next.start - boundary <= halfHour -> next.start
                cur != null -> cur.stop
                else -> selTime + halfHour
            }
        }
        followTime()
        invalidate()
        notifySelect()
    }

    private fun moveDay(dir: Int) {
        selTime += dir * 86_400_000L
        windowStart += dir * 86_400_000L
        clampWindow()
        selTime = selTime.coerceIn(windowStart, windowEnd - 1)
        invalidate()
        notifySelect()
    }

    // ---------- Doigt ----------

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                windowStart += (dx / pxPerMs).toLong()
                clampWindow()
            } else {
                scrollPx += dy
                clampScroll()
            }
            invalidate()
            return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val hit = hit(e) ?: return false
            val (row, time) = hit
            if (time == null) { // case de la chaîne : regarder en direct
                selRow = row; selTime = System.currentTimeMillis(); invalidate(); notifySelect()
                onPick(row, null)
                return true
            }
            val p = progsOf(row).firstOrNull { it.isOn(time) }
            // Deuxième toucher sur la même case : on la choisit.
            val same = row == selRow && p === selected() && (p != null || kotlin.math.abs(time - selTime) < halfHour)
            selRow = row
            selTime = time
            invalidate()
            notifySelect()
            if (same) onPick(row, p)
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            val (row, time) = hit(e) ?: return
            selRow = row
            if (time != null) selTime = time
            invalidate()
            notifySelect()
            onMenu(row, selected())
        }
    })

    /** Ligne et heure sous le doigt (heure null = colonne des chaînes). */
    private fun hit(e: MotionEvent): Pair<Int, Long?>? {
        if (e.y < headerH || channels.isEmpty()) return null
        val row = ((e.y - headerH + scrollPx) / rowH).toInt()
        if (row !in channels.indices) return null
        if (e.x < chanW) return row to null
        return row to windowStart + ((e.x - chanW) / pxPerMs).toLong()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) requestFocus()
        return gestures.onTouchEvent(event) || super.onTouchEvent(event)
    }

    init {
        setBackgroundColor(Color.TRANSPARENT)
    }
}
