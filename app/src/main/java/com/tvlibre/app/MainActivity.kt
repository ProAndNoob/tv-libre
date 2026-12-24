package com.tvlibre.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var adapter: ChannelAdapter
    private lateinit var search: EditText
    private lateinit var category: Spinner
    private lateinit var status: TextView

    private var channels: List<Channel> = emptyList()
    private var visible: List<Channel> = emptyList()
    private var categories: List<String> = emptyList()

    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        // Fichier vidéo (.ts, .mp4…) : on le lit directement.
        if (StreamUrl.isDirectVideo(uri.toString()) || contentResolver.getType(uri)?.startsWith("video") == true) {
            playSingle(uri.lastPathSegment ?: "Vidéo", uri.toString())
            return@registerForActivityResult
        }
        // Fichier .m3u, ou .zip / .gz contenant des listes.
        val text = try {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { Archive.text(it) }
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.load_error, e.message ?: ""), Toast.LENGTH_LONG).show()
            null
        }
        if (text != null) {
            prefs.cachedPlaylist = text
            prefs.epgHeader = M3uParser.epgUrls(text)
            prefs.playlistUrl = uri.toString()
            // Gardée pour toujours dans « Mes playlists » (📝) : elle ne disparaît plus quand une
            // autre liste est ouverte, et part vers la box (synchro) et M'toussa TV.
            val chans = M3uParser.parse(text)
            if (chans.isNotEmpty()) runCatching {
                val raw = (uri.lastPathSegment ?: "Ma liste").substringAfterLast('/').substringAfterLast(':').substringBeforeLast('.')
                val name = raw.ifBlank { "Ma liste" }.take(40)
                val made = MadePlaylists(filesDir)
                val old = made.read(name)
                made.save(name, (old + chans).distinctBy { it.url })
                prefs.removedMade = prefs.removedMade - name
                prefs.unhide(chans.map { Playlists.channelKey(it) })
                Toast.makeText(this, "✅ Gardée dans Mes playlists : 📝 $name (${chans.size} chaînes)", Toast.LENGTH_LONG).show()
            }
            useText(text)
        }
    }

    /** Retour de « Créer une playlist » : afficher la playlist choisie. */
    private val editor = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringExtra(PlaylistEditorActivity.RESULT_SHOW)?.let { showMade(it) }
    }

    private fun openEditor(name: String? = null) =
        editor.launch(Intent(this, PlaylistEditorActivity::class.java).apply { name?.let { putExtra(PlaylistEditorActivity.EXTRA_NAME, it) } })

    /** Playlist créée dans l'appli (📝) : affichée comme une liste de chaînes. */
    private fun showMade(name: String) {
        val list = MadePlaylists(filesDir).read(name)
        if (list.isEmpty()) { Toast.makeText(this, R.string.ed_empty, Toast.LENGTH_LONG).show(); return }
        countryFilter = null
        prefs.playlistUrl = MadePlaylists.KEY + name
        val text = MadePlaylists.toM3u(list)
        prefs.cachedPlaylist = text
        useText(text)
    }

    companion object {
        private const val RELEASE = "https://github.com/ProAndNoob/tv-libre/releases/download/latest"
        const val UPDATE_VERSION_URL = "$RELEASE/version.txt"
        const val UPDATE_APK_URL = "$RELEASE/TVLibre.apk"
        /** M'toussa TV : appli sœur, installée depuis TV Libre en un bouton. */
        const val MTOUSSA_APK_URL = "https://github.com/ProAndNoob/tv-libre/releases/download/lecteur/Lecteur.apk"
        const val MTOUSSA_PACKAGE = "com.tvlibre.player"
        /** Toutes mes playlists réunies en une liste, rangée par catégorie. */
        const val ALL_MINE = "mes-playlists-toutes"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        // SABEG au-dessus de tout (accueil compris), en bas à gauche, loin du bord de la télé.
        findViewById<android.widget.TextView>(R.id.signature)?.let { sig ->
            (sig.parent as? android.view.ViewGroup)?.removeView(sig)
            val d = resources.displayMetrics.density
            sig.setShadowLayer(4 * d, 0f, d, android.graphics.Color.BLACK)
            sig.setTextColor(android.graphics.Color.WHITE)
            findViewById<android.view.ViewGroup>(android.R.id.content).addView(sig,
                android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.START).apply {
                    setMargins(resources.getDimensionPixelSize(R.dimen.safe_h), 0, 0, resources.getDimensionPixelSize(R.dimen.safe_v))
                })
        }
        // Animation d'ouverture (télés, foot, « TV Libre »), seulement au lancement ; une touche la passe.
        if (savedInstanceState == null) {
            splash = SplashView(this) { splash?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; splash = null; home?.focusFirst() }
            addContentView(splash, android.view.ViewGroup.LayoutParams(-1, -1))
        }
        // Android 15+ : l'appli s'affiche sous les barres système, on garde une marge.
        // Sur télé on ajoute aussi la marge de sécurité (bords coupés par l'overscan).
        val tv = isTv(this)
        val safeH = if (tv) resources.getDimensionPixelSize(R.dimen.safe_h) else 0
        val safeV = if (tv) resources.getDimensionPixelSize(R.dimen.safe_v) else 0
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(maxOf(bars.left, safeH), maxOf(bars.top, safeV), maxOf(bars.right, safeH), maxOf(bars.bottom, safeV))
            insets
        }
        prefs = Prefs(this)
        // Liste TiviMate gardée à jour sur la box (si déjà envoyée une fois). Après « prefs » :
        // avant, l'appli se fermait aussitôt ouverte (bug de la 2.5 à la 2.7).
        if (prefs.tivimateAuto) TiviMateService.start(applicationContext)
        Quality.mode = prefs.quality
        Quality.both = true // chaque chaîne en SD et en HD quand les deux existent

        search = findViewById(R.id.search)
        category = findViewById(R.id.category)
        status = findViewById(R.id.status)

        // Télé ou grand écran : 3 colonnes (catégories | chaînes | aperçu en direct).
        wide = isTv(this) || resources.configuration.screenWidthDp >= 840
        adapter = ChannelAdapter(onClick = ::play, onStar = ::toggleFavorite, onMenu = ::channelMenu, onFocus = { if (wide && prefs.previewOnMove) schedulePreview(it) })
        findViewById<RecyclerView>(R.id.list).apply {
            // Ligne choisie qui grossit : elle peut déborder un peu de la liste.
            clipToPadding = false
            clipChildren = false
            (parent as? android.view.ViewGroup)?.clipChildren = false
            layoutManager = LinearLayoutManager(this@MainActivity)
            // Pas d'animation d'ajout/retrait : la liste est remplacée d'un coup (évite le plantage
            // « child not detached » quand le guide et une nouvelle liste arrivent en même temps).
            itemAnimator = null
            adapter = this@MainActivity.adapter
        }
        if (wide) setupWide()

        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = applyFilter()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        category.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = applyFilter()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        findViewById<View>(R.id.playlistButton).setOnClickListener { choosePlaylist() }
        findViewById<View>(R.id.categoryButton).setOnClickListener { pickCategory() }
        findViewById<View>(R.id.guideButton).setOnClickListener { openGuide() }
        // Guide des programmes : affiché tout de suite (enregistré), mis à jour en arrière-plan.
        EpgStore.listeners += onEpg
        lifecycleScope.launch { EpgStore.loadSaved(this@MainActivity) }
        // Astuce télécommande, montrée aux 3 premiers lancements sur télé.
        val tips = getSharedPreferences("tips", MODE_PRIVATE)
        val shown = tips.getInt("category", 0)
        if (isTv(this) && shown < 3) {
            Toast.makeText(this, R.string.category_hint, Toast.LENGTH_LONG).show()
            tips.edit().putInt("category", shown + 1).apply()
        }
        val qualityButton = findViewById<TextView>(R.id.qualityButton)
        qualityButton.text = getString(R.string.quality, Quality.mode.label)
        qualityButton.setOnClickListener {
            // SD -> Auto -> HD -> SD
            val modes = Quality.Mode.values()
            val next = modes[(Quality.mode.ordinal + 1) % modes.size]
            Quality.mode = next
            prefs.quality = next
            qualityButton.text = getString(R.string.quality, next.label)
            Toast.makeText(this, getString(R.string.quality_help, next.label), Toast.LENGTH_SHORT).show()
            load(prefs.playlistUrl)
        }

        // Affiche tout de suite la playlist en cache, puis la met à jour depuis Internet.
        // Ancienne playlist retirée (ex. Xumo) : retour à « Mes chaînes ».
        if (!prefs.playlistUrl.startsWith("http") && !prefs.playlistUrl.startsWith("content") && !prefs.playlistUrl.startsWith(MadePlaylists.KEY) && prefs.playlistUrl != ALL_MINE && Playlists.find(prefs.playlistUrl) == null && prefs.playlistUrl.isNotEmpty()) {
            prefs.playlistUrl = Playlists.default
            prefs.cachedPlaylist = null
        }
        // Code d'activation : demandé une fois par appareil, avant tout chargement.
        if (!activated()) { askActivation(); return }
        prefs.cachedPlaylist?.let { useText(it) }
        // Réglage « reprendre la dernière chaîne » : le lecteur s'ouvre directement.
        if (savedInstanceState == null && prefs.autoPlayLast) prefs.lastChannel?.let { last ->
            val i = visible.indexOfFirst { it.url == last.url }
            if (i >= 0) play(visible[i]) else playSingle(last.name, last.url)
        }
        val key = prefs.playlistUrl
        if (key.startsWith("http") || key == ALL_MINE || Playlists.find(key) != null) load(key)
        else if (prefs.cachedPlaylist == null) status.text = getString(R.string.empty_hint)
        // Écran d'accueil en tuiles (TV en direct, Guide, Favoris…) à l'ouverture.
        onBackPressedDispatcher.addCallback(this, backToHome)
        if (savedInstanceState == null || savedInstanceState.getBoolean("home")) showHome()
        checkForUpdate()
        // Serveurs morts cachés automatiquement (vérification légère, 2 min après l'ouverture, toutes les 12 h).
        window.decorView.postDelayed({ autoCheckServers() }, 120_000)
        // Version d'essai (jamais publiée) : l'essai automatique ouvre directement une fonction.
        if (BuildConfig.DEBUG) when (intent.getStringExtra("essai")) {
            "xtream" -> window.decorView.postDelayed({ hideHome(); askXtream() }, 3000)
            "tivimate" -> window.decorView.postDelayed({ hideHome(); exportTiviMate() }, 3000)
            "telephone" -> window.decorView.postDelayed({ phoneSend() }, 3000)
            "lien" -> intent.getStringExtra("url")?.let { u -> window.decorView.postDelayed({ hideHome(); load(u) }, 3000) }
        }
    }

    // ---------- Écran d'accueil ----------

    private var home: HomeView? = null
    /** Rubriques Films / Séries affichées : l'accueil est refait si elles ont changé. */
    private var shelvesShown = ""

    /** Retour depuis la liste des chaînes : on revient à l'accueil. */
    private val backToHome = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showHome()
    }

    private fun playlistTitle(): String {
        val key = prefs.playlistUrl
        return Playlists.find(key)?.label ?: when {
            key == ALL_MINE -> getString(R.string.all_mine_short)
            key.startsWith(MadePlaylists.KEY) -> "📝 " + key.removePrefix(MadePlaylists.KEY)
            key.startsWith("http") -> PlaylistNames.info(key).let { "${it.family.substringBefore(' ')} ${it.label}" }
            else -> ""
        }
    }

    private fun showHome() {
        if (home != null) return
        stopPreview()
        fun leave(then: () -> Unit): () -> Unit = { hideHome(); then() }
        val tiles = listOf(
            HomeView.Tile("📺", getString(R.string.home_live), leave { if (categories.size > 0) showCategory(0) }),
            HomeView.Tile("📅", getString(R.string.home_guide), { openGuide() }),
        ) + prefs.vodShelves.map { sh ->
            // Rubriques Films / Séries réglables : appui long = serveurs, nom, icône, contenu.
            HomeView.Tile(sh.icon, sh.name, action = { VodActivity.open(this, sh.id) }, longPress = { ShelfMenu.show(this, sh.id) { hideHome(); showHome() } })
        } + listOf(
            HomeView.Tile("⭐", getString(R.string.home_favs), leave { if (categories.size > 1) showCategory(1) }),
            HomeView.Tile("🕘", getString(R.string.home_recents), leave { if (categories.size > 2) showCategory(2) }),
            HomeView.Tile("🌍", getString(R.string.home_countries), leave { pickCountry() }),
            HomeView.Tile("🗂", getString(R.string.home_categories), leave { pickCategory() }),
            HomeView.Tile("📁", getString(R.string.home_playlists), leave { choosePlaylist() }),
            HomeView.Tile("🔑", "Ajouter un serveur Xtream", leave { askXtream() }),
            HomeView.Tile("📱", "Envoyer depuis le téléphone", { phoneSend() }),
            HomeView.Tile("🔍", getString(R.string.home_search), leave {
                search.requestFocus()
                (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }),
            HomeView.Tile("⚙", getString(R.string.home_settings), { settings() }),
        ) + (if (BuildConfig.APPLICATION_ID == "com.tvlibre.app" && BuildConfig.WITH_PRESETS)
            listOf(HomeView.Tile("📲", mtoussaLabel(), { mtoussa() })) else emptyList())
        shelvesShown = VodShelves.encode(prefs.vodShelves)
        val v = HomeView(this, playlistTitle(), tiles)
        home = v
        // Sous l'animation d'ouverture (si elle est encore là).
        val content = findViewById<android.view.ViewGroup>(android.R.id.content)
        content.addView(v, minOf(1, content.childCount), android.view.ViewGroup.LayoutParams(-1, -1))
        backToHome.isEnabled = false
        v.focusFirst()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("home", home != null || !activated())
    }

    private fun hideHome() {
        home?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        home = null
        backToHome.isEnabled = true
    }

    /** Au démarrage : si une version plus récente est en ligne, propose de la télécharger. */
    private fun checkForUpdate() {
        if (!BuildConfig.WITH_PRESETS) return
        lifecycleScope.launch {
            val latest = withContext(Dispatchers.IO) {
                runCatching { Loader.download(UPDATE_VERSION_URL).trim().toInt() }.getOrNull()
            } ?: return@launch
            if (latest <= BuildConfig.VERSION_CODE || isFinishing) return@launch
            AlertDialog.Builder(this@MainActivity)
                .setTitle(R.string.update_title)
                .setMessage(R.string.update_message)
                .setPositiveButton(R.string.update_now) { _, _ -> installUpdate() }
                .setNeutralButton("📥 Par Downloader") { _, _ -> Downloader.open(this@MainActivity, Downloader.TV_LIBRE_URL) }
                .setNegativeButton(R.string.update_later, null)
                .show()
        }
    }

    /**
     * Mise à jour directement à l'écran : l'appli télécharge la nouvelle version (avec le
     * pourcentage) puis ouvre l'installateur d'Android. Elle s'installe par-dessus : chaînes,
     * favoris et playlists sont gardés. Sans navigateur ni Downloader.
     */
    /** M'toussa TV déjà là : on l'ouvre ; sinon on la télécharge et on l'installe. */
    private fun mtoussa() {
        val launch = packageManager.getLeanbackLaunchIntentForPackage(MTOUSSA_PACKAGE)
            ?: packageManager.getLaunchIntentForPackage(MTOUSSA_PACKAGE)
        if (launch != null) {
            try { startActivity(launch); return } catch (_: Exception) {}
        }
        installUpdate(MTOUSSA_APK_URL)
    }

    private fun mtoussaLabel(): String = getString(
        if (packageManager.getLaunchIntentForPackage(MTOUSSA_PACKAGE) != null ||
            packageManager.getLeanbackLaunchIntentForPackage(MTOUSSA_PACKAGE) != null) R.string.mtoussa_open else R.string.mtoussa_install
    )

    private fun installUpdate(apkUrl: String = UPDATE_APK_URL) {
        AppInstaller.install(this, apkUrl, if (apkUrl == UPDATE_APK_URL) "TV Libre" else "SABEG TV Pro")
    }


    /** [key] : id d'une playlist proposée, ou URL personnalisée. */
    private fun load(key: String) {
        if (key.startsWith(MadePlaylists.KEY)) { showMade(key.removePrefix(MadePlaylists.KEY)); return }
        val preset = Playlists.find(key)
        status.text = getString(R.string.loading)
        val what = preset?.label ?: PlaylistNames.info(key).label
        DownloadNotice.progress(this, what)
        // Lien ajouté par moi (nouveau) : « Lien accepté » + chaînes par catégorie et par pays.
        val isNew = preset == null && key != ALL_MINE && key !in prefs.userPlaylists
        lifecycleScope.launch {
            // Serveurs en panne (cachés) : pas attendus dans « tous mes serveurs ».
            val servers = prefs.deadPlaylists.let { dead -> prefs.userPlaylists.filter { it !in dead } }
            val got = withContext(Dispatchers.IO) {
                Loader.collect(key, servers, prefs.userChannels, getString(R.string.not_playlist)) { pct -> DownloadNotice.progress(this@MainActivity, what, pct) }
            }
            if (got.channels.isNotEmpty()) DownloadNotice.done(this@MainActivity, what, "${got.channels.size} chaînes")
            else if (got.singleStream) DownloadNotice.done(this@MainActivity, what, "Chaîne prête")
            else DownloadNotice.done(this@MainActivity, what, got.errors.firstOrNull() ?: "Aucune chaîne", ok = false)
            val result = got.channels
            val errors = got.errors
            val headerEpg = got.headerEpg
            val singleStream = got.singleStream
            // Le lien est une chaîne (flux vidéo ou .m3u8), pas une liste : on la lit.
            if (preset == null && result.isEmpty() && singleStream) {
                status.text = ""
                Toast.makeText(this@MainActivity, "✅ Chaîne acceptée, ajoutée dans « Mes liens ». Ouverture…", Toast.LENGTH_LONG).show()
                saveAndPlay(key)
                return@launch
            }
            if (result.isEmpty() && errors.isNotEmpty()) {
                status.text = getString(R.string.load_error, errors.first())
                if (isNew && !isFinishing) AlertDialog.Builder(this@MainActivity).setTitle("❌ Lien refusé")
                    .setMessage(what + "\n\n" + errors.first()).setPositiveButton(R.string.ok, null).show()
                return@launch
            }
            prefs.playlistUrl = preset?.id ?: key
            if (preset == null && key != ALL_MINE) prefs.rememberPlaylist(key)
            prefs.epgHeader = headerEpg
            prefs.cachedPlaylist = M3uParser.write(result)
            useChannels(result)
            if (preset != null) removeDeadChannels(result)
            // Liste que je viens d'ajouter : une ancienne suppression d'une chaîne du même nom ne la cache pas.
            if (isNew) prefs.unhide(result.map { Playlists.channelKey(it) })
            if (isNew && !isFinishing) AlertDialog.Builder(this@MainActivity)
                .setTitle("✅ Lien accepté : $what")
                .setMessage(Countries.summary(result))
                // Aller directement sur la chaîne pour voir qu'elle marche.
                .setPositiveButton("▶ Regarder") { _, _ -> startActivity(PlayerActivity.intent(this@MainActivity, result, 0)) }
                .setNeutralButton("🗂 Par catégorie") { _, _ -> pickCategory() }
                .setNegativeButton("🌍 Par pays") { _, _ -> pickCountry() }
                .show()
        }
    }

    /**
     * Teste chaque chaîne depuis la connexion de l'utilisateur et retire celles qui ne
     * répondent pas. La liste s'affiche tout de suite ; le tri se fait en arrière-plan.
     */
    private fun removeDeadChannels(all: List<Channel>) {
        lifecycleScope.launch {
            status.text = getString(R.string.checking, all.size)
            val limit = Semaphore(16)
            val alive = withContext(Dispatchers.IO) {
                // Chaque chaîne est vraiment lue (playlist + segment vidéo) : les mortes sont retirées.
                // Les chaînes ajoutées par l'utilisateur (« Mes liens ») ne sont jamais retirées.
                val mine = prefs.userChannels.map { it.url }.toSet()
                all.map { c -> async { limit.withPermit { if (c.url in mine || StreamCheck.works(c.url)) c else null } } }
                    .awaitAll().filterNotNull()
            }
            // Pas de réseau du tout : on garde la liste telle quelle.
            if (alive.isEmpty()) { applyFilter(); return@launch }
            val removed = all.size - alive.size
            prefs.cachedPlaylist = M3uParser.write(alive)
            useChannels(alive)
            if (removed > 0) Toast.makeText(this@MainActivity, getString(R.string.dead_removed, removed), Toast.LENGTH_LONG).show()
        }
    }

    /** Liste des catégories (avec le nombre de chaînes) : on saute directement à celle choisie. */
    private fun pickCategory() {
        if (categories.isEmpty()) return
        val favs = prefs.favorites
        // Les nombres tiennent compte du pays choisi : on combine pays + catégorie.
        val inCountry = channels.filter { countryFilter == null || Countries.of(it) == countryFilter }
        val counts = inCountry.groupingBy { it.group }.eachCount()
        val countryLabel = getString(R.string.by_country_filter, countryFilter?.let { Countries.name(it) } ?: getString(R.string.all_countries))
        val labels = listOf(countryLabel) + categories.mapIndexed { i, g ->
            when (i) {
                0 -> "$g (${inCountry.size})"
                1 -> "★ $g (${inCountry.count { it.url in favs }})"
                2 -> "$g (${prefs.recents.let { r -> inCountry.count { it.url in r } }})"
                else -> "${Countries.genre(g)} (${counts[g] ?: 0})"
            }
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.categories)
            .setSingleChoiceItems(labels.toTypedArray(), category.selectedItemPosition.coerceAtLeast(0) + 1) { d, i ->
                d.dismiss()
                if (i == 0) pickCountry() else showCategory(i - 1)
            }
            .show()
    }

    /** Pays choisi pour trier la liste (null = tous). Reste actif quand on change de catégorie. */
    private var countryFilter: String? = null

    private fun pickCountry() {
        val counts = channels.groupingBy { Countries.of(it) }.eachCount().filterKeys { it.isNotEmpty() }
        val codes = counts.keys.sortedWith(compareBy({ Countries.order(it) }, { -(counts[it] ?: 0) }))
        val labels = listOf(getString(R.string.all_countries) + " (${channels.size})") +
            codes.map { "${Countries.name(it)} (${counts[it]})" } + getString(R.string.load_country)
        AlertDialog.Builder(this)
            .setTitle(R.string.by_country_title)
            .setSingleChoiceItems(labels.toTypedArray(), codes.indexOf(countryFilter) + 1) { d, i ->
                d.dismiss()
                when {
                    // Pays absent de la liste actuelle : on charge ses chaînes.
                    i == labels.size - 1 -> { countryFilter = null; chooseCountry() }
                    else -> {
                        countryFilter = if (i == 0) null else codes[i - 1]
                        showCategory(category.selectedItemPosition.coerceAtLeast(0))
                    }
                }
            }
            .show()
    }

    /** Catégorie précédente / suivante (télécommande ⏪ ⏩, Page haut/bas, Chaîne +/-). */
    private fun jumpCategory(delta: Int) {
        if (categories.size <= 3) return
        val pos = category.selectedItemPosition.coerceAtLeast(0)
        // Les vraies catégories commencent à 3 (0 = toutes, 1 = favoris, 2 = récents).
        val next = if (pos < 3) (if (delta > 0) 3 else categories.size - 1)
        else 3 + ((pos - 3 + delta + (categories.size - 3)) % (categories.size - 3))
        showCategory(next)
        Toast.makeText(this, categories[next], Toast.LENGTH_SHORT).show()
    }

    private fun showCategory(i: Int, focusList: Boolean = true) {
        category.setSelection(i, false)
        applyFilter()
        val rv = findViewById<RecyclerView>(R.id.list)
        rv.scrollToPosition(0)
        if (focusList) rv.post { rv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
        if (wide) findViewById<RecyclerView>(R.id.categoryList).scrollToPosition(i)
    }

    private var splash: SplashView? = null

    // ---- Grand écran : colonne des catégories et aperçu en direct ----
    private var wide = false
    private lateinit var catAdapter: CategoryAdapter
    private var previewPlayer: androidx.media3.exoplayer.ExoPlayer? = null
    private var previewed: Channel? = null
    private val previewHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun setupWide() {
        findViewById<View>(R.id.categoryRow).visibility = View.GONE
        findViewById<View>(R.id.previewPane).visibility = View.VISIBLE
        catAdapter = CategoryAdapter(
            // Catégorie survolée avec la télécommande : ses chaînes s'affichent au milieu.
            onFocus = { i ->
                previewHandler.removeCallbacksAndMessages("cat")
                previewHandler.postAtTime({ if (category.selectedItemPosition != i) showCategory(i, focusList = false) }, "cat", android.os.SystemClock.uptimeMillis() + 250)
            },
            onClick = { i -> showCategory(i) },
            onLong = { i -> categoryMenu(i) },
        )
        findViewById<RecyclerView>(R.id.categoryList).apply {
            clipToPadding = false
            clipChildren = false
            (parent as? android.view.ViewGroup)?.clipChildren = false
            visibility = View.VISIBLE
            layoutManager = LinearLayoutManager(this@MainActivity)
            itemAnimator = null
            adapter = catAdapter
        }
        findViewById<View>(R.id.previewFull).setOnClickListener { previewed?.let(::play) }
        findViewById<View>(R.id.previewFav).setOnClickListener {
            previewed?.let { toggleFavorite(it); updateFavButton() }
        }
        findViewById<View>(R.id.previewSearch).setOnClickListener {
            search.requestFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun updateFavButton() {
        val c = previewed ?: return
        findViewById<TextView>(R.id.previewFav).setText(if (c.url in prefs.favorites) R.string.menu_unfav else R.string.menu_fav)
    }

    /** La chaîne survolée s'affiche à droite après un court instant (pas à chaque appui). */
    private fun schedulePreview(c: Channel) {
        previewHandler.removeCallbacksAndMessages("preview")
        previewHandler.postAtTime({ startPreview(c) }, "preview", android.os.SystemClock.uptimeMillis() + 450)
    }

    private fun startPreview(c: Channel) {
        if (!wide || isFinishing) return
        previewed = c
        findViewById<TextView>(R.id.previewName).text = c.name
        findViewById<TextView>(R.id.previewGroup).text = c.group + (Countries.of(c).let { if (it.isEmpty()) "" else "  ·  " + Countries.name(it) })
        showPreviewEpg(c)
        updateFavButton()
        val view = findViewById<androidx.media3.ui.PlayerView>(R.id.preview)
        val hint = findViewById<TextView>(R.id.previewHint)
        if (StreamUrl.isWeb(c.url) || StreamUrl.vlcOnly(c.url)) {
            previewPlayer?.stop()
            view.visibility = View.INVISIBLE
            hint.visibility = View.VISIBLE
            hint.setText(R.string.preview_none)
            return
        }
        hint.visibility = View.VISIBLE
        hint.setText(R.string.loading)
        val p = previewPlayer ?: androidx.media3.exoplayer.ExoPlayer.Builder(this).build().also { pl ->
            previewPlayer = pl
            view.useController = false
            view.player = pl
            // Aperçu en petite qualité : rapide et léger pour la box.
            pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon().setMaxVideoSizeSd().build()
            pl.addListener(object : androidx.media3.common.Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying) { view.visibility = View.VISIBLE; hint.visibility = View.GONE }
                }
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    view.visibility = View.INVISIBLE
                    hint.visibility = View.VISIBLE
                    hint.setText(R.string.preview_none)
                }
                override fun onMediaMetadataChanged(m: androidx.media3.common.MediaMetadata) {
                    if (listOf(m.title, m.displayTitle, m.description, m.genre).any { Playlists.isAdultText(it?.toString()) }) stopPreview()
                }
            })
        }
        try {
            val (raw, headers) = StreamUrl.split(c.url)
            val agent = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
            val http = androidx.media3.datasource.DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(8_000)
                .setUserAgent(agent ?: StreamUrl.VLC_AGENT)
                .setDefaultRequestProperties(headers.filterKeys { !it.equals("User-Agent", true) })
            val item = androidx.media3.common.MediaItem.Builder().setUri(raw).apply {
                if (".m3u8" in raw.lowercase()) setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
            }.build()
            val source = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                androidx.media3.datasource.DefaultDataSource.Factory(this, http)
            ).createMediaSource(item)
            p.setMediaSource(source)
            p.prepare()
            p.playWhenReady = true
        } catch (e: Exception) {
            hint.setText(R.string.preview_none)
        }
    }

    private fun stopPreview() {
        previewHandler.removeCallbacksAndMessages("preview")
        previewPlayer?.let { it.stop(); it.release() }
        previewPlayer = null
        if (wide) {
            findViewById<View>(R.id.preview).visibility = View.INVISIBLE
            findViewById<TextView>(R.id.previewHint).apply { visibility = View.VISIBLE; setText(R.string.preview_hint) }
        }
    }

    override fun onStop() {
        stopPreview()
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        // Retour du plein écran : l'aperçu reprend sur la même chaîne.
        if (wide) previewed?.let { schedulePreview(it) }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        splash?.let { if (event.action == android.view.KeyEvent.ACTION_DOWN) it.finish(); return true }
        if (home != null) return super.dispatchKeyEvent(event)
        if (event.action == android.view.KeyEvent.ACTION_DOWN && currentFocus !is EditText) {
            when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_MENU, android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                    // ◀ depuis la liste des chaînes (rien à gauche) : choix de la catégorie.
                    // Grand écran : ◀ va simplement dans la colonne des catégories.
                    // Menu sur une catégorie (colonne de gauche) : la masquer ; sur une chaîne : son menu.
                    val rv = currentFocus?.parent as? RecyclerView
                    if (event.keyCode == android.view.KeyEvent.KEYCODE_MENU && wide && rv != null) {
                        val pos = rv.getChildAdapterPosition(currentFocus!!)
                        if (rv.id == R.id.categoryList && pos >= 0) { categoryMenu(pos); return true }
                        if (rv.id == R.id.list && pos >= 0) { visible.getOrNull(pos)?.let { channelMenu(it) }; return true }
                    }
                    if (event.keyCode == android.view.KeyEvent.KEYCODE_MENU || (!wide && currentFocus?.parent is RecyclerView)) {
                        pickCategory(); return true
                    }
                }
                android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, android.view.KeyEvent.KEYCODE_PAGE_DOWN,
                android.view.KeyEvent.KEYCODE_CHANNEL_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> { jumpCategory(1); return true }
                android.view.KeyEvent.KEYCODE_MEDIA_REWIND, android.view.KeyEvent.KEYCODE_PAGE_UP,
                android.view.KeyEvent.KEYCODE_CHANNEL_UP, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { jumpCategory(-1); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------- Code d'activation ----------

    private fun activated() = !Activation.needed(BuildConfig.CODE_SECRET) || Activation.valid(BuildConfig.CODE_SECRET, prefs.activationCode)

    private fun askActivation() {
        val input = EditText(this).apply {
            hint = getString(R.string.code_hint)
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.code_title)
            .setMessage(R.string.code_message)
            .setView(input)
            .setCancelable(false)
            .setPositiveButton(R.string.ok) { _, _ ->
                val code = input.text.toString()
                if (Activation.valid(BuildConfig.CODE_SECRET, code)) {
                    prefs.activationCode = Activation.digits(code)
                    Toast.makeText(this, R.string.code_ok, Toast.LENGTH_LONG).show()
                    recreate()
                } else {
                    Toast.makeText(this, R.string.code_bad, Toast.LENGTH_LONG).show()
                    askActivation()
                }
            }
            .setNegativeButton(R.string.code_quit) { _, _ -> finish() }
            .show()
    }

    // ---------- Guide des programmes (EPG) ----------

    private val onEpg: () -> Unit = {
        adapter.refreshEpg()
        previewed?.let { showPreviewEpg(it) }
    }

    override fun onDestroy() {
        EpgStore.listeners -= onEpg
        super.onDestroy()
    }

    /** Met le guide à jour pour la liste affichée (en arrière-plan, sans rien bloquer). */
    private fun refreshEpg(force: Boolean = false) {
        val list = channels
        val sources = EpgStore.sources(prefs, prefs.playlistUrl, list)
        lifecycleScope.launch {
            val n = runCatching { EpgStore.refresh(applicationContext, list, sources, force) }.getOrDefault(0)
            if (force) Toast.makeText(this@MainActivity, getString(R.string.guide_updated, n, list.size), Toast.LENGTH_LONG).show()
        }
    }

    private fun showPreviewEpg(c: Channel) {
        if (!wide) return
        val (now, next) = Epg.nowNext(c)
        val text = findViewById<TextView>(R.id.previewEpg)
        val bar = findViewById<android.widget.ProgressBar>(R.id.previewProgress)
        if (now == null && next == null) { text.visibility = View.GONE; bar.visibility = View.GONE; return }
        text.visibility = View.VISIBLE
        text.text = listOfNotNull(
            now?.let { "▶ ${EpgText.span(it)}  ${Epg.title(it)}" + if (it.desc.isNotBlank() && !it.adult) "\n${it.desc}" else "" },
            next?.let { getString(R.string.next_prog, EpgText.hm(it.start), Epg.title(it)) },
        ).joinToString("\n")
        bar.visibility = if (now != null) View.VISIBLE else View.GONE
        now?.let { bar.progress = Epg.progress(it) }
    }

    /** Ouvre le guide TV sur la catégorie affichée (et la chaîne [url] si donnée). */
    private fun openGuide(url: String? = null) {
        stopPreview()
        val cat = when (val pos = category.selectedItemPosition.coerceAtLeast(0)) {
            0 -> GuideActivity.ALL
            1 -> GuideActivity.FAVS
            2 -> GuideActivity.RECENTS
            else -> categories.getOrNull(pos) ?: GuideActivity.ALL
        }
        GuideActivity.open(this, cat, url ?: previewed?.url)
    }

    /** Réglages : guide TV, reprise de la dernière chaîne, ordre des chaînes. */
    private fun settings() {
        fun onOff(b: Boolean) = getString(if (b) R.string.on else R.string.off)
        val items = listOf(
            getString(R.string.set_epg_links, prefs.epgUrls.size),
            getString(R.string.set_epg_builtin, onOff(prefs.epgBuiltIn)),
            getString(R.string.set_epg_shift, (if (prefs.epgShiftHours > 0) "+" else "") + prefs.epgShiftHours),
            getString(R.string.set_epg_update),
            getString(R.string.set_autoplay, onOff(prefs.autoPlayLast)),
            getString(R.string.set_sort, getString(if (prefs.sortAz) R.string.sort_az else R.string.sort_list)),
            getString(R.string.tivimate),
            getString(R.string.tm_auto, onOff(prefs.tivimateAuto)),
        ) + (if (BuildConfig.APPLICATION_ID == "com.tvlibre.app" && BuildConfig.WITH_PRESETS) listOf("📲 " + mtoussaLabel()) else emptyList()) +
            "👁 Aperçu en descendant dans la liste : ${onOff(prefs.previewOnMove)}" +
            "⬆ Mise à jour de l'appli (version ${BuildConfig.VERSION_NAME})"
        AlertDialog.Builder(this)
            .setTitle(R.string.settings)
            .setItems(items.toTypedArray()) { _, i ->
                when (i) {
                    0 -> epgLinks()
                    1 -> { prefs.epgBuiltIn = !prefs.epgBuiltIn; refreshEpg(force = true); settings() }
                    2 -> epgShift()
                    3 -> refreshEpg(force = true)
                    4 -> { prefs.autoPlayLast = !prefs.autoPlayLast; settings() }
                    5 -> { prefs.sortAz = !prefs.sortAz; applyFilter(); settings() }
                    6 -> exportTiviMate()
                    items.lastIndex -> (application as? TvLibreApp)?.checkUpdate(manual = true)
                    items.lastIndex - 1 -> { prefs.previewOnMove = !prefs.previewOnMove; if (!prefs.previewOnMove) stopPreview(); settings() }
                    8 -> mtoussa()
                    else -> {
                        prefs.tivimateAuto = !prefs.tivimateAuto
                        if (prefs.tivimateAuto) TiviMateService.start(applicationContext)
                        else stopService(Intent(this, TiviMateService::class.java))
                        settings()
                    }
                }
            }
            .setNegativeButton(R.string.ok, null)
            .show()
    }

    /** Liens de guides XMLTV ajoutés à la main (fournisseur, site…) : ajout et retrait. */
    private fun epgLinks() {
        val links = prefs.epgUrls
        val labels = links.map { "🗑 " + StreamUrl.label(it) } + getString(R.string.epg_add)
        AlertDialog.Builder(this)
            .setTitle(R.string.epg_links_title)
            .setItems(labels.toTypedArray()) { _, i ->
                if (i < links.size) {
                    AlertDialog.Builder(this)
                        .setMessage(getString(R.string.epg_remove, links[i]))
                        .setPositiveButton(R.string.ok) { _, _ -> prefs.epgUrls = links - links[i]; refreshEpg(force = true) }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                } else {
                    val input = EditText(this).apply { hint = getString(R.string.epg_hint); setSingleLine() }
                    AlertDialog.Builder(this)
                        .setTitle(R.string.epg_add)
                        .setView(input)
                        .setPositiveButton(R.string.ok) { _, _ ->
                            val url = StreamUrl.withScheme(StreamUrl.clean(input.text.toString()))
                            if (url.startsWith("http")) { prefs.epgUrls = links + url; refreshEpg(force = true) }
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                }
            }
            .show()
    }

    private fun epgShift() {
        val values = (-12..12).toList()
        AlertDialog.Builder(this)
            .setTitle(R.string.epg_shift_title)
            .setSingleChoiceItems(values.map { (if (it > 0) "+" else "") + "$it h" }.toTypedArray(), values.indexOf(prefs.epgShiftHours)) { d, i ->
                d.dismiss()
                prefs.epgShiftHours = values[i]
                Epg.shiftMs = values[i] * 3_600_000L
                onEpg()
            }
            .show()
    }

    private fun useText(text: String) = useChannels(Playlists.noAdult(M3uParser.parse(text)))

    private fun useChannels(all: List<Channel>) {
        // Contenu adulte : interdit partout, quelle que soit l'origine de la liste.
        val list = Playlists.noAdult(all)
        // Nouvelle liste : le pays choisi pour l'ancienne ne s'applique plus (sinon 0 chaîne).
        if (countryFilter != null && list.none { Countries.of(it) == countryFilter }) countryFilter = null
        channels = list
        val sort = Playlists.find(prefs.playlistUrl)?.sortGroups ?: true
        val hiddenG = prefs.hiddenGroups
        val groups = channels.map { it.group }.distinct().filter { it !in hiddenG }
            .let {
                when {
                    // Tous mes serveurs fusionnés : Algérie, Maghreb, arabe, France, sport… puis films et séries.
                    prefs.playlistUrl == ALL_MINE -> it.sortedWith(ServerMerge.groupOrder)
                    sort -> it.sortedWith(String.CASE_INSENSITIVE_ORDER)
                    else -> it
                }
            }
        categories = listOf(getString(R.string.all_categories), getString(R.string.favorites), getString(R.string.recents)) + groups
        Current.channels = channels
        refreshEpg()
        category.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, categories)
        applyFilter()
    }

    private fun applyFilter() {
        val q = search.text.toString().trim()
        val pos = category.selectedItemPosition.coerceAtLeast(0)
        val favs = prefs.favorites
        val hidden = prefs.notShown
        val hiddenG = prefs.hiddenGroups
        val kept = channels.filterNot { it.group in hiddenG || Playlists.channelKey(it) in hidden }
        // Pays sans aucune chaîne dans cette liste : on ne filtre pas (jamais une liste vide à cause du pays).
        if (countryFilter != null && kept.none { Countries.of(it) == countryFilter }) countryFilter = null
        val country = countryFilter
        val recents = prefs.recents
        visible = kept.filter { c ->
            // Recherche : nom de la chaîne, ou émission en cours / suivante (guide).
            (q.isEmpty() || c.name.contains(q, ignoreCase = true) || (q.length >= 3 && Epg.matches(c, q))) &&
                (country == null || Countries.of(c) == country) &&
                when (pos) {
                    0 -> true
                    1 -> c.url in favs
                    2 -> c.url in recents
                    else -> c.group == categories.getOrNull(pos)
                }
        }.let { list ->
            when {
                pos == 2 -> list.sortedBy { recents.indexOf(it.url) } // la plus récente d'abord
                prefs.sortAz -> list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                else -> list
            }
        }
        status.text = getString(R.string.count, visible.size, kept.size) +
            (country?.let { "  ·  " + Countries.name(it) } ?: "")
        adapter.submit(visible, favs)
        if (wide) {
            val inCountry = kept.filter { country == null || Countries.of(it) == country }
            val counts = inCountry.groupingBy { it.group }.eachCount()
            catAdapter.submit(categories.mapIndexed { i, label ->
                label to when (i) { 0 -> inCountry.size; 1 -> inCountry.count { it.url in favs }; 2 -> inCountry.count { it.url in recents }; else -> counts[label] ?: 0 }
            }, pos)
        }
    }

    private fun play(c: Channel) {
        stopPreview()
        // Direct YouTube / Dailymotion : s'ouvre dans l'appli YouTube (ou le navigateur).
        if (StreamUrl.isWeb(c.url)) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(c.url)))
            } catch (e: Exception) {
                Toast.makeText(this, R.string.no_youtube, Toast.LENGTH_LONG).show()
            }
            return
        }
        startActivity(PlayerActivity.intent(this, visible, visible.indexOf(c)))
    }

    /**
     * Lien d'une seule chaîne : gardée automatiquement dans « Mes chaînes », classée par
     * catégorie, pays et famille (sans rien demander), jamais effacée, puis lue.
     */
    private fun saveAndPlay(url: String) {
        val known = prefs.userChannels.firstOrNull { it.url == url }
        if (known != null) { playSingle(known.name, url); return }
        val c = Playlists.autoClassify(StreamUrl.guessName(url), url, getString(R.string.my_links))
        if (Playlists.isAdult(c)) { Toast.makeText(this, R.string.adult_banned, Toast.LENGTH_LONG).show(); return }
        prefs.userChannels = listOf(c) + prefs.userChannels
        // Lien supprimé autrefois puis rajouté : il réapparaît.
        prefs.unhide(listOf(Playlists.channelKey(c)))
        if (prefs.playlistUrl == Playlists.MINE_ID && channels.none { it.url == url }) {
            val list = Playlists.sportByFamily(listOf(c) + channels)
            prefs.cachedPlaylist = M3uParser.write(list)
            useChannels(list)
        }
        val where = c.group + Countries.of(c).let { if (it.isEmpty()) "" else " · " + Countries.name(it) }
        Toast.makeText(this, getString(R.string.channel_saved, c.name, where), Toast.LENGTH_LONG).show()
        playSingle(c.name, url)
    }

    private fun playSingle(name: String, url: String) {
        if (Playlists.isAdult(Channel(name, url))) { Toast.makeText(this, R.string.adult_banned, Toast.LENGTH_LONG).show(); return }
        startActivity(
            Intent(this, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_URLS, arrayListOf(url))
                .putExtra(PlayerActivity.EXTRA_NAMES, arrayListOf(name))
                .putExtra(PlayerActivity.EXTRA_INDEX, 0)
        )
    }

    private fun toggleFavorite(c: Channel) {
        val added = prefs.toggleFavorite(c.url)
        Toast.makeText(this, if (added) R.string.fav_added else R.string.fav_removed, Toast.LENGTH_SHORT).show()
        applyFilter()
    }

    /**
     * Appui long (ou Menu, ou ▶) sur une chaîne : favori, masquer (on peut la remettre),
     * effacer (ne revient plus dans les chaînes masquées), plusieurs d'un coup, catégorie entière.
     */
    private fun channelMenu(c: Channel) {
        val fav = c.url in prefs.favorites
        val actions = listOf<Pair<String, () -> Unit>>(
            getString(if (fav) R.string.menu_unfav else R.string.menu_fav) to { toggleFavorite(c) },
            "🙈 Masquer la chaîne" to {
                prefs.hide(Playlists.channelKey(c))
                Toast.makeText(this, "🙈 « ${c.name} » masquée (Playlist → ♻ pour la remettre)", Toast.LENGTH_LONG).show()
                applyFilter()
            },
            "🗑 Effacer la chaîne" to {
                AlertDialog.Builder(this).setTitle("🗑 Effacer « ${c.name} » ?")
                    .setMessage("Elle disparaît de toutes les listes, même après les mises à jour des serveurs.")
                    .setPositiveButton("Effacer") { _, _ ->
                        prefs.deleted = prefs.deleted + Playlists.channelKey(c)
                        Toast.makeText(this, "🗑 « ${c.name} » effacée", Toast.LENGTH_SHORT).show()
                        applyFilter()
                    }
                    .setNegativeButton(R.string.cancel, null).show()
            },
            "🙈 Masquer ou 🗑 effacer plusieurs chaînes…" to { deleteMany(c) },
            "🙈 Masquer toute la catégorie « ${c.group} »" to { confirmDeleteGroup(c.group) },
            getString(R.string.guide_button) to { openGuide(c.url) },
        )
        AlertDialog.Builder(this)
            .setTitle(c.name)
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .show()
    }

    /**
     * Plusieurs chaînes d'un coup : liste à cocher (au doigt ou à la télécommande) des chaînes
     * affichées, puis « Masquer » ou « Effacer ».
     */
    private fun deleteMany(first: Channel) {
        val list = visible
        if (list.isEmpty()) return
        val checked = BooleanArray(list.size) { list[it] == first }
        fun chosen() = list.filterIndexed { i, _ -> checked[i] }.map { Playlists.channelKey(it) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Cochez les chaînes")
            .setMultiChoiceItems(list.map { it.name }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("🙈 Masquer") { _, _ ->
                val keys = chosen()
                if (keys.isEmpty()) return@setPositiveButton
                prefs.hidden = prefs.hidden + keys
                Toast.makeText(this, "🙈 ${keys.size} chaînes masquées (Playlist → ♻ pour les remettre)", Toast.LENGTH_LONG).show()
                applyFilter()
            }
            .setNegativeButton("🗑 Effacer") { _, _ ->
                val keys = chosen()
                if (keys.isEmpty()) return@setNegativeButton
                prefs.deleted = prefs.deleted + keys
                Toast.makeText(this, "🗑 ${keys.size} chaînes effacées", Toast.LENGTH_LONG).show()
                applyFilter()
            }
            .setNeutralButton(R.string.select_all, null)
            .create()
        dialog.setOnShowListener {
            // « Tout cocher » / « Tout décocher » sans fermer la liste.
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val all = !checked.all { it }
                checked.fill(all)
                val lv = dialog.listView
                for (i in checked.indices) lv.setItemChecked(i, all)
            }
        }
        dialog.show()
    }

    /**
     * Masquer toute une catégorie (après confirmation) : elle disparaît de la colonne, avec les
     * chaînes qu'un serveur y ajoutera plus tard. « ♻ Remettre » la rend.
     */
    private fun confirmDeleteGroup(group: String) {
        val n = channels.count { it.group == group }
        AlertDialog.Builder(this)
            .setTitle("🙈 Masquer la catégorie « $group » ?")
            .setMessage("$n chaînes. Playlist → ♻ pour la remettre.")
            .setPositiveButton("🙈 Masquer") { _, _ ->
                val shown = categories.getOrNull(category.selectedItemPosition)
                val at = categories.indexOf(group)
                prefs.hiddenGroups = prefs.hiddenGroups + group
                Toast.makeText(this, "🙈 « $group » masquée", Toast.LENGTH_LONG).show()
                useChannels(channels)
                val keep = if (shown == null || shown == group) 0 else categories.indexOf(shown).coerceAtLeast(0)
                showCategory(keep, focusList = false)
                // La main reste dans la colonne des catégories, sur la voisine.
                if (wide) findViewById<RecyclerView>(R.id.categoryList).let { rv ->
                    rv.post { rv.findViewHolderForAdapterPosition(at.coerceIn(0, categories.size - 1))?.itemView?.requestFocus() }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Menu d'une catégorie (appui long ou Menu dans la colonne des catégories). */
    private fun categoryMenu(i: Int) {
        val g = categories.getOrNull(i) ?: return
        if (i < 3) { showCategory(i); return }
        val actions = listOf<Pair<String, () -> Unit>>(
            "🙈 Masquer la catégorie" to { confirmDeleteGroup(g) },
            "📅 Guide TV de la catégorie" to { showCategory(i, focusList = false); openGuide() },
        )
        AlertDialog.Builder(this).setTitle(g)
            .setItems(actions.map { it.first }.toTypedArray()) { _, k -> actions[k].second() }
            .show()
    }

    /** Remettre des chaînes masquées (une par une, par catégorie, ou toutes) ; effacées à part. */
    private fun restoreDeleted() {
        val hidden = prefs.hidden.toList().sorted()
        val deleted = prefs.deleted
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (hidden.isNotEmpty()) actions += "♻ Tout remettre (${hidden.size})" to {
            prefs.hidden = emptySet()
            Toast.makeText(this, R.string.restored, Toast.LENGTH_SHORT).show()
            applyFilter()
        }
        hidden.groupBy { it.substringBefore('|') }.toSortedMap(String.CASE_INSENSITIVE_ORDER).forEach { (g, keys) ->
            actions += "📁 $g (${keys.size})" to { prefs.hidden = prefs.hidden - keys.toSet(); applyFilter() }
        }
        hidden.forEach { k -> actions += "   ${k.substringAfter('|')}  ·  ${k.substringBefore('|')}" to { prefs.hidden = prefs.hidden - k; applyFilter() } }
        prefs.hiddenGroups.sorted().forEach { g ->
            actions += "📁 Catégorie masquée : $g" to { prefs.hiddenGroups = prefs.hiddenGroups - g; useChannels(channels) }
        }
        if (deleted.isNotEmpty()) actions += "🗑 Rétablir les chaînes effacées (${deleted.size})" to {
            AlertDialog.Builder(this).setTitle("Rétablir ${deleted.size} chaînes effacées ?")
                .setPositiveButton(R.string.ok) { _, _ -> prefs.deleted = emptySet(); applyFilter() }
                .setNegativeButton(R.string.cancel, null).show()
        }
        if (actions.isEmpty()) { Toast.makeText(this, "Aucune chaîne masquée", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle("♻ Remettre des chaînes")
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .show()
    }

    /**
     * « Mes playlists » rangées comme dans les applis IPTV : par pays et par catégorie
     * (Sport, Infos, Films…), avec des noms simples, sans les noms des serveurs.
     */
    private fun choosePlaylist() {
        val dead = prefs.deadPlaylists
        val mine = prefs.userPlaylists.filter { it !in dead }
        val broken = prefs.userPlaylists.count { it in dead }
        val made = MadePlaylists(filesDir).names()
        if (mine.isEmpty() && made.isEmpty() && broken == 0) { choosePlaylistAll(); return }
        val groups = PlaylistNames.grouped(mine)
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        made.forEach { name -> actions += "📝 $name" to { showMade(name) } }
        groups.forEach { (family, items) ->
            actions += "$family (${items.size})" to {
                if (items.size == 1) load(items[0].second) else chooseInFamily(family, items)
            }
        }
        if (mine.size > 1) actions.add(0, "🧩 Tous mes serveurs fusionnés par catégorie (${mine.size})" to { load(ALL_MINE) })
        if (broken > 0) actions += "⚠ Serveurs en panne cachés ($broken)" to { brokenServers() }
        actions += getString(R.string.phone_send) to { phoneSend() }
        actions += getString(R.string.forget_playlist) to { deleteServers() }
        actions += getString(R.string.ed_create) to { openEditor() }
        if (made.isNotEmpty()) actions += getString(R.string.ed_edit_playlist) to { pickMadeToEdit(made) }
        actions += getString(R.string.tivimate) to { exportTiviMate() }
        actions += getString(R.string.settings) to { settings() }
        actions += getString(R.string.other_playlists) to { choosePlaylistAll() }
        AlertDialog.Builder(this)
            .setTitle(R.string.my_playlists)
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .show()
    }

    private fun chooseInFamily(family: String, items: List<Pair<String, String>>) {
        AlertDialog.Builder(this)
            .setTitle(family)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> load(items[i].second) }
            .show()
    }

    private fun pickMadeToEdit(made: List<String>) {
        AlertDialog.Builder(this)
            .setTitle(R.string.ed_edit_playlist)
            .setItems(made.map { "📝 $it" }.toTypedArray()) { _, i -> openEditor(made[i]) }
            .show()
    }

    /**
     * Effacer des serveurs / playlists (seulement ceux que je coche). « Trouver les serveurs morts »
     * essaie chaque serveur et coche ceux qui ne donnent plus aucune chaîne. Un serveur effacé
     * ne revient pas par la synchro ; seul un nouvel ajout à la main le remet.
     */
    private fun deleteServers(dead: Set<String> = emptySet()) {
        val mine = prefs.userPlaylists.sortedByDescending { it in dead }
        val made = MadePlaylists(filesDir).names()
        val keys = mine + made.map { MadePlaylists.KEY + it }
        if (keys.isEmpty()) { Toast.makeText(this, "Aucun serveur ni playlist ajouté.", Toast.LENGTH_LONG).show(); return }
        val labels = mine.map { u -> (if (u in dead) "❌ " else "") + PlaylistNames.info(u).let { "${it.family.substringBefore(' ')} ${it.label}" } } +
            made.map { "📝 $it" }
        val checked = BooleanArray(keys.size) { keys[it] in dead }
        val b = AlertDialog.Builder(this)
            .setTitle(if (dead.isEmpty()) getString(R.string.forget_playlist) else "❌ ${dead.size} serveurs morts cochés")
            .setMultiChoiceItems(labels.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("🗑 Effacer") { _, _ ->
                val chosen = keys.filterIndexed { i, _ -> checked[i] }
                if (chosen.isEmpty()) return@setPositiveButton
                AlertDialog.Builder(this)
                    .setTitle("🗑 Effacer ${chosen.size} serveur(s) / playlist(s) ?")
                    .setMessage(chosen.joinToString("\n") { labels[keys.indexOf(it)] }.take(1500))
                    .setPositiveButton("Effacer") { _, _ -> removeServers(chosen) }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(R.string.cancel, null)
        if (mine.isNotEmpty()) b.setNeutralButton("🔍 Trouver les serveurs morts") { _, _ -> findDeadServers() }
        b.show()
    }

    private fun removeServers(keys: List<String>) {
        val urls = keys.filterNot { it.startsWith(MadePlaylists.KEY) }.toSet()
        val names = keys.filter { it.startsWith(MadePlaylists.KEY) }.map { it.removePrefix(MadePlaylists.KEY) }
        prefs.userPlaylists = prefs.userPlaylists.filter { it !in urls }
        prefs.removedPlaylists = prefs.removedPlaylists + urls
        val m = MadePlaylists(filesDir)
        names.forEach { m.delete(it) }
        prefs.removedMade = prefs.removedMade + names
        Toast.makeText(this, "🗑 ${keys.size} effacé(s)", Toast.LENGTH_LONG).show()
        // Liste affichée effacée (ou toutes mes playlists ensemble) : on recharge.
        val cur = prefs.playlistUrl
        if (cur in urls || keys.contains(cur) || cur == ALL_MINE) load(if (cur == ALL_MINE && prefs.userPlaylists.isNotEmpty()) ALL_MINE else Playlists.MINE_ID)
    }

    /** Essaie chaque serveur (quelques-uns à la fois) ; ceux sans aucune chaîne sont proposés à l'effacement. */
    private fun findDeadServers() {
        val mine = prefs.userPlaylists.filter { it.startsWith("http") }
        if (mine.isEmpty()) return
        val title = "Vérification de ${mine.size} serveurs"
        DownloadNotice.progress(this, title, 0)
        Toast.makeText(this, "🔍 $title… (quelques minutes)", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val atOnce = if (Runtime.getRuntime().maxMemory() < 400_000_000L) 2 else 6
            val dead = mutableSetOf<String>()
            var done = 0
            for (chunk in mine.chunked(atOnce)) {
                val res = chunk.map { u ->
                    u to async(Dispatchers.IO) {
                        val r = Loader.collect(u, emptyList(), emptyList(), getString(R.string.not_playlist))
                        r.channels.isEmpty() && !r.singleStream
                    }
                }
                for ((u, job) in res) { if (job.await()) dead += u; done++ }
                DownloadNotice.progress(this@MainActivity, title, done * 100 / mine.size)
                if (isFinishing) return@launch
            }
            DownloadNotice.done(this@MainActivity, title, if (dead.isEmpty()) "Tous les serveurs répondent" else "${dead.size} serveurs morts", ok = dead.isEmpty())
            if (dead.isEmpty()) Toast.makeText(this@MainActivity, "✅ Tous les serveurs donnent des chaînes.", Toast.LENGTH_LONG).show()
            else deleteServers(dead)
        }
    }

    /**
     * Vérifie en arrière-plan chaque serveur ajouté (seulement le début de la réponse, quelques Ko).
     * Mort deux fois de suite : caché des menus et de « Toutes mes playlists ». Il revient seul
     * dès qu'il répond. Rien n'est jamais effacé.
     */
    private fun autoCheckServers(force: Boolean = false) {
        if (isFinishing) return
        val now = System.currentTimeMillis()
        if (!force && now - prefs.deadCheckedAt < 12 * 3_600_000L) return
        val mine = prefs.userPlaylists.filter { it.startsWith("http") }
        if (mine.isEmpty()) return
        val app = applicationContext
        lifecycleScope.launch(Dispatchers.IO) {
            if (!ServerCheck.online()) {
                if (force) withContext(Dispatchers.Main) { Toast.makeText(this@MainActivity, "Pas d'Internet : vérification impossible.", Toast.LENGTH_LONG).show() }
                return@launch
            }
            Prefs(app).deadCheckedAt = now
            val limit = Semaphore(4)
            val res = mine.map { u -> async { limit.withPermit { u to runCatching { ServerCheck.check(u) }.getOrDefault(ServerCheck.State.UNKNOWN) } } }
                .awaitAll().toMap()
            val p = Prefs(app)
            val before = p.deadPlaylists
            ServerCheck.update(p, mine, res)
            val hiddenNow = p.deadPlaylists - before
            withContext(Dispatchers.Main) {
                if (isFinishing) return@withContext
                if (hiddenNow.isNotEmpty()) Toast.makeText(this@MainActivity, "⚠ ${hiddenNow.size} serveur(s) en panne caché(s) (Mes playlists → ⚠)", Toast.LENGTH_LONG).show()
                else if (force) Toast.makeText(this@MainActivity, "✅ Vérification faite : ${p.deadPlaylists.size} serveur(s) en panne.", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Serveurs en panne cachés : réessayer, voir, ou effacer. */
    private fun brokenServers() {
        val dead = prefs.deadPlaylists.filter { it in prefs.userPlaylists }
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions += "🔁 Revérifier maintenant" to {
            Toast.makeText(this, "🔍 Vérification des serveurs…", Toast.LENGTH_SHORT).show()
            prefs.suspectPlaylists = prefs.suspectPlaylists + dead // une seule réponse suffit pour les remettre
            autoCheckServers(force = true)
        }
        actions += "🗑 Effacer des serveurs en panne" to { deleteServers(dead.toSet()) }
        dead.forEach { u -> actions += "❌ " + PlaylistNames.info(u).label to { load(u) } }
        AlertDialog.Builder(this).setTitle("⚠ Serveurs en panne cachés (${dead.size})")
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .show()
    }

    private fun choosePlaylistAll() {
        val labels = Playlists.presets.map { it.label } +
            getString(R.string.custom_url) + getString(R.string.by_country) + getString(R.string.xtream) + getString(R.string.open_file) + getString(R.string.dedication) +
            getString(R.string.restore_deleted, prefs.hidden.size + prefs.deleted.size) + getString(if (prefs.syncTopic.isEmpty()) R.string.sync_title else R.string.sync_on) + getString(R.string.ed_create) + getString(R.string.tivimate) + getString(R.string.phone_send) + getString(R.string.settings)
        AlertDialog.Builder(this)
            .setTitle(R.string.playlist)
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    which < Playlists.presets.size -> load(Playlists.presets[which].id)
                    which == Playlists.presets.size -> askCustomUrl()
                    which == Playlists.presets.size + 1 -> chooseCountry()
                    which == Playlists.presets.size + 2 -> askXtream()
                    which == Playlists.presets.size + 3 -> openFile.launch(arrayOf("*/*"))
                    which == Playlists.presets.size + 4 -> askDedication()
                    which == Playlists.presets.size + 5 -> restoreDeleted()
                    which == Playlists.presets.size + 6 -> syncMenu()
                    which == Playlists.presets.size + 7 -> openEditor()
                    which == Playlists.presets.size + 8 -> exportTiviMate()
                    which == Playlists.presets.size + 9 -> phoneSend()
                    else -> settings()
                }
            }
            .show()
    }

    // ---- Envoi vers TiviMate ----

    /**
     * Réunit toutes les chaînes (Mes chaînes avec Mes liens, Mes playlists et serveurs Xtream,
     * playlists créées 📝) en une playlist M3U avec les guides TV, et la sert sur l'appareil
     * pour TiviMate. Rien n'est effacé ; seules les chaînes adultes ne sont jamais envoyées.
     */
    private fun exportTiviMate() {
        // Rien à attendre : TiviMate reçoit tout de suite ce qui est déjà sur la box (mes liens,
        // playlists 📝, dernière copie) ; le service télécharge le reste en arrière-plan.
        prefs.tivimateAuto = true
        TiviMateService.start(applicationContext)
        DownloadNotice.progress(this, "Envoi vers TiviMate")
        lifecycleScope.launch {
            val (n, guides) = withContext(Dispatchers.IO) {
                TiviMate.serve { TiviMateList.text(applicationContext) }
                TiviMateList.build(applicationContext).let { (all, epg) -> all.size to epg.size }
            }
            DownloadNotice.done(this@MainActivity, "Envoi vers TiviMate", "$n chaînes prêtes pour TiviMate")
            val lan = TiviMate.lanUrl()
            val msg = getString(R.string.tm_done, n, TiviMate.localUrl()) +
                (if (TiviMateList.age(applicationContext) > TiviMateList.MAX_AGE) getString(R.string.tm_more) else "") +
                (if (lan != null) getString(R.string.tm_other_device, lan) else "") +
                (if (guides > 0) getString(R.string.tm_epg) else "")
            AlertDialog.Builder(this@MainActivity)
                .setTitle(R.string.tivimate)
                .setMessage(msg)
                .setPositiveButton(R.string.tm_open) { _, _ ->
                    val i = packageManager.getLaunchIntentForPackage("ar.tvplayer.tv")
                        ?: packageManager.getLeanbackLaunchIntentForPackage("ar.tvplayer.tv")
                    if (i != null) startActivity(i)
                    else Toast.makeText(this@MainActivity, R.string.tm_missing, Toast.LENGTH_LONG).show()
                }
                .setNegativeButton(R.string.ok, null)
                .show()
        }
    }

    // ---- Synchro téléphone <-> télé ----

    private fun localBundle() = Sync.Bundle(
        // Vidéos reçues sur cet appareil (fichiers) : elles ne se lisent pas ailleurs.
        channels = prefs.userChannels.filterNot { it.url.startsWith("file:") },
        playlists = prefs.userPlaylists.filter { it.startsWith("http") },
        favorites = prefs.favorites,
        made = MadePlaylists(filesDir).let { m -> m.names().associateWith { m.read(it) } },
    )

    /** Ajoute ce que l'autre appareil a ; n'efface rien. Renvoie le nombre de nouveautés. */
    private fun applyBundle(b: Sync.Bundle): Int {
        val mine = prefs.userChannels
        val added = Playlists.noAdult(b.channels).filter { c -> mine.none { it.url == c.url } }
        val removed = prefs.removedPlaylists
        val newLists = b.playlists.filter { it !in prefs.userPlaylists && it !in removed }
        val newFav = b.favorites - prefs.favorites
        if (added.isNotEmpty()) prefs.userChannels = mine + added
        if (newLists.isNotEmpty()) prefs.userPlaylists = prefs.userPlaylists + newLists
        if (newFav.isNotEmpty()) prefs.favorites = prefs.favorites + newFav
        // Mes playlists 📝 de l'autre appareil : ajoutées (chaînes manquantes seulement).
        var madeAdded = 0
        val m = MadePlaylists(filesDir)
        b.made.forEach { (name, list) ->
            if (Playlists.isAdultText(name) || name in prefs.removedMade) return@forEach
            val old = m.read(name)
            val have = old.map { it.url }.toHashSet()
            val extra = Playlists.noAdult(list).filter { it.url !in have }
            if (extra.isNotEmpty()) { runCatching { m.save(name, old + extra) }; madeAdded += extra.size }
        }
        // Chaînes reçues supprimées autrefois sur cet appareil : elles réapparaissent.
        if (added.isNotEmpty()) prefs.unhide(added.map { Playlists.channelKey(it) })
        return added.size + newLists.size + newFav.size + madeAdded
    }

    private var syncing = false
    private var syncLoop: kotlinx.coroutines.Job? = null
    private var syncSoon: kotlinx.coroutines.Job? = null

    /**
     * Synchro auto : lit le canal commun, ajoute ici ce qui manque, puis y dépose tout ce qu'on a
     * si l'autre appareil ne l'a pas encore (ou toutes les 6 h, car ntfy.sh garde 12 h).
     */
    private fun autoSync(manual: Boolean = false) {
        val topic = prefs.syncTopic
        if (topic.isEmpty() || syncing) return
        syncing = true
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val remote = Sync.read(topic)
                    val local = withContext(Dispatchers.Main) { applyBundle(remote) to localBundle() }
                    val stale = System.currentTimeMillis() - prefs.syncSent > 6 * 3600_000L
                    if (manual || stale || !Sync.covers(remote, local.second)) {
                        Sync.publish(topic, local.second)
                        prefs.syncSent = System.currentTimeMillis()
                    }
                    local.first
                }
            }
            syncing = false
            res.onSuccess { n ->
                if (n > 0) {
                    Toast.makeText(this@MainActivity, getString(R.string.sync_auto_got, n), Toast.LENGTH_LONG).show()
                    if (prefs.playlistUrl == Playlists.MINE_ID) load(Playlists.MINE_ID)
                } else if (manual) Toast.makeText(this@MainActivity, R.string.sync_auto_ok, Toast.LENGTH_SHORT).show()
            }.onFailure {
                if (manual) Toast.makeText(this@MainActivity, getString(R.string.sync_net_error, it.message ?: ""), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun startSyncLoop() {
        prefs.onSyncedChange {
            // Un ajout ici : on l'envoie à l'autre appareil 3 s plus tard.
            syncSoon?.cancel()
            syncSoon = lifecycleScope.launch { kotlinx.coroutines.delay(3_000); autoSync() }
        }
        syncLoop?.cancel()
        syncLoop = lifecycleScope.launch {
            while (true) {
                autoSync()
                kotlinx.coroutines.delay(5 * 60_000L)
            }
        }
    }

    private fun syncMenu() {
        val paired = prefs.syncTopic.isNotEmpty()
        val items = if (paired) listOf(R.string.sync_now, R.string.sync_show_code, R.string.sync_type_code, R.string.sync_stop)
        else listOf(R.string.sync_show_code, R.string.sync_type_code)
        AlertDialog.Builder(this)
            .setTitle(if (paired) R.string.sync_on else R.string.sync_title)
            .setItems(items.map { getString(it) }.toTypedArray()) { _, i ->
                when (items[i]) {
                    R.string.sync_now -> autoSync(manual = true)
                    R.string.sync_show_code -> syncSend()
                    R.string.sync_type_code -> syncReceive()
                    else -> { prefs.syncTopic = ""; Toast.makeText(this, R.string.sync_stopped, Toast.LENGTH_SHORT).show() }
                }
            }
            .show()
    }

    /** Affiche un code à 6 chiffres (valable 30 min) ; une fois tapé ailleurs, tout se synchronise seul. */
    private fun syncSend() {
        val topic = prefs.syncTopic.ifEmpty { Sync.newTopic() }
        val code = Sync.newPairCode()
        val local = localBundle()
        status.text = getString(R.string.loading)
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    Sync.publishPair(code, topic)
                    Sync.publish(topic, local)
                }
            }
            status.text = ""
            res.onSuccess {
                if (prefs.syncTopic != topic) prefs.syncTopic = topic
                prefs.syncSent = System.currentTimeMillis()
                startSyncLoop()
                val dialog = AlertDialog.Builder(this@MainActivity)
                    .setTitle(R.string.sync_title)
                    .setMessage(getString(R.string.sync_code_auto, code.chunked(3).joinToString(" "), local.channels.size, local.playlists.size))
                    .setPositiveButton(R.string.ok, null)
                    .show()
                // Pendant que le code est affiché, on regarde souvent si l'autre appareil a envoyé ses chaînes.
                lifecycleScope.launch {
                    repeat(40) {
                        kotlinx.coroutines.delay(15_000)
                        if (!dialog.isShowing) return@launch
                        autoSync()
                    }
                }
            }.onFailure { Toast.makeText(this@MainActivity, getString(R.string.sync_net_error, it.message ?: ""), Toast.LENGTH_LONG).show() }
        }
    }

    /** Tape le code de l'autre appareil : jumelage, ajoute ce qui manque, n'efface rien. */
    private fun syncReceive() {
        val input = EditText(this).apply {
            hint = getString(R.string.sync_hint)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.sync_type_code)
            .setView(input)
            .setPositiveButton(R.string.ok) { _, _ ->
                val code = input.text.toString().filter { it.isDigit() }
                status.text = getString(R.string.loading)
                lifecycleScope.launch {
                    val got = withContext(Dispatchers.IO) { runCatching { Sync.readPair(code) } }
                    status.text = ""
                    val topic = got.getOrNull()
                    if (topic == null) {
                        val why = got.exceptionOrNull()?.let { getString(R.string.sync_net_error, it.message ?: "") } ?: getString(R.string.sync_bad, code)
                        Toast.makeText(this@MainActivity, why, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    prefs.syncTopic = topic
                    Toast.makeText(this@MainActivity, R.string.sync_paired, Toast.LENGTH_LONG).show()
                    startSyncLoop() // lit tout de suite l'autre appareil et lui envoie nos chaînes
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Dédicace : un prénom affiché en bas à droite, SABEG passe en bas à gauche. Gardée après les mises à jour. */
    private fun askDedication() {
        val input = EditText(this).apply {
            hint = getString(R.string.dedication_hint)
            setText(prefs.dedication)
            setSingleLine()
        }
        val inputAr = EditText(this).apply {
            hint = getString(R.string.dedication_ar_hint)
            setText(prefs.dedicationAr)
            setSingleLine()
            textDirection = android.view.View.TEXT_DIRECTION_RTL
        }
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
            addView(inputAr)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.dedication)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                prefs.dedication = input.text.toString()
                prefs.dedicationAr = inputAr.text.toString()
                showSignatures(this, prefs.dedication, prefs.dedicationAr)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /**
     * Version cadeau (temporaire) : sur une NOUVELLE installation seulement, la dédicace est
     * enregistrée sur l'appareil. Elle y reste après les mises à jour suivantes (sans prénom).
     * Une mise à jour d'une installation existante n'ajoute rien.
     */
    private fun seedGiftDedication() {
        if (Playlists.GIFT_NAME.isEmpty() || prefs.giftSeeded) return
        prefs.giftSeeded = true
        val info = packageManager.getPackageInfo(packageName, 0)
        if (info.firstInstallTime != info.lastUpdateTime) return // mise à jour : on ne touche à rien
        if (prefs.dedication.isEmpty()) prefs.dedication = Playlists.GIFT_NAME
        if (prefs.dedicationAr.isEmpty()) prefs.dedicationAr = Playlists.GIFT_NAME_AR
    }

    override fun onResume() {
        super.onResume()
        AppInstaller.resume(this)
        if (home != null && shelvesShown != VodShelves.encode(prefs.vodShelves)) { hideHome(); showHome() }
        seedGiftDedication()
        showSignatures(this, prefs.dedication, prefs.dedicationAr)
        // Synchro auto téléphone <-> télé (si jumelé) : maintenant puis toutes les 5 min.
        startSyncLoop()
        // Récents et émissions en cours ont pu changer pendant la lecture.
        if (channels.isNotEmpty()) applyFilter()
    }

    override fun onPause() {
        super.onPause()
        syncLoop?.cancel()
    }

    /** Listes iptv-org par pays ou par langue : un clic, rien à taper à la télécommande. */
    private fun chooseCountry() {
        val list = StreamUrl.SHORT_CODES.entries.toList()
        AlertDialog.Builder(this)
            .setTitle(R.string.by_country)
            // Langues incompréhensibles retirées pour toujours : plus de réglage « toutes les langues ».
            .setItems(list.map { "${it.value}   (${it.key})" }.toTypedArray()) { _, i ->
                countryFilter = null
                load(StreamUrl.shortCode(list[i].key)!!)
            }
            .show()
    }

    /**
     * Serveur au format « Xtream Codes » (comme dans Kodi / PVR IPTV Simple) : adresse,
     * identifiant et mot de passe de l'utilisateur -> sa liste de chaînes en direct.
     */
    private fun askXtream() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        fun field(hint: Int, password: Boolean = false) = EditText(this).apply {
            setHint(hint)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                if (password) android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val server = field(R.string.xtream_server)
        val user = field(R.string.xtream_user)
        val pass = field(R.string.xtream_pass, true)
        // Code d'une appli Smarters Pro : tout le message collé d'un coup remplit les 3 cases.
        val paste = EditText(this).apply {
            setHint(R.string.xtream_paste)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 4
        }
        fun fill(text: String) {
            val c = Xtream.parse(text) ?: return
            server.setText(c.server); user.setText(c.user); pass.setText(c.pass)
            Toast.makeText(this, getString(R.string.xtream_found, c.server), Toast.LENGTH_SHORT).show()
        }
        paste.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { fill(s.toString()) }
        })
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(paste); addView(server); addView(user); addView(pass)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.xtream)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                // Tout le code collé dans une seule case marche aussi.
                val code = Xtream.parse(paste.text.toString())
                    ?: Xtream.parse(server.text.toString()).takeIf { user.text.isBlank() || pass.text.isBlank() }
                val url = if (code != null) Xtream.m3uUrl(code)
                else StreamUrl.xtream(server.text.toString(), user.text.toString(), pass.text.toString())
                if (url == null) Toast.makeText(this, R.string.bad_link, Toast.LENGTH_LONG).show() else load(url)
            }
            .setNeutralButton(R.string.xtream_paste_btn, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            // « Coller » : prend le presse-papiers sans fermer la fenêtre.
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val clip = (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip
                val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
                if (text.isNotBlank()) paste.setText(text)
            }
        }
        dialog.show()
    }

    private fun askCustomUrl() {
        val input = EditText(this).apply {
            hint = "ch, be, dz…  ou  https://…/playlist.m3u"
            // Clavier d'adresse : pas de majuscule automatique (« Https:// » n'était pas reconnu).
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(prefs.playlistUrl.takeIf { it.startsWith("http") })
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.custom_url)
            .setView(input)
            .setPositiveButton(R.string.ok) { _, _ -> addTyped(input.text.toString().trim()) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Lien tapé ou reçu du téléphone : playlist, serveur, code Xtream, ou chaîne seule. */
    private fun addTyped(typed: String) {
        // Code court (« ch », « dz », « fra »…) : liste du pays ou de la langue.
        // Code Smarters / Xtream collé ici (message avec URL + identifiant + mot de passe,
        // ou lien player_api.php) : la liste du serveur.
        val code = if ("player_api.php" in typed || typed.lines().size > 1 || ' ' in typed) Xtream.parse(typed) else null
        val url = StreamUrl.shortCode(typed) ?: code?.let { Xtream.m3uUrl(it) } ?: StreamUrl.withScheme(StreamUrl.clean(typed))
        when {
            // rtmp://, rtsp://, udp://, .avi… : une chaîne lue par le moteur VLC.
            StreamUrl.vlcOnly(url) && "://" in url -> saveAndPlay(url)
            !url.startsWith("http") -> Toast.makeText(this, R.string.bad_link, Toast.LENGTH_LONG).show()
            // Lien direct .ts / .mp4… : c'est une chaîne, pas une playlist.
            StreamUrl.isDirectVideo(url) -> saveAndPlay(url)
            else -> load(url)
        }
    }

    // ---- Envoi depuis le téléphone (QR code) ----

    private fun phoneSend() {
        PhoneSendDialog.show(this, getString(R.string.phone_send), export = { TiviMateList.text(applicationContext) }) { item ->
            when (item) {
                is PhoneSend.Item.Link -> receiveLinks(item.text)
                is PhoneSend.Item.Xtream -> {
                    val url = StreamUrl.xtream(item.server, item.user, item.pass)
                    if (url == null) "❌ Compte Xtream incomplet" else { load(url); "🔑 Compte Xtream reçu : ${Playlists.host(url)}" }
                }
                is PhoneSend.Item.Upload -> receiveFile(item.file, item.name)
            }
        }
    }

    /** Un ou plusieurs liens (ou le message d'un fournisseur Xtream) envoyés du téléphone. */
    private fun receiveLinks(text: String): String {
        val code = if (text.lines().size > 1 || ' ' in text.trim() || "player_api.php" in text) Xtream.parse(text) else null
        if (code != null) { load(Xtream.m3uUrl(code)); return "🔑 Compte Xtream reçu : ${code.server}" }
        val links = Regex("""[a-zA-Z][a-zA-Z0-9+.-]*://[^\s`'"<>]+""").findAll(text).map { it.value.trimEnd('.', ',', ';') }.distinct().toList()
        if (links.size <= 1) { addTyped(links.firstOrNull() ?: text.trim()); return "🔗 Lien reçu" }
        // Plusieurs liens : tous gardés dans Mes playlists (chaînes seules dans Mes liens), le dernier est ouvert.
        var lists = 0; var singles = 0; var last: String? = null
        for (raw in links) {
            val url = StreamUrl.withScheme(StreamUrl.clean(raw))
            if (Playlists.isAdultUrl(url)) continue
            if (StreamUrl.vlcOnly(url) || StreamUrl.isDirectVideo(url)) {
                val c = Playlists.autoClassify(StreamUrl.guessName(url), url, getString(R.string.my_links))
                if (Playlists.isAdult(c) || prefs.userChannels.any { it.url == url }) continue
                prefs.userChannels = prefs.userChannels + c
                singles++
            } else if (url.startsWith("http")) {
                prefs.rememberPlaylist(url); lists++; last = url
            }
        }
        last?.let { load(it) }
        return "🔗 $lists serveurs / playlists et $singles chaînes reçus"
    }

    /** Fichier envoyé du téléphone : vidéo (.ts, .mp4…) gardée sur la box, ou liste M3U gardée dans 📝. */
    private fun receiveFile(f: java.io.File, name: String): String {
        if (PhoneSend.isVideo(f)) {
            val dest = java.io.File(java.io.File(filesDir, "videos").apply { mkdirs() }, f.name)
            if (!f.renameTo(dest)) { f.copyTo(dest, overwrite = true); f.delete() }
            val c = Channel(MadePlaylists.title(name), Uri.fromFile(dest).toString(), group = "Mes vidéos")
            prefs.userChannels = listOf(c) + prefs.userChannels.filter { it.url != c.url }
            return "🎬 ${c.name} : dans Mes chaînes > Mes vidéos (${PhoneSend.human(dest.length())})"
        }
        // Liste trop grosse pour la mémoire de la box : refusée proprement (pas de plantage).
        if (f.length() > Runtime.getRuntime().maxMemory() / 4) { f.delete(); return "❌ $name : trop gros pour la mémoire de la box" }
        val text = runCatching { Archive.text(f.readBytes()) }.getOrNull()
        f.delete()
        if (text == null) return "❌ $name : fichier illisible"
        val chans = Playlists.noAdult(M3uParser.parse(text).ifEmpty { if (JsonPlaylist.looksLikeJson(text)) JsonPlaylist.parse(text) else emptyList() })
        if (chans.isEmpty()) {
            // Pas une liste M3U : peut-être des liens de serveurs les uns sous les autres.
            return if ("://" in text) receiveLinks(text.take(200_000)) else "❌ $name : aucune chaîne dans ce fichier"
        }
        val title = MadePlaylists.title(name).take(40).ifBlank { "Ma liste" }
        val made = MadePlaylists(filesDir)
        made.save(title, (made.read(title) + chans).distinctBy { it.url })
        prefs.removedMade = prefs.removedMade - title
        prefs.unhide(chans.map { Playlists.channelKey(it) })
        prefs.epgUrls = prefs.epgUrls + M3uParser.epgUrls(text).filterNot { it in prefs.epgUrls }
        showMade(title)
        return "📄 $title : ${chans.size} chaînes (Mes playlists 📝)"
    }
}

/** SABEG en bas à gauche ; avec une dédicace, le prénom s'affiche à droite. */
fun showSignatures(a: android.app.Activity, dedication: String, dedicationAr: String = "") {
    a.findViewById<android.widget.TextView>(R.id.dedicationAr)?.let {
        it.text = dedicationAr
        it.visibility = if (dedicationAr.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
    }
    val sig = a.findViewById<android.widget.TextView>(R.id.signature) ?: return
    val ded = a.findViewById<android.widget.TextView>(R.id.dedication) ?: return
    val lp = sig.layoutParams
    // SABEG toujours en bas à gauche, bien visible (demande de l'auteur) ; le prénom à droite.
    val gravityEnd = android.view.Gravity.START
    when (lp) {
        is android.widget.FrameLayout.LayoutParams ->
            lp.gravity = (lp.gravity and android.view.Gravity.VERTICAL_GRAVITY_MASK) or gravityEnd
    }
    sig.layoutParams = lp
    ded.text = dedication
    ded.visibility = if (dedication.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
}

/** Télé ou box TV : mode télé, Android TV (leanback) ou pas d'écran tactile. */
fun isTv(ctx: android.content.Context): Boolean {
    val ui = ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK
    val pm = ctx.packageManager
    return ui == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
        pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK) ||
        !pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN)
}
