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
        private const val EXTRA_KIND = "kind"
        fun open(ctx: Context, kind: Vod.Kind) =
            ctx.startActivity(Intent(ctx, VodActivity::class.java).putExtra(EXTRA_KIND, kind.name))

        /** Gardé le temps que l'appli est ouverte (les catalogues sont longs à lire). */
        private var cache: Pair<Long, List<Vod.Item>>? = null
    }

    private lateinit var kind: Vod.Kind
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
        kind = runCatching { Vod.Kind.valueOf(intent.getStringExtra(EXTRA_KIND).orEmpty()) }.getOrDefault(Vod.Kind.MOVIE)
        findViewById<TextView>(R.id.vodTitle).setText(if (kind == Vod.Kind.MOVIE) R.string.vod_movies else R.string.vod_series)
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

    private fun mine(): List<Vod.Item> = all.filter { it.kind == kind }

    /** Lit les films / séries de chaque abonnement Xtream, et ceux des listes M3U chargées. */
    private fun load() {
        status.setText(R.string.vod_loading)
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                cache?.takeIf { System.currentTimeMillis() - it.first < 3 * 3_600_000L }?.second ?: run {
                    val codes = (prefs.userPlaylists + prefs.playlistUrl)
                        .filter { "get.php" in it || "player_api.php" in it }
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
                    list += Vod.fromChannels(Current.channels)
                    list.distinctBy { it.kind.name + it.url }.also { cache = System.currentTimeMillis() to it }
                }
            }
            all = items
            val origins = Vod.ORIGINS.filter { o -> mine().any { it.origin == o } }
            origin = origins.firstOrNull() ?: Vod.US
            buildOriginButtons(origins)
            refresh()
        }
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
            mine().isEmpty() -> getString(R.string.vod_none)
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
