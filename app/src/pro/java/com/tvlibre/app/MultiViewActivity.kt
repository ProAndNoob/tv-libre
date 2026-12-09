package com.tvlibre.app

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * Multi-écran : jusqu'à 4 chaînes en même temps (grille 2 × 2). Le son vient de la case
 * choisie (cadre vert). OK sur une case : changer la chaîne ; appui long : plein écran.
 */
class MultiViewActivity : AppCompatActivity() {
    private lateinit var store: ProStore
    private val cells = mutableListOf<Cell>()
    private var active = 0

    private inner class Cell(val index: Int) {
        val frame = FrameLayout(this@MultiViewActivity).apply {
            isFocusable = true
            isClickable = true
            setPadding(ProUi.dp(this@MultiViewActivity, 3), ProUi.dp(this@MultiViewActivity, 3), ProUi.dp(this@MultiViewActivity, 3), ProUi.dp(this@MultiViewActivity, 3))
        }
        val view = PlayerView(this@MultiViewActivity).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            isFocusable = false
            isClickable = false
        }
        val label = ProUi.text(this@MultiViewActivity, 14f, bold = true).apply {
            setPadding(ProUi.dp(this@MultiViewActivity, 8), ProUi.dp(this@MultiViewActivity, 4), ProUi.dp(this@MultiViewActivity, 8), ProUi.dp(this@MultiViewActivity, 4))
            background = ProUi.rounded(0xAA000000.toInt(), 8f)
        }
        val hint = ProUi.text(this@MultiViewActivity, 18f, ProUi.MUTED).apply { text = "＋  Choisir une chaîne"; gravity = Gravity.CENTER }
        var channel: Channel? = null
        val engine = ProEngine(
            this@MultiViewActivity, light = true,
            onGiveUp = { c -> label.text = "✖ ${c.name} (indisponible)" },
            onAdult = { engineStop(); label.text = "⛔ Bloqué" },
        )

        fun engineStop() { engine.stop(); channel = null }

        init {
            view.player = engine.player
            frame.addView(view, ProUi.full())
            frame.addView(hint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            frame.addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                setMargins(ProUi.dp(this@MultiViewActivity, 6), ProUi.dp(this@MultiViewActivity, 6), 0, 0)
            })
            frame.setOnFocusChangeListener { _, has -> if (has) setActive(index) }
            frame.setOnClickListener { if (active == index) pick(index) else setActive(index) }
            frame.setOnLongClickListener { full(index); true }
        }

        fun set(c: Channel?) {
            channel = c
            if (c == null) { engine.stop(); label.text = ""; label.visibility = View.GONE; hint.visibility = View.VISIBLE; return }
            hint.visibility = View.GONE
            label.visibility = View.VISIBLE
            label.text = c.name
            engine.play(c)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = ProStore(this)
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        for (r in 0 until 2) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until 2) {
                val cell = Cell(r * 2 + c)
                cells += cell
                row.addView(cell.frame, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
            grid.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(grid)
        val all = Current.channels
        store.multi.forEachIndexed { i, u -> all.firstOrNull { it.url == u }?.let { if (i < cells.size) cells[i].set(it) } }
        setActive(0)
        cells[0].frame.requestFocus()
        if (cells.all { it.channel == null }) pick(0)
    }

    private fun setActive(i: Int) {
        active = i
        cells.forEachIndexed { k, c ->
            c.frame.setBackgroundColor(if (k == i) ProUi.ACCENT else 0xFF202530.toInt())
            c.engine.player.volume = if (k == i) 1f else 0f
        }
    }

    private fun save() { store.multi = cells.map { it.channel?.url.orEmpty() }.let { l -> l.filter { it.isNotEmpty() } } }

    private fun pick(i: Int) {
        val all = Current.channels
        if (all.isEmpty()) return
        val groups = listOf("Toutes") + all.map { it.group }.distinct()
        AlertDialog.Builder(this).setTitle("Case ${i + 1} : groupe")
            .setItems(groups.toTypedArray()) { _, g ->
                val list = if (g == 0) all else all.filter { it.group == groups[g] }
                val names = (listOf("✖ Vider la case") + list.map { it.name }).toTypedArray()
                AlertDialog.Builder(this).setTitle(groups[g])
                    .setItems(names) { _, k ->
                        cells[i].set(if (k == 0) null else list[k - 1])
                        save()
                        setActive(i)
                    }.show()
            }.show()
    }

    /** Case en plein écran : le lecteur complet prend la chaîne. */
    private fun full(i: Int) {
        val c = cells[i].channel ?: return
        val all = Current.channels
        val idx = all.indexOfFirst { it.url == c.url }
        startActivity(if (idx >= 0) PlayerActivity.intent(this, all, idx) else PlayerActivity.intent(this, listOf(c), 0))
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_MENU) { full(active); return true }
        return super.dispatchKeyEvent(event)
    }

    override fun onStop() {
        super.onStop()
        cells.forEach { it.engine.player.pause() }
    }

    override fun onStart() {
        super.onStart()
        cells.forEach { if (it.channel != null) it.engine.player.play() }
    }

    override fun onDestroy() {
        cells.forEach { it.engine.release() }
        super.onDestroy()
    }
}
