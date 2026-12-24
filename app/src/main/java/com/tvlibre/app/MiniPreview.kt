package com.tvlibre.app

import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

/**
 * Petite fenêtre en direct (guide TV) : la chaîne sur laquelle on s'arrête passe tout de suite,
 * sans appuyer sur OK, en petite qualité (léger pour la box). Liens de secours essayés si le
 * premier ne marche pas. Jamais de contenu adulte.
 */
class MiniPreview(private val ctx: Context, private val view: PlayerView, private val hint: TextView, private val idle: String = "📺") {
    private var player: ExoPlayer? = null
    private var channel: Channel? = null
    private var alt = 0
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    val current: Channel? get() = channel

    /** Montre [c] après [delayMs] (annulé si on passe à une autre chaîne avant). */
    fun show(c: Channel, delayMs: Long = 450) {
        // Même chaîne (on se déplace dans ses émissions) : on ne relance rien.
        if (c.url == channel?.url && active) { handler.removeCallbacksAndMessages(null); pendingUrl = null; return }
        if (c.url == pendingUrl) return
        handler.removeCallbacksAndMessages(null)
        pendingUrl = c.url
        handler.postDelayed({ pendingUrl = null; start(c) }, delayMs)
    }

    private var pendingUrl: String? = null
    private var active = false

    private fun start(c: Channel) {
        channel = c
        active = true
        alt = 0
        if (Playlists.isAdult(c) || StreamUrl.isWeb(c.url) || StreamUrl.vlcOnly(c.url) || StreamUrl.isVod(c.url)) {
            player?.stop(); view.visibility = View.INVISIBLE
            hint.visibility = View.VISIBLE; hint.setText(R.string.preview_none)
            return
        }
        view.visibility = View.INVISIBLE // pas la dernière image de l'ancienne chaîne
        hint.visibility = View.VISIBLE
        hint.text = "⏳ ${c.name}"
        playAlt()
    }

    private fun build(): ExoPlayer = ExoPlayer.Builder(ctx).build().also { p ->
        player = p
        view.useController = false
        view.player = p
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setMaxVideoSizeSd().build()
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) { if (view.visibility != View.VISIBLE) Anim.fadeIn(view); hint.visibility = View.GONE }
            }
            override fun onPlayerError(error: PlaybackException) {
                val c = channel ?: return
                if (alt + 1 < StreamUrl.alternatives(c.url).size) { alt++; playAlt(); return }
                view.visibility = View.INVISIBLE
                hint.visibility = View.VISIBLE
                hint.setText(R.string.preview_none)
            }
            override fun onMediaMetadataChanged(m: androidx.media3.common.MediaMetadata) {
                if (listOf(m.title, m.displayTitle, m.description, m.genre).any { Playlists.isAdultText(it?.toString()) }) stop()
            }
        })
    }

    private fun playAlt() {
        val c = channel ?: return
        val p = player ?: build()
        try {
            val (raw0, headers) = StreamUrl.split(StreamUrl.alternatives(c.url).getOrElse(alt) { c.url })
            val raw = StreamUrl.playable(raw0)
            val agent = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
            val http = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(8_000)
                .setUserAgent(agent ?: StreamUrl.USER_AGENT)
                .setDefaultRequestProperties(headers.filterKeys { !it.equals("User-Agent", true) })
            val item = MediaItem.Builder().setUri(raw).apply {
                if (StreamUrl.isHls(raw) && !StreamUrl.isTs(raw)) setMimeType(MimeTypes.APPLICATION_M3U8)
            }.build()
            p.setMediaSource(DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx, http)).createMediaSource(item))
            p.prepare()
            p.playWhenReady = true
        } catch (e: Exception) {
            hint.visibility = View.VISIBLE
            hint.setText(R.string.preview_none)
        }
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        pendingUrl = null
        active = false
        player?.stop()
        view.visibility = View.INVISIBLE
        hint.visibility = View.VISIBLE
        hint.text = idle
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        pendingUrl = null
        active = false
        player?.release()
        player = null
        channel = null
    }
}
