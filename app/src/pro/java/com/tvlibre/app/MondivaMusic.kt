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
 * morceau original d'ambiance Ramadan en maqâm Hijaz sur ré — qanoun en trémolo, oud, ney,
 * nappe de cordes, darbouka et riq —, avec la foule du stade, le coup de pied et la clameur du but.
 */
class MondivaMusic {
    companion object {
        const val RATE = 22050
        const val SECONDS = 20

        // Hijaz sur ré : ré, mi♭, fa#, sol, la, si♭, do, ré (numéros MIDI).
        private const val D = 62; private const val EB = 63; private const val FS = 66; private const val G = 67
        private const val A = 69; private const val BB = 70; private const val C = 72; private const val D5 = 74

        // Thème (note, durée en temps ; 0 = silence).
        private val BAR1 = listOf(A to 1f, BB to 0.5f, A to 0.5f, G to 1f, FS to 0.5f, G to 0.5f)
        private val BAR2 = listOf(A to 2f, 0 to 1f, BB to 0.5f, C to 0.5f)
        private val BAR3 = listOf(D5 to 1f, C to 0.5f, BB to 0.5f, A to 1f, G to 0.5f, FS to 0.5f)
        private val BAR4 = listOf(G to 1f, FS to 0.5f, EB to 0.5f, D to 2f)

        fun freq(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

        /** Toute la bande-son, en échantillons 16 bits mono. */
        fun render(): ShortArray {
            val n = RATE * SECONDS
            val out = FloatArray(n)
            val strings = stringTable()

            // 1. Mur d'écrans (0 – 4 s) : arpèges de qanoun qui montent, ney tenu, riq léger.
            var t = 0.2f
            for (rep in 0 until 3) for (m in intArrayOf(D, FS, A, D5, A, FS)) { pluck(out, m + (if (rep == 2) 12 else 0), t, 0.9f, bright = true, vol = 0.22f); t += 0.2f }
            ney(out, A, 0.4f, 1.6f, 0.2f); ney(out, BB, 2.0f, 0.5f, 0.2f); ney(out, A, 2.5f, 1.4f, 0.22f)
            pad(out, strings, intArrayOf(D - 12, A - 12, D), 0.2f, 3.9f, 0.07f)
            var r = 0.2f; while (r < 3.9f) { riq(out, r, 0.08f); r += 0.4f }

            // 2. Stade (4 – 8,8 s) : l'oud joue le thème sur un rythme maqsoum de darbouka.
            val beat1 = 0.6f
            t = 4.0f
            for ((m, b) in BAR1 + BAR2) { if (m > 0) { pluck(out, m - 12, t, b * beat1 + 0.3f, bright = false, vol = 0.36f); ney(out, m, t, b * beat1, 0.1f) }; t += b * beat1 }
            pad(out, strings, intArrayOf(D - 12, A - 12, D), 4.0f, 4.8f, 0.06f)
            maqsoum(out, 4.0f, 8.8f, beat1, 0.32f)

            // 3. Élan du tireur (8,8 – 11,2 s) : le ney monte la-si♭-do-ré, roulement qui enfle.
            ney(out, A, 8.8f, 0.6f, 0.2f); ney(out, BB, 9.4f, 0.6f, 0.22f); ney(out, C, 10.0f, 0.6f, 0.24f); ney(out, D5, 10.6f, 0.6f, 0.26f)
            r = 8.8f; while (r < 11.15f) { val k = (r - 8.8f) / 2.35f; tek(out, r, 0.06f + 0.3f * k * k); r += 0.075f }
            // Ballon en l'air : trémolo de qanoun très doux, suspendu.
            r = 11.25f; while (r < 12.15f) { pluck(out, D5 + 12, r, 0.15f, bright = true, vol = 0.07f); r += 0.06f }

            // 4. But ! (12,25 – 18,2 s) : tout l'ensemble, thème complet plus vif.
            val beat2 = 0.5f
            t = 12.25f
            for ((m, b) in BAR1 + BAR3 + BAR4) {
                if (m > 0) {
                    // Qanoun en trémolo sur chaque note + oud à l'octave basse.
                    var q = 0f; while (q < b * beat2) { pluck(out, m, t + q, 0.25f, bright = true, vol = 0.17f); q += 0.083f }
                    pluck(out, m - 12, t, b * beat2 + 0.3f, bright = false, vol = 0.3f)
                    ney(out, m + 12, t, b * beat2, 0.07f)
                }
                t += b * beat2
            }
            pad(out, strings, intArrayOf(D - 12, A - 12, D, FS), 12.25f, 2f, 0.09f)
            pad(out, strings, intArrayOf(G - 12, BB - 12, D), 14.25f, 2f, 0.09f)
            pad(out, strings, intArrayOf(D - 12, A - 12, D, FS), 16.25f, 2f, 0.09f)
            maqsoum(out, 12.25f, 18.25f, beat2, 0.4f)
            r = 12.25f; while (r < 18.2f) { riq(out, r + beat2 / 2, 0.06f); r += beat2 }

            // 5. Logo (18,2 – 20 s) : glissando de qanoun et accord final de ré tenu.
            t = 18.25f
            for (m in intArrayOf(D, EB, FS, G, A, BB, C, D5, D5 + 1, D5 + 4, D5 + 5, D5 + 7)) { pluck(out, m, t, 1.6f, bright = true, vol = 0.14f); t += 0.04f }
            for (m in intArrayOf(D - 12, A - 12, D, FS)) pluck(out, m, 18.25f, 1.8f, bright = false, vol = 0.2f)
            pad(out, strings, intArrayOf(D - 12, A - 12, D, FS, A), 18.25f, 1.8f, 0.1f)
            dum(out, 18.25f, 0.5f)

            crowd(out)
            kick(out, 11.2f)
            cymbal(out, 12.2f, 0.35f)

            // Fondu final et limiteur doux.
            val fadeFrom = (19.2f * RATE).toInt()
            return ShortArray(n) { i ->
                var v = out[i]
                if (i > fadeFrom) v *= 1f - (i - fadeFrom).toFloat() / (n - fadeFrom)
                v = (v / (1f + abs(v))) * 1.35f   // compression douce, jamais de saturation
                (v.coerceIn(-1f, 1f) * 30000).toInt().toShort()
            }
        }

        /** Une période d'un son de cordes frottées (harmoniques en 1/n). */
        private fun stringTable(): FloatArray {
            val size = 2048
            return FloatArray(size) { i ->
                var s = 0f
                for (h in 1..10) s += (1f / h) * sin(2 * PI * h * i / size).toFloat()
                s / 2.5f
            }
        }

        /** Corde pincée (Karplus-Strong) : oud (sombre) ou qanoun (brillant). */
        private fun pluck(out: FloatArray, midi: Int, at: Float, dur: Float, bright: Boolean, vol: Float) {
            val f = freq(midi)
            val period = (RATE / f).toInt().coerceAtLeast(2)
            val rnd = java.util.Random(midi * 7919L + (at * 1000).toLong())
            val buf = FloatArray(period) { rnd.nextFloat() * 2 - 1 }
            // Attaque adoucie pour l'oud (plectre en plume, son rond).
            if (!bright) for (k in 1 until period) buf[k] = 0.5f * (buf[k] + buf[k - 1])
            val decay = if (bright) 0.997f else 0.994f
            val start = (at * RATE).toInt()
            val len = (dur * RATE).toInt()
            var idx = 0
            for (i in 0 until len) {
                val o = start + i; if (o >= out.size) break
                val nxt = (idx + 1) % period
                val v = buf[idx]
                buf[idx] = decay * (if (bright) 0.5f * (v + buf[nxt]) else 0.25f * v + 0.75f * buf[nxt])
                val rel = if (i > len - 600) (len - i) / 600f else 1f
                out[o] += v * vol * rel
                idx = nxt
            }
        }

        /** Ney (flûte de roseau) : son doux, souffle, vibrato, attaque lente. */
        private fun ney(out: FloatArray, midi: Int, at: Float, dur: Float, vol: Float) {
            val f = freq(midi)
            val start = (at * RATE).toInt()
            val len = ((dur + 0.12f) * RATE).toInt()
            val rnd = java.util.Random(midi * 31L + start)
            var phase = 0.0; var lp = 0f
            for (i in 0 until len) {
                val o = start + i; if (o >= out.size) break
                val tt = i.toFloat() / RATE
                val env = min(1f, tt / 0.09f) * (if (tt > dur) exp(-(tt - dur) * 25f) else 1f)
                phase += f * (1.0 + 0.006 * sin(2 * PI * 5.0 * tt) * min(1f, tt * 2f)) / RATE
                val tone = sin(2 * PI * phase).toFloat() + 0.18f * sin(4 * PI * phase).toFloat() + 0.06f * sin(6 * PI * phase).toFloat()
                lp += 0.25f * ((rnd.nextFloat() * 2 - 1) - lp)
                out[o] += (tone + lp * 0.35f) * env * vol
            }
        }

        /** Nappe de cordes tenue (deux voix un peu désaccordées par note). */
        private fun pad(out: FloatArray, table: FloatArray, notes: IntArray, at: Float, dur: Float, vol: Float) {
            val start = (at * RATE).toInt()
            val len = ((dur + 0.3f) * RATE).toInt()
            for (m in notes) for (det in doubleArrayOf(0.997, 1.003)) {
                val f = freq(m) * det
                var phase = 0.0
                for (i in 0 until len) {
                    val o = start + i; if (o >= out.size) break
                    val tt = i.toFloat() / RATE
                    val env = min(1f, tt / 0.35f) * (if (tt > dur) exp(-(tt - dur) * 10f) else 1f)
                    phase += f / RATE
                    out[o] += table[((phase - phase.toLong()) * table.size).toInt()] * env * vol / notes.size
                }
            }
        }

        /** Rythme maqsoum : dum tek – tek dum – tek –, sur chaque mesure de 4 temps. */
        private fun maqsoum(out: FloatArray, from: Float, to: Float, beat: Float, vol: Float) {
            val half = beat / 2
            val hits = listOf(0 to true, 1 to false, 3 to false, 4 to true, 6 to false)
            var bar = from
            while (bar < to - 0.01f) {
                for ((h, isDum) in hits) { val at = bar + h * half; if (at < to) { if (isDum) dum(out, at, vol) else tek(out, at, vol * 0.6f) } }
                // Petits « ka » entre les coups.
                for (h in intArrayOf(2, 5, 7)) { val at = bar + h * half; if (at < to) tek(out, at, vol * 0.22f) }
                bar += 4 * beat
            }
        }

        /** Darbouka, coup grave au centre. */
        private fun dum(out: FloatArray, at: Float, vol: Float) {
            val start = (at * RATE).toInt()
            var phase = 0.0
            for (i in 0 until (0.4f * RATE).toInt()) {
                val o = start + i; if (o >= out.size) break
                val tt = i.toFloat() / RATE
                phase += (78.0 + 60.0 * exp(-tt * 30.0)) / RATE
                out[o] += sin(2 * PI * phase).toFloat() * exp(-tt * 9f) * vol
            }
        }

        /** Darbouka, coup sec sur le bord. */
        private fun tek(out: FloatArray, at: Float, vol: Float) {
            val start = (at * RATE).toInt()
            val rnd = java.util.Random(start.toLong())
            var prev = 0f
            for (i in 0 until (0.08f * RATE).toInt()) {
                val o = start + i; if (o >= out.size) break
                val tt = i.toFloat() / RATE
                val wn = rnd.nextFloat() * 2 - 1
                val hp = wn - prev; prev = wn
                out[o] += (hp * 0.5f + sin(2 * PI * 1250.0 * tt).toFloat() * 0.6f) * exp(-tt * 55f) * vol
            }
        }

        /** Riq (tambourin à cymbalettes). */
        private fun riq(out: FloatArray, at: Float, vol: Float) {
            val start = (at * RATE).toInt()
            val rnd = java.util.Random(start * 13L)
            var prev = 0f
            for (i in 0 until (0.12f * RATE).toInt()) {
                val o = start + i; if (o >= out.size) break
                val tt = i.toFloat() / RATE
                val wn = rnd.nextFloat() * 2 - 1
                val hp = wn - prev; prev = wn
                out[o] += hp * exp(-tt * 30f) * vol * (0.7f + 0.3f * sin(2 * PI.toFloat() * 90f * tt))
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
                out[i] += band * level * wave * 0.7f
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
