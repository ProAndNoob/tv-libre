package com.tvlibre.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Films ou séries des abonnements de l'utilisateur, rangés par origine
 * (américains, français, arabes, autres) puis par catégorie, avec recherche.
 */
class VodActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_SHELF = "shelf"
        fun open(ctx: Context, shelfId: String) =
            ctx.startActivity(Intent(ctx, VodActivity::class.java).putExtra(EXTRA_SHELF, shelfId))

        /** Gardé le temps que l'appli est ouverte (les catalogues sont longs à lire), par groupe de serveurs. */
        private val cache = HashMap<String, Pair<Long, List<Vod.Item>>>()
    }

    private lateinit var shelf: VodShelves.Shelf
    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var search: EditText
    private var all: List<Vod.Item> = emptyList()
    private var origin = Vod.US
    private var category: String? = null
    private var shown: List<Vod.Item> = emptyList()
    private val adapter = Adapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_vod)
        val tv = isTv(this)
        val safeH = if (tv) resources.getDimensionPixelSize(R.dimen.safe_h) else 0
        val safeV = if (tv) resources.getDimensionPixelSize(R.dimen.safe_v) else 0
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(maxOf(bars.left, safeH), maxOf(bars.top, safeV), maxOf(bars.right, safeH), maxOf(bars.bottom, safeV))
            insets
        }
        prefs = Prefs(this)
        val id = intent.getStringExtra(EXTRA_SHELF)
        shelf = prefs.vodShelves.let { l -> l.firstOrNull { it.id == id } ?: l.first() }
        findViewById<TextView>(R.id.vodTitle).text = "${shelf.icon} ${shelf.name}"
        findViewById<View>(R.id.vodManage).setOnClickListener {
            ShelfMenu.show(this, shelf.id) { gone ->
                if (gone) finish() else { cache.remove(key(shelf)); recreate() }
            }
        }
        status = findViewById(R.id.vodStatus)
        search = findViewById(R.id.vodSearch)
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        findViewById<RecyclerView>(R.id.vodList).apply {
            layoutManager = GridLayoutManager(this@VodActivity, maxOf(2, (widthDp / 150).toInt()))
            adapter = this@VodActivity.adapter
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = refresh()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        findViewById<View>(R.id.vodCategory).setOnClickListener { chooseCategory() }
        load()
    }

    private var mineList: List<Vod.Item> = emptyList()
    private fun mine(): List<Vod.Item> = mineList

    private fun key(s: VodShelves.Shelf) = s.sources.joinToString("\n")

    /**
     * Serveurs ajoutés dans la rubrique, sinon tous les abonnements Xtream et la liste chargée.
     * Un code Xtream donne ses films et séries (API) ; un lien M3U donne ses lignes.
     */
    private fun load() {
        status.setText(R.string.vod_loading)
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                val k = key(shelf)
                cache[k]?.takeIf { System.currentTimeMillis() - it.first < 3 * 3_600_000L }?.second ?: run {
                    val own = shelf.sources.isNotEmpty() && !BuildConfig.LOCKED
                    val srcs = if (own) shelf.sources else (prefs.userPlaylists + prefs.playlistUrl)
                    val codes = srcs.filter { "get.php" in it || "player_api.php" in it || own }
                        .mapNotNull { Xtream.fromUrl(it) }.distinct()
                    val list = mutableListOf<Vod.Item>()
                    for (c in codes) {
                        runCatching {
                            list += Vod.movies(c, get(Xtream.apiUrl(c, "get_vod_streams")), Vod.categories(get(Xtream.apiUrl(c, "get_vod_categories"))))
                        }
                        runCatching {
                            list += Vod.series(c, get(Xtream.apiUrl(c, "get_series")), Vod.categories(get(Xtream.apiUrl(c, "get_series_categories"))))
                        }
                    }
                    if (own) {
                        // Listes M3U / JSON / zip ajoutées : chaque ligne est un titre.
                        val fallback = if (shelf.show in setOf(VodShelves.Show.SERIES, VodShelves.Show.SERIES_AR, VodShelves.Show.SERIES_FR)) Vod.Kind.SERIES else Vod.Kind.MOVIE
                        srcs.filter { Xtream.fromUrl(it) == null }.forEach { u ->
                            runCatching { list += Vod.fromChannels(Playlists.noAdult(M3uParser.parse(Archive.text(getBytes(u)))), fallback) }
                        }
                    } else list += Vod.fromChannels(Current.channels)
                    list.distinctBy { it.kind.name + it.url }.also { cache[k] = System.currentTimeMillis() to it }
                }
            }
            all = items
            mineList = VodShelves.select(shelf, items)
            val origins = Vod.ORIGINS.filter { o -> mine().any { it.origin == o } }
            origin = origins.firstOrNull() ?: Vod.US
            buildOriginButtons(origins)
            refresh()
        }
    }

    private fun getBytes(url: String): ByteArray {
        var current = URL(StreamUrl.rawGithub(url))
        repeat(5) { // suit les redirections, y compris http <-> https
            val conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", StreamUrl.USER_AGENT)
            }
            try {
                when (conn.responseCode) {
                    in 200..299 -> {
                        val type = conn.contentType.orEmpty().lowercase()
                        if (type.startsWith("video/") || type.startsWith("audio/")) throw Exception("flux vidéo")
                        return conn.inputStream.use { s ->
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(65536)
                            while (true) {
                                val n = s.read(buf); if (n < 0) break
                                out.write(buf, 0, n)
                                if (out.size() > 80_000_000) throw Exception("trop gros")
                            }
                            out.toByteArray()
                        }
                    }
                    in 300..399 -> current = URL(current, conn.getHeaderField("Location"))
                    else -> throw Exception("HTTP ${conn.responseCode}")
                }
            } finally {
                conn.disconnect()
            }
        }
        throw Exception("Trop de redirections")
    }

    private fun get(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", StreamUrl.USER_AGENT)
        }
        try {
            if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun buildOriginButtons(origins: List<String>) {
        val row = findViewById<LinearLayout>(R.id.vodOrigins)
        row.removeAllViews()
        origins.forEach { o ->
            row.addView(MaterialButton(this).apply {
                text = "$o (${mine().count { it.origin == o }})"
                setOnClickListener { origin = o; category = null; refresh() }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (8 * resources.displayMetrics.density).toInt() })
        }
    }

    private fun refresh() {
        val q = search.text.toString().trim()
        // Recherche : dans toutes les origines ; sinon l'origine et la catégorie choisies.
        shown = mine().filter {
            if (q.isNotEmpty()) it.name.contains(q, ignoreCase = true)
            else it.origin == origin && (category == null || it.category == category)
        }
        adapter.notifyDataSetChanged()
        findViewById<TextView>(R.id.vodCategory).text = category ?: getString(R.string.vod_all_categories)
        status.text = when {
            mine().isEmpty() && shelf.sources.isEmpty() -> getString(R.string.vod_none_shelf)
            mine().isEmpty() -> getString(R.string.vod_none_own)
            q.isNotEmpty() -> getString(R.string.vod_found, shown.size)
            else -> "$origin  ·  ${shown.size}"
        }
    }

    private fun chooseCategory() {
        val cats = mine().filter { it.origin == origin }.groupingBy { it.category }.eachCount().toList().sortedBy { it.first.lowercase() }
        val labels = listOf(getString(R.string.vod_all_categories)) + cats.map { "${it.first} (${it.second})" }
        AlertDialog.Builder(this)
            .setTitle(origin)
            .setItems(labels.toTypedArray()) { _, i ->
                category = if (i == 0) null else cats[i - 1].first
                search.setText("")
                refresh()
            }
            .show()
    }

    private fun open(item: Vod.Item) {
        if (item.direct) {
            startActivity(PlayerActivity.intent(this, listOf(Channel(item.name, item.url, item.poster, item.category)), 0, replay = true))
            return
        }
        // Série d'un abonnement Xtream : liste des épisodes.
        val code = Xtream.fromUrl(item.url) ?: return
        status.setText(R.string.vod_loading)
        lifecycleScope.launch {
            val eps = withContext(Dispatchers.IO) { runCatching { Vod.episodes(code, get(item.url)) }.getOrDefault(emptyList()) }
            status.text = ""
            if (eps.isEmpty()) { Toast.makeText(this@VodActivity, R.string.vod_no_episode, Toast.LENGTH_LONG).show(); return@launch }
            val labels = eps.map { e -> "S${e.season} E${e.number}  ${e.title}" }
            AlertDialog.Builder(this@VodActivity)
                .setTitle(item.name)
                .setItems(labels.toTypedArray()) { _, i ->
                    // Tous les épisodes à la suite : ▼ / CH+ passe au suivant.
                    val list = eps.map { e -> Channel("${item.name} · S${e.season} E${e.number} ${e.title}".trim(), e.url, item.poster, item.category) }
                    startActivity(PlayerActivity.intent(this@VodActivity, list, i, replay = true))
                }
                .show()
        }
    }

    private inner class Adapter : RecyclerView.Adapter<Adapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val poster: ImageView = v.findViewById(R.id.vodPoster)
            val name: TextView = v.findViewById(R.id.vodName)
            val info: TextView = v.findViewById(R.id.vodInfo)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_vod, parent, false))

        override fun getItemCount() = shown.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val item = shown[position]
            h.name.text = item.name
            h.info.text = listOf(item.year, item.rating.takeIf { it.isNotBlank() && it != "0" }?.let { "★ $it" }).filterNotNull().filter { it.isNotBlank() }.joinToString("  ")
            h.poster.load(item.poster.ifBlank { null }) {
                placeholder(R.drawable.ic_launcher)
                error(R.drawable.ic_launcher)
            }
            h.itemView.setOnClickListener { open(item) }
        }
    }
}

/**
 * Réglage d'une rubrique Films / Séries (appui long sur sa tuile, ou ⚙ dans la rubrique) :
 * ajouter ses serveurs, les retirer, renommer, changer l'icône, choisir le contenu, créer, supprimer.
 */
object ShelfMenu {
    fun show(ctx: android.app.Activity, id: String, changed: (gone: Boolean) -> Unit) {
        val prefs = Prefs(ctx)
        val shelf = prefs.vodShelves.firstOrNull { it.id == id } ?: return
        fun save(s: VodShelves.Shelf) { prefs.vodShelves = prefs.vodShelves.map { if (it.id == s.id) s else it } }
        val actions = listOf<Pair<String, () -> Unit>>(
        ) + (if (BuildConfig.LOCKED) emptyList() else listOf<Pair<String, () -> Unit>>(
            // Mondiva IPTV Pro : pas de serveur ajouté à la main.
            ctx.getString(R.string.shelf_add) to { addSource(ctx, shelf) { save(it); changed(false) } },
            ctx.getString(R.string.shelf_sources, shelf.sources.size) to { sources(ctx, shelf) { save(it); changed(false) } },
        )) + listOf<Pair<String, () -> Unit>>(
            ctx.getString(R.string.shelf_rename) to {
                ask(ctx, ctx.getString(R.string.shelf_rename), shelf.name) { n -> save(shelf.copy(name = n)); changed(false) }
            },
            ctx.getString(R.string.shelf_icon) to {
                AlertDialog.Builder(ctx).setTitle(R.string.shelf_icon)
                    .setItems(VodShelves.ICONS.toTypedArray()) { _, i -> save(shelf.copy(icon = VodShelves.ICONS[i])); changed(false) }
                    .show()
            },
            ctx.getString(R.string.shelf_show) to {
                val shows = VodShelves.Show.values()
                AlertDialog.Builder(ctx).setTitle(R.string.shelf_show)
                    .setSingleChoiceItems(shows.map { showLabel(ctx, it) }.toTypedArray(), shows.indexOf(shelf.show)) { d, i ->
                        d.dismiss(); save(shelf.copy(show = shows[i])); changed(false)
                    }
                    .show()
            },
            ctx.getString(R.string.shelf_new) to {
                val all = prefs.vodShelves
                if (all.size >= VodShelves.MAX) Toast.makeText(ctx, R.string.shelf_max, Toast.LENGTH_LONG).show()
                else ask(ctx, ctx.getString(R.string.shelf_new), "") { n ->
                    prefs.vodShelves = all + VodShelves.Shelf(VodShelves.newId(all), "🍿", n, VodShelves.Show.ALL)
                    Toast.makeText(ctx, ctx.getString(R.string.shelf_created, n), Toast.LENGTH_LONG).show()
                    changed(false)
                }
            },
            ctx.getString(R.string.shelf_delete) to {
                if (prefs.vodShelves.size > 1) AlertDialog.Builder(ctx).setTitle(shelf.name).setMessage(R.string.shelf_delete_confirm)
                    .setPositiveButton(R.string.shelf_delete) { _, _ ->
                        prefs.vodShelves = prefs.vodShelves.filter { it.id != shelf.id }
                        changed(true)
                    }
                    .setNegativeButton(android.R.string.cancel, null).show()
            },
        )
        AlertDialog.Builder(ctx).setTitle("${shelf.icon} ${shelf.name}")
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .show()
    }

    fun showLabel(ctx: Context, s: VodShelves.Show) = ctx.getString(when (s) {
        VodShelves.Show.MOVIES -> R.string.shelf_show_movies
        VodShelves.Show.SERIES -> R.string.shelf_show_series
        VodShelves.Show.SERIES_AR -> R.string.shelf_show_series_ar
        VodShelves.Show.SERIES_FR -> R.string.shelf_show_series_fr
        VodShelves.Show.DOCS -> R.string.shelf_show_docs
        VodShelves.Show.ALL -> R.string.shelf_show_all
    })

    private fun ask(ctx: Context, title: String, value: String, done: (String) -> Unit) {
        val input = EditText(ctx).apply { setText(value); setSingleLine(); setSelection(value.length) }
        AlertDialog.Builder(ctx).setTitle(title).setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(done) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun addSource(ctx: Context, shelf: VodShelves.Shelf, done: (VodShelves.Shelf) -> Unit) {
        val input = EditText(ctx).apply { setHint(R.string.shelf_add_hint); minLines = 3 }
        val d = AlertDialog.Builder(ctx).setTitle(R.string.shelf_add).setView(input)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.shelf_paste, null)
            .setNegativeButton(android.R.string.cancel, null).show()
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cb.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.let { input.setText(it) }
        }
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val src = VodShelves.source(input.text.toString())
            if (src == null) {
                Toast.makeText(ctx, R.string.shelf_add_bad, Toast.LENGTH_LONG).show()
            } else {
                d.dismiss()
                done(shelf.copy(sources = (shelf.sources + src).distinct()))
                Toast.makeText(ctx, R.string.shelf_added, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun sources(ctx: Context, shelf: VodShelves.Shelf, done: (VodShelves.Shelf) -> Unit) {
        if (shelf.sources.isEmpty()) {
            Toast.makeText(ctx, R.string.shelf_no_source, Toast.LENGTH_LONG).show(); return
        }
        AlertDialog.Builder(ctx).setTitle(R.string.shelf_remove_title)
            .setItems(shelf.sources.map { VodShelves.label(it) }.toTypedArray()) { _, i ->
                val src = shelf.sources[i]
                AlertDialog.Builder(ctx).setTitle(VodShelves.label(src)).setMessage(R.string.shelf_remove_confirm)
                    .setPositiveButton(R.string.shelf_remove) { _, _ -> done(shelf.copy(sources = shelf.sources - src)) }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
            .show()
    }
}
