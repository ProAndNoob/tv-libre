package com.tvlibre.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/**
 * Réglages et playlists en plein écran, à la manière des lecteurs IPTV de salon : rubriques
 * avec icône à gauche, options de la rubrique à droite (titre + valeur en petit dessous,
 * interrupteur pour oui/non). Le panneau glisse depuis la droite, la ligne choisie grossit,
 * la colonne de droite change en fondu. Dessin propre à l'appli (icônes ic_s_*).
 */
class ProSettings(private val ctx: Context, private val onClose: () -> Unit) {

    /** Une ligne : [toggle] non nul = interrupteur ; [page] non nul = sous-page dans la colonne de droite. */
    class Entry(
        val icon: Int,
        val title: String,
        val value: String = "",
        val toggle: Boolean? = null,
        val danger: Boolean = false,
        val page: (() -> Page)? = null,
        val action: (() -> Unit)? = null,
    )

    class Page(val title: String, val entries: () -> List<Entry>)
    class Section(val icon: Int, val title: String, val page: Page)

    var sections: List<Section> = emptyList()
        set(v) { field = v; sectionAdapter.notifyDataSetChanged() }

    val view: FrameLayout = FrameLayout(ctx).apply { visibility = View.GONE; isClickable = true; setBackgroundColor(0xB3000000.toInt()) }
    private val sectionList: ListView = ProUi.list(ctx)
    internal val entryList: ListView = ProUi.list(ctx)
    private val pageTitle = ProUi.text(ctx, 22f, bold = true)
    private val pagePath = ProUi.text(ctx, 13f, ProUi.MUTED)

    /** Sous-pages ouvertes (Playlists > une playlist…) ; vide = page de la rubrique. */
    private val stack = ArrayList<Page>()
    private var section = 0
    internal var rows: List<Entry> = emptyList()
        private set

    val isShown get() = view.visibility == View.VISIBLE

    private fun dp(v: Int) = ProUi.dp(ctx, v)

    // Adaptateurs créés avant init (qui s'en sert).
    private val sectionAdapter = object : BaseAdapter() {
        override fun getCount() = sections.size
        override fun getItem(p: Int) = sections[p].title
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val v = (convert as? LinearLayout) ?: LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(13), dp(14), dp(13))
                addView(icon(0), LinearLayout.LayoutParams(dp(24), dp(24)))
                addView(ProUi.text(ctx, 17f).apply { setPadding(dp(16), 0, 0, 0) })
            }
            val s = sections[p]
            v.background = rowBg(p == section)
            (v.getChildAt(0) as ImageView).apply { setImageResource(s.icon); setColorFilter(if (p == section) ProUi.ACCENT else ProUi.TEXT) }
            (v.getChildAt(1) as TextView).text = s.title
            return v
        }
    }

    private class Holder(val icon: ImageView, val title: TextView, val value: TextView, val sw: View, val knob: View, val chevron: TextView)

    private val entryAdapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(p: Int) = rows[p].title
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val v = convert ?: LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(58)
                setPadding(dp(14), dp(9), dp(16), dp(9))
                background = rowBg(false)
                val ic = icon(0)
                val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(12), 0) }
                val t = ProUi.text(ctx, 17f)
                val s = ProUi.text(ctx, 13f, ProUi.MUTED, lines = 2)
                col.addView(t); col.addView(s)
                // Interrupteur dessiné : rail + bouton rond qui glisse.
                val sw = FrameLayout(ctx)
                val knob = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) } }
                sw.addView(knob, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER_VERTICAL))
                val chev = ProUi.text(ctx, 22f, ProUi.MUTED).apply { text = "›" }
                addView(ic, LinearLayout.LayoutParams(dp(24), dp(24)))
                addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(sw, LinearLayout.LayoutParams(dp(42), dp(24)))
                addView(chev)
                tag = Holder(ic, t, s, sw, knob, chev)
            }
            val h = v.tag as Holder
            val e = rows[p]
            h.icon.setImageResource(e.icon)
            h.icon.setColorFilter(if (e.danger) DANGER else ProUi.TEXT)
            h.title.text = e.title
            h.title.setTextColor(if (e.danger) DANGER else ProUi.TEXT)
            h.value.text = e.value
            h.value.visibility = if (e.value.isEmpty()) View.GONE else View.VISIBLE
            if (e.toggle != null) {
                h.sw.visibility = View.VISIBLE
                h.sw.background = GradientDrawable().apply { setColor(if (e.toggle) ProUi.ACCENT else 0xFF5B616E.toInt()); cornerRadius = dp(12).toFloat() }
                val shift = if (e.toggle) dp(21).toFloat() else dp(3).toFloat()
                if (h.knob.translationX != shift) h.knob.animate().translationX(shift).setDuration(160).start()
                h.chevron.visibility = View.GONE
            } else {
                h.sw.visibility = View.GONE
                h.chevron.visibility = if (e.page != null) View.VISIBLE else View.GONE
            }
            return v
        }
    }

    init {
        val panel = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        // ----- Gauche : rubriques -----
        val left = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(DARK)
            setPadding(dp(12), dp(24), dp(12), dp(16))
        }
        left.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, 0, dp(18))
            addView(icon(R.drawable.ic_s_settings, ProUi.ACCENT), LinearLayout.LayoutParams(dp(26), dp(26)))
            addView(ProUi.text(ctx, 22f, bold = true).apply { text = "Réglages"; setPadding(dp(12), 0, 0, 0) })
        })
        sectionList.adapter = sectionAdapter
        sectionList.divider = null
        left.addView(sectionList, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ----- Droite : options -----
        val right = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(MID)
            setPadding(dp(20), dp(24), dp(20), dp(16))
        }
        right.addView(pagePath.apply { setPadding(dp(12), 0, 0, 0) })
        right.addView(pageTitle.apply { setPadding(dp(12), dp(2), 0, dp(14)) })
        entryList.adapter = entryAdapter
        entryList.divider = null
        right.addView(entryList, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        panel.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.34f))
        panel.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.66f))
        view.addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        sectionList.setOnItemSelectedListener(object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (pos != section || stack.isNotEmpty()) { section = pos; stack.clear(); fill(animate = true) }
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        })
        sectionList.setOnItemClickListener { _, _, pos, _ ->
            if (pos != section || stack.isNotEmpty()) { section = pos; stack.clear(); fill(animate = true) }
            focusEntries()
        }
        entryList.setOnItemClickListener { _, _, pos, _ -> click(pos) }
        sectionList.setOnKeyListener { _, k, e ->
            if (e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_RIGHT) { focusEntries(); true } else false
        }
        entryList.setOnKeyListener { _, k, e ->
            if (e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_LEFT) { back(); true } else false
        }
    }

    /** Ouvre le panneau sur la rubrique [start] (0 = la première). */
    fun show(start: Int = section, focusRight: Boolean = false) {
        section = start.coerceIn(0, (sections.size - 1).coerceAtLeast(0))
        stack.clear()
        sectionAdapter.notifyDataSetChanged()
        fill(animate = false)
        Anim.slideIn(view, fromLeft = false)
        view.bringToFront()
        sectionList.setSelection(section)
        if (focusRight) focusEntries() else sectionList.requestFocus()
    }

    fun hide() {
        if (!isShown) return
        view.visibility = View.GONE
        stack.clear()
        onClose()
    }

    /** Ouvre une sous-page dans la colonne de droite (ex. une playlist). */
    fun push(p: Page) {
        stack += p
        fill(animate = true)
        focusEntries()
    }

    /** Valeurs changées ailleurs (fenêtre fermée, chargement fini) : la page se redessine. */
    fun refresh() {
        if (!isShown) return
        val pos = entryList.selectedItemPosition
        fill(animate = false)
        if (pos >= 0) entryList.setSelection(pos.coerceAtMost((rows.size - 1).coerceAtLeast(0)))
    }

    /** Retour : sous-page -> page, droite -> gauche, gauche -> fermé. Vrai si le panneau l'a pris. */
    fun back(): Boolean {
        if (!isShown) return false
        when {
            stack.isNotEmpty() -> { stack.removeAt(stack.lastIndex); fill(animate = true); focusEntries() }
            entryList.hasFocus() -> { sectionList.requestFocus(); sectionList.setSelection(section) }
            else -> hide()
        }
        return true
    }

    internal fun click(pos: Int) {
        val e = rows.getOrNull(pos) ?: return
        when {
            e.page != null -> push(e.page.invoke())
            else -> { e.action?.invoke(); refresh() }
        }
    }

    private fun focusEntries() {
        if (rows.isEmpty()) return
        entryList.requestFocus()
        if (entryList.selectedItemPosition < 0) entryList.setSelection(0)
    }

    private fun currentPage(): Page? = stack.lastOrNull() ?: sections.getOrNull(section)?.page

    private fun fill(animate: Boolean) {
        val p = currentPage() ?: return
        rows = p.entries()
        pageTitle.text = p.title
        pagePath.text = if (stack.isEmpty()) "Réglages" else "Réglages  ›  " + (listOfNotNull(sections.getOrNull(section)?.page?.title) + stack.dropLast(1).map { it.title }).joinToString("  ›  ")
        entryAdapter.notifyDataSetChanged()
        if (animate) { entryList.setSelection(0); Anim.fadeIn(entryList, 180) }
        sectionAdapter.notifyDataSetChanged()
    }

    private fun icon(res: Int, tint: Int = ProUi.TEXT) = ImageView(ctx).apply {
        setImageResource(res)
        setColorFilter(tint)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    /** Fond de ligne : gris clair arrondi quand elle est choisie, comme sur les box. */
    private fun rowBg(current: Boolean): StateListDrawable = StateListDrawable().apply {
        val on = GradientDrawable().apply { setColor(FOCUS); cornerRadius = dp(8).toFloat() }
        addState(intArrayOf(android.R.attr.state_focused), on)
        addState(intArrayOf(android.R.attr.state_pressed), on)
        addState(intArrayOf(android.R.attr.state_selected), on)
        addState(intArrayOf(), if (current) GradientDrawable().apply { setColor(CURRENT); cornerRadius = dp(8).toFloat() } else ColorDrawable(Color.TRANSPARENT))
    }

    companion object {
        const val DARK = 0xF70F1115.toInt()
        const val MID = 0xF7191C22.toInt()
        const val FOCUS = 0x38FFFFFF
        const val CURRENT = 0x14FFFFFF
        const val DANGER = 0xFFFF7A7A.toInt()
    }
}
