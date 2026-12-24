package com.tvlibre.app

import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Colonne de gauche (grand écran) : catégories avec leur nombre de chaînes. */
class CategoryAdapter(
    private val onFocus: (Int) -> Unit,
    private val onClick: (Int) -> Unit,
    private val onLong: (Int) -> Unit = {},
) : RecyclerView.Adapter<CategoryAdapter.VH>() {
    private var items: List<Pair<String, Int>> = emptyList()
    private var selectedRaw = 0
    var selected: Int
        get() = selectedRaw
        set(v) { val old = selectedRaw; selectedRaw = v; notifyItemChanged(old); notifyItemChanged(v) }

    fun submit(list: List<Pair<String, Int>>, sel: Int) {
        // Même liste : on change seulement la sélection (le focus de la télécommande reste en place).
        if (list == items) { if (sel != selected) selected = sel; return }
        items = list
        selectedRaw = sel
        notifyDataSetChanged()
    }


    class VH(val row: LinearLayout, val name: TextView, val count: TextView) : RecyclerView.ViewHolder(row)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx = parent.context
        val d = ctx.resources.displayMetrics.density
        val name = TextView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            textSize = 15f
            setTextColor(ctx.getColor(R.color.text))
        }
        val count = TextView(ctx).apply {
            textSize = 13f
            setTextColor(ctx.getColor(R.color.muted))
            gravity = Gravity.END
        }
        val row = LinearLayout(ctx).apply {
            layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = (2 * d).toInt() }
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
            setBackgroundResource(R.drawable.item_bg)
            isFocusable = true
            isClickable = true
            addView(name)
            addView(count)
        }
        return VH(row, name, count)
    }

    /** Ligne animée (zoom) qui sort de l'écran : remise à plat puis recyclée normalement. */
    override fun onFailedToRecycleView(h: VH): Boolean { Anim.reset(h.itemView); return true }

    override fun onViewRecycled(h: VH) { Anim.reset(h.itemView) }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val (label, n) = items[position]
        h.name.text = label
        h.count.text = n.toString()
        h.name.setTypeface(null, if (position == selectedRaw) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        h.name.setTextColor(if (position == selectedRaw) 0xFFFFCC33.toInt() else h.row.context.getColor(R.color.text))
        h.row.setOnClickListener { onClick(h.bindingAdapterPosition) }
        h.row.setOnLongClickListener { onLong(h.bindingAdapterPosition); true }
        if (!h.row.hasFocus()) Anim.reset(h.row)
        h.row.setOnFocusChangeListener { v, has -> Anim.focus(v, has); if (has) onFocus(h.bindingAdapterPosition) }
    }
}
