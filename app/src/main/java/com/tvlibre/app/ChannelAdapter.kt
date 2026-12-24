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
        val epg: TextView = v.findViewById(R.id.epg)
        val progress: android.widget.ProgressBar = v.findViewById(R.id.epgProgress)
    }

    /** Le guide a changé (téléchargé, mis à jour) : on rafraîchit les lignes. */
    fun refreshEpg() = notifyItemRangeChanged(0, items.size)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false))

    /** Ligne animée (zoom) qui sort de l'écran : remise à plat puis recyclée normalement. */
    override fun onFailedToRecycleView(h: VH): Boolean { Anim.reset(h.itemView); return true }

    override fun onViewRecycled(h: VH) { Anim.reset(h.itemView) }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val c = items[position]
        // Numéro de la chaîne dans la catégorie (comme sur un décodeur).
        h.name.text = "${position + 1}   ${c.name}"
        h.group.text = if (c.lang.isNotEmpty()) "${c.group}  ·  🔊 ${c.lang}" else c.group
        h.star.text = if (c.url in favorites) "★" else "☆"
        // Guide : « ▶ 20:00 Journal » + avancement ; ligne cachée sans programme.
        val (now, next) = Epg.nowNext(c)
        if (now != null || next != null) {
            h.epg.visibility = View.VISIBLE
            h.epg.text = EpgText.line(now, next)
            h.progress.visibility = if (now != null) View.VISIBLE else View.GONE
            now?.let { h.progress.progress = Epg.progress(it) }
        } else {
            h.epg.visibility = View.GONE
            h.progress.visibility = View.GONE
        }
        h.logo.load(c.logo.ifBlank { null }) {
            crossfade(true)
            placeholder(R.drawable.ic_launcher)
            error(R.drawable.ic_launcher)
        }
        h.itemView.setOnClickListener { onClick(c) }
        h.itemView.setOnLongClickListener { onMenu(c); true }
        h.star.setOnClickListener { onStar(c) }
        // Ligne choisie à la télécommande : elle grossit doucement (effet box IPTV).
        if (!h.itemView.hasFocus()) Anim.reset(h.itemView)
        h.itemView.setOnFocusChangeListener { v, has -> Anim.focus(v, has); if (has) onFocus(c) }
    }
}
