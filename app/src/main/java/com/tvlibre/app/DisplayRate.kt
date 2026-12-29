package com.tvlibre.app

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.video.VideoFrameMetadataListener

/**
 * Fréquence de l'écran calée sur celle de la chaîne (comme l'option « AFR » de TiviMate).
 *
 * Les chaînes françaises et algériennes sont en 25 ou 50 images/s, mais la plupart des box
 * sortent en 60 Hz : une image sur cinq reste affichée plus longtemps et le mouvement est
 * saccadé, même quand le flux arrive bien. Sur une télé/box, l'écran passe en 50 Hz (ou la
 * fréquence qui va avec la chaîne) si la télé le permet, puis revient comme avant à la sortie.
 */
object DisplayRate {
    data class Mode(val id: Int, val width: Int, val height: Int, val refresh: Float)

    /** Images par seconde d'après l'écart entre les images (médiane, en microsecondes). */
    fun fps(deltasUs: List<Long>): Float? {
        val d = deltasUs.filter { it in 5_000..100_000 }.sorted()
        if (d.size < 10) return null
        return 1_000_000f / d[d.size / 2]
    }

    /** true si l'écran à [refresh] Hz montre chaque image le même temps (25 i/s à 50 Hz, 30 i/s à 60 Hz…). */
    fun fits(refresh: Float, fps: Float): Boolean {
        val ratio = refresh / fps
        val k = Math.round(ratio)
        return k >= 1 && kotlin.math.abs(ratio - k) / k < 0.004f
    }

    /**
     * Mode d'écran à choisir pour [fps] images/s : même définition que le mode actuel, fréquence
     * multiple de celle de la chaîne. null : l'écran actuel convient déjà, ou aucun mode ne va.
     */
    fun choose(modes: List<Mode>, current: Mode, fps: Float): Mode? {
        if (fps < 20f || fps > 65f || fits(current.refresh, fps)) return null
        // 50 Hz plutôt que 25 Hz (moins de scintillement), 24 Hz seulement s'il n'y a rien d'autre (films).
        return modes.filter { it.width == current.width && it.height == current.height && fits(it.refresh, fps) }
            .minWithOrNull(compareBy<Mode>({ it.refresh < 47f }, { kotlin.math.abs(it.refresh - current.refresh) }))
    }

    /** Suit une lecture : mesure la fréquence des premières images et règle l'écran une fois. */
    class Matcher(private val activity: Activity) {
        private val main = Handler(Looper.getMainLooper())
        private var player: ExoPlayer? = null
        private val deltas = ArrayList<Long>()
        private var last = -1L
        private var switched = false

        // Appelé par le fil de lecture d'ExoPlayer, à chaque image affichée.
        private val listener = VideoFrameMetadataListener { presentationTimeUs, _, _, _ ->
            val f = synchronized(deltas) {
                if (last >= 0) deltas.add(presentationTimeUs - last)
                last = presentationTimeUs
                if (deltas.size == 60) fps(deltas.toList()) else null
            }
            if (f != null) main.post { apply(f) }
        }

        /** À appeler à chaque nouvelle chaîne. */
        fun watch(p: ExoPlayer) {
            if (Build.VERSION.SDK_INT < 23 || !isTv(activity)) return
            if (player !== p) {
                player?.let { old -> runCatching { old.clearVideoFrameMetadataListener(listener) } }
                player = p
            }
            synchronized(deltas) { deltas.clear(); last = -1L }
            runCatching { p.setVideoFrameMetadataListener(listener) }
        }

        private fun apply(fps: Float) {
            player?.let { runCatching { it.clearVideoFrameMetadataListener(listener) } }
            if (Build.VERSION.SDK_INT < 23 || activity.isFinishing) return
            if (Build.VERSION.SDK_INT >= 24 && activity.isInMultiWindowMode) return
            runCatching {
                @Suppress("DEPRECATION")
                val display = activity.windowManager.defaultDisplay
                val cur = display.mode
                val modes = display.supportedModes.map { Mode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
                val now = Mode(cur.modeId, cur.physicalWidth, cur.physicalHeight, cur.refreshRate)
                val best = choose(modes, now, fps) ?: return
                val attrs = activity.window.attributes
                attrs.preferredDisplayModeId = best.id
                activity.window.attributes = attrs
                switched = true
            }
        }

        /** Sortie du lecteur : l'écran reprend sa fréquence habituelle. */
        fun reset() {
            player?.let { runCatching { it.clearVideoFrameMetadataListener(listener) } }
            player = null
            if (!switched || Build.VERSION.SDK_INT < 23) return
            switched = false
            runCatching {
                val attrs = activity.window.attributes
                attrs.preferredDisplayModeId = 0
                activity.window.attributes = attrs
            }
        }
    }
}
