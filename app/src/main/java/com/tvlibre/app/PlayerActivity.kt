package com.tvlibre.app

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListView
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.appcompat.app.AlertDialog
import androidx.media3.common.C
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

/**
 * Lecteur plein écran (ExoPlayer / Media3) : HLS (.m3u8), MP4, DASH…
 * Si ExoPlayer n'y arrive pas, le moteur de VLC (libVLC) prend le relais : rtmp, rtsp, udp,
 * vieux formats et codecs rares. À la fin, message clair : lien mort ou format illisible.
 * Sur Android TV : touches CH+/CH- ou haut/bas pour changer de chaîne.
 */
class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URLS = "urls"
        const val EXTRA_NAMES = "names"
        const val EXTRA_INDEX = "index"
        const val EXTRA_IDS = "ids"
        const val EXTRA_LOGOS = "logos"
        const val EXTRA_GROUPS = "groups"
        const val EXTRA_REPLAY = "replay"

        /** Ouvre le lecteur sur [list] à la chaîne [index] (YouTube et liens web retirés). */
        fun intent(ctx: android.content.Context, list: List<Channel>, index: Int, replay: Boolean = false): android.content.Intent {
            val target = list.getOrNull(index)
            val playable = list.filterNot { StreamUrl.isWeb(it.url) }
            return android.content.Intent(ctx, PlayerActivity::class.java)
                .putExtra(EXTRA_URLS, ArrayList(playable.map { it.url }))
                .putExtra(EXTRA_NAMES, ArrayList(playable.map { it.name }))
                .putExtra(EXTRA_IDS, ArrayList(playable.map { it.tvgId }))
                .putExtra(EXTRA_LOGOS, ArrayList(playable.map { it.logo }))
                .putExtra(EXTRA_GROUPS, ArrayList(playable.map { it.group }))
                .putExtra(EXTRA_INDEX, playable.indexOf(target).coerceAtLeast(0))
                .putExtra(EXTRA_REPLAY, replay)
        }
    }

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var vlcLayout: org.videolan.libvlc.util.VLCVideoLayout
    private lateinit var title: TextView
    private lateinit var error: TextView
    private lateinit var urls: List<String>
    private lateinit var names: List<String>
    private var index = 0
    private var ids: List<String> = emptyList()
    private var logos: List<String> = emptyList()
    private var groups: List<String> = emptyList()
    private var replay = false
    private var previous = -1 // chaîne regardée avant (touche « chaîne précédente »)
    private lateinit var prefs: Prefs
    private lateinit var list: ListView
    private lateinit var zapControls: View
    private val handler = Handler(Looper.getMainLooper())
    private val onTv by lazy { isTv(this) }
    private val hideControls = Runnable {
        if (list.visibility != View.VISIBLE) zapControls.visibility = View.GONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        prefs = Prefs(this)
        showSignatures(this, prefs.dedication, prefs.dedicationAr)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        playerView = findViewById(R.id.playerView)
        vlcLayout = findViewById(R.id.vlcLayout)
        title = findViewById(R.id.title)
        error = findViewById(R.id.error)
        urls = intent.getStringArrayListExtra(EXTRA_URLS).orEmpty()
        names = intent.getStringArrayListExtra(EXTRA_NAMES).orEmpty()
        index = savedInstanceState?.getInt(EXTRA_INDEX) ?: intent.getIntExtra(EXTRA_INDEX, 0)
        if (urls.isEmpty()) finish()
        ids = intent.getStringArrayListExtra(EXTRA_IDS).orEmpty()
        logos = intent.getStringArrayListExtra(EXTRA_LOGOS).orEmpty()
        groups = intent.getStringArrayListExtra(EXTRA_GROUPS).orEmpty()
        replay = intent.getBooleanExtra(EXTRA_REPLAY, false)
        previous = savedInstanceState?.getInt("previous", -1) ?: -1

        zapControls = findViewById(R.id.zapControls)
        list = findViewById(R.id.channelList)
        list.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_activated_1, names) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply {
                    setTextColor(0xFFFFFFFF.toInt())
                    // « 12  France 2 » + émission en cours en petit.
                    val now = Epg.nowNext(names[position], ids.getOrElse(position) { "" }).first
                    text = if (now == null) "${position + 1}  ${names[position]}"
                    else android.text.SpannableString("${position + 1}  ${names[position]}\n${Epg.title(now)}").also { sp ->
                        val from = sp.indexOf('\n') + 1
                        sp.setSpan(android.text.style.RelativeSizeSpan(0.75f), from, sp.length, 0)
                        sp.setSpan(android.text.style.ForegroundColorSpan(0xFF8FC1FF.toInt()), from, sp.length, 0)
                    }
                }
        }
        list.setOnItemClickListener { _, _, pos, _ ->
            listHandler.removeCallbacksAndMessages(null)
            if (pos != index) { previous = beforeList.takeIf { it >= 0 && it != pos } ?: index; index = pos; playCurrent() }
            else { if (beforeList >= 0 && beforeList != pos) previous = beforeList; remember(); showInfo() }
            hideList()
        }
        // Aperçu en descendant : la chaîne sur laquelle on s'arrête passe derrière la liste,
        // sans appuyer sur OK (OK ferme ensuite la liste). Pas pour les films (repartiraient du début).
        list.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                listHandler.removeCallbacksAndMessages(null)
                if (replay || !listArmed || !Prefs(this@PlayerActivity).previewOnMove || list.visibility != View.VISIBLE || !list.hasFocus()) return
                listHandler.postDelayed({
                    val u = urls.getOrElse(pos) { "" }
                    if (list.visibility == View.VISIBLE && hasWindowFocus() && list.selectedItemPosition == pos && pos != index &&
                        !StreamUrl.isVod(u) && !StorageAccess.isDeviceFile(this@PlayerActivity, u)) {
                        index = pos; playCurrent(preview = true); list.setItemChecked(index, true)
                    }
                }, 600)
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }
        findViewById<View>(R.id.channelsButton).setOnClickListener { toggleList() }
        onBackPressedDispatcher.addCallback(this, closeList)
        findViewById<View>(R.id.langButton).setOnClickListener { chooseLanguages() }
        findViewById<View>(R.id.castButton).setOnClickListener { castScreen() }
        findViewById<View>(R.id.prevChannel).setOnClickListener { zap(-1) }
        findViewById<View>(R.id.nextChannel).setOnClickListener { zap(1) }
        findViewById<View>(R.id.nextLink).setOnClickListener { nextLink() }
        findViewById<View>(R.id.guideButton).setOnClickListener { openGuide() }
        findViewById<View>(R.id.lastButton).setOnClickListener { lastChannel() }
        findViewById<View>(R.id.sleepButton).setOnClickListener { chooseSleep() }
        infoBar = findViewById(R.id.infoBar)
        typedView = findViewById(R.id.typedNumber)
        if (replay) { findViewById<View>(R.id.lastButton).visibility = View.GONE; findViewById<View>(R.id.guideButton).visibility = View.GONE }

        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            title.visibility = v
            if (v == View.VISIBLE) { showControls(); showInfo() }
        })
        showControls()
    }

    /** Affiche les petits boutons, puis les cache après 4 secondes. */
    private fun showControls() {
        // Box / télé : ces boutons ne se touchent pas (pas d'écran tactile) ; leurs fonctions
        // sont dans « Options » (flèche droite de la télécommande).
        if (onTv) { zapControls.visibility = View.GONE; return }
        zapControls.visibility = View.VISIBLE
        handler.removeCallbacks(hideControls)
        handler.postDelayed(hideControls, 4_000)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) showControls()
        return super.dispatchTouchEvent(ev)
    }

    private var http: DefaultHttpDataSource.Factory? = null
    private var alt = 0 // adresse de secours en cours pour la chaîne affichée
    private var webOpened = -1 // chaîne déjà ouverte dans YouTube (pas en boucle)
    private var asFile = false // adresse sans extension : HLS d'abord, puis essai en fichier vidéo
    private var defaultSources: DefaultMediaSourceFactory? = null
    private var hlsSources: androidx.media3.exoplayer.hls.HlsMediaSource.Factory? = null

    override fun onStart() {
        super.onStart()
        val http = DefaultHttpDataSource.Factory().also { this.http = it }
            .setUserAgent(StreamUrl.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        // FFmpeg d'abord pour le son : lit aussi le MP2 / AC3 de certaines chaînes (sinon pas de son).
        val renderers = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)
        // Serveurs lents (chaînes algériennes…) : on réessaie chaque morceau plusieurs fois avant l'erreur.
        val retries = androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(8)
        // Fichiers de l'appareil (content://, file://) lus aussi, pas seulement Internet.
        val any = androidx.media3.datasource.DefaultDataSource.Factory(this, http)
        defaultSources = DefaultMediaSourceFactory(any, extractors()).setLoadErrorHandlingPolicy(retries)
        // HLS : on lit les vrais formats du flux au lieu de croire la playlist. Certaines chaînes
        // annoncent de l'AAC mais envoient du MP2 : sinon l'image passe sans le son.
        hlsSources = androidx.media3.exoplayer.hls.HlsMediaSource.Factory(http)
            .setAllowChunklessPreparation(false)
            .setLoadErrorHandlingPolicy(retries)
            .setExtractorFactory(androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory(tsFlags, true))
        // Mémoire tampon plus grande : les flux .ts en direct coupent moins (2,5 s pour démarrer).
        val buffer = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(20_000, 60_000, 2_500, 5_000)
            .build()
        // Démarrage en qualité légère (connexion estimée à 1 Mb/s), puis montée si le débit suit.
        val meter = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(this)
            .setInitialBitrateEstimate(1_000_000)
            .build()
        player = ExoPlayer.Builder(this, renderers)
            .setLoadControl(buffer)
            .setBandwidthMeter(meter)
            .setMediaSourceFactory(defaultSources!!)
            .build().also { p ->
                playerView.player = p
                p.addListener(object : Player.Listener {
                    override fun onPlayerError(e: PlaybackException) = onExoFail()
                    // Une émission pour adultes commence (titre du programme dans le flux) : on coupe.
                    override fun onMediaMetadataChanged(m: androidx.media3.common.MediaMetadata) {
                        if (listOf(m.title, m.displayTitle, m.description, m.subtitle, m.genre, m.station, m.artist)
                                .any { Playlists.isAdultText(it?.toString()) }) cutAdult()
                    }
                    // Langues audio du flux affichées à côté du nom de la chaîne (français en premier).
                    override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                        val codes = audioTracks(tracks).mapNotNull { it.third }
                        val name = names.getOrElse(index) { "" }
                        title.text = if (codes.isEmpty()) name else "$name   🔊 ${Lang.label(codes)}"
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) { error.visibility = View.GONE; tsRetries = 0; hadPicture = true; watchdog.removeCallbacksAndMessages(null) }
                    }
                    // Un direct .ts qui « se termine » = connexion coupée par le serveur : on reconnecte.
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_ENDED) retryTs()
                        // HD qui coupe (connexion trop juste) : la qualité baisse toute seule au lieu de saccader.
                        if (state == Player.STATE_BUFFERING && hadPicture) Quality.easeOff(p)
                    }
                })
            }
        playCurrent()
    }

    /** ExoPlayer échoue (erreur, ou pas d'image à temps) : reconnexion, lien suivant, puis VLC. */
    private fun onExoFail() {
        watchdog.removeCallbacksAndMessages(null)
        if (retryTs()) return
        // Adresse sans extension qui n'était pas du HLS : on la relit comme fichier vidéo.
        val cur = StreamUrl.split(StreamUrl.alternatives(urls[index]).getOrElse(alt) { urls[index] }).first
        if (!asFile && StreamUrl.isHls(cur) && !cur.substringBefore('?').lowercase().contains(".m3u")) {
        asFile = true; playAlt(); return
        }
        // Essaie l'adresse de secours de la chaîne avant d'afficher l'erreur.
        val alts = StreamUrl.alternatives(urls[index])
        if (alt + 1 < alts.size && !StreamUrl.isWeb(alts[alt + 1])) {
        alt++
        asFile = false; playAlt(); return
        }
        // ExoPlayer n'y arrive pas : on essaie avec le moteur de VLC.
        startVlc()
    }

    /**
     * Lien muet : pas d'image 12 s après le lancement -> lien suivant. Un seul minuteur à la fois,
     * annulé à chaque nouveau lien ou changement de chaîne (pas de zap au mauvais moment).
     */
    private val watchdog = Handler(Looper.getMainLooper())

    private fun armWatchdog() {
        watchdog.removeCallbacksAndMessages(null)
        // Film (gros fichier) : plus de temps pour démarrer qu'un direct.
        val vod = StreamUrl.isVod(urls.getOrElse(index) { "" })
        watchdog.postDelayed({ if (player?.isPlaying != true && vlcLayout.visibility != View.VISIBLE) onExoFail() }, if (vod) 35_000L else 12_000L)
    }

    /** Bouton « lien suivant » : passe tout de suite à l'adresse suivante de la chaîne. */
    private fun nextLink() {
        showControls()
        if (vlcLayout.visibility == View.VISIBLE || vlcAlt > 0) { nextVlc(); return }
        val alts = StreamUrl.alternatives(urls.getOrElse(index) { "" })
        if (alt + 1 < alts.size && !StreamUrl.isWeb(alts[alt + 1])) {
            alt++; asFile = false; tsRetries = 0; tsAsHls = false
            val total = alts.count { !StreamUrl.isWeb(it) }
            android.widget.Toast.makeText(this, getString(R.string.link_n, alt + 1, total), android.widget.Toast.LENGTH_SHORT).show()
            playAlt()
        } else startVlc()
    }

    /** [preview] : aperçu depuis la liste (pas dans les récents, pas de bandeau). */
    private fun playCurrent(preview: Boolean = false) {
        val p = player ?: return
        if (urls.isEmpty()) return
        if (Playlists.isAdult(Channel(names.getOrElse(index) { "" }, urls[index]))) { cutAdult(); return }
        // Film téléchargé sur la box : autorisation de lire les vidéos demandée, puis lecture.
        if (!StorageAccess.ensure(this, urls[index])) return
        stopVlc()
        error.visibility = View.GONE
        error.setText(R.string.stream_error)
        title.text = names.getOrElse(index) { "" }
        if (!preview) { remember(); showInfo() }
        applyQuality(p, title.text.toString())
        hadPicture = false
        frameRate.watch(p)
        alt = 0
        asFile = false
        tsRetries = 0
        tsAsHls = false
        playAlt()
    }

    private var hadPicture = false // l'image est passée au moins une fois sur cette chaîne
    private val frameRate by lazy { DisplayRate.Matcher(this) }

    private var tsRetries = 0 // reconnexions du flux .ts en cours
    private var tsAsHls = false // flux .ts relu en .m3u8 (même serveur)
    private val retryHandler = Handler(Looper.getMainLooper())

    /**
     * Flux .ts coupé ou en erreur : reconnexion (3 fois, 1 s d'attente), puis essai de la version
     * .m3u8 du même serveur, plus stable. Renvoie false quand il faut passer à l'adresse de secours.
     */
    private fun retryTs(): Boolean {
        val cur = StreamUrl.split(StreamUrl.alternatives(urls.getOrElse(index) { "" }).getOrElse(alt) { "" }).first
        if (!StreamUrl.isTs(cur)) return false
        if (tsRetries < 3) {
            tsRetries++
            retryHandler.removeCallbacksAndMessages(null)
            retryHandler.postDelayed({ playAlt() }, 1_000)
            return true
        }
        if (!tsAsHls) { tsAsHls = true; tsRetries = 0; playAlt(); return true }
        tsAsHls = false; tsRetries = 0
        return false
    }

    /**
     * Flux directs .ts (MPEG-TS) en direct : images-clés tolérantes et découpage des images,
     * comme pour les flux des box IPTV. Les .m3u8 (HLS), .mp4, .mkv… restent pris en charge.
     */
    private val tsFlags =
        androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS

    private fun extractors() = androidx.media3.extractor.DefaultExtractorsFactory()
        .setTsExtractorFlags(tsFlags)
        .setConstantBitrateSeekingEnabled(true)

    private fun playAlt() {
        val p = player ?: return
        val (raw, all) = StreamUrl.split(StreamUrl.alternatives(urls[index]).getOrElse(alt) { urls[index] })
        // rtmp://, udp://, .avi… : ExoPlayer ne sait pas, VLC directement.
        if (StreamUrl.vlcOnly(raw)) { startVlc(); return }
        // Films : espaces / lettres arabes encodés, liens Dropbox / Google Drive rendus directs.
        val url = StreamUrl.playable(if (tsAsHls && StreamUrl.isTs(raw)) StreamUrl.tsToHls(raw) else raw)
        val agent = all.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
        val headers = all.filterKeys { !it.equals("User-Agent", true) }
        http?.setUserAgent(agent ?: StreamUrl.USER_AGENT)
        http?.setDefaultRequestProperties(headers)
        armWatchdog()
        val item = MediaItem.fromUri(url)
        val hls = hlsSources
        if (!asFile && hls != null && !StreamUrl.isVod(url) && (StreamUrl.isHls(url) || (tsAsHls && StreamUrl.isTs(raw)))) p.setMediaSource(hls.createMediaSource(item))
        else p.setMediaItem(item)
        p.prepare()
        p.playWhenReady = true
        Volume.apply(this, p)
    }

    /**
     * Qualité : SD = bas débit (480p max), HD = toujours la meilleure, Auto = selon la connexion.
     * Une chaîne choisie dans sa version HD (720p et plus) est toujours lue en meilleure qualité.
     */
    private fun applyQuality(p: ExoPlayer, name: String) {
        var mode = Prefs(this).quality
        // Version HD / Full HD / 4K choisie : toujours la meilleure qualité du flux.
        if (Quality.height(name) >= 720) mode = Quality.Mode.HD
        val params = p.trackSelectionParameters.buildUpon()
            .clearVideoSizeConstraints()
            .setMaxVideoBitrate(Int.MAX_VALUE)
            .setForceHighestSupportedBitrate(false)
        when (mode) {
            Quality.Mode.SD -> params.setMaxVideoSize(854, 480).setMaxVideoBitrate(1_500_000)
            Quality.Mode.HD -> params.setForceHighestSupportedBitrate(true)
            Quality.Mode.AUTO -> Unit
        }
        applyLanguages(params)
        p.trackSelectionParameters = params.build()
    }

    /** Langues choisies par l'utilisateur (gardées pour toutes les chaînes). */
    private fun applyLanguages(params: androidx.media3.common.TrackSelectionParameters.Builder) {
        val prefs = Prefs(this)
        params.clearOverridesOfType(C.TRACK_TYPE_AUDIO).clearOverridesOfType(C.TRACK_TYPE_TEXT)
        // Langue choisie d'abord, puis le français, l'arabe et l'anglais.
        val name = if (::names.isInitialized) names.getOrElse(index) { "" } else ""
        // Film, épisode ou reportage : la piste française (doublage) d'abord quand le fichier l'a, puis l'arabe.
        val film = (::urls.isInitialized && StreamUrl.isVod(urls.getOrElse(index) { "" })) || Playlists.isMovieChannel(name) || Regex("(?i)(docu|reportage|وثائقي)").containsMatchIn(name)
        if (prefs.audioLang.isEmpty()) { if (film) params.setPreferredAudioLanguages("fr", "ar") else params.setPreferredAudioLanguages() }
        else params.setPreferredAudioLanguages(*listOf(prefs.audioLang, "fr", "ar", "en").distinct().toTypedArray())
        if (prefs.subtitleLang.isEmpty() && film) {
            // Films : sous-titres en français, sinon en arabe, quand la chaîne les envoie
            // (choix possible dans le menu Langues). Pas de traduction automatique.
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setPreferredTextLanguages("fr", "ar")
                .setSelectUndeterminedTextLanguage(false)
        } else if (prefs.subtitleLang.isEmpty() && Playlists.wantsSubtitles(name)) {
            // Sport où l'on parle (auto, tennis, combat…) : sous-titres français s'ils existent,
            // sinon ceux que diffuse la chaîne (souvent en anglais). Pas pour le foot.
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setPreferredTextLanguages("fr", "en", "ar")
                .setSelectUndeterminedTextLanguage(true)
        } else if (prefs.subtitleLang.isEmpty()) {
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setPreferredTextLanguage(prefs.subtitleLang)
                .setSelectUndeterminedTextLanguage(false)
        }
    }

    /**
     * Caster l'écran du téléphone sur la télé (Chromecast, Smart View, Miracast…) :
     * ouvre le réglage « Caster » d'Android ; la vidéo continue pendant ce temps.
     */
    private fun castScreen() {
        val tries = listOf("android.settings.CAST_SETTINGS", "android.settings.WIFI_DISPLAY_SETTINGS", "com.samsung.android.smartmirroring.SETTINGS")
        for (action in tries) {
            try {
                startActivity(android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                android.widget.Toast.makeText(this, R.string.cast, android.widget.Toast.LENGTH_SHORT).show()
                return
            } catch (_: Exception) {}
        }
        android.widget.Toast.makeText(this, R.string.cast_help, android.widget.Toast.LENGTH_LONG).show()
    }

    /** Choix de la langue audio et des sous-titres (français, arabe, anglais), en option. */
    /** Pistes audio du flux : (groupe, index, langue), français en premier. */
    private fun audioTracks(tracks: androidx.media3.common.Tracks): List<Triple<androidx.media3.common.Tracks.Group, Int, String?>> =
        tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { Triple(g, it, g.getTrackFormat(it).language?.takeIf { l -> l != "und" }) } }
            .sortedBy { t -> Lang.ORDER.indexOf(t.third?.let { Lang.short(it).lowercase() }).let { if (it < 0) 99 else it } }

    private fun chooseLanguages() {
        val prefs = Prefs(this)
        val p = player
        val tracks = p?.currentTracks?.let { audioTracks(it) }.orEmpty()
        // Plusieurs pistes audio dans la chaîne : on passe de l'une à l'autre tout de suite.
        if (p != null && tracks.size >= 2) {
            val labels = tracks.mapIndexed { i, t ->
                val n = t.third?.let { Lang.name(it) } ?: "Piste ${i + 1}"
                if (t.first.isTrackSelected(t.second)) "$n  ✓" else n
            }.toTypedArray()
            val current = tracks.indexOfFirst { it.first.isTrackSelected(it.second) }
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.audio))
                .setSingleChoiceItems(labels, current) { d, i ->
                    val t = tracks[i]
                    t.third?.let { l -> Lang.short(l).lowercase().takeIf { it in listOf("fr", "ar", "en") }?.let { prefs.audioLang = it } }
                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                        .setOverrideForType(androidx.media3.common.TrackSelectionOverride(t.first.mediaTrackGroup, t.second))
                        .build()
                    d.dismiss()
                }
                .setNeutralButton(getString(R.string.subtitles)) { _, _ -> chooseLanguagesPrefs() }
                .show()
            return
        }
        chooseLanguagesPrefs()
    }

    private fun chooseLanguagesPrefs() {
        val prefs = Prefs(this)
        val langs = listOf("fr", "ar", "en", "")
        val audioNames = arrayOf("Français", "العربية", "English", getString(R.string.original))
        val subNames = arrayOf("Français", "العربية", "English", getString(R.string.no_subtitles))
        val available = player?.currentTracks?.groups.orEmpty()
        fun has(type: Int, lang: String) = available.any { g ->
            g.type == type && (0 until g.length).any { g.getTrackFormat(it).language?.startsWith(lang) == true }
        }
        fun mark(names: Array<String>, type: Int) = names.mapIndexed { i, n ->
            if (langs[i].isNotEmpty() && has(type, langs[i])) "$n  ✓" else n
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.audio) + " — " + getString(R.string.lang_note))
            .setSingleChoiceItems(mark(audioNames, C.TRACK_TYPE_AUDIO), langs.indexOf(prefs.audioLang).coerceAtLeast(0)) { d, i ->
                prefs.audioLang = langs[i]
                d.dismiss()
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.subtitles))
                    .setSingleChoiceItems(mark(subNames, C.TRACK_TYPE_TEXT), langs.indexOf(prefs.subtitleLang).coerceAtLeast(0)) { d2, j ->
                        prefs.subtitleLang = langs[j]
                        d2.dismiss()
                        player?.let { p ->
                            val b = p.trackSelectionParameters.buildUpon()
                            applyLanguages(b)
                            p.trackSelectionParameters = b.build()
                        }
                    }
                    .show()
            }
            .show()
    }

    private fun zap(delta: Int) {
        if (urls.isEmpty()) return
        previous = index
        index = (index + delta + urls.size) % urls.size
        playCurrent()
        title.visibility = View.VISIBLE
        showControls()
    }

    private fun toggleList() = if (list.visibility == View.VISIBLE) hideList() else showList()

    // Retour : ferme d'abord la liste, sans quitter le lecteur.
    private val closeList = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = hideList()
    }

    private val listHandler = Handler(Looper.getMainLooper())
    /** Aperçu seulement après un vrai déplacement (▲▼) dans la liste, pas à son ouverture. */
    private var listArmed = false
    /** Chaîne regardée avant d'ouvrir la liste. */
    private var beforeList = -1

    private fun showList() {
        closeList.isEnabled = true
        listArmed = false
        if (list.visibility != View.VISIBLE) beforeList = index
        Anim.slideIn(list)
        list.setItemChecked(index, true)
        list.setSelection(index)
        list.requestFocus()
    }

    private fun hideList() {
        listHandler.removeCallbacksAndMessages(null)
        // Liste fermée sur une chaîne vue en aperçu : elle devient la chaîne regardée.
        if (list.visibility == View.VISIBLE && beforeList >= 0 && index != beforeList) { previous = beforeList; remember() }
        beforeList = -1
        closeList.isEnabled = false
        list.visibility = View.GONE
        showControls()
    }

    /**
     * Touches de chaîne lues avant le lecteur : sinon il les garde pour lui (flèches = barre de
     * lecture, suivant/précédent = rien) et la télécommande ne change pas de chaîne.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Son : + / − / muet de la télécommande, barre 🔊 à l'écran.
        if (Volume.isVolumeKey(event.keyCode)) {
            val kept = if (event.action == KeyEvent.ACTION_DOWN) Volume.onKey(this, event.keyCode, player) else Volume.consumes(this)
            if (kept) return true
            return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN && list.visibility == View.VISIBLE &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) listArmed = true
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in ZAP_KEYS && onKeyDown(event.keyCode, event)) return true
        if (event.action == KeyEvent.ACTION_UP && event.keyCode in ZAP_KEYS && list.visibility != View.VISIBLE &&
            !(event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) return true
        return super.dispatchKeyEvent(event)
    }

    private val ZAP_KEYS = setOf(
        KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
        KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_LAST_CHANNEL,
    ) + (KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) + (KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9)

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU) { toggleList(); return true }
        if (keyCode == KeyEvent.KEYCODE_GUIDE || keyCode == KeyEvent.KEYCODE_TV_DATA_SERVICE) { openGuide(); return true }
        if (keyCode == KeyEvent.KEYCODE_INFO) { showInfo(force = true); return true }
        if (keyCode == KeyEvent.KEYCODE_LAST_CHANNEL) { lastChannel(); return true }
        // Chiffres de la télécommande : numéro de chaîne.
        val digit = when (keyCode) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        if (digit >= 0 && list.visibility != View.VISIBLE && !replay) { typeDigit(digit); return true }
        // Liste ouverte : les flèches de la télécommande servent à choisir dans la liste.
        if (list.visibility == View.VISIBLE) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MEDIA_NEXT -> { zap(1); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { zap(-1); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (!playerView.isControllerFullyVisible) { showList(); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (onTv && !playerView.isControllerFullyVisible) { tvOptions(); return true }
            KeyEvent.KEYCODE_DPAD_UP -> if (!playerView.isControllerFullyVisible) { zap(-1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (!playerView.isControllerFullyVisible) { zap(1); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 4210) return
        if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) playCurrent()
        else { error.text = "Autorisation refusée : impossible de lire ce fichier de la box."; error.visibility = View.VISIBLE }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(EXTRA_INDEX, index)
        outState.putInt("previous", previous)
    }

    /** Box / télé : les fonctions des petits boutons ronds, à la télécommande. */
    private fun tvOptions() {
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (!replay) items += "📅 Guide TV" to { openGuide() }
        if (!replay) items += "↩ Chaîne précédente" to { lastChannel() }
        items += "☰ Liste des chaînes" to { showList() }
        items += "🔊 Son et sous-titres" to { chooseLanguages() }
        items += "🔁 Lien de secours suivant" to { nextLink() }
        items += "⏲ Minuterie d'arrêt" to { chooseSleep() }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Options")
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .show()
    }

    // ---------- Confort : bandeau info, numéros, chaîne précédente, minuterie, guide ----------

    private lateinit var infoBar: View
    private lateinit var typedView: TextView
    private val hideInfo = Runnable { Anim.sinkOut(infoBar) }

    /** Chaîne regardée : ajoutée aux récents et gardée pour la reprise au lancement. */
    private fun remember() {
        if (replay) return
        val url = urls.getOrNull(index) ?: return
        if (url.startsWith("content://")) return
        prefs.addRecent(url)
        prefs.lastChannel = Channel(names.getOrElse(index) { "" }, url, logos.getOrElse(index) { "" }, groups.getOrElse(index) { "Autres" }, ids.getOrElse(index) { "" })
    }

    /** Bandeau du bas : numéro, chaîne, émission en cours (avancement) et suivante, minuterie. */
    private fun showInfo(force: Boolean = false) {
        if (!::infoBar.isInitialized || urls.isEmpty()) return
        val name = names.getOrElse(index) { "" }
        val (now, next) = Epg.nowNext(name, ids.getOrElse(index) { "" })
        // Le guide annonce une émission pour adultes : on coupe.
        if (now?.adult == true) { cutAdult(); return }
        val sleep = sleepAt.takeIf { it > 0 }?.let { "   ⏾ " + ((it - System.currentTimeMillis()) / 60_000 + 1) + " min" }.orEmpty()
        findViewById<TextView>(R.id.infoChannel).text = (if (replay) name else "${index + 1}   $name") + sleep
        val nowView = findViewById<TextView>(R.id.infoNow)
        val bar = findViewById<android.widget.ProgressBar>(R.id.infoProgress)
        val nextView = findViewById<TextView>(R.id.infoNext)
        if (now != null) {
            nowView.text = "${EpgText.span(now)}   ${Epg.title(now)}" + if (now.desc.isNotBlank() && force) "\n${now.desc}" else ""
            nowView.maxLines = if (force) 4 else 2
            bar.progress = Epg.progress(now)
            bar.visibility = View.VISIBLE
        } else {
            nowView.text = if (replay) "" else getString(R.string.guide_no_prog)
            bar.visibility = View.GONE
        }
        nextView.text = next?.let { getString(R.string.next_prog, EpgText.hm(it.start), Epg.title(it)) }.orEmpty()
        nextView.visibility = if (next != null) View.VISIBLE else View.GONE
        Anim.riseIn(infoBar)
        handler.removeCallbacks(hideInfo)
        handler.postDelayed(hideInfo, if (force) 10_000 else 5_000)
        handler.removeCallbacks(infoTick)
        handler.postDelayed(infoTick, 60_000)
    }

    /** Chaque minute : vérifie que l'émission en cours n'est pas pour adultes (guide). */
    private val infoTick = object : Runnable {
        override fun run() {
            if (Epg.nowNext(names.getOrElse(index) { "" }, ids.getOrElse(index) { "" }).first?.adult == true) { cutAdult(); return }
            handler.postDelayed(this, 60_000)
        }
    }

    private var typed = ""
    private val goTyped = Runnable {
        val n = typed.toIntOrNull()
        typed = ""
        typedView.visibility = View.GONE
        if (n != null && n in 1..urls.size && n - 1 != index) {
            previous = index
            index = n - 1
            playCurrent()
        } else if (n != null && n !in 1..urls.size) {
            android.widget.Toast.makeText(this, getString(R.string.no_such_number, n, urls.size), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun typeDigit(d: Int) {
        if (typed.length >= 4) typed = ""
        typed += d
        typedView.text = typed
        typedView.visibility = View.VISIBLE
        handler.removeCallbacks(goTyped)
        handler.postDelayed(goTyped, 1_800)
    }

    /** Retour à la chaîne regardée juste avant (va-et-vient entre deux chaînes). */
    private fun lastChannel() {
        if (previous !in urls.indices || previous == index) {
            android.widget.Toast.makeText(this, R.string.no_last_channel, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val p = previous
        previous = index
        index = p
        playCurrent()
        showControls()
    }

    private var sleepAt = 0L
    private val sleepNow = Runnable {
        android.widget.Toast.makeText(this, R.string.sleep_done, android.widget.Toast.LENGTH_LONG).show()
        finish()
    }

    /** Minuterie de mise en veille : le lecteur s'arrête tout seul. */
    private fun chooseSleep() {
        val mins = listOf(0, 15, 30, 45, 60, 90, 120, 180)
        val labels = mins.map { if (it == 0) getString(R.string.sleep_off) else getString(R.string.sleep_in, it) }
        AlertDialog.Builder(this)
            .setTitle(R.string.sleep_timer)
            .setItems(labels.toTypedArray()) { _, i ->
                sleepHandler.removeCallbacks(sleepNow)
                sleepAt = 0
                if (mins[i] > 0) {
                    sleepAt = System.currentTimeMillis() + mins[i] * 60_000L
                    sleepHandler.postDelayed(sleepNow, mins[i] * 60_000L)
                }
                android.widget.Toast.makeText(this, labels[i], android.widget.Toast.LENGTH_SHORT).show()
                showInfo()
            }
            .show()
    }

    private val sleepHandler = Handler(Looper.getMainLooper())

    override fun onDestroy() {
        sleepHandler.removeCallbacks(sleepNow)
        handler.removeCallbacks(goTyped)
        super.onDestroy()
    }

    private fun openGuide() {
        if (replay) return
        GuideActivity.open(this, GuideActivity.ALL, urls.getOrNull(index))
    }

    // ---------- Moteur VLC (secours) ----------

    private var libVlc: org.videolan.libvlc.LibVLC? = null
    private var vlc: org.videolan.libvlc.MediaPlayer? = null
    private var vlcAlt = 0 // adresse de la chaîne essayée par VLC
    private var vlcSession = 0 // change à chaque chaîne : ignore les vieux événements
    private var vlcPlayed = false // l'adresse en cours a déjà montré l'image
    private var vlcReconnects = 0
    private val vlcTimeout = Handler(Looper.getMainLooper())

    /** Adresses lisibles de la chaîne (sans YouTube), pour VLC. */
    private fun vlcCandidates(): List<String> =
        StreamUrl.alternatives(urls.getOrElse(index) { "" }).filterNot { StreamUrl.isWeb(it) }

    private fun startVlc() {
        watchdog.removeCallbacksAndMessages(null)
        player?.stop()
        retryHandler.removeCallbacksAndMessages(null)
        vlcSession++
        vlcAlt = 0
        vlcReconnects = 0
        error.visibility = View.GONE
        if (!VlcLib.supported()) { vlcFailed(); return }
        if (VlcLib.ready(this)) { playVlc(); return }
        // Moteur VLC pas encore là : téléchargé une seule fois (~20 Mo), puis gardé.
        val session = vlcSession
        error.text = getString(R.string.vlc_download, 0)
        error.visibility = View.VISIBLE
        Thread {
            val ok = VlcLib.download(this) { pct ->
                runOnUiThread {
                    if (session == vlcSession && !isFinishing) error.text = getString(R.string.vlc_download, maxOf(pct, 0))
                }
            }
            runOnUiThread {
                if (session != vlcSession || isFinishing || isDestroyed) return@runOnUiThread
                error.visibility = View.GONE
                if (ok) playVlc() else vlcFailed()
            }
        }.start()
    }

    private fun playVlc() {
        val list = vlcCandidates()
        if (vlcAlt >= list.size) { vlcFailed(); return }
        val session = vlcSession
        vlcPlayed = false
        try {
            if (!VlcLib.load(this)) { vlcFailed(); return }
            val lib = libVlc ?: org.videolan.libvlc.LibVLC(
                this, arrayListOf("--network-caching=3000", "--http-reconnect", "--no-stats", "--audio-time-stretch")
            ).also { libVlc = it }
            val mp = vlc ?: org.videolan.libvlc.MediaPlayer(lib).also { m ->
                vlc = m
                m.attachViews(vlcLayout, null, false, false)
                m.setEventListener { e -> onVlcEvent(e) }
            }
            mp.stop()
            val (raw, headers) = StreamUrl.split(list[vlcAlt])
            val media = org.videolan.libvlc.Media(lib, android.net.Uri.parse(StreamUrl.playable(raw)))
            val agent = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
            media.addOption(":http-user-agent=" + (agent ?: StreamUrl.VLC_AGENT))
            headers.entries.firstOrNull { it.key.equals("Referer", true) }?.let { media.addOption(":http-referrer=" + it.value) }
            media.setHWDecoderEnabled(true, false)
            mp.setMedia(media)
            media.release()
            vlcLayout.visibility = View.VISIBLE
            mp.play()
            // Pas d'image après 20 s : adresse suivante.
            vlcTimeout.removeCallbacksAndMessages(null)
            vlcTimeout.postDelayed({ if (session == vlcSession && !vlcPlayed) nextVlc() }, 15_000)
        } catch (e: Throwable) {
            // Appareil non pris en charge par VLC (ex. processeur x86) : message d'erreur.
            vlcFailed()
        }
    }

    private fun onVlcEvent(e: org.videolan.libvlc.MediaPlayer.Event) {
        when (e.type) {
            org.videolan.libvlc.MediaPlayer.Event.Playing -> {
                vlcTimeout.removeCallbacksAndMessages(null)
                vlcPlayed = true
                vlcReconnects = 0
                error.visibility = View.GONE
                title.text = names.getOrElse(index) { "" } + "   (VLC)"
                checkVlcAdult(vlcSession)
            }
            // Direct coupé après avoir marché : on reconnecte (3 fois), sinon adresse suivante.
            org.videolan.libvlc.MediaPlayer.Event.EncounteredError,
            org.videolan.libvlc.MediaPlayer.Event.EndReached -> {
                if (vlcPlayed && vlcReconnects < 3) {
                    vlcReconnects++
                    val session = vlcSession
                    vlcTimeout.removeCallbacksAndMessages(null)
                    vlcTimeout.postDelayed({ if (session == vlcSession) playVlc() }, 1_000)
                } else nextVlc()
            }
        }
    }

    private fun nextVlc() {
        vlcTimeout.removeCallbacksAndMessages(null)
        vlcReconnects = 0
        vlcAlt++
        playVlc()
    }

    /** Ni ExoPlayer ni VLC : on dit pourquoi (lien mort ou format), puis YouTube si la chaîne en a un. */
    private fun vlcFailed() {
        vlcTimeout.removeCallbacksAndMessages(null)
        vlc?.stop()
        vlcLayout.visibility = View.GONE
        val session = vlcSession
        val first = vlcCandidates().firstOrNull()
        error.setText(R.string.stream_checking)
        error.visibility = View.VISIBLE
        Thread {
            val (why, code) = first?.let { StreamCheck.diagnose(it) } ?: (StreamCheck.Why.NO_ANSWER to -1)
            runOnUiThread {
                if (session != vlcSession || isFinishing || isDestroyed) return@runOnUiThread
                error.text = when (why) {
                    StreamCheck.Why.NO_ANSWER -> getString(R.string.stream_dead)
                    StreamCheck.Why.CERTIFICATE -> getString(R.string.stream_certificate)
                    StreamCheck.Why.REFUSED -> getString(R.string.stream_refused, code)
                    StreamCheck.Why.GONE -> getString(R.string.stream_dead_code, code)
                    StreamCheck.Why.SERVER_ERROR -> getString(R.string.stream_server_error, code)
                    StreamCheck.Why.WEB_PAGE -> getString(R.string.stream_web_page)
                    StreamCheck.Why.FORMAT, StreamCheck.Why.UNTESTABLE -> getString(R.string.stream_format)
                }
                error.visibility = View.VISIBLE
                // Dernier secours : le direct de la chaîne sur YouTube (une fois par chaîne).
                val web = StreamUrl.alternatives(urls.getOrElse(index) { "" }).firstOrNull { StreamUrl.isWeb(it) }
                if (web != null && webOpened != index) {
                    webOpened = index
                    try { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(web))) } catch (_: Exception) {}
                }
            }
        }.start()
    }

    /** Contenu adulte : la lecture est coupée tout de suite et le lecteur se ferme. */
    private fun cutAdult() {
        watchdog.removeCallbacksAndMessages(null)
        retryHandler.removeCallbacksAndMessages(null)
        player?.stop()
        stopVlc()
        android.widget.Toast.makeText(this, R.string.adult_banned, android.widget.Toast.LENGTH_LONG).show()
        finish()
    }

    /** VLC : titre de l'émission en cours vérifié toutes les 20 s ; contenu adulte = coupé. */
    private fun checkVlcAdult(session: Int) {
        if (session != vlcSession) return
        val meta = try {
            vlc?.media?.let { m ->
                listOf(org.videolan.libvlc.interfaces.IMedia.Meta.Title, org.videolan.libvlc.interfaces.IMedia.Meta.NowPlaying,
                    org.videolan.libvlc.interfaces.IMedia.Meta.Description, org.videolan.libvlc.interfaces.IMedia.Meta.Genre)
                    .map { m.getMeta(it) }.also { m.release() }
            }.orEmpty()
        } catch (e: Throwable) { emptyList() }
        if (meta.any { Playlists.isAdultText(it) }) { cutAdult(); return }
        vlcTimeout.postDelayed({ checkVlcAdult(session) }, 20_000)
    }

    private fun stopVlc() {
        vlcSession++
        vlcAlt = 0
        vlcTimeout.removeCallbacksAndMessages(null)
        vlc?.stop()
        if (::vlcLayout.isInitialized) vlcLayout.visibility = View.GONE
    }

    private fun releaseVlc() {
        stopVlc()
        vlc?.let { it.setEventListener(null); it.detachViews(); it.release() }
        vlc = null
        libVlc?.release()
        libVlc = null
    }

    override fun onStop() {
        super.onStop()
        releaseVlc()
        watchdog.removeCallbacksAndMessages(null)
        retryHandler.removeCallbacksAndMessages(null)
        handler.removeCallbacks(hideControls)
        handler.removeCallbacks(infoTick)
        frameRate.reset()
        player?.release()
        player = null
    }
}
