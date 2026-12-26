package com.tvlibre.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import coil.load

/** Couleurs et petites briques d'écran de M'toussa TV (dessin propre à l'appli). */
object ProUi {
    // Bleu nuit des box IPTV, ligne choisie bleu clair.
    const val ACCENT = 0xFF5AA9FF.toInt()
    const val GOLD = 0xFFFFC857.toInt()
    const val PANEL = 0xF20E2142.toInt()
    const val PANEL2 = 0xF2163060.toInt()
    const val PANEL_DARK = 0xF20A1832.toInt()
    const val TEXT = 0xFFEDEFF4.toInt()
    const val MUTED = 0xFF98A2B3.toInt()

    fun dp(ctx: Context, v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    fun text(ctx: Context, size: Float, color: Int = TEXT, bold: Boolean = false, lines: Int = 1): TextView = TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
    }

    /** Fond de la ligne choisie (télécommande) ou touchée. */
    fun selector(ctx: Context): StateListDrawable = StateListDrawable().apply {
        val on = GradientDrawable().apply { setColor(0xFF3A6FC4.toInt()); cornerRadius = dp(ctx, 4).toFloat() }
        addState(intArrayOf(android.R.attr.state_focused), on)
        addState(intArrayOf(android.R.attr.state_pressed), on)
        addState(intArrayOf(android.R.attr.state_selected), on)
        addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
    }

    /** Liste à la télécommande : la ligne choisie grossit (fond de sélection porté par la ligne). */
    fun list(ctx: Context): ListView = ZoomListView(ctx).apply {
        selector = ColorDrawable(Color.TRANSPARENT)
        // Place pour la ligne qui grossit (pas coupée sur les bords).
        setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4))
        isFocusable = true
        itemsCanFocus = false
        divider = ColorDrawable(0x14FFFFFF)
        dividerHeight = 1
        isVerticalScrollBarEnabled = false
        setDrawSelectorOnTop(false)
        choiceMode = ListView.CHOICE_MODE_NONE
        cacheColorHint = Color.TRANSPARENT
    }

    fun rounded(color: Int, radius: Float): GradientDrawable = GradientDrawable().apply { setColor(color); cornerRadius = radius }

    /** Ligne simple (groupes, menu) : icône + texte + nombre. */
    class SimpleAdapter(private val ctx: Context) : BaseAdapter() {
        data class Row(val icon: String, val label: String, val count: String = "", val accent: Boolean = false, val iconRes: Int = 0)
        var rows: List<Row> = emptyList()
            set(v) { field = v; notifyDataSetChanged() }

        override fun getCount() = rows.size
        override fun getItem(p: Int) = rows[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val v = (convert as? LinearLayout) ?: LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
                background = selector(ctx)
                addView(text(ctx, 16f).apply { minWidth = dp(ctx, 28) })
                addView(ImageView(ctx).apply { setColorFilter(TEXT); visibility = View.GONE }, LinearLayout.LayoutParams(dp(ctx, 24), dp(ctx, 24)).apply { rightMargin = dp(ctx, 14) })
                addView(text(ctx, 16f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(text(ctx, 13f, MUTED))
            }
            val r = rows[p]
            (v.getChildAt(0) as TextView).apply { text = r.icon; visibility = if (r.iconRes != 0) View.GONE else View.VISIBLE }
            (v.getChildAt(1) as ImageView).apply { if (r.iconRes != 0) { setImageResource(r.iconRes); visibility = View.VISIBLE } else visibility = View.GONE }
            (v.getChildAt(2) as TextView).apply { text = r.label; setTextColor(if (r.accent) ACCENT else TEXT) }
            (v.getChildAt(3) as TextView).text = r.count
            return v
        }
    }

    /** Ligne de chaîne : numéro, logo, nom, émission en cours et barre d'avancement. */
    class ChannelAdapter(private val ctx: Context, private val numberOf: (Channel) -> Int, private val showNumbers: () -> Boolean, private val badges: (Channel) -> String) : BaseAdapter() {
        var rows: List<Channel> = emptyList()
            set(v) { field = v; notifyDataSetChanged() }
        var playingUrl: String? = null
        /** Favori en cours de déplacement : ligne en surbrillance avec ≡. */
        var movingUrl: String? = null

        override fun getCount() = rows.size
        override fun getItem(p: Int) = rows[p]
        override fun getItemId(p: Int) = p.toLong()

        private class Holder(val num: TextView, val logo: ImageView, val name: TextView, val prog: TextView, val bar: ProgressBar)

        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val v = convert ?: LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(ctx, 8), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
                background = selector(ctx)
                val num = text(ctx, 14f, MUTED).apply { minWidth = dp(ctx, 40); gravity = Gravity.END; setPadding(0, 0, dp(ctx, 10), 0) }
                val logo = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER; background = rounded(0x22FFFFFF, dp(ctx, 4).toFloat()) }
                // Colonnes comme un guide : nom de la chaîne | émission en cours (avec son avancement).
                val name = text(ctx, 16f, bold = true).apply { setPadding(dp(ctx, 12), 0, dp(ctx, 8), 0) }
                val col = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(ctx, 10), 0, 0, 0)
                    background = GradientDrawable().apply { setColor(0x1AFFFFFF); cornerRadius = dp(ctx, 3).toFloat() }
                }
                val prog = text(ctx, 14f, TEXT)
                val bar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progressTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                }
                col.addView(prog)
                col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 3)).apply { topMargin = dp(ctx, 3); rightMargin = dp(ctx, 8) })
                addView(num)
                addView(logo, LinearLayout.LayoutParams(dp(ctx, 56), dp(ctx, 34)))
                addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.42f))
                addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.58f))
                tag = Holder(num, logo, name, prog, bar)
            }
            val h = v.tag as Holder
            val c = rows[p]
            h.num.text = if (showNumbers()) numberOf(c).takeIf { it > 0 }?.toString().orEmpty() else ""
            h.num.visibility = if (showNumbers()) View.VISIBLE else View.GONE
            val isMoving = c.url == movingUrl
            h.name.text = (if (isMoving) "≡ " else "") + badges(c) + c.name
            h.name.setTextColor(if (c.url == playingUrl || isMoving) ACCENT else TEXT)
            v.background = if (isMoving) rounded(0xFFC98A00.toInt(), dp(ctx, 6).toFloat()) else selector(ctx)
            if (c.logo.isNotBlank()) h.logo.load(c.logo) { crossfade(false); error(R.drawable.ic_launcher) } else h.logo.setImageResource(R.drawable.ic_launcher)
            val (now, next) = Epg.nowNext(c)
            when {
                now != null -> {
                    h.prog.setTextColor(TEXT)
                    h.prog.text = "${EpgText.hm(now.start)}  ${Epg.title(now)}"
                    h.bar.progress = Epg.progress(now); h.bar.visibility = View.VISIBLE
                }
                next != null -> { h.prog.setTextColor(TEXT); h.prog.text = "${EpgText.hm(next.start)}  ${Epg.title(next)}"; h.bar.visibility = View.INVISIBLE }
                else -> { h.prog.text = "Pas d'information"; h.prog.setTextColor(MUTED); h.bar.visibility = View.INVISIBLE }
            }
            return v
        }
    }

    /** Remplissage plein écran. */
    fun full() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
}
