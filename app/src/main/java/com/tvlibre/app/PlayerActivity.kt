package com.tvlibre.app

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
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

        findViewById<View>(R.id.prevChannel).setOnClickListener { zap(-1) }
        findViewById<View>(R.id.nextChannel).setOnClickListener { zap(1) }

        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            title.visibility = v
        })
    }

    override fun onStart() {
        super.onStart()
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("TVLibre/1.0 (Android)")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(http))
            .build().also { p ->
                // Qualité : SD = bas débit (480p max), HD = toujours la meilleure, Auto = selon la connexion.
                val params = p.trackSelectionParameters.buildUpon()
                when (Prefs(this).quality) {
                    Quality.Mode.SD -> params.setMaxVideoSize(854, 480).setMaxVideoBitrate(1_500_000)
                    Quality.Mode.HD -> params.setForceHighestSupportedBitrate(true)
                    Quality.Mode.AUTO -> Unit
                }
                p.trackSelectionParameters = params.build()
                playerView.player = p
                p.addListener(object : Player.Listener {
                    override fun onPlayerError(e: PlaybackException) {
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
        p.setMediaItem(MediaItem.fromUri(urls[index]))
        p.prepare()
        p.playWhenReady = true
    }

    private fun zap(delta: Int) {
        if (urls.isEmpty()) return
        index = (index + delta + urls.size) % urls.size
        playCurrent()
        title.visibility = View.VISIBLE
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP -> { zap(1); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN -> { zap(-1); return true }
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
        player?.release()
        player = null
    }
}
