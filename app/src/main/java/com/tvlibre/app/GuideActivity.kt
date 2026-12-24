package com.tvlibre.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Les chaînes affichées dans l'appli, partagées avec le guide et le lecteur. */
object Current {
    @Volatile var channels: List<Channel> = emptyList()
}

/** Actions ajoutées au menu d'une émission du guide par une autre appli du même code (ex. enregistrer). */
object GuideHooks {
    var extra: ((android.app.Activity, Channel, Prog?) -> List<Pair<String, () -> Unit>>)? = null
}

/** Guide TV en grille : programmes de toutes les chaînes, replay, rappels. */
class GuideActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_CATEGORY = "category"
        private const val EXTRA_URL = "url"
        const val ALL = ""
        const val FAVS = "\u0001favoris"
        const val RECENTS = "\u0001recents"

        fun open(ctx: Context, category: String = ALL, url: String? = null) =
            ctx.startActivity(Intent(ctx, GuideActivity::class.java).putExtra(EXTRA_CATEGORY, category).putExtra(EXTRA_URL, url))
    }

    private lateinit var prefs: Prefs
    private lateinit var grid: EpgGridView
    private lateinit var status: TextView
    private var all: List<Channel> = emptyList()
    private var rows: List<Channel> = emptyList()
    private var category = ALL
    private val onEpg: () -> Unit = { grid.refresh(); updateStatus() }
    private var preview: MiniPreview? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_guide)
        val tv = isTv(this)
        val safeH = if (tv) resources.getDimensionPixelSize(R.dimen.safe_h) else 0
        val safeV = if (tv) resources.getDimensionPixelSize(R.dimen.safe_v) else 0
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(maxOf(bars.left, safeH), maxOf(bars.top, safeV), maxOf(bars.right, safeH), maxOf(bars.bottom, safeV))
            insets
        }
        prefs = Prefs(this)
        grid = findViewById(R.id.grid)
        status = findViewById(R.id.guideStatus)
        // Appli relancée par Android : on relit la liste enregistrée.
        all = Playlists.noAdult(Current.channels.ifEmpty { M3uParser.parse(prefs.cachedPlaylist.orEmpty()) })
        category = savedInstanceState?.getString(EXTRA_CATEGORY) ?: intent.getStringExtra(EXTRA_CATEGORY) ?: ALL

        // Aperçu en direct en haut à droite : la chaîne choisie passe sans appuyer sur OK.
        if (prefs.previewOnMove) preview = MiniPreview(this, findViewById(R.id.guidePreview), findViewById(R.id.guidePreviewHint))
        else findViewById<View>(R.id.guidePreviewBox).visibility = View.GONE
        findViewById<View>(R.id.guidePreviewBox).setOnClickListener { preview?.current?.let { c -> rows.indexOfFirst { it.url == c.url }.takeIf { it >= 0 }?.let(::playLive) } }
        grid.onSelect = ::showDetails
        grid.onPick = ::pick
        grid.onMenu = ::menu
        findViewById<View>(R.id.guideNow).setOnClickListener { grid.goNow(); grid.requestFocus() }
        findViewById<View>(R.id.guideCategory).setOnClickListener { chooseCategory() }

        showCategory(category, intent.getStringExtra(EXTRA_URL))
        grid.goNow()
        grid.requestFocus()
        EpgStore.listeners += onEpg
        updateStatus()
    }

    override fun onStop() {
        preview?.stop()
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        // Retour du plein écran : l'aperçu reprend sur la chaîne choisie.
        rows.getOrNull(grid.selRow)?.let { preview?.show(it, 300) }
    }

    override fun onDestroy() {
        preview?.release()
        EpgStore.listeners -= onEpg
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_CATEGORY, category)
    }

    private fun filter(cat: String): List<Channel> { val hidden = prefs.notShown; return when (cat) {
        ALL -> all
        FAVS -> prefs.favorites.let { f -> all.filter { it.url in f } }
        RECENTS -> prefs.recents.mapNotNull { u -> all.firstOrNull { it.url == u } }
        else -> all.filter { it.group == cat }
    }.filterNot { Playlists.channelKey(it) in hidden || it.group in prefs.hiddenGroups } }

    private fun label(cat: String) = when (cat) {
        ALL -> getString(R.string.all_categories)
        FAVS -> getString(R.string.favorites)
        RECENTS -> getString(R.string.recents)
        else -> cat
    }

    private fun showCategory(cat: String, url: String? = null) {
        category = cat
        rows = filter(cat).ifEmpty { if (cat != ALL) { category = ALL; filter(ALL) } else emptyList() }
        findViewById<TextView>(R.id.guideCategory).text = label(category)
        grid.setChannels(rows)
        url?.let { u -> rows.indexOfFirst { it.url == u }.takeIf { it >= 0 }?.let(grid::selectRow) }
        updateStatus()
    }

    private fun chooseCategory() {
        val cats = listOf(ALL, FAVS, RECENTS) + all.map { it.group }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
        val labels = cats.map { "${label(it)} (${filter(it).size})" }
        AlertDialog.Builder(this)
            .setTitle(R.string.categories)
            .setSingleChoiceItems(labels.toTypedArray(), cats.indexOf(category).coerceAtLeast(0)) { d, i ->
                d.dismiss()
                showCategory(cats[i])
                grid.requestFocus()
            }
            .show()
    }

    private fun updateStatus() {
        val msg = when {
            rows.isEmpty() -> getString(R.string.guide_empty_list)
            EpgStore.busy -> getString(R.string.guide_loading)
            EpgStore.countFor(rows) == 0 && EpgStore.lastError.isNotEmpty() -> getString(R.string.guide_error, EpgStore.lastError)
            EpgStore.countFor(rows) == 0 -> getString(R.string.guide_none)
            else -> ""
        }
        status.text = msg
        status.visibility = if (msg.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun showDetails(c: Channel, p: Prog?) {
        preview?.show(c)
        val now = System.currentTimeMillis()
        findViewById<TextView>(R.id.guideChannel).text = "${rows.indexOf(c) + 1}  ·  ${c.name}  ·  ${c.group}"
        findViewById<TextView>(R.id.guideTitle).text = if (p != null) Epg.title(p) else getString(R.string.guide_no_prog)
        findViewById<TextView>(R.id.guideTime).text = if (p == null) "" else buildString {
            append(EpgText.day(p.start)).append("  ").append(EpgText.span(p))
            when {
                p.isOn(now) -> append("  ·  ").append(EpgText.left(p, now))
                p.start > now && prefs.reminders.any { it.url == c.url && it.start == p.start } -> append("  ·  🔔")
            }
            if (Catchup.available(c, p, now)) append("  ·  ").append(getString(R.string.replay_ok))
        }
        findViewById<TextView>(R.id.guideDesc).text = if (p == null || p.adult) "" else p.desc
    }

    // ---------- Actions ----------

    private fun pick(row: Int, p: Prog?) {
        val c = rows.getOrNull(row) ?: return
        val now = System.currentTimeMillis()
        if (p == null) { playLive(row); return }
        when {
            p.isOn(now) && !Catchup.available(c, p, now) -> playLive(row)
            p.start > now -> toggleReminder(c, p)
            else -> menu(row, p) // émission passée ou en cours avec replay : choisir
        }
    }

    private fun menu(row: Int, p: Prog?) {
        val c = rows.getOrNull(row) ?: return
        val now = System.currentTimeMillis()
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions += getString(R.string.watch_live) to { playLive(row) }
        if (p != null && Catchup.available(c, p, now)) actions += getString(if (p.isOn(now)) R.string.watch_from_start else R.string.watch_replay) to { playReplay(c, p) }
        if (p != null && p.start > now) {
            val on = prefs.reminders.any { it.url == c.url && it.start == p.start }
            actions += getString(if (on) R.string.reminder_off else R.string.reminder_on) to { toggleReminder(c, p) }
        }
        val fav = c.url in prefs.favorites
        actions += getString(if (fav) R.string.menu_unfav else R.string.menu_fav) to {
            prefs.toggleFavorite(c.url)
            if (category == FAVS) showCategory(FAVS)
        }
        GuideHooks.extra?.invoke(this, c, p)?.let { actions += it }
        if (p != null && p.stop <= now && !Catchup.has(c)) actions += getString(R.string.replay_none) to {}
        AlertDialog.Builder(this)
            .setTitle(if (p != null) "${c.name} · ${Epg.title(p)}" else c.name)
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .show()
    }

    private fun playLive(row: Int) {
        preview?.stop()
        startActivity(PlayerActivity.intent(this, rows, row))
    }

    private fun playReplay(c: Channel, p: Prog) {
        val url = Catchup.url(c, p) ?: run {
            Toast.makeText(this, R.string.replay_none, Toast.LENGTH_LONG).show(); return
        }
        val replay = c.copy(name = "⏪ ${c.name} · ${Epg.title(p)} (${EpgText.hm(p.start)})", url = url, catchup = "", catchupSource = "")
        startActivity(PlayerActivity.intent(this, listOf(replay), 0, replay = true))
    }

    private fun toggleReminder(c: Channel, p: Prog) {
        val list = prefs.reminders
        val on = list.any { it.url == c.url && it.start == p.start }
        prefs.reminders = if (on) list.filterNot { it.url == c.url && it.start == p.start }
        else list + Reminder(c.url, c.name, c.tvgId, Epg.title(p), p.start)
        Toast.makeText(
            this,
            if (on) getString(R.string.reminder_removed) else getString(R.string.reminder_added, EpgText.day(p.start) + " " + EpgText.hm(p.start), Epg.title(p)),
            Toast.LENGTH_LONG,
        ).show()
        grid.refresh()
    }
}
