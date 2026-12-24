package com.tvlibre.app

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.AbsListView
import android.widget.AdapterView
import android.widget.ListView

/**
 * Effets des deux applis, à la manière des box IPTV : ligne choisie qui grossit doucement et se
 * détache, panneaux qui glissent depuis la gauche, bandeau d'infos qui monte du bas, image qui
 * apparaît en fondu au changement de chaîne. Animations courtes (≤ 220 ms) : la télécommande
 * n'attend jamais.
 */
object Anim {
    const val ZOOM = 1.04f
    private const val FAST = 140L
    private const val SLIDE = 220L
    private val ease = DecelerateInterpolator(1.6f)

    private fun dp(v: View, x: Float) = x * v.resources.displayMetrics.density

    /** Ligne choisie à la télécommande : grossit et passe au-dessus des autres. */
    fun focus(v: View, on: Boolean) {
        v.pivotX = v.width / 2f
        v.pivotY = v.height / 2f
        v.animate().cancel()
        // Ligne en train de quitter la liste (recyclée) : valeur posée directement, sans animation,
        // pour qu'elle ne garde pas un « état transitoire » qui bloque son recyclage.
        if (!on && (v.parent == null || !v.isAttachedToWindow)) { reset(v); return }
        v.animate()
            .scaleX(if (on) ZOOM else 1f).scaleY(if (on) ZOOM else 1f)
            .translationZ(if (on) dp(v, 6f) else 0f)
            .setDuration(FAST).setInterpolator(ease).start()
    }

    /** Remet une ligne recyclée à sa taille normale, sans animation. */
    fun reset(v: View) {
        v.animate().cancel()
        v.scaleX = 1f; v.scaleY = 1f; v.translationZ = 0f
    }

    /** Panneau qui arrive depuis la gauche (liste des chaînes, menu). */
    fun slideIn(v: View, fromLeft: Boolean = true) {
        v.animate().cancel()
        val shown = v.visibility == View.VISIBLE && v.alpha == 1f && v.translationX == 0f
        v.visibility = View.VISIBLE
        if (shown) return
        v.alpha = 0f
        v.translationX = dp(v, if (fromLeft) -48f else 48f)
        v.animate().alpha(1f).translationX(0f).setDuration(SLIDE).setInterpolator(ease).start()
    }

    /** Bandeau qui monte du bas de l'écran (infos de la chaîne). */
    fun riseIn(v: View) {
        v.animate().cancel()
        val wasShown = v.visibility == View.VISIBLE
        v.visibility = View.VISIBLE
        if (wasShown) { v.alpha = 1f; v.translationY = 0f; return }
        v.alpha = 0f
        v.translationY = dp(v, 40f)
        v.animate().alpha(1f).translationY(0f).setDuration(SLIDE).setInterpolator(ease).start()
    }

    /** Bandeau qui redescend puis disparaît. */
    fun sinkOut(v: View) {
        if (v.visibility != View.VISIBLE) return
        v.animate().cancel()
        v.animate().alpha(0f).translationY(dp(v, 40f)).setDuration(FAST).setInterpolator(ease)
            .withEndAction { v.visibility = View.GONE; v.alpha = 1f; v.translationY = 0f }.start()
    }

    /** Apparition en fondu (image d'une nouvelle chaîne, aperçu). */
    fun fadeIn(v: View, ms: Long = 260L) {
        v.animate().cancel()
        v.visibility = View.VISIBLE
        v.alpha = 0f
        v.animate().alpha(1f).setDuration(ms).setInterpolator(ease).start()
    }
}

/**
 * Liste (télécommande) dont la ligne choisie grossit comme sur les box IPTV. La ligne revient
 * à sa taille quand la liste perd la main ou quand la ligne est recyclée.
 */
class ZoomListView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ListView(ctx, attrs) {
    private var zoomed: View? = null
    private var userListener: OnItemSelectedListener? = null

    init {
        clipToPadding = false
        clipChildren = false
        super.setOnItemSelectedListener(object : OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                rezoom()
                userListener?.onItemSelected(p, v, pos, id)
            }
            override fun onNothingSelected(p: AdapterView<*>?) {
                rezoom()
                userListener?.onNothingSelected(p)
            }
        })
        setRecyclerListener { v -> Anim.reset(v); if (zoomed === v) zoomed = null }
        setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, state: Int) {}
            override fun onScroll(view: AbsListView?, first: Int, count: Int, total: Int) { post { rezoom() } }
        })
    }

    override fun setOnItemSelectedListener(l: OnItemSelectedListener?) { userListener = l }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        rezoom()
    }

    /** Seule la ligne choisie (liste qui a la main) est grossie. */
    private fun rezoom() {
        val want = if (hasFocus() && isInTouchMode.not()) selectedView else null
        if (want === zoomed) return
        zoomed?.let { Anim.focus(it, false) }
        want?.let { Anim.focus(it, true) }
        zoomed = want
    }

    override fun layoutChildren() {
        super.layoutChildren()
        // Lignes réutilisées après un défilement : seule la ligne choisie reste grossie.
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c !== zoomed && c.scaleX != 1f && c.animation == null) Anim.reset(c)
        }
        if (zoomed != null && zoomed !== selectedView) { zoomed = null; post { rezoom() } }
        else if (zoomed == null) post { rezoom() }
    }
}
