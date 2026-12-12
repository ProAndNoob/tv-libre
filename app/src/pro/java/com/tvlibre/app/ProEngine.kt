package com.tvlibre.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/**
 * Moteur de lecture de M'toussa TV (ExoPlayer + son FFmpeg) : liens de secours, reconnexion des
 * flux .ts, essai en .m3u8, minuteur « pas d'image ». Quand rien ne marche, [onGiveUp] est
 * appelé (l'écran passe alors au lecteur avancé, avec le moteur VLC).
 */
class ProEngine(
    private val ctx: Context,
    private val light: Boolean = false, // multi-écran : petite qualité, petite mémoire
    private val onGiveUp: (Channel) -> Unit,
    private val onAdult: () -> Unit,
    private val onPlaying: () -> Unit = {},
) {
    private val http = DefaultHttpDataSource.Factory()
        .setUserAgent(StreamUrl.USER_AGENT)
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(15_000)
        .setReadTimeoutMs(20_000)
    private val tsFlags =
        androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
    private val retries = androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(8)
    private val defaultSources = DefaultMediaSourceFactory(
        androidx.media3.datasource.DefaultDataSource.Factory(ctx, http),
        androidx.media3.extractor.DefaultExtractorsFactory().setTsExtractorFlags(tsFlags).setConstantBitrateSeekingEnabled(true),
    ).setLoadErrorHandlingPolicy(retries)
    private val hlsSources = androidx.media3.exoplayer.hls.HlsMediaSource.Factory(http)
        .setAllowChunklessPreparation(false)
        .setLoadErrorHandlingPolicy(retries)
        .setExtractorFactory(androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory(tsFlags, true))

    val player: ExoPlayer = ExoPlayer.Builder(
        ctx,
        DefaultRenderersFactory(ctx)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true),
    )
        .setLoadControl(
            androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(if (light) 8_000 else 20_000, if (light) 20_000 else 60_000, 2_500, 5_000)
                .build()
        )
        .setBandwidthMeter(androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(ctx).setInitialBitrateEstimate(1_000_000).build())
        .setMediaSourceFactory(defaultSources)
        .build()

    var channel: Channel? = null
        private set
    private var alt = 0
    private var asFile = false
    private var tsRetries = 0
    private var tsAsHls = false
    private val handler = Handler(Looper.getMainLooper())

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = fail()
            override fun onMediaMetadataChanged(m: androidx.media3.common.MediaMetadata) {
                if (listOf(m.title, m.displayTitle, m.description, m.subtitle, m.genre, m.station, m.artist)
                        .any { Playlists.isAdultText(it?.toString()) }) onAdult()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    tsRetries = 0; handler.removeCallbacksAndMessages(WATCH); onPlaying()
                    // Le son sans l'image (écran noir) : si aucune image n'arrive, autre lien ou VLC.
                    if (!firstFrame) {
                        val c = channel
                        handler.postAtTime({ if (channel === c && !firstFrame && hasVideo()) noPicture() }, WATCH, android.os.SystemClock.uptimeMillis() + 10_000)
                    }
                }
            }
            override fun onRenderedFirstFrame() { firstFrame = true }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                // Image dans un format que l'appareil ne sait pas décoder (HEVC 10 bits…) : écran noir assuré.
                if (channel != null && tracks.containsType(androidx.media3.common.C.TRACK_TYPE_VIDEO) &&
                    !tracks.isTypeSupported(androidx.media3.common.C.TRACK_TYPE_VIDEO, true)) noPicture()
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED && channel != null && !isFile()) retryTs()
            }
        })
    }

    private var firstFrame = false

    private fun hasVideo(): Boolean = runCatching { player.currentTracks.containsType(androidx.media3.common.C.TRACK_TYPE_VIDEO) }.getOrDefault(false)

    /** Pas d'image : pas la peine de réessayer le même lien, on passe au lien suivant ou à VLC. */
    private fun noPicture() {
        val c = channel ?: return
        handler.removeCallbacksAndMessages(WATCH)
        val alts = StreamUrl.alternatives(c.url)
        if (alt + 1 < alts.size) { alt++; asFile = false; tsRetries = 0; tsAsHls = false; playAlt(); return }
        giveUp(c)
    }

    private fun isFile() = channel?.url?.let { it.startsWith("file:") || it.startsWith("content:") } == true

    fun play(c: Channel) {
        handler.removeCallbacksAndMessages(null)
        channel = c
        alt = 0; asFile = false; tsRetries = 0; tsAsHls = false
        applyQuality(c.name)
        playAlt()
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        channel = null
        player.stop()
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        player.release()
    }

    private fun applyQuality(name: String) {
        var mode = Prefs(ctx).quality
        if (Quality.height(name) >= 720) mode = Quality.Mode.HD
        val params = player.trackSelectionParameters.buildUpon().clearVideoSizeConstraints().setMaxVideoBitrate(Int.MAX_VALUE).setForceHighestSupportedBitrate(false)
        if (light) params.setMaxVideoSize(854, 480).setMaxVideoBitrate(1_500_000)
        else when (mode) {
            Quality.Mode.SD -> params.setMaxVideoSize(854, 480).setMaxVideoBitrate(1_500_000)
            Quality.Mode.HD -> params.setForceHighestSupportedBitrate(true)
            Quality.Mode.AUTO -> Unit
        }
        val lang = Prefs(ctx).audioLang
        if (lang.isNotEmpty()) params.setPreferredAudioLanguage(lang)
        player.trackSelectionParameters = params.build()
    }

    private fun current(): String = channel?.let { c -> StreamUrl.alternatives(c.url).getOrElse(alt) { c.url } } ?: ""

    private fun playAlt() {
        val c = channel ?: return
        val (raw, all) = StreamUrl.split(current())
        if (StreamUrl.vlcOnly(raw) || StreamUrl.isWeb(raw)) { giveUp(c); return }
        val url = if (tsAsHls && StreamUrl.isTs(raw)) StreamUrl.tsToHls(raw) else raw
        http.setUserAgent(all.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: StreamUrl.USER_AGENT)
        http.setDefaultRequestProperties(all.filterKeys { !it.equals("User-Agent", true) })
        handler.removeCallbacksAndMessages(WATCH)
        handler.postAtTime({ if (!player.isPlaying && channel === c) fail() }, WATCH, android.os.SystemClock.uptimeMillis() + 15_000)
        val item = MediaItem.fromUri(url)
        firstFrame = false
        try {
            if (!asFile && !isFile() && (StreamUrl.isHls(url) || url != raw)) player.setMediaSource(hlsSources.createMediaSource(item))
            else player.setMediaItem(item)
            player.prepare()
            player.playWhenReady = true
            if (!light) Volume.apply(ctx, player)
        } catch (e: Throwable) { Guard.record(ctx, "lecture", e); handler.post { fail() } }
    }

    private fun retryTs(): Boolean {
        val cur = StreamUrl.split(current()).first
        if (!StreamUrl.isTs(cur)) return false
        if (tsRetries < 3) { tsRetries++; handler.postDelayed({ playAlt() }, 1_000); return true }
        if (!tsAsHls) { tsAsHls = true; tsRetries = 0; playAlt(); return true }
        tsAsHls = false; tsRetries = 0
        return false
    }

    private fun fail() {
        val c = channel ?: return
        handler.removeCallbacksAndMessages(WATCH)
        if (retryTs()) return
        val cur = StreamUrl.split(current()).first
        if (!asFile && !isFile() && StreamUrl.isHls(cur) && !cur.substringBefore('?').lowercase().contains(".m3u")) { asFile = true; playAlt(); return }
        val alts = StreamUrl.alternatives(c.url)
        if (alt + 1 < alts.size) { alt++; asFile = false; playAlt(); return }
        giveUp(c)
    }

    private fun giveUp(c: Channel) {
        handler.removeCallbacksAndMessages(null)
        player.stop()
        channel = null
        onGiveUp(c)
    }

    private companion object { const val WATCH = "watch" }
}
