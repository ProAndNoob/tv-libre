package com.tvlibre.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Écran d'accueil en grandes tuiles, comme les applis IPTV habituelles :
 * TV en direct, Guide TV, Favoris, Récents, Pays, Catégories, Mes playlists, Recherche, Réglages.
 */
@SuppressLint("ViewConstructor")
class HomeView(ctx: Context, subtitle: String, tiles: List<Tile>) : LinearLayout(ctx) {

    /** Une tuile : icône, nom, action ; appui long facultatif (réglage de la rubrique). */
    class Tile(val icon: String, val label: String, val action: () -> Unit, val longPress: (() -> Unit)? = null)

    private val first: View

    init {
        orientation = VERTICAL
        setBackgroundColor(ctx.getColor(R.color.bg))
        isClickable = true // les touches ne passent pas à la liste dessous
        val dp = resources.displayMetrics.density
        val tv = isTv(ctx)
        val pad = (if (tv) 48 else 16) * dp
        setPadding(pad.toInt(), (if (tv) 32 else 24).times(dp).toInt(), pad.toInt(), (if (tv) 32 else 16).times(dp).toInt())

        addView(TextView(ctx).apply {
            text = ctx.getString(R.string.home_title)
            setTextColor(ctx.getColor(R.color.text))
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
        })
        addView(TextView(ctx).apply {
            text = subtitle
            setTextColor(ctx.getColor(R.color.muted))
            textSize = 14f
            setPadding(0, 0, 0, (12 * dp).toInt())
        })

        val cols = if (tiles.size > 12) 4 else 3
        val views = mutableListOf<View>()
        tiles.chunked(cols).forEach { row ->
            val line = LinearLayout(ctx).apply { orientation = HORIZONTAL }
            row.forEach { t ->
                val tile = TextView(ctx).apply {
                    text = "${t.icon}\n${t.label}"
                    gravity = Gravity.CENTER
                    setTextColor(ctx.getColor(R.color.text))
                    textSize = if (tv) 20f else 15f
                    setBackgroundResource(R.drawable.tile_bg)
                    isFocusable = true
                    isClickable = true
                    setOnClickListener { t.action() }
                    t.longPress?.let { lp -> setOnLongClickListener { lp(); true } }
                }
                views += tile
                line.addView(tile, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                    val m = (6 * dp).toInt(); setMargins(m, m, m, m)
                })
            }
            repeat(cols - row.size) { line.addView(View(ctx), LayoutParams(0, 1, 1f)) }
            addView(line, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        first = views.first()
    }

    fun focusFirst() = first.post { first.requestFocus() }
}
