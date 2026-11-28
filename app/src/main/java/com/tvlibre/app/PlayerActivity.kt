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
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

/**
 * Lecteur plein écran (ExoPlayer / Media3) : HLS (.m3u8), MP4, DASH…
 * Sur Android TV : touches CH+/CH- ou haut/bas pour changer de chaîne.
 */
class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URLS = "urls"
        const val EXTRA_NAMES = "names"
        const val EXTRA_INDEX = "index"
    }

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var title: TextView
    private lateinit var error: TextView
    private lateinit var urls: List<String>
    private lateinit var names: List<String>
    private var index = 0
    private lateinit var list: ListView
    private lateinit var zapControls: View
    private val handler = Handler(Looper.getMainLooper())
    private val hideControls = Runnable {
        if (list.visibility != View.VISIBLE) zapControls.visibility = View.GONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        playerView = findViewById(R.id.playerView)
        title = findViewById(R.id.title)
        error = findViewById(R.id.error)
        urls = intent.getStringArrayListExtra(EXTRA_URLS).orEmpty()
        names = intent.getStringArrayListExtra(EXTRA_NAMES).orEmpty()
        index = savedInstanceState?.getInt(EXTRA_INDEX) ?: intent.getIntExtra(EXTRA_INDEX, 0)
        if (urls.isEmpty()) finish()

        zapControls = findViewById(R.id.zapControls)
        list = findViewById(R.id.channelList)
        list.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_activated_1, names) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply { setTextColor(0xFFFFFFFF.toInt()) }
        }
        list.setOnItemClickListener { _, _, pos, _ ->
            index = pos
            playCurrent()
            hideList()
        }
        findViewById<View>(R.id.channelsButton).setOnClickListener { toggleList() }
        onBackPressedDispatcher.addCallback(this, closeList)
        findViewById<View>(R.id.prevChannel).setOnClickListener { zap(-1) }
        findViewById<View>(R.id.nextChannel).setOnClickListener { zap(1) }

        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            title.visibility = v
            if (v == View.VISIBLE) showControls()
        })
        showControls()
    }

    /** Affiche les petits boutons, puis les cache après 4 secondes. */
    private fun showControls() {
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

    override fun onStart() {
        super.onStart()
        val http = DefaultHttpDataSource.Factory().also { this.http = it }
            .setUserAgent("TVLibre/1.0 (Android)")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(http))
            .build().also { p ->
                playerView.player = p
                p.addListener(object : Player.Listener {
                    override fun onPlayerError(e: PlaybackException) {
                        // Essaie l'adresse de secours de la chaîne avant d'afficher l'erreur.
                        if (alt + 1 < StreamUrl.alternatives(urls[index]).size) { alt++; playAlt(); return }
                        error.visibility = View.VISIBLE
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) error.visibility = View.GONE
                    }
                })
            }
        playCurrent()
    }

    private fun playCurrent() {
        val p = player ?: return
        if (urls.isEmpty()) return
        error.visibility = View.GONE
        title.text = names.getOrElse(index) { "" }
        applyQuality(p, title.text.toString())
        alt = 0
        playAlt()
    }

    private fun playAlt() {
        val p = player ?: return
        val (url, headers) = StreamUrl.split(StreamUrl.alternatives(urls[index]).getOrElse(alt) { urls[index] })
        http?.setDefaultRequestProperties(headers)
        p.setMediaItem(MediaItem.fromUri(url))
        p.prepare()
        p.playWhenReady = true
    }

    /**
     * Qualité : SD = bas débit (480p max), HD = toujours la meilleure, Auto = selon la connexion.
     * Une chaîne choisie dans sa version HD (720p et plus) n'est jamais bridée en SD.
     */
    private fun applyQuality(p: ExoPlayer, name: String) {
        var mode = Prefs(this).quality
        if (mode == Quality.Mode.SD && Quality.height(name) >= 720) mode = Quality.Mode.AUTO
        val params = p.trackSelectionParameters.buildUpon()
            .clearVideoSizeConstraints()
            .setMaxVideoBitrate(Int.MAX_VALUE)
            .setForceHighestSupportedBitrate(false)
        when (mode) {
            Quality.Mode.SD -> params.setMaxVideoSize(854, 480).setMaxVideoBitrate(1_500_000)
            Quality.Mode.HD -> params.setForceHighestSupportedBitrate(true)
            Quality.Mode.AUTO -> Unit
        }
        p.trackSelectionParameters = params.build()
    }

    private fun zap(delta: Int) {
        if (urls.isEmpty()) return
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

    private fun showList() {
        closeList.isEnabled = true
        list.visibility = View.VISIBLE
        list.setItemChecked(index, true)
        list.setSelection(maxOf(0, index - 3))
        list.requestFocus()
    }

    private fun hideList() {
        closeList.isEnabled = false
        list.visibility = View.GONE
        showControls()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_GUIDE) { toggleList(); return true }
        // Liste ouverte : les flèches de la télécommande servent à choisir dans la liste.
        if (list.visibility == View.VISIBLE) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP -> { zap(1); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN -> { zap(-1); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (!playerView.isControllerFullyVisible) { showList(); return true }
            KeyEvent.KEYCODE_DPAD_UP -> if (!playerView.isControllerFullyVisible) { zap(-1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (!playerView.isControllerFullyVisible) { zap(1); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(EXTRA_INDEX, index)
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(hideControls)
        player?.release()
        player = null
    }
}
