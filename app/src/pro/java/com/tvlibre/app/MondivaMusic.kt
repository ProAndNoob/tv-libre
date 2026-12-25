package com.tvlibre.app

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Musique de l'ouverture Mondiva (20 s), calculée par l'appli au lancement (aucun fichier son) :
 * fanfare de trompettes et timbales en ré majeur dans l'esprit du Prélude du Te Deum de
 * Charpentier (l'indicatif de l'Eurovision, œuvre du XVIIe siècle) — version jouée par nous —,
 * foule de stade qui monte pendant l'élan, coup de pied, puis clameur et cymbale au but.
 */
class MondivaMusic {
    companion object {
        const val RATE = 22050
        const val SECONDS = 20
        private const val BEAT = 60f / 130f          // 130 battements par minute
        private const val PART2 = 12.45f              // reprise de la fanfare après le but

        // Mélodie (note MIDI, durée en temps). Ré majeur.
        private val MELODY_1 = listOf(
            62 to 1f, 69 to 1f, 69 to 0.75f, 71 to 0.25f, 69 to 1f,
            74 to 1f, 74 to 1f, 74 to 0.75f, 76 to 0.25f, 73 to 1f,
            74 to 1f, 69 to 1f, 71 to 0.75f, 73 to 0.25f, 74 to 1f,
            76 to 1.5f, 74 to 0.5f, 73 to 1f, 69 to 1f,
        )
        private val MELODY_2 = listOf(
            74 to 1f, 78 to 1f, 78 to 0.75f, 79 to 0.25f, 78 to 1f,
            76 to 1f, 81 to 1f, 79 to 0.75f, 78 to 0.25f, 76 to 1f,
            78 to 1f, 74 to 0.75f, 76 to 0.25f, 73 to 1f, 71 to 1f,
            69 to 1f, 76 to 1f, 74 to 3f,
        )
        // Basse / timbales : une fondamentale par demi-mesure (ré = 50, la = 45).
        private val BASS_1 = intArrayOf(50, 50, 50, 45, 50, 50, 45, 45)
        private val BASS_2 = intArrayOf(50, 50, 45, 45, 50, 45, 45, 50, 50)

        fun freq(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

        /** Toute la bande-son, en échantillons 16 bits mono. */
        fun render(): ShortArray {
            val n = RATE * SECONDS
            val out = FloatArray(n)
            val brass = brassTable()
            var t0 = 0.25f
            for ((note, beats) in MELODY_1) { trumpet(out, brass, note, t0, beats * BEAT, 0.30f); t0 += beats * BEAT }
            val end1 = t0
            t0 = PART2
            for ((note, beats) in MELODY_2) { trumpet(out, brass, note, t0, beats * BEAT, 0.34f); t0 += beats * BEAT }
            // Accord final tenu (ré – fa# – la) jusqu'au fondu.
            for (m in intArrayOf(62, 66, 69)) trumpet(out, brass, m, t0 - 3 * BEAT, 3 * BEAT + 1.2f, 0.12f)
            // Harmonie grave + timbales
            BASS_1.forEachIndexed { i, b -> val at = 0.25f + i * 2 * BEAT; trumpet(out, brass, b, at, 2 * BEAT, 0.12f); timpani(out, b - 12, at, 0.45f); timpani(out, b - 12, at + BEAT, 0.3f) }
            BASS_2.forEachIndexed { i, b -> val at = PART2 + i * 2 * BEAT; if (at < SECONDS - 0.5f) { trumpet(out, brass, b, at, 2 * BEAT, 0.13f); timpani(out, b - 12, at, 0.5f); timpani(out, b - 12, at + BEAT, 0.32f) } }
            // Roulement de timbales qui monte pendant l'élan du tireur.
            var r = end1 + 0.2f
            while (r < 11.15f) { val k = (r - end1) / (11.15f - end1); timpani(out, 38, r, 0.08f + 0.35f * k * k); r += 0.07f }
            crowd(out)
            kick(out, 11.2f)
            cymbal(out, 12.2f, 0.5f)
            cymbal(out, PART2, 0.25f)
            // Fondu final et limiteur doux.
            val fadeFrom = (19.2f * RATE).toInt()
            return ShortArray(n) { i ->
                var v = out[i]
                if (i > fadeFrom) v *= 1f - (i - fadeFrom).toFloat() / (n - fadeFrom)
                v = (v / (1f + abs(v))) * 1.35f   // compression douce, jamais de saturation
                (v.coerceIn(-1f, 1f) * 30000).toInt().toShort()
            }
        }

        /** Une période d'un son cuivré (harmoniques décroissantes, un peu brillant). */
        private fun brassTable(): FloatArray {
            val size = 2048
            val amps = floatArrayOf(1f, 0.75f, 0.6f, 0.45f, 0.32f, 0.22f, 0.15f, 0.1f)
            return FloatArray(size) { i ->
                var s = 0f
                for (h in amps.indices) s += amps[h] * sin(2 * PI * (h + 1) * i / size).toFloat()
                s / 3f
            }
        }

        private fun trumpet(out: FloatArray, table: FloatArray, midi: Int, at: Float, dur: Float, vol: Float) {
            val f = freq(midi)
            val start = (at * RATE).toInt()
            val len = ((dur * 0.96f + 0.08f) * RATE).toInt()
            var phase = 0.0
            for (i in 0 until len) {
                val idx = start + i; if (idx >= out.size) break
                val tt = i.toFloat() / RATE
                // Attaque rapide, léger vibrato, relâchement.
                val env = min(1f, tt / 0.025f) * (if (tt > dur * 0.96f) exp(-(tt - dur * 0.96f) * 30f) else 1f) * (0.85f + 0.15f * exp(-tt * 6f))
                val vib = 1.0 + 0.004 * sin(2 * PI * 5.5 * tt) * min(1f, tt * 3f)
                phase += f * vib / RATE
                out[idx] += table[((phase - phase.toLong()) * table.size).toInt()] * env * vol
            }
        }

        private fun timpani(out: FloatArray, midi: Int, at: Float, vol: Float) {
            val f = freq(midi)
            val start = (at * RATE).toInt()
            val len = (0.9f * RATE).toInt()
            val rnd = java.util.Random(midi * 31L + start)
            var phase = 0.0
            for (i in 0 until len) {
                val idx = start + i; if (idx >= out.size) break
                val tt = i.toFloat() / RATE
                phase += f * (1.0 + 0.3 * exp(-tt * 40.0)) / RATE
                val tone = sin(2 * PI * phase).toFloat() + 0.4f * sin(2 * PI * phase * 1.5).toFloat()
                val noise = (rnd.nextFloat() * 2 - 1) * exp(-tt * 60f) * 0.6f
                out[idx] += (tone * exp(-tt * 4.5f) + noise) * vol
            }
        }

        /** Foule : bruit filtré dont le volume suit l'action, avec quelques « ooh » chantés. */
        private fun crowd(out: FloatArray) {
            val rnd = java.util.Random(99)
            var lp1 = 0f; var lp2 = 0f
            for (i in out.indices) {
                val t = i.toFloat() / RATE
                val level = when {
                    t < 4.8f -> 0.02f
                    t < 6f -> 0.02f + 0.16f * (t - 4.8f) / 1.2f
                    t < 11.2f -> 0.18f + 0.12f * ((t - 6f) / 5.2f)
                    t < 12.2f -> 0.30f - 0.08f * (t - 11.2f)        // silence suspendu pendant le vol du ballon
                    t < 12.6f -> 0.22f + 0.6f * (t - 12.2f) / 0.4f // clameur
                    t < 16f -> 0.82f - 0.4f * (t - 12.6f) / 3.4f
                    else -> 0.42f * (1f - (t - 16f) / 4f).coerceAtLeast(0f)
                }
                val wn = rnd.nextFloat() * 2 - 1
                lp1 += 0.18f * (wn - lp1)          // coupe les aigus
                lp2 += 0.02f * (lp1 - lp2)         // retire le grave sourd
                val band = (lp1 - lp2) * 2.2f
                // Vagues de chants (modulation lente)
                val wave = 0.75f + 0.25f * sin(2 * PI.toFloat() * 0.7f * t) * sin(2 * PI.toFloat() * 0.23f * t + 1f)
                out[i] += band * level * wave
            }
        }

        private fun kick(out: FloatArray, at: Float) {
            val start = (at * RATE).toInt()
            var phase = 0.0
            for (i in 0 until (0.25f * RATE).toInt()) {
                val idx = start + i; if (idx >= out.size) break
                val tt = i.toFloat() / RATE
                phase += (60.0 + 140.0 * exp(-tt * 35.0)) / RATE
                out[idx] += sin(2 * PI * phase).toFloat() * exp(-tt * 14f) * 0.7f
            }
            // Souffle du ballon qui part
            val rnd = java.util.Random(3)
            var lp = 0f
            for (i in 0 until (0.9f * RATE).toInt()) {
                val idx = start + (0.05f * RATE).toInt() + i; if (idx >= out.size) break
                val tt = i.toFloat() / RATE
                lp += (0.05f + 0.4f * tt) * ((rnd.nextFloat() * 2 - 1) - lp)
                out[idx] += lp * sin(PI.toFloat() * tt / 0.9f) * 0.25f
            }
        }

        private fun cymbal(out: FloatArray, at: Float, vol: Float) {
            val start = (at * RATE).toInt()
            val rnd = java.util.Random(at.toLong() + 11)
            var prev = 0f
            for (i in 0 until (2.5f * RATE).toInt()) {
                val idx = start + i; if (idx >= out.size) break
                val tt = i.toFloat() / RATE
                val wn = rnd.nextFloat() * 2 - 1
                val hp = wn - prev; prev = wn                // garde les aigus
                out[idx] += hp * exp(-tt * 2.2f) * vol * 0.5f
            }
        }
    }

    @Volatile private var track: AudioTrack? = null
    @Volatile private var stopped = false

    /** Calcule la musique en arrière-plan puis la joue, calée sur l'horloge de l'animation. */
    fun play(elapsedMs: () -> Long) {
        stopped = false
        Thread {
            try {
                val pcm = render()
                if (stopped) return@Thread
                val pos = (elapsedMs() * RATE / 1000).toInt()
                if (pos >= pcm.size - RATE / 2) return@Thread
                @Suppress("DEPRECATION")
                val tr = AudioTrack(AudioManager.STREAM_MUSIC, RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, pcm.size * 2, AudioTrack.MODE_STATIC)
                tr.write(pcm, 0, pcm.size)
                synchronized(this) {
                    if (stopped) { tr.release(); return@Thread }
                    // Rattrape le temps de calcul : la musique reste calée sur l'image.
                    val now = (elapsedMs() * RATE / 1000).toInt().coerceIn(0, pcm.size - 1)
                    tr.setPlaybackHeadPosition(now)
                    tr.play()
                    track = tr
                }
            } catch (e: Throwable) {
                // Pas de son (box sans sortie audio…) : l'ouverture continue en silence.
            }
        }.apply { name = "mondiva-musique"; isDaemon = true }.start()
    }

    fun stop() {
        synchronized(this) {
            stopped = true
            track?.let { tr -> try { tr.pause(); tr.flush(); tr.stop() } catch (_: Throwable) {}; tr.release() }
            track = null
        }
    }
}
