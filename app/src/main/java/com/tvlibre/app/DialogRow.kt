package com.tvlibre.app

import android.content.Context
import android.os.SystemClock
import android.util.AttributeSet
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.widget.AppCompatCheckedTextView

/**
 * Ligne des menus et fenêtres à choix (les trois applis, thème ThemeOverlay.TVLibre.Dialog) :
 * fond bleu vif quand elle est choisie, qui grossit doucement (comme les listes de chaînes),
 * et lignes qui arrivent l'une après l'autre en glissant à l'ouverture du menu.
 */
class DialogRow @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null, defStyle: Int = android.R.attr.checkedTextViewStyle) :
    AppCompatCheckedTextView(ctx, attrs, defStyle) {

    private var lit = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Lignes posées ensemble (ouverture du menu) : petit décalage entre chacune. Défilement long : rien.
        val now = SystemClock.uptimeMillis()
        if (now - lastAttach > BATCH_MS) batch = 0
        lastAttach = now
        val i = batch++
        if (i >= MAX_ROWS) return
        animate().cancel()
        alpha = 0f
        translationX = resources.displayMetrics.density * 36f
        animate().alpha(1f).translationX(0f).setStartDelay(i * STEP_MS).setDuration(SLIDE_MS)
            .setInterpolator(ease).start()
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        alpha = 1f; translationX = 0f
        Anim.reset(this); lit = false
        super.onDetachedFromWindow()
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        val on = isSelected || isFocused || isPressed
        if (on == lit) return
        lit = on
        if (!isAttachedToWindow) { Anim.reset(this); return }
        pivotX = width / 2f; pivotY = height / 2f
        // Seulement la taille : l'arrivée en glissant (alpha, position) continue sans être coupée.
        animate().scaleX(if (on) Anim.ZOOM else 1f).scaleY(if (on) Anim.ZOOM else 1f)
            .setStartDelay(0).setDuration(140).setInterpolator(ease).start()
    }

    private companion object {
        const val BATCH_MS = 250L
        const val MAX_ROWS = 14
        const val STEP_MS = 28L
        const val SLIDE_MS = 240L
        val ease = DecelerateInterpolator(1.6f)
        var lastAttach = 0L
        var batch = 0
    }
}
