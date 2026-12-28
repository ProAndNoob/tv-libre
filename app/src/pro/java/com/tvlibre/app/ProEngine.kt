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

    /** Écran en 50 Hz pour les chaînes en 25/50 images/s (sinon image saccadée sur les box en 60 Hz). */
    private val frameRate = (ctx as? android.app.Activity)?.takeIf { !light }?.let { DisplayRate.Matcher(it) }

    var channel: Channel? = null
        private set
    private var alt = 0
    private var asFile = false
    private var tsRetries = 0
    private var tsAsHls = false
    private val handler = Handler(Looper.getMainLooper())

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Direct repris trop tard (après une pause) : on revient au direct, ce n'est pas une panne.
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    runCatching { player.seekToDefaultPosition(); player.prepare() }.onFailure { fail() }
                    return
                }
                fail()
            }
            override fun onMediaMetadataChanged(m: androidx.media3.common.MediaMetadata) {
                if (listOf(m.title, m.displayTitle, m.description, m.subtitle, m.genre, m.station, m.artist)
                        .any { Playlists.isAdultText(it?.toString()) }) onAdult()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    tsRetries = 0; played = true; handler.removeCallbacksAndMessages(WATCH); onPlaying()
                    // Le son sans l'image (écran noir) : si aucune image n'arrive, autre lien ou VLC.
                    if (!firstFrame) {
                        val c = channel
                        handler.removeCallbacksAndMessages(NOPIC)
                        handler.postAtTime({ if (channel === c && player.playWhenReady && !firstFrame && hasVideo()) noPicture() }, NOPIC, android.os.SystemClock.uptimeMillis() + 10_000)
                    }
                } else handler.removeCallbacksAndMessages(NOPIC)
            }
            override fun onRenderedFirstFrame() { firstFrame = true }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                // Image dans un format que l'appareil ne sait pas décoder (HEVC 10 bits…) : écran noir assuré.
                if (channel != null && tracks.containsType(androidx.media3.common.C.TRACK_TYPE_VIDEO) &&
                    !tracks.isTypeSupported(androidx.media3.common.C.TRACK_TYPE_VIDEO, true)) noPicture()
            }
            override fun onPlaybackStateChanged(state: Int) {
                // Flux terminé : reconnexion (.ts), sinon lien suivant ou VLC (jamais un écran figé sans message).
                if (state == Player.STATE_ENDED && channel != null && !isFile()) {
                    if (ProGroups.kind(channel!!) == ProGroups.Kind.LIVE) fail() else channel = null // film fini : rien à relancer
                }
                // Coupure en pleine lecture : 25 s d'attente au plus, puis lien suivant ou VLC.
                if (state == Player.STATE_BUFFERING && played && player.playWhenReady && channel != null) {
                    val c = channel
                    handler.removeCallbacksAndMessages(WATCH)
                    handler.postAtTime({ if (channel === c && player.playWhenReady && player.playbackState == Player.STATE_BUFFERING) fail() }, WATCH, android.os.SystemClock.uptimeMillis() + if (isVod()) 60_000 else 25_000)
                }
                if (state == Player.STATE_READY) handler.removeCallbacksAndMessages(WATCH)
                // HD qui coupe (connexion trop juste) : la qualité baisse toute seule au lieu de saccader.
                if (state == Player.STATE_BUFFERING && played) Quality.easeOff(player)
            }
        })
    }

    private var firstFrame = false
    private var played = false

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
    private fun isVod() = isFile() || channel?.let { ProGroups.kind(it) != ProGroups.Kind.LIVE || StreamUrl.isVod(it.url) } == true

    /** Position où reprendre un film (ms), 0 = début. */
    private var resumeAt = 0L

    fun play(c: Channel) {
        handler.removeCallbacksAndMessages(null)
        channel = c
        alt = 0; asFile = false; tsRetries = 0; tsAsHls = false; vodRetried = false; resumeAt = 0
        applyQuality(c.name)
        frameRate?.watch(player)
        playAlt()
    }

    /** Appli cachée (accueil, écran éteint) : tout s'arrête, aucun essai en arrière-plan. */
    fun pause() {
        handler.removeCallbacksAndMessages(null)
        player.playWhenReady = false
        frameRate?.reset()
    }

    /** Retour dans l'appli : la chaîne repart du direct ; un film reprend là où il était. */
    fun resume() {
        val c = channel ?: return
        val pos = if (isVod()) runCatching { player.currentPosition }.getOrDefault(0L) else 0L
        play(c)
        if (pos > 0) runCatching { player.seekTo(pos) }
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        channel = null
        player.stop()
        frameRate?.reset()
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        frameRate?.reset()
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
        else if (isVod()) {
            // Film / épisode : doublage français d'abord s'il existe dans le fichier, puis l'arabe ;
            // sous-titres français, sinon arabes, quand le fichier en contient.
            params.setPreferredAudioLanguages("fr", "ar")
                .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, false)
                .setPreferredTextLanguages("fr", "ar")
                .setSelectUndeterminedTextLanguage(false)
        } else params.setPreferredAudioLanguages().setPreferredTextLanguages() // direct : la langue de la chaîne
        player.trackSelectionParameters = params.build()
    }

    private fun current(): String = channel?.let { c -> StreamUrl.alternatives(c.url).getOrElse(alt) { c.url } } ?: ""

    private fun playAlt() {
        val c = channel ?: return
        val (raw, all) = StreamUrl.split(current())
        if (StreamUrl.vlcOnly(raw) || StreamUrl.isWeb(raw)) { giveUp(c); return }
        // Films : espaces / lettres arabes encodés, liens Dropbox / Google Drive rendus directs.
        val url = StreamUrl.playable(if (tsAsHls && StreamUrl.isTs(raw)) StreamUrl.tsToHls(raw) else raw)
        val vod = isVod()
        http.setUserAgent(all.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: StreamUrl.USER_AGENT)
        http.setDefaultRequestProperties(all.filterKeys { !it.equals("User-Agent", true) })
        handler.removeCallbacksAndMessages(WATCH)
        handler.removeCallbacksAndMessages(NOPIC)
        // Film (gros fichier) : plus de temps pour démarrer qu'un direct.
        handler.postAtTime({ if (channel === c && player.playWhenReady && !player.isPlaying) fail() }, WATCH, android.os.SystemClock.uptimeMillis() + if (vod) 40_000 else 15_000)
        val item = MediaItem.fromUri(url)
        firstFrame = false
        played = false
        try {
            if (!asFile && !isFile() && !vod && (StreamUrl.isHls(url) || (tsAsHls && StreamUrl.isTs(raw)))) player.setMediaSource(hlsSources.createMediaSource(item))
            else player.setMediaItem(item)
            // Film repris (retour dans l'appli, coupure) : là où il était, pas au début.
            if (vod && resumeAt > 0) player.seekTo(resumeAt)
            resumeAt = 0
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

    private var vodRetried = false

    private fun fail() {
        val c = channel ?: return
        handler.removeCallbacksAndMessages(WATCH)
        // Film coupé en pleine lecture : on le relance une fois à la même place avant de changer de moteur.
        if (isVod() && played && !vodRetried) {
            vodRetried = true
            resumeAt = runCatching { player.currentPosition }.getOrDefault(0L)
            handler.postDelayed({ playAlt() }, 1_000)
            return
        }
        if (!isVod() && retryTs()) return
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

    private companion object { const val WATCH = "watch"; const val NOPIC = "nopic" }
}
