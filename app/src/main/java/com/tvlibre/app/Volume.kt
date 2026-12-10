package com.tvlibre.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.exoplayer.ExoPlayer

/**
 * Son et volume avec la télécommande (+ / − / muet) pendant une chaîne, avec la barre 🔊 à
 * l'écran. Box dont le volume d'Android est réglable : on règle le volume de la box. Box au
 * volume « fixe » (le son passe par la télé) : l'appli règle son propre volume, de 0 à 150 %
 * (au-delà de 100 % le son est amplifié).
 */
object Volume {
    private const val TAG = "tvlibre-volume"
    private val main = Handler(Looper.getMainLooper())
    private var enhancer: LoudnessEnhancer? = null
    private var enhancerSession = 0

    fun isVolumeKey(k: Int) = k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_MUTE || k == KeyEvent.KEYCODE_MUTE

    private fun sp(ctx: Context) = ctx.getSharedPreferences("volume", Context.MODE_PRIVATE)

    /** Volume propre à l'appli (0..150) et muet : appliqués au lecteur à chaque chaîne. */
    fun apply(ctx: Context, player: ExoPlayer?) {
        player ?: return
        val s = sp(ctx)
        val level = s.getInt("level", 100)
        val muted = s.getBoolean("muted", false)
        player.volume = if (muted) 0f else (minOf(level, 100) / 100f)
        runCatching {
            val session = player.audioSessionId
            if (session != 0 && session != enhancerSession) {
                enhancer?.release(); enhancer = LoudnessEnhancer(session); enhancerSession = session
            }
            enhancer?.apply {
                setTargetGain(if (muted || level <= 100) 0 else (level - 100) * 30) // jusqu'à +15 dB
                enabled = !muted && level > 100
            }
        }
    }

    /** Touche +, − ou muet : true si elle est prise ici. */
    fun onKey(a: Activity, keyCode: Int, player: ExoPlayer?): Boolean {
        if (!isVolumeKey(keyCode)) return false
        val am = a.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val mute = keyCode == KeyEvent.KEYCODE_VOLUME_MUTE || keyCode == KeyEvent.KEYCODE_MUTE
        val up = keyCode == KeyEvent.KEYCODE_VOLUME_UP
        val s = sp(a)
        var muted = s.getBoolean("muted", false)
        var level = s.getInt("level", 100)
        val boxVolume = !am.isVolumeFixed && player != null
        if (mute) muted = !muted
        else {
            if (muted) muted = false
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (boxVolume && (up && cur < max || !up && (level <= 100 && cur > 0))) {
                // Volume de la box d'abord ; au maximum, l'appli amplifie jusqu'à 150 %.
                if (level > 100 && !up) level = (level - 10).coerceAtLeast(100)
                else runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0) }
            } else level = (level + if (up) 10 else -10).coerceIn(0, 150)
        }
        s.edit().putInt("level", level).putBoolean("muted", muted).apply()
        apply(a, player)
        val pct = if (muted) 0 else if (boxVolume && level <= 100) {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
        } else level
        show(a, muted, pct)
        // Volume « fixe » : la touche continue aussi vers la télé (HDMI-CEC), rien n'est bloqué.
        return !am.isVolumeFixed
    }

    /** La touche est gardée par l'appli (sinon elle va aussi à Android / à la télé). */
    fun consumes(ctx: Context) = !(ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isVolumeFixed

    private fun dp(a: Activity, v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), a.resources.displayMetrics).toInt()

    private fun show(a: Activity, muted: Boolean, pct: Int) {
        val content = a.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout ?: return
        var box = content.findViewWithTag<LinearLayout>(TAG)
        if (box == null) {
            box = LinearLayout(a).apply {
                tag = TAG
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(a, 16), dp(a, 10), dp(a, 16), dp(a, 10))
                background = GradientDrawable().apply { cornerRadius = dp(a, 12).toFloat(); setColor(0xE0202830.toInt()) }
                elevation = dp(a, 12).toFloat()
                addView(TextView(a).apply { setTextColor(Color.WHITE); textSize = 20f })
                addView(ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 150 }, LinearLayout.LayoutParams(dp(a, 200), dp(a, 10)).apply { leftMargin = dp(a, 12) })
            }
            content.addView(box, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(a, 30) })
        }
        box.bringToFront()
        val label = if (muted) "🔇 Son coupé" else (if (pct == 0) "🔈" else if (pct < 60) "🔉" else "🔊") + " $pct %"
        (box.getChildAt(0) as TextView).text = label
        android.util.Log.i("TVLibreVolume", label)
        (box.getChildAt(1) as ProgressBar).apply { visibility = if (muted) View.GONE else View.VISIBLE; progress = pct }
        box.visibility = View.VISIBLE
        val b = box
        main.removeCallbacksAndMessages(TAG)
        main.postAtTime({ (b.parent as? ViewGroup)?.removeView(b) }, TAG, android.os.SystemClock.uptimeMillis() + 2500)
    }
}
