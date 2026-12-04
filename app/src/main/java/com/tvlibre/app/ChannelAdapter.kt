package com.tvlibre.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

class ChannelAdapter(
    private val onClick: (Channel) -> Unit,
    private val onStar: (Channel) -> Unit,
    private val onMenu: (Channel) -> Unit = onStar,
    private val onFocus: (Channel) -> Unit = {},
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    private var items: List<Channel> = emptyList()
    private var favorites: Set<String> = emptySet()

    fun submit(list: List<Channel>, favs: Set<String>) {
        items = list
        favorites = favs
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val logo: ImageView = v.findViewById(R.id.logo)
        val name: TextView = v.findViewById(R.id.name)
        val group: TextView = v.findViewById(R.id.group)
        val star: TextView = v.findViewById(R.id.star)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val c = items[position]
        // Numéro de la chaîne dans la catégorie (comme sur un décodeur).
        h.name.text = "${position + 1}   ${c.name}"
        h.group.text = if (c.lang.isNotEmpty()) "${c.group}  ·  🔊 ${c.lang}" else c.group
        h.star.text = if (c.url in favorites) "★" else "☆"
        h.logo.load(c.logo.ifBlank { null }) {
            crossfade(true)
            placeholder(R.drawable.ic_launcher)
            error(R.drawable.ic_launcher)
        }
        h.itemView.setOnClickListener { onClick(c) }
        h.itemView.setOnLongClickListener { onMenu(c); true }
        h.star.setOnClickListener { onStar(c) }
        h.itemView.setOnFocusChangeListener { _, has -> if (has) onFocus(c) }
    }
}
