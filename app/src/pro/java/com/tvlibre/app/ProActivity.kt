package com.tvlibre.app

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * M'toussa TV : écran principal façon box IPTV. La chaîne passe en plein écran ; OK ouvre la
 * liste (groupes à gauche, chaînes avec l'émission en cours), Retour ouvre le menu
 * (TV, Guide, Films et séries, Enregistrements, Multi-écran, Recherche, Playlists, Réglages).
 */
class ProActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPEN = "open"
        const val EXTRA_URL = "url"
        const val EXTRA_NAME = "name"
        const val FAVS = "\u0001favoris"
        const val RECENTS = "\u0001recents"
        const val ALL = "\u0001toutes"
        const val SEARCH = "\u0001recherche"
        /** Dossier spécial : toutes les chaînes beIN et Alkass des listes, toutes langues. */
        const val BEIN_ALKASS = "⚽ beIN & Alkass"
        private val BEIN_ALKASS_RX = Regex("""\bbein\b|alkass|al\s*kass|الكأس|الكاس|بي\s*إن""", RegexOption.IGNORE_CASE)
        /** Dossiers des favoris (sous « Favoris ») : « \u0001fav:fr », « \u0001fav:sport »… */
        const val FAV_DIR = "\u0001fav:"
        /** Un groupe par serveur ajouté par l'utilisateur : « \u0001srv:<id> » (toutes ses chaînes en direct). */
        const val SERVER = "\u0001srv:"
        private const val RELEASE = "https://github.com/ProAndNoob/tv-libre/releases/download/" + BuildConfig.RELEASE_TAG
        const val UPDATE_VERSION_URL = "$RELEASE/version.txt"
        const val UPDATE_APK_URL = "$RELEASE/" + BuildConfig.APK_NAME
        const val CATALOGUE_URL = "https://raw.githubusercontent.com/ProAndNoob/tv-libre/main/playlists/catalogue.txt"
        /** Sans Internet vers GitHub : quelques listes de base. */
        private const val CATALOGUE_FALLBACK = "Algérie|https://iptv-org.github.io/iptv/countries/dz.m3u\n" +
            "France|https://iptv-org.github.io/iptv/countries/fr.m3u\n" +
            "Chaînes en arabe|https://iptv-org.github.io/iptv/languages/ara.m3u\n" +
            "Sport|https://iptv-org.github.io/iptv/categories/sports.m3u"
        /** Listes ajoutées toutes seules chez tout le monde (fichier du dépôt : d'autres arrivent sans mise à jour). */
        /** var : les tests la remplacent (pas d'Internet). */
        /** Vérification des chaînes mortes en arrière-plan (les tests la coupent : adresses fictives). */
        @JvmStatic var deadCheck = true
        @JvmStatic var autoUrl = "https://raw.githubusercontent.com/ProAndNoob/tv-libre/main/playlists/automatique.txt"
        private const val IPTV_ORG = "https://iptv-org.github.io/iptv/"
        /** Sans Internet vers GitHub : les mêmes listes (arabe, français, anglais, kabyle, sport). */
        val AUTO_FALLBACK = listOf(
            "Algérie" to "countries/dz", "Chaînes en arabe" to "languages/ara", "Chaînes en français" to "languages/fra",
            "Chaînes en anglais" to "languages/eng", "Chaînes en kabyle" to "languages/kab",
            "Chaînes en tamazight" to "languages/tzm", "Sport" to "categories/sports",
        ).map { (n, p) -> n to "$IPTV_ORG$p.m3u" }

        fun parseLists(text: String): List<Pair<String, String>> = text.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && '|' in it }
            .map { it.substringBefore('|').trim() to it.substringAfter('|').trim() }
    }

    private lateinit var store: ProStore
    private lateinit var prefs: Prefs
    private lateinit var engine: ProEngine
    private val handler = Handler(Looper.getMainLooper())

    // Chaînes : toutes (rangées et numérotées) et celles du groupe affiché.
    internal var all: List<Channel> = emptyList()
    private var numbers: Map<String, Int> = emptyMap()
    internal var groups: List<String> = emptyList()
    private var group: String = ALL
    internal var playing: Channel? = null
    private var previous: Channel? = null
    private var unlocked = false
    private var loading = false

    // Vues
    private lateinit var root: FrameLayout
    private lateinit var playerView: PlayerView
    internal lateinit var listPanel: LinearLayout
    private lateinit var groupList: ListView
    private lateinit var channelList: ListView
    private lateinit var groupTitle: TextView
    private lateinit var clock: TextView
    private lateinit var detailTitle: TextView
    private lateinit var detailTime: TextView
    private lateinit var detailDesc: TextView
    internal lateinit var menuPanel: LinearLayout
    internal lateinit var settingsPanel: ProSettings
    private lateinit var menuList: ListView
    private lateinit var infoBar: LinearLayout
    private lateinit var infoNum: TextView
    private lateinit var infoLogo: ImageView
    private lateinit var infoName: TextView
    private lateinit var infoNow: TextView
    private lateinit var infoNext: TextView
    private lateinit var infoBarProgress: ProgressBar
    private lateinit var message: TextView
    private lateinit var numberBox: TextView
    private lateinit var splash: View
    private val groupAdapter by lazy { ProUi.SimpleAdapter(this) }
    private val menuAdapter by lazy { ProUi.SimpleAdapter(this) }
    private val channelAdapter by lazy {
        ProUi.ChannelAdapter(this, { numbers[it.url] ?: 0 }, { store.showNumbers }) { c ->
            (if (c.url in favs) "★ " else "") + (if (isLockedGroup(c.group)) "🔒 " else "") + (if (Catchup.has(c)) "⏪ " else "")
        }
    }

    private val onEpg: () -> Unit = { channelAdapter.notifyDataSetChanged(); updateDetails(); updateInfo(); eventsChanged() }

    // ---------- Démarrage ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = ProStore(this)
        prefs = Prefs(this)
        Quality.mode = prefs.quality
        buildUi()
        engine = ProEngine(this, onGiveUp = ::openAdvanced, onAdult = ::cutAdult, onPlaying = {
            if (message.text.startsWith("⏳")) message.visibility = View.GONE
            if (!store.lastPlayOk) store.lastPlayOk = true
            // Elle marche à l'écran : jamais masquée comme « morte ».
            engine.channel?.url?.let { u -> if (DeadChannels.isDead(u)) { DeadChannels.works(u); deadChanged = true } else DeadChannels.works(u) }
        })
        playerView.player = engine.player

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })
        EpgStore.listeners += onEpg

        // Chaînes gardées sur l'appareil : affichées tout de suite, même sans Internet.
        group = store.lastGroup.ifEmpty { ALL }
        DeadChannels.load(filesDir)
        loadSaved()
        lifecycleScope.launch { EpgStore.loadSaved(applicationContext) }
        Recorder.armAll(this)
        EventAlarms.arm(this)
        // Guide TV : « Enregistrer cette émission » dans le menu d'un programme.
        GuideHooks.extra = { act, c, p ->
            val now = System.currentTimeMillis()
            if (p == null || p.stop <= now || p.adult || Playlists.isAdult(c)) emptyList()
            else listOf("⏺ Enregistrer cette émission" to {
                Recorder.schedule(act, Recorder.Job("r" + System.nanoTime().toString(36), c.name, c.url, Epg.title(p), p.start.coerceAtLeast(now), p.stop + 2 * 60_000L))
                Toast.makeText(act, "⏰ Enregistrement : ${EpgText.day(p.start)} ${EpgText.hm(p.start)} – ${EpgText.hm(p.stop)}", Toast.LENGTH_LONG).show()
            })
        }

        // Fin assurée même si l'animation n'est pas dessinée (écran éteint…).
        handler.postDelayed({ (splash as Intro).skip() }, (splash as Intro).duration + 500)
        handler.postDelayed(autoRefresh, 30 * 60_000L)
        handler.post(tick)
        handler.postDelayed(seatCheck, 20_000)
        checkForUpdate()
    }

    private var introFinished = false

    private fun introDone() {
        if (introFinished || isFinishing) return
        introFinished = true
        splash.animate().alpha(0f).setDuration(400).withEndAction { splash.visibility = View.GONE }.start()
        val tc = store.timeCode()
        when {
            store.activated -> { start(); checkTimeCode() }
            tc != null -> askActivation(ended(tc))
            else -> askActivation()
        }
    }

    /** Après l'ouverture (et l'activation) : dernière chaîne, ou la liste. */
    private fun start() {
        // Mondiva : seulement les listes fournies ; téléphone et box gérés ensemble.
        if (BuildConfig.LOCKED) { store.purgeForeign(); handler.removeCallbacks(syncLoop); handler.postDelayed(syncLoop, 5_000) }
        // Tout ce que j'ai dans TV Libre (serveurs, Xtream, playlists, mes liens) arrive tout seul.
        // Toutes les chaînes gratuites pour tout le monde (pas seulement la liste intégrée).
        store.addFreeLists(AUTO_FALLBACK)
        importAll(silent = true)
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { Loader.download(autoUrl) }.getOrNull() } ?: return@launch
            if (!isFinishing && store.addFreeLists(parseLists(text)) > 0) refreshPlaylists(force = false)
        }
        loadCinema()
        if (store.eventAlerts) askNotifications()
        eventsChanged()
        val last = prefs.lastChannel?.let { l -> all.firstOrNull { it.url == l.url } }
        when {
            intent.getStringExtra(EXTRA_OPEN) == "recordings" -> recordings()
            intent.getStringExtra(EXTRA_OPEN) == "play" -> openFromAlert(intent)
            // Dernière chaîne restée noire la fois d'avant : la liste, pas un nouvel écran noir.
            store.startOnLast && last != null && store.lastPlayOk -> play(last)
            else -> showList()
        }
    }

    /** Mondiva IPTV Pro : codes à durée limitée (16 chiffres) en plus des codes sans limite (12). */
    private val timeCodes get() = BuildConfig.RELEASE_TAG == "mondiva" && TimeCodes.key.length == 64

    private var activationDialog: AlertDialog? = null

    /** L'appli ne marche qu'avec un code donné par son auteur (12 chiffres, ou 16 pour un code à durée). */
    private fun askActivation(reason: String? = null) {
        if (isFinishing || activationDialog?.isShowing == true) return
        val why = reason ?: store.timeCode()?.takeIf { store.expired() }?.let { ended(it) }
        val max = if (timeCodes) 16 else 12
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = if (timeCodes) "1234-5678-9012-3456" else "1234-5678-9012"
            setSingleLine()
            textSize = 24f
            gravity = Gravity.CENTER
            addTextChangedListener(object : android.text.TextWatcher {
                private var busy = false
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: android.text.Editable?) {
                    if (busy || e == null) return
                    val f = SabegCodes.format(e.toString(), max)
                    if (f != e.toString()) { busy = true; e.replace(0, e.length, f); busy = false }
                }
            })
        }
        val d = AlertDialog.Builder(this)
            .setTitle("🔑 Code d'activation")
            .setMessage((why?.let { it + "\n\n" } ?: "") + "Tapez le code reçu pour activer ${getString(R.string.app_name)}.")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("Activer", null)
            .setNegativeButton("Quitter") { _, _ -> finishAffinity() }
            .create()
        activationDialog = d
        d.setOnShowListener {
            d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val code = input.text.toString()
                lifecycleScope.launch {
                    if (timeCodes && TimeCodes.isTimeCode(SabegCodes.digits(code))) {
                        val res = withContext(Dispatchers.IO) { activateTimeCode(SabegCodes.digits(code)) }
                        if (res.first != null) { input.error = res.first; return@launch }
                        d.dismiss()
                        Toast.makeText(this@ProActivity, "✅ Activée jusqu'au ${res.second}", Toast.LENGTH_LONG).show()
                        start()
                        return@launch
                    }
                    val h = withContext(Dispatchers.Default) { SabegCodes.check(code) }
                        // Version d'essai (debug, jamais publiée) : code fictif pour l'essai automatique sur Android.
                        ?: if (BuildConfig.DEBUG && SabegCodes.digits(code) == "000000000000") SabegCodes.HASHES.first() else null
                    if (h != null) {
                        // 5 appareils au plus par code, du même réseau Internet (la box du foyer).
                        val fake = BuildConfig.DEBUG && SabegCodes.digits(code) == "000000000000"
                        val refus = if (fake) null else withContext(Dispatchers.IO) { joinSeat(h) }
                        if (refus != null) { input.error = refus; return@launch }
                        withContext(Dispatchers.IO) { store.codeHash = h }
                        d.dismiss()
                        Toast.makeText(this@ProActivity, "✅ Activée", Toast.LENGTH_LONG).show()
                        start()
                    } else input.error = "Code faux"
                }
            }
        }
        d.show()
    }

    /**
     * Code à durée : vérifié avec l'heure d'Internet (pas celle de l'appareil, qu'on peut changer).
     * Renvoie (raison du refus, null) ou (null, date de fin lisible).
     */
    private fun activateTimeCode(digits: String): Pair<String?, String> {
        val c = TimeCodes.decode(digits) ?: return "Code faux" to ""
        val net = TimeCodes.netTime() ?: return "Pas d'Internet : réessayez." to ""
        store.clock.setNetTime(net)
        val now = store.clock.now()
        if (now < c.start - 3_600_000L) return "Ce code marche à partir du ${TimeCodes.dateText(c.start)}." to ""
        if (now >= c.end) return "Ce code est terminé depuis le ${TimeCodes.dateText(c.end)}." to ""
        val h = TimeCodes.PREFIX + digits
        joinSeat(h)?.let { return it to "" }
        store.codeHash = h
        return null to TimeCodes.dateText(c.end)
    }

    private fun ended(c: TimeCodes.Code) =
        if (store.clock.now() < c.start) "⏳ Votre code ${c.kind.label} marche à partir du ${TimeCodes.dateText(c.start)}."
        else "⏳ Votre abonnement ${c.kind.label} est terminé (${TimeCodes.dateText(c.end)})."

    /** Code à durée fini (ou date reculée) : lecture arrêtée, nouveau code demandé. */
    private fun timeCodeEnded(): Boolean {
        val c = store.timeCode() ?: return false
        if (!store.expired()) return false
        engine.stop()
        askActivation(ended(c))
        return true
    }

    /** À l'ouverture : heure d'Internet pour les codes à durée, et rappel 3 jours avant la fin. */
    private fun checkTimeCode() {
        if (store.timeCode() == null) return
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { TimeCodes.netTime()?.let { store.clock.setNetTime(it) } }
            if (isFinishing || timeCodeEnded()) return@launch
            val c = store.timeCode() ?: return@launch
            if (c.end - store.clock.now() < 3 * 24 * 3_600_000L)
                Toast.makeText(this@ProActivity, "⏳ Abonnement jusqu'au ${TimeCodes.dateText(c.end)}", Toast.LENGTH_LONG).show()
        }
    }

    /** Prend une des 5 places du code. Renvoie la raison du refus, ou null si c'est bon. */
    /** Box / télé ou téléphone : comptés à part pour Mondiva IPTV Pro (2 + 1). */
    private val seatKind by lazy { if (isTv(this)) Seats.TV else Seats.PHONE }

    private fun joinSeat(h: String): String? {
        val me = store.deviceId
        val ip = Seats.publicIp()
        val seats = runCatching { Seats.read(h) }.getOrElse { return "Pas d'Internet : réessayez." }
        val net = if (ip.isEmpty()) "" else Seats.netId(h, ip)
        return when (Seats.canJoin(seats, me, net, seatKind)) {
            Seats.Verdict.Full -> "Code déjà utilisé sur ${Seats.limits.text()}."
            Seats.Verdict.OtherNetwork -> "Ce code est lié à une autre box Internet. Activez depuis le même Wi-Fi que les autres appareils (allumez-en un, puis réessayez)."
            Seats.Verdict.Ok -> runCatching { Seats.declare(h, me, net, seatKind); store.seatDeclared = System.currentTimeMillis(); null }
                .getOrElse { "Pas d'Internet : réessayez." }
        }
    }

    /** Appareil activé : se redéclare toutes les 4 h ; au-delà de 5 appareils, les derniers perdent l'activation. */
    private val seatCheck = object : Runnable {
        override fun run() {
            handler.postDelayed(this, 30 * 60_000L)
            if (timeCodeEnded()) return
            val h = store.codeHash
            if (!store.activated || (BuildConfig.DEBUG && h == SabegCodes.HASHES.first())) return
            if (System.currentTimeMillis() - store.seatDeclared < Seats.EVERY_MS) return
            lifecycleScope.launch {
                val lost = withContext(Dispatchers.IO) {
                    runCatching {
                        val me = store.deviceId
                        val seats = Seats.read(h)
                        if (!Seats.keeps(seats, me, System.currentTimeMillis() / 1000, seatKind)) return@runCatching true
                        val ip = Seats.publicIp()
                        val mine = seats.firstOrNull { it.device == me }?.net.orEmpty()
                        Seats.declare(h, me, if (ip.isEmpty()) mine else Seats.netId(h, ip), seatKind)
                        store.seatDeclared = System.currentTimeMillis()
                        false
                    }.getOrDefault(false) // Sans Internet : on ne retire rien.
                }
                if (lost && !isFinishing) {
                    store.codeHash = ""
                    engine.stop()
                    AlertDialog.Builder(this@ProActivity)
                        .setTitle("🔑 Activation retirée")
                        .setMessage("Ce code est déjà utilisé sur ${Seats.limits.text()}.")
                        .setCancelable(false)
                        .setPositiveButton("OK") { _, _ -> askActivation() }
                        .show()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getStringExtra(EXTRA_OPEN) == "recordings") recordings()
        else if (intent.getStringExtra(EXTRA_OPEN) == "play" && introFinished && store.activated) openFromAlert(intent)
    }

    // ---------- Matchs et grands événements beIN ----------

    /** Android 13+ : autorisation des notifications (demandée une fois). */
    private fun askNotifications() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        if (store.notifAsked) return
        store.notifAsked = true
        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 5)
    }

    private var eventsShown = false
    private var eventsJob: kotlinx.coroutines.Job? = null

    /** Notification touchée : la chaîne du match. */
    private fun openFromAlert(i: Intent) {
        val url = i.getStringExtra(EXTRA_URL) ?: return
        i.removeExtra(EXTRA_OPEN)
        play(all.firstOrNull { it.url == url } ?: Channel(i.getStringExtra(EXTRA_NAME).orEmpty(), url))
    }

    /** Guide mis à jour : notifications programmées, et la fenêtre des matchs une fois à l'ouverture. */
    private val eventsRun = Runnable { computeEvents() }

    /** Le guide prévient souvent pendant son chargement : un seul calcul, 15 s après le dernier signal. */
    private fun eventsChanged() {
        handler.removeCallbacks(eventsRun)
        handler.postDelayed(eventsRun, 15_000)
    }

    private fun computeEvents() {
        val list = all
        if (list.isEmpty() || Epg.data.isEmpty() || !introFinished || !store.activated) return
        // Un calcul à la fois (des dizaines de milliers de chaînes) : on relance après.
        // Ni pendant le chargement des listes (mémoire déjà très prise sur les petites box), ni deux calculs à la fois.
        if (loading || eventsJob?.isActive == true) { eventsChanged(); return }
        eventsJob = lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val events = withContext(Dispatchers.Default) {
                runCatching { BigEvents.find(list, { Epg.shifted(Epg.progs(it)) }, now, 72) }.getOrDefault(emptyList())
            }
            withContext(Dispatchers.IO) { EventAlarms.plan(applicationContext, events) }
            if (!eventsShown && store.eventAlerts) {
                val soon = events.filter { it.prog.start < now + 24 * 3_600_000L }
                if (soon.isNotEmpty()) { eventsShown = true; showEvents(soon) }
            }
        }
    }

    private fun eventLine(e: BigEvents.Event, now: Long): String {
        val icon = if (e.athletics) "🏃" else "⚽"
        val time = if (e.live(now)) "🔴 EN DIRECT" else "${EpgText.day(e.prog.start)} ${EpgText.hm(e.prog.start)}"
        return "$icon  $time   ${e.title}   ·  ${e.channel.name}"
    }

    /** Liste des matchs et grands événements beIN en direct et à venir (24 h). */
    private fun showEvents(events: List<BigEvents.Event>) {
        if (isFinishing) return
        val now = System.currentTimeMillis()
        val shown = events.take(40)
        AlertDialog.Builder(this)
            .setTitle("⚽ Matchs et grands événements beIN")
            .setItems(shown.map { eventLine(it, now) }.toTypedArray()) { _, i ->
                val e = shown[i]
                if (e.live(System.currentTimeMillis())) play(e.channel)
                else {
                    val on = prefs.reminders.any { it.url == e.channel.url && it.start == e.prog.start }
                    dialog(e.title, listOf(
                        "▶ Regarder ${e.channel.name}" to { play(e.channel) },
                        (if (on) "🔕 Retirer le rappel" else "🔔 Me le rappeler au début") to { toggleReminder(e.channel, e.prog) },
                    ))
                }
            }
            .setNegativeButton("Fermer", null)
            .show()
    }

    /** Menu « Matchs beIN » : calcul tout de suite, même si la fenêtre a déjà été montrée. */
    private fun eventsNow() {
        val list = all
        lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val events = withContext(Dispatchers.Default) {
                runCatching { BigEvents.find(list, { Epg.shifted(Epg.progs(it)) }, now, 24) }.getOrDefault(emptyList())
            }
            if (events.isEmpty()) Toast.makeText(this@ProActivity, "Aucun match beIN trouvé dans le guide pour les prochaines 24 h", Toast.LENGTH_LONG).show()
            else showEvents(events)
        }
    }

    override fun onDestroy() {
        EpgStore.listeners -= onEpg
        handler.removeCallbacksAndMessages(null)
        engine.release()
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        engine.pause()
    }

    override fun onStart() {
        super.onStart()
        engine.resume()
    }

    private var resumedOnce = false
    /** Retour d'un autre écran (guide, films…) : la chaîne reprend. Pas après le lecteur avancé (sinon boucle). */
    private var resumeOnReturn = false
    private var fromAdvanced = false
    override fun onResume() {
        super.onResume()
        // Retour du lecteur avancé, du guide ou des films : on reprend la chaîne.
        if (resumedOnce && engine.channel == null && resumeOnReturn) playing?.let { if (!isLockedFor(it) && !isAdultNow(it)) engine.play(withBackups(it)) }
        // Retour du lecteur avancé : plus rien ne joue ici, la liste plutôt qu'un écran noir.
        else if (fromAdvanced && engine.channel == null && introFinished && store.activated) showList()
        resumeOnReturn = false
        fromAdvanced = false
        resumedOnce = true
        AppInstaller.resume(this)
    }

    /** Toutes les 30 min : playlists à mettre à jour (selon le réglage de chacune). */
    private val autoRefresh = object : Runnable {
        override fun run() { importAll(silent = true); loadCinema(); handler.postDelayed(this, 30 * 60_000L) }
    }

    /** Horloge, avancement des émissions, contrôle adulte (toutes les 20 s). */
    private val tick = object : Runnable {
        override fun run() {
            val t = System.currentTimeMillis()
            clock.text = EpgText.hm(t)
            if (::timeHead.isInitialized) timeHead.text = java.text.SimpleDateFormat("EEE d MMM, HH:mm", java.util.Locale.FRENCH).format(java.util.Date(t))
            checkAdultNow()
            if (listPanel.visibility == View.VISIBLE) channelAdapter.notifyDataSetChanged()
            handler.postDelayed(this, 20_000)
        }
    }

    // ---------- Écran ----------

    private fun dp(v: Int) = ProUi.dp(this, v)

    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        playerView = PlayerView(this).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            setOnClickListener { if (listPanel.visibility == View.VISIBLE) hideList() else showList() }
            setOnLongClickListener { playing?.let { channelMenu(it) }; true }
        }
        root.addView(playerView, ProUi.full())

        // Message au centre (chargement, erreur).
        message = ProUi.text(this, 18f, lines = 4).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = ProUi.rounded(0xCC000000.toInt(), dp(10).toFloat())
            visibility = View.GONE
        }
        root.addView(message, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        // Numéro tapé (télécommande).
        numberBox = ProUi.text(this, 34f, ProUi.GOLD, bold = true).apply {
            setPadding(dp(18), dp(8), dp(18), dp(8))
            background = ProUi.rounded(0xCC000000.toInt(), dp(10).toFloat())
            visibility = View.GONE
        }
        root.addView(numberBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(dp(40), dp(30), dp(40), 0) })

        buildInfoBar()
        buildListPanel()
        buildMenu()
        settingsPanel = ProSettings(this) {
            if (listPanel.visibility == View.VISIBLE) { if (channelAdapter.rows.isEmpty()) groupList.requestFocus() else channelList.requestFocus() }
            else if (engine.channel == null) showList() else playerView.requestFocus()
        }
        settingsPanel.sections = settingsSections()
        root.addView(settingsPanel.view, ProUi.full())

        // Signature SABEG, bien visible en bas à gauche, loin du bord (télés qui rognent l'image).
        root.addView(ProUi.text(this, 20f, Color.WHITE, bold = true).apply {
            text = getString(R.string.signature)
            // Mondiva IPTV Pro : pas de nom affiché.
            if (text.isBlank()) visibility = View.GONE
            alpha = 0.85f
            setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), Color.BLACK)
            isFocusable = false
            isClickable = false
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(dp(48), 0, 0, dp(30))
        })

        // Ouverture animée (une touche pour passer) : SABEG IPTV = téléviseurs et drapeau algérien (18 s),
        // Mondiva IPTV Pro = drapeaux du monde, stade et but, musique d'ambiance Ramadan (20 s).
        splash = (if (BuildConfig.RELEASE_TAG == "mondiva") MondivaIntroView(this, getString(R.string.app_name)) { introDone() }
            else IntroView(this, getString(R.string.app_name)) { introDone() }).apply {
            isClickable = true
            setOnClickListener { (it as Intro).skip() }
        }
        root.addView(splash, ProUi.full())
        setContentView(root)
        if (isTv(this)) root.setPadding(dp(24), dp(14), dp(40), dp(14))
    }

    private fun buildInfoBar() {
        infoBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xF00A0E14.toInt(), 0xC00A0E14.toInt()))
            visibility = View.GONE
        }
        infoNum = ProUi.text(this, 26f, ProUi.GOLD, bold = true).apply { setPadding(0, 0, dp(14), 0) }
        infoLogo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, 0, 0) }
        infoName = ProUi.text(this, 20f, bold = true)
        infoNow = ProUi.text(this, 16f, ProUi.TEXT)
        infoBarProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = android.content.res.ColorStateList.valueOf(ProUi.ACCENT)
        }
        infoNext = ProUi.text(this, 14f, ProUi.MUTED)
        col.addView(infoName); col.addView(infoNow)
        col.addView(infoBarProgress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply { setMargins(0, dp(4), 0, dp(4)) })
        col.addView(infoNext)
        infoBar.addView(infoNum)
        infoBar.addView(infoLogo, LinearLayout.LayoutParams(dp(96), dp(60)))
        infoBar.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        infoBar.setOnClickListener { showList() }
        root.addView(infoBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    /** Lecteur dans la fenêtre d'aperçu ([small]) ou en plein écran. */
    private fun placePlayer(small: Boolean) {
        val lp = playerView.layoutParams as FrameLayout.LayoutParams
        var w = ViewGroup.LayoutParams.MATCH_PARENT; var h = ViewGroup.LayoutParams.MATCH_PARENT; var x = 0; var y = 0
        if (small && previewHole.width > 0) {
            val a = IntArray(2); val r = IntArray(2)
            previewHole.getLocationInWindow(a); root.getLocationInWindow(r)
            w = previewHole.width; h = previewHole.height
            x = a[0] - r[0] - root.paddingLeft; y = a[1] - r[1] - root.paddingTop
        }
        if (lp.width == w && lp.height == h && lp.leftMargin == x && lp.topMargin == y) return
        lp.width = w; lp.height = h; lp.gravity = Gravity.TOP or Gravity.START
        lp.setMargins(x, y, 0, 0)
        playerView.layoutParams = lp
    }

    /** Fenêtre de l'aperçu en direct (le lecteur s'y place quand la liste est ouverte). */
    private lateinit var previewHole: View
    private lateinit var detailChannel: TextView
    private lateinit var detailBar: ProgressBar
    private lateinit var timeHead: TextView

    /**
     * Écran « TV » façon box IPTV, sur toute la télé :
     *  - en haut : nom de l'appli et heure | aperçu en direct de la chaîne | émission en cours ;
     *  - en bas : groupes | chaînes avec le numéro, le logo et l'émission en cours.
     * Le lecteur se range dans la fenêtre d'aperçu tant que la liste est ouverte.
     */
    private fun buildListPanel() {
        listPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            isClickable = true
        }
        val navy = ProUi.PANEL
        // ----- Bande du haut -----
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(navy)
            setPadding(dp(16), dp(14), dp(12), dp(10))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val menuBtn = ProUi.text(this, 22f, ProUi.ACCENT, bold = true).apply {
            text = "☰"
            setPadding(dp(4), dp(2), dp(12), dp(2))
            isFocusable = true
            background = ProUi.selector(this@ProActivity)
            setOnClickListener { showMenu() }
        }
        head.addView(menuBtn)
        head.addView(ProUi.text(this, 20f, bold = true).apply { text = getString(R.string.app_name) })
        brand.addView(head)
        clock = ProUi.text(this, 30f, ProUi.TEXT, bold = true).apply { setPadding(0, dp(10), 0, 0) }
        brand.addView(clock)
        brand.addView(ProUi.text(this, 13f, ProUi.MUTED).apply {
            text = "▲▼ chaînes · ◀ groupes · OK plein écran · Menu options"
            maxLines = 3
            setPadding(0, dp(8), 0, 0)
        })
        previewHole = View(this).apply { // transparent : on voit le lecteur placé derrière
            isClickable = true
            setOnClickListener { if (playing != null && engine.channel != null) { prefs.addRecent(playing!!.url); hideList(); showInfo(5000) } }
        }
        val detail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(navy)
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }
        detailChannel = ProUi.text(this, 13f, ProUi.MUTED)
        detailTitle = ProUi.text(this, 20f, bold = true, lines = 2)
        detailTime = ProUi.text(this, 13f, ProUi.ACCENT, lines = 2)
        detailBar = DownloadNotice.levelBar(this, dp(4))
        detailDesc = ProUi.text(this, 13f, ProUi.MUTED, lines = 4)
        detail.addView(detailChannel); detail.addView(detailTitle); detail.addView(detailTime)
        detail.addView(detailBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply { setMargins(0, dp(6), 0, dp(6)) })
        detail.addView(detailDesc)
        top.addView(brand, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.27f))
        top.addView(previewHole, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.40f))
        top.addView(detail, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.33f))
        listPanel.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.40f))

        // ----- Bas : groupes | chaînes -----
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(navy) }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(ProUi.PANEL_DARK) }
        groupList = ProUi.list(this).apply {
            adapter = groupAdapter
            // Place sous le dernier groupe : la signature SABEG ne le cache plus.
            setPadding(paddingLeft, paddingTop, paddingRight, dp(64))
        }
        left.addView(groupList, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Ligne de titre : groupe et nombre à gauche, date et heure à droite (comme un guide).
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ProUi.PANEL2)
            // Heure loin du bord droit : les télés rognent le bord de l'image.
            setPadding(dp(12), dp(6), dp(56), dp(6))
        }
        groupTitle = ProUi.text(this, 15f, ProUi.TEXT, bold = true)
        timeHead = ProUi.text(this, 14f, ProUi.MUTED)
        titleRow.addView(groupTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(timeHead)
        right.addView(titleRow)
        channelList = ProUi.list(this).apply { adapter = channelAdapter; isFastScrollEnabled = !isTv(this@ProActivity) }
        right.addView(channelList, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        bottom.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.27f))
        bottom.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.73f))
        listPanel.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.60f))
        root.addView(listPanel, ProUi.full())
        // Le lecteur suit la fenêtre d'aperçu (taille de l'écran, marges de la télé).
        previewHole.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (listPanel.visibility == View.VISIBLE) placePlayer(true) }

        groupList.setOnItemSelectedListener(object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                handler.removeCallbacks(pendingGroup)
                pendingGroup = Runnable { selectGroup(groups.getOrNull(pos) ?: return@Runnable, focusChannels = false) }
                handler.postDelayed(pendingGroup, 250)
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        })
        groupList.setOnItemClickListener { _, _, pos, _ ->
            groups.getOrNull(pos)?.let { g ->
                if (g in ProCinema.KEYS && channelsOf(g).isEmpty()) { selectGroup(g, focusChannels = false); showMessage("${label(g)} : les liens arrivent bientôt.", 3000) }
                else selectGroup(g, focusChannels = true)
            }
        }
        groupList.setOnItemLongClickListener { _, _, pos, _ -> groups.getOrNull(pos)?.let { groupMenu(it) }; true }
        channelList.setOnItemSelectedListener(object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                updateDetails()
                schedulePreview(pos)
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        })
        channelList.setOnItemClickListener { _, _, pos, _ ->
            val c = channelAdapter.rows.getOrNull(pos) ?: return@setOnItemClickListener
            channelList.setSelection(pos)
            if (c.url.startsWith(ProCinemaUser.ADD)) { addCinemaLink(c.url.removePrefix(ProCinemaUser.ADD)); return@setOnItemClickListener }
            handler.removeCallbacks(pendingPreview)
            previewing = false
            if (c.url == playing?.url && engine.channel != null) {
                // Chaîne déjà en aperçu : OK la met en plein écran (récents, bandeau, chaîne d'avant).
                prefs.addRecent(c.url)
                beforeList?.takeIf { it.url != c.url }?.let { previous = it }
                hideList(); showInfo(5000)
            } else play(c)
        }
        channelList.setOnItemLongClickListener { _, _, pos, _ ->
            val c = channelAdapter.rows.getOrNull(pos)
            when {
                c == null || c.url.startsWith(ProCinemaUser.ADD) -> {}
                // Mon lien dans une rubrique du bas : le supprimer (SABEG IPTV).
                group in ProCinema.KEYS && cinemaUser.values.any { l -> l.any { it.url == c.url } } ->
                    AlertDialog.Builder(this).setTitle(c.name)
                        .setPositiveButton("▶ Regarder") { _, _ -> play(c) }
                        .setNeutralButton("🗑 Supprimer ce lien") { _, _ -> ProCinemaUser.remove(store.dir, c.url); applyCinema(null) }
                        .setNegativeButton(R.string.cancel, null).show()
                // Favoris : appuyer longtemps prend la chaîne pour la déplacer (doigt ou ▲▼, puis lâcher / OK).
                isFavGroup(group) -> moveFavorite(c)
                else -> channelMenu(c)
            }
            true
        }
        channelList.setOnTouchListener { _, e -> onMoveTouch(e) }
    }

    private var pendingGroup = Runnable {}

    /**
     * Aperçu en descendant (comme sur les box IPTV) : la chaîne sur laquelle on s'arrête une
     * demi-seconde passe derrière la liste, sans appuyer sur OK. OK la met ensuite en plein écran.
     * Pas pour les films et séries (ils démarreraient du début à chaque passage).
     */
    private var pendingPreview = Runnable {}
    /** Aperçu seulement après un vrai déplacement (▲▼) dans la liste, pas à son ouverture. */
    private var previewArmed = false
    /** La chaîne en cours est un aperçu (liste ouverte). */
    private var previewing = false
    /** Chaîne regardée avant d'ouvrir la liste (pour « chaîne précédente »). */
    private var beforeList: Channel? = null

    private fun schedulePreview(pos: Int) {
        handler.removeCallbacks(pendingPreview)
        if (!prefs.previewOnMove || !store.activated || !previewArmed) return
        pendingPreview = Runnable {
            if (listPanel.visibility != View.VISIBLE || !channelList.hasFocus() || !hasWindowFocus() || isFinishing) return@Runnable
            if (channelList.selectedItemPosition != pos) return@Runnable
            val c = channelAdapter.rows.getOrNull(pos) ?: return@Runnable
            if (c.url == playing?.url && engine.channel != null) return@Runnable
            val first = StreamUrl.split(StreamUrl.alternatives(c.url).firstOrNull() ?: c.url).first
            if (group in ProCinema.KEYS || ProGroups.kind(c) != ProGroups.Kind.LIVE || StreamUrl.isVod(c.url) || StreamUrl.vlcOnly(first) ||
                StorageAccess.isDeviceFile(this, c.url) || isLockedFor(c) || StreamUrl.isWeb(c.url) || Playlists.isAdult(c)) return@Runnable
            play(c, keepList = true)
        }
        handler.postDelayed(pendingPreview, 550)
    }

    private fun buildMenu() {
        menuPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ProSettings.DARK)
            setPadding(0, dp(16), 0, dp(16))
            visibility = View.GONE
            isClickable = true
        }
        menuPanel.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), dp(14))
            addView(ImageView(this@ProActivity).apply { setImageResource(R.drawable.sabeg_splash) }, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(ProUi.text(this@ProActivity, 20f, bold = true).apply { text = getString(R.string.app_name); setPadding(dp(12), 0, 0, 0) })
        })
        menuList = ProUi.list(this).apply { adapter = menuAdapter }
        menuPanel.addView(menuList, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        menuAdapter.rows = menuItems.map { ProUi.SimpleAdapter.Row("", it.second, iconRes = it.first) }
        menuList.setOnItemClickListener { _, _, pos, _ -> hideMenu(); menuActions.getOrNull(pos)?.invoke() }
        root.addView(menuPanel, FrameLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))
    }

    private val menuItems = listOf(
        R.drawable.ic_s_tv to "TV", R.drawable.ic_s_guide to "Guide TV", R.drawable.ic_s_film to "Films et séries",
        R.drawable.ic_s_record to "Enregistrements", R.drawable.ic_s_multi to "Multi-écran", R.drawable.ic_s_search to "Recherche",
        R.drawable.ic_s_playlist to "Playlists", R.drawable.ic_s_settings to "Réglages", R.drawable.ic_s_power to "Quitter",
    )
    internal val menuActions: List<() -> Unit> = listOf(
        { showList() }, { openGuide() }, { vod() }, { recordings() }, { multiView() },
        { search() }, { playlistsMenu() }, { settings() }, { finishAffinity() },
    )

    // ---------- Panneaux ----------

    private fun showList() {
        if (message.text.startsWith("⏳")) message.visibility = View.GONE
        menuPanel.visibility = View.GONE
        infoBar.visibility = View.GONE
        previewArmed = false
        if (listPanel.visibility != View.VISIBLE) { beforeList = playing; Anim.fadeIn(listPanel, 180) }
        placePlayer(true)
        channelAdapter.playingUrl = playing?.url
        channelAdapter.notifyDataSetChanged()
        val i = channelAdapter.rows.indexOfFirst { it.url == playing?.url }
        if (i >= 0) channelList.setSelection(i)
        if (channelAdapter.rows.isEmpty()) groupList.requestFocus() else channelList.requestFocus()
        updateDetails()
        if (all.isEmpty()) showMessage(if (loading) "Chargement des chaînes…" else "Aucune chaîne.\nMenu ☰ > Playlists > ➕ pour ajouter un lien.")
    }

    private fun hideList() {
        if (moving != null) cancelMove()
        handler.removeCallbacks(pendingPreview)
        if (previewing) playing?.let { prefs.addRecent(it.url) }
        previewing = false
        listPanel.visibility = View.GONE
        placePlayer(false)
        playerView.requestFocus()
    }

    /** Menu (TV, Guide, Films…) : glisse à gauche par-dessus l'écran TV, qui reste derrière. */
    private fun showMenu() {
        infoBar.visibility = View.GONE
        Anim.slideIn(menuPanel)
        menuList.requestFocus()
        menuList.setSelection(0)
    }

    private fun hideMenu() {
        menuPanel.visibility = View.GONE
        if (listPanel.visibility == View.VISIBLE) groupList.requestFocus()
    }

    internal fun back() {
        if (settingsPanel.back()) return
        when {
            menuPanel.visibility == View.VISIBLE -> { hideMenu(); if (engine.channel == null) showList() }
            listPanel.visibility == View.VISIBLE && groupList.hasFocus() -> showMenu()
            listPanel.visibility == View.VISIBLE -> if (engine.channel != null) hideList() else showMenu()
            infoBar.visibility == View.VISIBLE -> infoBar.visibility = View.GONE
            else -> showMenu()
        }
    }

    private fun showMessage(text: String, ms: Long = 0) {
        message.text = text
        message.visibility = View.VISIBLE
        handler.removeCallbacks(hideMessage)
        if (ms > 0) handler.postDelayed(hideMessage, ms)
    }
    private val hideMessage = Runnable { message.visibility = View.GONE }

    // ---------- Télécommande ----------

    private var typed = ""
    private val goTyped = Runnable {
        val n = typed.toIntOrNull(); typed = ""; numberBox.visibility = View.GONE
        val c = n?.let { k -> all.firstOrNull { numbers[it.url] == k } }
        if (c != null) play(c) else if (n != null) Toast.makeText(this, "Pas de chaîne $n", Toast.LENGTH_SHORT).show()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Son : + / − / muet de la télécommande, barre 🔊 à l'écran.
        if (Volume.isVolumeKey(event.keyCode)) {
            val kept = if (event.action == KeyEvent.ACTION_DOWN) Volume.onKey(this, event.keyCode, engine.player) else Volume.consumes(this)
            if (kept) return true
            return super.dispatchKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        val k = event.keyCode
        if (!introFinished) { (splash as Intro).skip(); return true }
        // Réglages ouverts : la télécommande sert au panneau (Menu le ferme).
        if (settingsPanel.isShown) {
            if (k == KeyEvent.KEYCODE_MENU) { settingsPanel.hide(); return true }
            return super.dispatchKeyEvent(event)
        }
        // Favori pris : ▲▼ le déplacent, OK / Retour le déposent, ► dépose et ouvre le menu.
        // Liste fermée ou autre groupe : plus rien à déplacer.
        if (moving != null && (listPanel.visibility != View.VISIBLE || channelAdapter.rows.none { it.url == moving?.url })) cancelMove()
        moving?.let { c ->
            // OK tenu (appui long) : la box répète la touche, on ne dépose pas tout de suite.
            if (event.repeatCount > 0 && k != KeyEvent.KEYCODE_DPAD_UP && k != KeyEvent.KEYCODE_DPAD_DOWN) return true
            val at = channelAdapter.rows.indexOfFirst { it.url == c.url }
            when (k) {
                KeyEvent.KEYCODE_DPAD_UP -> moveTo(at - 1)
                KeyEvent.KEYCODE_DPAD_DOWN -> moveTo(at + 1)
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> moveTo(at - 5)
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> moveTo(at + 5)
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MENU -> { dropMove(); channelMenu(c) }
                else -> dropMove()
            }
            return true
        }
        val overlay = listPanel.visibility == View.VISIBLE || menuPanel.visibility == View.VISIBLE
        // Chiffres : aller au numéro de chaîne.
        val digit = when (k) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> k - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> k - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        if (digit >= 0 && menuPanel.visibility != View.VISIBLE) {
            typed = (typed + digit).takeLast(5)
            numberBox.text = typed; numberBox.visibility = View.VISIBLE
            handler.removeCallbacks(goTyped); handler.postDelayed(goTyped, 1500)
            return true
        }
        when (k) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MEDIA_NEXT -> if (!overlay) { zap(+1); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (!overlay) { zap(-1); return true }
            KeyEvent.KEYCODE_LAST_CHANNEL -> { previous?.let { play(it) }; return true }
            KeyEvent.KEYCODE_GUIDE -> { openGuide(); return true }
            KeyEvent.KEYCODE_INFO -> { if (!overlay) { showInfo(8000); return true } }
            KeyEvent.KEYCODE_MENU -> {
                when {
                    listPanel.visibility == View.VISIBLE && channelList.hasFocus() -> channelAdapter.rows.getOrNull(channelList.selectedItemPosition)?.let { channelMenu(it) }
                    listPanel.visibility == View.VISIBLE && groupList.hasFocus() -> groups.getOrNull(groupList.selectedItemPosition)?.let { groupMenu(it) }
                    menuPanel.visibility == View.VISIBLE -> hideMenu()
                    else -> playing?.let { channelMenu(it) } ?: showMenu()
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> {
                engine.player.playWhenReady = !engine.player.playWhenReady
                showMessage(if (engine.player.playWhenReady) "▶" else "⏸", 1200)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_RECORD, KeyEvent.KEYCODE_PROG_RED -> { (currentSelected() ?: playing)?.let { recordMenu(it) }; return true }
        }
        if (!overlay) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_UP -> { zap(if (store.upIsNext) +1 else -1); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { zap(if (store.upIsNext) -1 else +1); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> { showList(); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { showList(); groupList.requestFocus(); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { showInfo(6000); return true }
            }
        } else if (listPanel.visibility == View.VISIBLE) {
            if (channelList.hasFocus() && (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN)) previewArmed = true
            // Chaîne +/− dans la liste ouverte : une page plus haut / plus bas.
            if (channelList.hasFocus() && (k == KeyEvent.KEYCODE_CHANNEL_UP || k == KeyEvent.KEYCODE_CHANNEL_DOWN || k == KeyEvent.KEYCODE_PAGE_UP || k == KeyEvent.KEYCODE_PAGE_DOWN)) {
                val page = (channelList.lastVisiblePosition - channelList.firstVisiblePosition).coerceAtLeast(1)
                val down = k == KeyEvent.KEYCODE_CHANNEL_DOWN || k == KeyEvent.KEYCODE_PAGE_DOWN
                previewArmed = true
                channelList.setSelection((channelList.selectedItemPosition + if (down) page else -page).coerceIn(0, (channelAdapter.count - 1).coerceAtLeast(0)))
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_LEFT && channelList.hasFocus()) {
                groupList.requestFocus()
                groupList.setSelection(groups.indexOf(group).coerceAtLeast(0))
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT && groupList.hasFocus()) {
                handler.removeCallbacks(pendingGroup)
                val g = groups.getOrNull(groupList.selectedItemPosition)
                if (g != null && g != group) selectGroup(g, focusChannels = true)
                else if (channelAdapter.rows.isNotEmpty()) channelList.requestFocus()
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT && channelList.hasFocus()) {
                channelAdapter.rows.getOrNull(channelList.selectedItemPosition)?.let { channelMenu(it) }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun currentSelected(): Channel? =
        if (listPanel.visibility == View.VISIBLE && channelList.hasFocus()) channelAdapter.rows.getOrNull(channelList.selectedItemPosition) else null

    private fun zap(delta: Int) {
        val list = channelsOf(group).ifEmpty { all }
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.url == playing?.url }
        val next = list[((if (i < 0) 0 else i + delta) % list.size + list.size) % list.size]
        play(next)
    }

    // ---------- Chaînes et groupes ----------

    /** Chaînes de chaque playlist, en mémoire (copie de celles gardées sur l'appareil). */
    private val lists = HashMap<String, List<Channel>>()
    private var byGroup: Map<String, List<Channel>> = emptyMap()
    private var byUrl: Map<String, Channel> = emptyMap()
    private var backups: Map<String, List<String>> = emptyMap()
    /** Rubriques du bas (Cinéma français, Cinéma anglais, Séries, Reportages) : liste GitHub + mes liens. */
    private var cinema: Map<String, List<Channel>> = emptyMap()
    private var cinemaUser: Map<String, List<Channel>> = emptyMap()
    private var cinemaByUrl: Map<String, Channel> = emptyMap()
    private var cinemaLoadedAt = 0L

    private fun applyCinema(fromGitHub: Map<String, List<Channel>>?) {
        if (fromGitHub != null) cinema = fromGitHub
        cinemaUser = ProCinemaUser.load(store.dir)
        cinemaByUrl = (cinemaUser.values.flatten() + cinema.values.flatten()).associateBy { it.url }
        if (::groupList.isInitialized && groups.isNotEmpty()) {
            if (group in ProCinema.KEYS) selectGroup(group, focusChannels = false)
            else groupAdapter.rows = groups.map { ProUi.SimpleAdapter.Row(icon(it), label(it), if (it == SEARCH) "" else channelsOf(it).size.toString(), accent = it == group) }
        }
    }

    /** Liste GitHub des rubriques du bas : tout de suite celle gardée, puis la nouvelle (au plus toutes les 3 h). */
    private fun loadCinema(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - cinemaLoadedAt < 3 * 3600_000L && cinemaLoadedAt > 0) return
        cinemaLoadedAt = now
        lifecycleScope.launch {
            if (cinema.isEmpty()) applyCinema(withContext(Dispatchers.IO) { ProCinema.loadSaved(store.dir) })
            val fresh = withContext(Dispatchers.IO) { ProCinema.download(store.dir) }
            if (fresh == null) cinemaLoadedAt = now - 2 * 3600_000L // nouvel essai dans 1 h
            if (!isFinishing && fresh != null) applyCinema(fresh)
        }
    }

    private fun cinemaOf(key: String): List<Channel> {
        val shelf = ProCinema.shelf(key) ?: return emptyList()
        val add = if (ProCinemaUser.CAN_ADD) listOf(Channel("➕  Ajouter un lien", ProCinemaUser.ADD + key, group = shelf.label)) else emptyList()
        return add + cinemaUser[key].orEmpty() + cinema[key].orEmpty().filter { c -> cinemaUser[key].orEmpty().none { it.url == c.url } }
    }

    /** SABEG IPTV : ajouter un lien (film, série, reportage) dans une rubrique du bas. */
    private fun addCinemaLink(key: String) {
        val shelf = ProCinema.shelf(key) ?: return
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val name = EditText(this).apply { hint = "Titre"; setSingleLine() }
        val link = EditText(this).apply { hint = "Lien (http://… .mp4, .m3u8, YouTube…)"; setSingleLine(); inputType = InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_CLASS_TEXT }
        box.addView(name); box.addView(link)
        AlertDialog.Builder(this).setTitle("➕ ${shelf.icon} ${shelf.label}").setView(box)
            .setPositiveButton("Ajouter") { _, _ ->
                val u = link.text.toString().trim().let { if (it.isNotEmpty() && "://" !in it) "http://$it" else it }
                if (!u.startsWith("http", true) && !u.startsWith("rtmp", true)) { Toast.makeText(this, "Lien non valable", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                if (!ProCinemaUser.add(store.dir, key, name.text.toString().trim(), u)) { Toast.makeText(this, "Lien refusé", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                applyCinema(null)
                Toast.makeText(this, "✅ Ajouté dans ${shelf.label}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /** La chaîne avec, en secours, ses liens sur les autres serveurs (doublons masqués). */
    private fun withBackups(c: Channel): Channel {
        val extra = backups[c.url] ?: return c
        val urls = (StreamUrl.alternatives(c.url) + extra.flatMap { StreamUrl.alternatives(it) }).distinct()
        return c.copy(url = urls.joinToString(StreamUrl.ALT))
    }
    private var favs: Set<String> = emptySet()
    @Volatile private var buildGen = 0

    /** Résultat du rangement (calculé hors du fil principal pour les grandes listes). */
    private class Built(
        val all: List<Channel>, val numbers: Map<String, Int>, val groups: List<String>,
        val byGroup: Map<String, List<Channel>>, val byUrl: Map<String, Channel>,
        /** Tous les groupes en direct (masqués compris), dans l'ordre affiché. */
        val liveGroups: List<String>,
        /** Chaîne gardée -> liens de la même chaîne sur les autres serveurs (doublons masqués). */
        val backups: Map<String, List<String>> = emptyMap(),
        /** Mes serveurs : groupe « \u0001srv:<id> » -> ses chaînes en direct (doublons compris). */
        val servers: Map<String, List<Channel>> = emptyMap(),
    )

    /** Lit les copies des playlists : tout de suite si elles sont petites, sinon en arrière-plan. */
    private fun loadSaved() {
        val pls = store.playlists
        val small = pls.sumOf { store.cacheFile(it.id).length() } < 200_000
        if (small) {
            pls.forEach { lists[it.id] = store.cached(it.id) }
            refreshAll { refreshPlaylists(force = false) }
            return
        }
        showMessage("Chargement des chaînes…")
        lifecycleScope.launch {
            val m = withContext(Dispatchers.IO) { pls.associate { it.id to store.cached(it.id) } }
            lists.putAll(m)
            refreshAll {
                if (message.text.startsWith("Chargement")) message.visibility = View.GONE
                refreshPlaylists(force = false)
            }
        }
    }

    /** Tous les groupes en direct (masqués compris), pour les réglages des groupes. */
    private var liveGroups: List<String> = emptyList()
    /** Mes serveurs (groupe -> chaînes en direct). */
    private var servers: Map<String, List<Channel>> = emptyMap()

    /**
     * Rassemble les chaînes de toutes les playlists actives : doublons retirés, groupes nettoyés et
     * fusionnés, ordre fixe (voir [ProGroups]), films et séries des serveurs à part, à la fin.
     */
    private fun compute(input: List<List<Channel>>, hiddenCh: Set<String>, order: List<String>, hiddenG: Set<String>, tidy: Boolean, hideDup: Boolean = false, dead: Set<String> = emptySet(), mine: List<Pair<String, List<Channel>>> = emptyList(), alive: () -> Boolean = { true }): Built? {
        val seen = HashSet<String>()
        // Doublons entre serveurs (chaînes en direct) : la première vue est gardée, les autres deviennent ses secours.
        val firstOf = HashMap<String, String>() // clé de la chaîne -> adresse gardée
        val backups = HashMap<String, MutableList<String>>()
        val dupOf = HashMap<String, String>() // adresse masquée -> adresse gardée
        val display = HashMap<String, String>() // clé -> nom affiché (le premier vu)
        val firstSeen = HashMap<String, Int>()
        val byKey = LinkedHashMap<String, MutableList<Channel>>()
        val names = HashMap<String, String>() // nom brut -> nom propre (peu de groupes, beaucoup de chaînes)
        val keyCache = HashMap<String, String>()
        var count = 0
        // Les [mine].size premières listes sont les miennes (serveurs, liens, fichiers que j'ai ajoutés) :
        // jamais masquées (ni « morte », ni doublon) ; seules les listes fournies par l'appli le sont.
        val myLists = mine.size
        for ((li, list) in input.withIndex()) for (c in list) {
            val own = li < myLists
            // Un rangement plus récent a commencé : celui-ci s'arrête (pas deux copies en mémoire).
            if ((++count and 4095) == 0 && !alive()) return null
            if (!seen.add(c.url)) continue
            if (Playlists.isAdult(c)) continue // interdit partout, même dans les listes ajoutées
            // Chaîne qui ne marche pas : masquée (pas effacée) ; une autre copie qui marche prend sa place.
            if (!own && dead.isNotEmpty() && c.url in dead) continue
            if (hiddenCh.isNotEmpty() && Playlists.channelKey(c) in hiddenCh) continue
            val kind = ProGroups.kind(c)
            if (hideDup && kind == ProGroups.Kind.LIVE) {
                val dk = ProGroups.dupKey(c.name)
                if (dk.isNotEmpty()) {
                    val kept = firstOf.putIfAbsent(dk, c.url)
                    if (kept != null && !own) { backups.getOrPut(kept) { mutableListOf() } += c.url; dupOf[c.url] = kept; continue }
                }
            }
            val raw = c.group.ifBlank { "Autres" }
            val clean = names.getOrPut(raw) { if (tidy) ProGroups.clean(raw) else raw }
            val shown = when (kind) {
                ProGroups.Kind.LIVE -> clean
                ProGroups.Kind.MOVIE -> ProGroups.MOVIE_PREFIX + clean
                ProGroups.Kind.SERIES -> ProGroups.SERIES_PREFIX + clean
            }
            val k = if (tidy) keyCache.getOrPut(shown) { kind.ordinal.toString() + ProGroups.key(shown) } else shown
            val name = display.getOrPut(k) { shown }
            firstSeen.getOrPut(k) { firstSeen.size }
            val ch = if (c.group == name) c else c.copy(group = name)
            if (hiddenCh.isNotEmpty() && ch !== c && Playlists.channelKey(ch) in hiddenCh) continue
            byKey.getOrPut(k) { mutableListOf() } += ch
        }
        val keyOf = { g: String -> if (tidy) ProGroups.key(g) else g }
        val orderIdx = HashMap<String, Int>()
        order.forEachIndexed { i, g -> orderIdx.putIfAbsent(keyOf(g), i) }
        val hiddenKeys = hiddenG.mapTo(HashSet()) { keyOf(it) }
        val keys = byKey.keys.toList()
        fun kindOf(k: String) = if (tidy) k[0] - '0' else ProGroups.kind(byKey[k]!!.first()).ordinal
        fun userKey(k: String) = if (tidy) k.substring(1) else k
        // Ordre : celui choisi par l'utilisateur d'abord, puis (rangement) pays / genre / nom, sinon ordre d'arrivée.
        val sortedKeys = keys.sortedWith(
            compareBy<String>({ kindOf(it) }, { orderIdx[userKey(it)] ?: Int.MAX_VALUE })
                .thenComparator { a, b ->
                    if (tidy) ProGroups.groupOrder.compare(display[a]!!.removePrefix(ProGroups.MOVIE_PREFIX).removePrefix(ProGroups.SERIES_PREFIX), display[b]!!.removePrefix(ProGroups.MOVIE_PREFIX).removePrefix(ProGroups.SERIES_PREFIX))
                    else firstSeen[a]!!.compareTo(firstSeen[b]!!)
                }
        )
        val byG = LinkedHashMap<String, List<Channel>>()
        for (k in sortedKeys) {
            val l = byKey[k]!!
            byG[display[k]!!] = if (tidy) l.sortedWith(ProGroups.byName) else l
        }
        // Dossier spécial beIN & Alkass (demande de l'auteur) : toutes leurs chaînes déjà dans les listes, toutes langues.
        val beinAlkass = sortedKeys.filter { kindOf(it) == 0 && userKey(it) !in hiddenKeys }.flatMap { byKey[it]!! }
            .filter { BEIN_ALKASS_RX.containsMatchIn(it.name) }.distinctBy { it.url }
            .map { it.copy(group = BEIN_ALKASS) }.sortedWith(ProGroups.byName)
        if (beinAlkass.isNotEmpty()) byG[BEIN_ALKASS] = beinAlkass
        val liveNames = sortedKeys.filter { kindOf(it) == 0 }.map { display[it]!! }
        val visible = sortedKeys.filter { userKey(it) !in hiddenKeys }.map { display[it]!! }
        // « Toutes les chaînes » : seulement le direct (les films et séries ont leurs groupes à part).
        val liveSet = liveNames.toHashSet()
        val all = visible.filter { it in liveSet }.flatMap { byG[it].orEmpty() }
        val numbers = HashMap<String, Int>(all.size * 2)
        val byU = HashMap<String, Channel>(byG.values.sumOf { it.size } * 2)
        all.forEachIndexed { i, c -> numbers.putIfAbsent(c.url, i + 1) }
        for (l in byG.values) for (c in l) byU.putIfAbsent(c.url, c)
        // Favori ou chaîne récente qui est un doublon masqué : on montre la chaîne gardée.
        for ((dup, kept) in dupOf) byU[kept]?.let { byU.putIfAbsent(dup, it) }
        // Mes serveurs : chacun avec toutes ses chaînes en direct (même celles rangées ailleurs ou en double).
        val servers = LinkedHashMap<String, List<Channel>>()
        for ((key, list) in mine) {
            if (!alive()) return null
            val l = list.filter { c ->
                ProGroups.kind(c) == ProGroups.Kind.LIVE && !Playlists.isAdult(c) &&
                    (hiddenCh.isEmpty() || Playlists.channelKey(c) !in hiddenCh)
            }.distinctBy { it.url }
            servers[key] = l
            for (c in l) byU.putIfAbsent(c.url, c)
        }
        // En bas : Cinéma français, Cinéma anglais, Séries, Reportages.
        val groups = listOf(SEARCH, ALL, FAVS, RECENTS) + (if (beinAlkass.isNotEmpty()) listOf(BEIN_ALKASS) else emptyList()) + servers.keys + visible + ProCinema.KEYS
        return Built(all, numbers, groups, byG, byU, liveNames, backups, servers)
    }

    private fun applyBuilt(b: Built) {
        all = b.all; numbers = b.numbers; groups = withFavDirs(b.groups); byGroup = b.byGroup; byUrl = b.byUrl; liveGroups = b.liveGroups; backups = b.backups; servers = b.servers
        if (BuildConfig.DEBUG) android.util.Log.i("MtoussaGroupes", "${all.size} en direct ; " + groups.drop(4).take(40).joinToString(" ¦ "))
        favs = prefs.favorites
        Current.channels = all
        playing = playing?.let { p -> byUrl[p.url] ?: cinemaByUrl[p.url] ?: p }
        if (group !in groups || isLockedGroup(group) && !unlocked) group = ALL
        showGroups()
    }

    /** Range à nouveau les chaînes (après un changement de playlist, de groupe, de favori…). */
    internal fun refreshAll(after: () -> Unit = {}) {
        // Mes serveurs passent avant les listes fournies : en double, c'est leur chaîne qui est montrée.
        val enabled = store.playlists.filter { it.enabled }.sortedBy { if (store.isProvided(it)) 1 else 0 }
        // Listes fournies : religions autres que l'islam, USA/Canada hors sport et cinéma, info (sauf Algérie), Pluto cachés.
        // Listes de l'utilisateur : intactes, sauf le sport en plusieurs langues (seulement FR et EN, beIN : toutes).
        val raw = enabled.map { store.isProvided(it) to lists[it.id].orEmpty() }
        val mineRaw = enabled.filter { !store.isProvided(it) }.map { SERVER + it.id to lists[it.id].orEmpty() }
        var mine = mineRaw
        fun input(): List<List<Channel>> {
            val lists = raw.map { (provided, l) -> if (provided) Playlists.trimProvided(l) else l }
            val extra = SportLanguages.extras(lists.flatten())
            if (extra.isEmpty()) return lists
            mine = mineRaw.map { (k, l) -> k to l.filterNot { it in extra } }
            return lists.map { l -> l.filterNot { it in extra } }
        }
        val dead = if (store.hideDead) DeadChannels.deadUrls() else emptySet()
        val hiddenCh = prefs.notShown
        val order = store.groupOrder
        val hiddenG = store.hiddenGroups
        val tidy = store.tidy
        val hideDup = store.hideDuplicates
        val gen = ++buildGen
        if (raw.sumOf { it.second.size } < 3_000) { input().let { inp -> compute(inp, hiddenCh, order, hiddenG, tidy, hideDup, dead, mine) }?.let { applyBuilt(it) }; after(); return }
        lifecycleScope.launch {
            val b = runCatching { withContext(Dispatchers.Default) { val inp = input(); compute(inp, hiddenCh, order, hiddenG, tidy, hideDup, dead, mine) { gen == buildGen } } }
                .getOrElse { e -> if (e is kotlinx.coroutines.CancellationException) throw e; Guard.record(applicationContext, "rangement", e); showMessage("⚠ Trop de chaînes pour la mémoire de l'appareil.\nDésactivez quelques playlists (Réglages > Playlists).", 8000); after(); return@launch }
            if (!isFinishing) { if (b != null && gen == buildGen) applyBuilt(b); after() }
        }
    }

    private fun channelsOf(g: String): List<Channel> = when (g) {
        ALL -> all
        FAVS -> favChannels()
        in favDirs() -> favChannels().filter { folderOf(it) == g.removePrefix(FAV_DIR) }
        RECENTS -> prefs.recents.mapNotNull { byUrl[it] ?: cinemaByUrl[it] }.distinctBy { it.url }
        SEARCH -> emptyList()
        in ProCinema.KEYS -> cinemaOf(g)
        else -> if (g.startsWith(SERVER)) servers[g].orEmpty() else byGroup[g].orEmpty()
    }

    /** Tous les favoris, dans l'ordre choisi (numéro de chaîne pour ceux jamais rangés). */
    private fun favChannels(): List<Channel> {
        val byNum = favs.sortedBy { numbers[it] ?: Int.MAX_VALUE }
        return FavFolders.ordered(byNum, store.favOrder).mapNotNull { byUrl[it] ?: cinemaByUrl[it] }.distinctBy { it.url }
    }

    /** Dossier d'un favori : celui choisi, sinon celui qui convient. */
    private fun folderOf(c: Channel): String = store.favFolders[c.url]?.takeIf { it in favKeys() } ?: bestFolder(c)

    /** Dossiers : Français, Arabe, Sport, Cinéma, puis les listes écrites par l'utilisateur (Kids, Docu…). */
    private fun favKeys(): List<String> = FavFolders.Folder.values().map { it.key } + store.favNames.keys.filter(FavFolders::isCustom)
    private fun favDirs(): List<String> = favKeys().map { FAV_DIR + it }
    private fun favLabel(key: String): String = store.favNames[key] ?: FavFolders.Folder.of(key)?.label ?: key
    private fun favIcon(key: String): String = FavFolders.Folder.of(key)?.icon ?: "📁"

    /** Dossiers des favoris rangés juste sous « Favoris » (arborescence). */
    private fun withFavDirs(gs: List<String>): List<String> {
        val base = gs.filter { !it.startsWith(FAV_DIR) }
        val i = base.indexOf(FAVS)
        return if (i < 0) base else base.take(i + 1) + favDirs() + base.drop(i + 1)
    }

    /** Dossier conseillé : une liste écrite qui va avec la chaîne (Kids, Docu…), sinon Français, Arabe, Sport, Cinéma. */
    private fun bestFolder(c: Channel): String {
        val none = ProGroups.genre("")
        val g = ProGroups.genre(c.group).takeIf { it != none } ?: ProGroups.genre(c.name)
        if (g in 5 until none) store.favNames.filterKeys(FavFolders::isCustom).entries
            .firstOrNull { ProGroups.genre(it.value) == g }?.let { return it.key }
        return FavFolders.guess(c).key
    }

    private fun isFavGroup(g: String) = g == FAVS || g.startsWith(FAV_DIR)
    /** Groupes de l'appli (pas ceux des playlists). */
    private fun isSpecial(g: String) = g == ALL || g == RECENTS || g == SEARCH || isFavGroup(g) || g.startsWith(SERVER)

    private fun label(g: String) = when (g) {
        ALL -> "Toutes les chaînes"; FAVS -> "Favoris"; RECENTS -> "Récents"; SEARCH -> "Rechercher"
        in favDirs() -> favLabel(g.removePrefix(FAV_DIR))
        else -> if (g.startsWith(SERVER)) serverLabel(g) else ProCinema.shelf(g)?.label ?: g
    }

    private fun icon(g: String) = when (g) {
        ALL -> "📺"; FAVS -> "★"; RECENTS -> "🕘"; SEARCH -> "🔍"
        // Arborescence : les dossiers sous « Favoris ».
        in favDirs() -> if (g == favDirs().last()) "  └" else "  ├"
        in ProCinema.KEYS -> ProCinema.shelf(g)!!.icon
        else -> if (g.startsWith(SERVER)) (if (servers[g].isNullOrEmpty()) "⚠" else "🖥") else if (isLockedGroup(g)) "🔒" else if (sportWord.containsMatchIn(g)) "⚽" else "▸"
    }

    /** Nom d'un de mes serveurs dans la liste des groupes. */
    private fun serverLabel(g: String): String {
        val id = g.removePrefix(SERVER)
        val p = store.playlists.firstOrNull { it.id == id } ?: return "Serveur"
        return p.name + if (servers[g].isNullOrEmpty()) (if (loading) " (chargement…)" else " (ne répond pas)") else ""
    }

    private fun showGroups() {
        groupAdapter.rows = groups.map { g ->
            ProUi.SimpleAdapter.Row(icon(g), label(g), if (g == SEARCH) "" else channelsOf(g).size.toString(), accent = g == group)
        }
        selectGroup(group, focusChannels = false)
    }

    internal fun selectGroup(g: String, focusChannels: Boolean) {
        // « Rechercher » : ouvert seulement quand on appuie dessus (pas en passant avec les flèches).
        if (g == SEARCH) { if (focusChannels) search(); return }
        if (isLockedGroup(g) && !unlocked) {
            askPin { unlocked = true; selectGroup(g, focusChannels) }
            return
        }
        if (moving != null && g != group) cancelMove()
        group = g
        previewArmed = false
        store.lastGroup = g
        val list = channelsOf(g)
        groupTitle.text = "${label(g)}  ·  ${list.size}"
        channelAdapter.playingUrl = playing?.url
        channelAdapter.rows = list
        groupAdapter.rows = groups.map { ProUi.SimpleAdapter.Row(icon(it), label(it), if (it == SEARCH) "" else channelsOf(it).size.toString(), accent = it == g) }
        val i = list.indexOfFirst { it.url == playing?.url }
        channelList.setSelection(if (i >= 0) i else 0)
        if (focusChannels && list.isNotEmpty()) channelList.requestFocus()
        updateDetails()
        if (list.isEmpty() && isFavGroup(g) && listPanel.visibility == View.VISIBLE) showMessage("Pas encore de favoris ici.\nAppui long (ou Menu) sur une chaîne > ★", 3000)
        if (list.isEmpty() && g.startsWith(SERVER) && !loading && listPanel.visibility == View.VISIBLE)
            showMessage("Ce serveur n'a donné aucune chaîne.\nRéglages > Playlists > « Tout mettre à jour maintenant ».", 4000)
    }

    private fun updateDetails() {
        if (!::detailTitle.isInitialized) return
        val c = channelAdapter.rows.getOrNull(channelList.selectedItemPosition.coerceAtLeast(0)) ?: run {
            detailTitle.text = ""; detailTime.text = ""; detailDesc.text = ""; detailChannel.text = ""; detailBar.visibility = View.INVISIBLE; return
        }
        val (now, next) = Epg.nowNext(c)
        detailChannel.text = listOfNotNull(numbers[c.url]?.toString(), c.name, c.group).joinToString("  ·  ")
        detailBar.visibility = if (now != null) View.VISIBLE else View.INVISIBLE
        now?.let { detailBar.progress = Epg.progress(it) }
        detailTitle.text = if (now != null) Epg.title(now) else c.name
        detailTime.text = buildString {
            if (now != null) append(EpgText.span(now)).append("  ·  ").append(EpgText.left(now))
            if (next != null) { if (isNotEmpty()) append("\n"); append("Ensuite ").append(EpgText.hm(next.start)).append("  ").append(Epg.title(next)) }
            if (isEmpty()) append(c.group + if (c.lang.isNotEmpty()) "  ·  " + c.lang else "")
        }
        detailDesc.text = if (now != null && !now.adult) now.desc else ""
    }

    // ---------- Lecture ----------

    private fun isLockedFor(c: Channel) = isLockedGroup(c.group) && !unlocked

    /** Groupe verrouillé (nom gardé avant ou après le rangement : comparé par sa clé). */
    private fun isLockedGroup(g: String): Boolean {
        val l = store.lockedGroups
        if (l.isEmpty()) return false
        if (g in l) return true
        if (lockedKeysFor !== l && lockedKeysFor != l) { lockedKeys = l.mapTo(HashSet()) { ProGroups.key(it) }; lockedKeysFor = l }
        return groupKey(g) in lockedKeys
    }
    private var lockedKeys: Set<String> = emptySet()
    private var lockedKeysFor: Set<String>? = null
    private val groupKeys = HashMap<String, String>()
    private fun groupKey(g: String) = groupKeys.getOrPut(g) { ProGroups.key(g) }
    private val sportWord = Regex("""(?i)(sport|bein|football|foot|رياض)""")

    fun play(c: Channel, keepList: Boolean = false) {
        if (!store.activated) { askActivation(); return }
        if (Playlists.isAdult(c)) { cutAdult(); return }
        if (isLockedFor(c)) { if (!keepList) askPin { unlocked = true; play(c) }; return }
        if (!keepList && !StorageAccess.ensure(this, c.url)) { pendingFile = c; return }
        if (StreamUrl.isWeb(c.url)) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(StreamUrl.split(c.url).first))) } catch (_: Exception) {}
            return
        }
        previewing = keepList
        if (!keepList && playing?.url != c.url) previous = playing
        playing = c
        prefs.lastChannel = c
        if (!keepList) prefs.addRecent(c.url)
        if (!keepList) { hideList(); hideMenu() }
        message.visibility = View.GONE
        channelAdapter.playingUrl = c.url
        if (keepList) channelAdapter.notifyDataSetChanged()
        if (isAdultNow(c)) { cutAdult(); return }
        store.lastPlayOk = false
        if (!keepList) showMessage("⏳ ${c.name}…")
        try {
            engine.play(withBackups(c))
        } catch (e: Throwable) {
            Guard.record(this, "lecture ${c.name}", e)
            showMessage("Chaîne indisponible pour le moment.", 4000); showList(); return
        }
        if (engine.channel == null && message.text.startsWith("⏳")) message.visibility = View.GONE // passée tout de suite au lecteur avancé
        if (!keepList) showInfo(5000)
    }

    /** Film de la box en attente de l'autorisation de lire les vidéos. */
    private var pendingFile: Channel? = null

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val c = pendingFile; pendingFile = null
        if (requestCode != 4210 || c == null) return
        if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) play(c)
        else showMessage("Autorisation refusée : impossible de lire ce fichier de la box.", 5000)
    }

    /** ExoPlayer n'y arrive pas : le lecteur avancé (VLC, liens de secours) prend la chaîne. */
    private fun openAdvanced(c: Channel) {
        if (isFinishing) return
        // Aperçu qui échoue pendant qu'on parcourt la liste : pas de plein écran surprise.
        if (previewing && listPanel.visibility == View.VISIBLE) { showMessage("Pas d'aperçu pour cette chaîne (OK pour l'ouvrir)", 2500); return }
        // Appli cachée : pas d'écran ouvert en arrière-plan (Android le refuse), la liste au retour.
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) { fromAdvanced = true; return }
        if (message.text.startsWith("⏳")) message.visibility = View.GONE
        fromAdvanced = true
        val list = channelsOf(group).ifEmpty { listOf(c) }
        val i = list.indexOfFirst { it.url == c.url }
        // Seulement les chaînes autour (une liste de 50 000 dépasse la taille permise par Android).
        val from = (i - 150).coerceAtLeast(0)
        val win = if (i >= 0) list.subList(from, (i + 150).coerceAtMost(list.size)) else listOf(c)
        try {
            startActivity(PlayerActivity.intent(this, win, if (i >= 0) i - from else 0))
        } catch (e: Exception) {
            fromAdvanced = false
            showMessage("Chaîne indisponible pour le moment.", 4000)
            showList()
        }
    }

    private fun showInfo(ms: Long) {
        val c = playing ?: return
        if (listPanel.visibility == View.VISIBLE || menuPanel.visibility == View.VISIBLE) return
        updateInfo()
        Anim.riseIn(infoBar)
        handler.removeCallbacks(hideInfo)
        handler.postDelayed(hideInfo, ms)
        infoName.text = c.name
    }
    private val hideInfo = Runnable { Anim.sinkOut(infoBar) }

    private fun updateInfo() {
        val c = playing ?: return
        if (!::infoName.isInitialized) return
        infoNum.text = numbers[c.url]?.toString().orEmpty()
        infoName.text = c.name + if (c.lang.isNotEmpty()) "   ${c.lang}" else ""
        if (c.logo.isNotBlank()) infoLogo.load(c.logo) { error(R.drawable.ic_launcher) } else infoLogo.setImageResource(R.drawable.ic_launcher)
        val (now, next) = Epg.nowNext(c)
        infoNow.text = now?.let { "${EpgText.span(it)}   ${Epg.title(it)}" } ?: c.group
        infoBarProgress.visibility = if (now != null) View.VISIBLE else View.INVISIBLE
        now?.let { infoBarProgress.progress = Epg.progress(it) }
        infoNext.text = next?.let { "Ensuite  ${EpgText.hm(it.start)}  ${Epg.title(it)}" } ?: ""
    }

    // ---------- Blocage adulte (permanent, non réglable) ----------

    /**
     * Programme pour adultes en cours d'après le guide, ou, pour une chaîne qui en diffuse
     * (vu dans son guide), la nuit de 22 h à 6 h quand le guide ne dit pas ce qui passe.
     */
    private fun isAdultNow(c: Channel, t: Long = System.currentTimeMillis()): Boolean {
        val progs = Epg.progs(c)
        val now = Epg.nowNext(c, t).first
        if (now?.adult == true) return true
        if (progs.none { it.adult }) return false
        val h = java.util.Calendar.getInstance().apply { timeInMillis = t }.get(java.util.Calendar.HOUR_OF_DAY)
        return now == null && (h >= 22 || h < 6)
    }

    private fun checkAdultNow() {
        val c = engine.channel ?: return
        if (isAdultNow(c)) cutAdult()
    }

    private fun cutAdult() {
        engine.stop()
        showMessage("⛔ Contenu pour adultes bloqué.", 5000)
        showList()
    }

    // ---------- Chargement des playlists ----------

    /** Met à jour les playlists dont le délai est passé ([force] : toutes). */
    /** Demandes reçues pendant un chargement : faites juste après (rien n'est perdu). */
    private val pending = mutableListOf<Pair<Boolean, String?>>()

    // ---------- Chaînes qui ne marchent pas ----------

    private var deadJob: kotlinx.coroutines.Job? = null
    /** Des chaînes ont changé d'état (morte / revenue) : la liste sera rangée à nouveau. */
    @Volatile private var deadChanged = false

    /** Lecture en plein écran : on ne vérifie rien (pas de saccades, pas de connexion prise au serveur). */
    private fun watchingFull() = engine.channel != null && listPanel.visibility != View.VISIBLE && menuPanel.visibility != View.VISIBLE

    /**
     * Vérifie en arrière-plan les chaînes en direct des listes fournies par l'appli, depuis la connexion
     * de l'appareil : un serveur à la fois par machine (pas deux connexions sur un même compte),
     * trois machines à la fois, pause pendant qu'on regarde en plein écran. Les mortes sont
     * masquées, celles qui reviennent sont remises.
     */
    private fun startDeadCheck() {
        if (!deadCheck || !store.hideDead || deadJob?.isActive == true || isFinishing) return
        val now0 = System.currentTimeMillis()
        val todo = LinkedHashMap<String, MutableList<String>>()
        // Mes listes (serveurs, liens, fichiers ajoutés) ne sont jamais vérifiées ni masquées.
        val seenUrl = HashSet<String>()
        for (p in store.playlists) if (!store.isProvided(p)) lists[p.id]?.forEach { seenUrl.add(it.url) }
        for (p in store.playlists.filter { it.enabled && store.isProvided(it) }) for (c in lists[p.id].orEmpty()) {
            if (!seenUrl.add(c.url) || !DeadChannels.due(c.url, now0)) continue
            if (ProGroups.kind(c) != ProGroups.Kind.LIVE || StreamUrl.isVod(c.url) || Playlists.isAdult(c)) continue
            todo.getOrPut(DeadChannels.host(c.url)) { mutableListOf() } += c.url
        }
        if (todo.isEmpty()) return
        deadJob = lifecycleScope.launch {
            val gate = kotlinx.coroutines.sync.Semaphore(3)
            val hosts = todo.entries.map { (host, urls) ->
                launch(Dispatchers.IO) {
                    gate.acquire()
                    try {
                        var seen = 0; var failed = 0
                        val batch = LinkedHashMap<String, Boolean>()
                        for (u in urls) {
                            // Appli cachée, plein écran, ou même serveur que la chaîne regardée : on attend.
                            while (withContext(Dispatchers.Main) { mustWait(host) }) kotlinx.coroutines.delay(10_000)
                            val ok = runCatching { StreamCheck.works(u) }.getOrDefault(false)
                            // Pas d'Internet du tout : on ne juge rien, on reprendra plus tard.
                            if (!ok && !ServerCheck.online()) return@launch
                            seen++; if (!ok) failed++
                            batch[u] = ok
                            if (batch.size >= 20) { if (DeadChannels.record(batch, System.currentTimeMillis(), seen, failed) > 0) deadChanged = true; batch.clear(); DeadChannels.save(filesDir) }
                        }
                        if (DeadChannels.record(batch, System.currentTimeMillis(), seen, failed) > 0) deadChanged = true
                        DeadChannels.save(filesDir)
                    } finally { gate.release() }
                }
            }
            // Toutes les 2 min : la liste est rangée à nouveau si des chaînes ont changé (pas pendant qu'on la parcourt).
            while (hosts.any { it.isActive }) {
                kotlinx.coroutines.delay(120_000)
                applyDeadChanges()
            }
            applyDeadChanges()
        }
    }

    private fun mustWait(host: String) = !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) || watchingFull() ||
        engine.channel?.url?.let { DeadChannels.host(it) == host } == true

    private fun applyDeadChanges() {
        if (!deadChanged || isFinishing || listPanel.visibility == View.VISIBLE || loading) return
        deadChanged = false
        refreshAll()
    }

    private fun refreshPlaylists(force: Boolean, only: String? = null) {
        if (loading) { if ((force to only) !in pending) pending += force to only; return }
        val now = System.currentTimeMillis()
        val due = store.playlists.filter { p -> p.enabled && (only == null || p.id == only) && (force || isDue(p, now)) }
        if (due.isEmpty()) { refreshEpg(false); afterLoad?.let { afterLoad = null; it() }; startDeadCheck(); return }
        loading = true
        if (all.isEmpty()) showMessage("Chargement des chaînes…")
        // Une erreur imprévue ne bloque pas les chargements suivants.
        lifecycleScope.launch(kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
            Guard.record(applicationContext, "chargement des playlists", e)
            loading = false
            pending.clear()
        }) {
            val errors = mutableListOf<String>()
            // Plusieurs serveurs en même temps (des centaines possibles) : un serveur lent ne bloque pas les autres.
            var doneCount = 0
            val title = if (due.size == 1) due[0].name else "Chargement de ${due.size} listes"
            // Mise à jour automatique : en silence (pas de bandeau sur l'image). Bandeau seulement à la demande.
            val shown = force
            // « Essayée » seulement quand son essai est fini : appli fermée en plein chargement, les listes
            // pas encore faites sont reprises à la prochaine ouverture (avant : attente de 24 h).
            if (shown) DownloadNotice.progress(this@ProActivity, title, 0)
            // Petite mémoire (box) : moins de listes à la fois, sinon une très grosse liste ferme l'appli.
            val mem = Runtime.getRuntime().maxMemory()
            val atOnce = if (mem < 300_000_000L) 1 else if (mem < 400_000_000L) 2 else 6
            for (chunk in due.chunked(atOnce)) {
              val results = chunk.map { p -> p to async(Dispatchers.IO) { runCatching { load(p).also { if (it.isNotEmpty()) store.saveCache(p.id, it) } } } }
              for ((p, job) in results) {
                val r = job.await()
                store.setTried(p.id, System.currentTimeMillis())
                doneCount++
                if (shown) DownloadNotice.progress(this@ProActivity, title, doneCount * 100 / due.size)
                r.onSuccess { list ->
                    if (list.isNotEmpty()) lists[p.id] = list
                    else if (lists[p.id].isNullOrEmpty()) errors += "${p.name} : aucune chaîne"
                }.onFailure { e ->
                    // TV Libre pas ouverte sur la box : on garde la copie, sans alerte.
                    if (p.url != ProStore.TV_LIBRE_LOCAL || lists[p.id].isNullOrEmpty() && force) errors += "${p.name} : ${e.message ?: e.javaClass.simpleName}"
                }
              }
                if (isFinishing) return@launch
            }
            // Listes sans réponse : réessayées une par une (un serveur peut refuser plusieurs
            // demandes à la fois) avant d'abandonner.
            for (p in due.filter { shown && lists[it.id].isNullOrEmpty() && it.url != ProStore.TV_LIBRE_LOCAL }) {
                if (isFinishing) return@launch
                val r = withContext(Dispatchers.IO) { runCatching { load(p).also { if (it.isNotEmpty()) store.saveCache(p.id, it) } } }
                r.getOrNull()?.takeIf { it.isNotEmpty() }?.let { l -> lists[p.id] = l; errors.removeAll { e -> e.startsWith(p.name + " :") } }
                store.setLastError(p.id, if (lists[p.id].isNullOrEmpty()) (r.exceptionOrNull()?.message ?: "aucune chaîne") else "")
            }
            if (!shown) for (p in due) if (lists[p.id].isNullOrEmpty()) store.setLastError(p.id, errors.firstOrNull { it.startsWith(p.name + " :") }?.substringAfter(" : ") ?: "aucune chaîne")
            due.filter { !lists[it.id].isNullOrEmpty() }.forEach { store.setLastError(it.id, "") }
            refreshAll {
                loading = false
                if (shown) DownloadNotice.done(this@ProActivity, title, "${all.size} chaînes" + if (errors.isNotEmpty()) " (${errors.size} listes sans réponse)" else "")
                settingsPanel.refresh()
                if (pending.isEmpty()) afterLoad?.let { afterLoad = null; it() }
                startDeadCheck()
                if (message.text.startsWith("Chargement") || message.text.startsWith("Aucune")) message.visibility = View.GONE
                if (errors.isNotEmpty() && force) showMessage(errors.joinToString("\n").take(400), 6000)
                else if (all.isEmpty() && listPanel.visibility == View.VISIBLE) showMessage("Aucune chaîne.\nMenu ☰ > Playlists > ➕ pour ajouter un lien.")
                refreshEpg(force)
                val next = pending.toList(); pending.clear()
                if (next.isNotEmpty()) refreshPlaylists(next.any { it.first }, next.map { it.second }.distinct().singleOrNull())
            }
        }
    }

    /**
     * À recharger tout seul ? Selon son réglage (toutes les X h), jamais plus d'une fois par
     * 6 h pour une liste qui ne répond pas (avant : réessayée à chaque ouverture et toutes les
     * 30 min, d'où « Chargement de 3 listes » sans arrêt et l'appli lente).
     */
    private fun isDue(p: ProStore.Playlist, now: Long): Boolean {
        val loaded = store.loadedAt(p.id)
        val tried = store.triedAt(p.id)
        val last = maxOf(loaded, tried)
        if (last == 0L) return true
        val wait = when {
            p.autoHours > 0 -> p.autoHours * 3_600_000L
            loaded == 0L -> 6 * 3_600_000L // jamais chargée (fichier, lien en panne)
            else -> return false
        }
        // Liste automatique jamais arrivée (connexion lente, coupure) : réessayée 30 min après, pas le lendemain.
        if (p.autoHours > 0 && lists[p.id].isNullOrEmpty()) return now - last > 30 * 60_000L
        return now - last > maxOf(wait, if (lists[p.id].isNullOrEmpty()) 6 * 3_600_000L else 0L)
    }

    /** Télécharge une playlist (hors du fil principal). */
    private fun load(p: ProStore.Playlist): List<Channel> {
        if (p.isFile) {
            val text = Archive.text(File(p.url.removePrefix(ProStore.FILE)).readBytes())
            store.setHeaderEpg(p.id, M3uParser.epgUrls(text))
            return Playlists.noAdult(M3uParser.parse(text)).map { if (it.group.isBlank()) it.copy(group = p.name) else it }
        }
        var r = Loader.collect(p.url, emptyList(), emptyList(), "Ce lien n'est pas une liste de chaînes")
        // Rien reçu : on essaie l'autre protocole (http <-> https), puis on le garde s'il marche.
        if (r.channels.isEmpty() && !r.singleStream && p.url != ProStore.TV_LIBRE_LOCAL) {
            ProStore.otherScheme(p.url)?.let { alt ->
                val r2 = runCatching { Loader.collect(alt, emptyList(), emptyList(), "Ce lien n'est pas une liste de chaînes") }.getOrNull()
                if (r2 != null && (r2.channels.isNotEmpty() || r2.singleStream)) {
                    r = r2
                    store.update(p.copy(url = alt))
                    if (r2.singleStream) return listOf(Channel(p.name, alt, group = "Mes liens"))
                }
            }
        }
        if (r.singleStream) return listOf(Channel(p.name, p.url, group = "Mes liens"))
        if (r.channels.isEmpty() && r.errors.isNotEmpty()) throw Exception(r.errors.first())
        store.setHeaderEpg(p.id, r.headerEpg)
        return r.channels
    }

    private fun epgSources(list: List<Channel>): List<String> = buildList {
        addAll(prefs.epgUrls)
        store.playlists.filter { it.enabled }.forEach { p ->
            if (p.epg.isNotBlank()) add(p.epg)
            addAll(store.headerEpg(p.id))
            Xtream.fromUrl(p.url)?.let { add(Xtream.epgUrl(it)) }
        }
        if (prefs.epgBuiltIn) addAll(EpgStore.builtIn(list))
    }.map { it.trim() }.filter { it.startsWith("http") }.distinct()

    private fun refreshEpg(force: Boolean) {
        val list = all
        if (list.isEmpty()) return
        lifecycleScope.launch {
            // Hors de l'écran : avec des dizaines de milliers de chaînes, ce calcul bloquait l'appli (« ne répond pas »).
            val n = runCatching {
                val sources = withContext(Dispatchers.Default) { epgSources(list) }
                EpgStore.refresh(applicationContext, list, sources, force)
            }.getOrElse { e -> Guard.record(applicationContext, "guide TV", e); 0 }
            if (force) Toast.makeText(this@ProActivity, "Guide TV : $n chaînes sur ${list.size}", Toast.LENGTH_LONG).show()
        }
    }

    // ---------- Menus de chaîne et de groupe ----------

    private fun dialog(title: String, items: List<Pair<String, () -> Unit>>) {
        if (isFinishing) return
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setOnDismissListener { settingsPanel.refresh() }
            .show()
    }

    fun channelMenu(c: Channel) {
        val fav = c.url in favs
        val items = mutableListOf<Pair<String, () -> Unit>>()
        items += "▶ Regarder" to { play(c) }
        if (fav) {
            items += "↕ Déplacer dans les favoris" to { moveFavorite(c) }
            items += "📁 Changer de liste (${favLabel(folderOf(c))})" to { pickFolder(c) }
            items += "☆ Retirer des favoris" to { removeFavorite(c) }
        } else items += "★ Ajouter aux favoris" to { pickFolder(c) }
        items += "📅 Guide de la chaîne" to { openGuide(c.url) }
        if (Catchup.has(c)) items += "⏪ Replay (émissions passées)" to { replayList(c) }
        items += "🗓 Programmes à venir" to { upcoming(c) }
        items += "⏺ Enregistrer" to { recordMenu(c) }
        items += "▦ Ajouter au multi-écran" to {
            store.multi = (store.multi - c.url + c.url).takeLast(4)
            multiView()
        }
        if (c.url == playing?.url && engine.channel != null) items += "🔊 Son et sous-titres" to { tracks() }
        items += "🎞 Lecteur avancé (VLC, liens de secours)" to { openAdvanced(c) }
        if (BuildConfig.LOCKED && !isTv(this)) items += "📡 Caster sur un écran" to { castScreen() }
        items += "ℹ Infos de la chaîne" to { channelInfo(c) }
        items += "🙈 Masquer la chaîne" to {
            prefs.hide(Playlists.channelKey(c)); refreshAll()
            Toast.makeText(this, "🙈 Masquée. Réglages > Chaînes masquées pour la remettre.", Toast.LENGTH_LONG).show()
        }
        items += "🗑 Effacer la chaîne" to {
            AlertDialog.Builder(this).setTitle("🗑 Effacer « ${c.name} » ?")
                .setMessage("Elle disparaît de toutes les listes, même après les mises à jour des serveurs.")
                .setPositiveButton("Effacer") { _, _ ->
                    prefs.deleted = prefs.deleted + Playlists.channelKey(c); refreshAll()
                    Toast.makeText(this, "🗑 « ${c.name} » effacée", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(R.string.cancel, null).show()
        }
        items += "☑ Masquer ou effacer plusieurs chaînes…" to { hideMany(c) }
        if (!isSpecial(group)) items += "🙈 Masquer toute la catégorie « $group »" to { hideGroup(group) }
        dialog(c.name, items)
    }

    /** Liste à cocher des chaînes du groupe affiché, puis « Masquer » ou « Effacer ». */
    private fun hideMany(first: Channel) {
        val list = channelAdapter.rows
        if (list.isEmpty()) return
        val checked = BooleanArray(list.size) { list[it].url == first.url }
        fun chosen() = list.filterIndexed { i, _ -> checked[i] }.map { Playlists.channelKey(it) }
        val d = AlertDialog.Builder(this).setTitle("Cochez les chaînes")
            .setMultiChoiceItems(list.map { it.name }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("🙈 Masquer") { _, _ ->
                val k = chosen(); if (k.isEmpty()) return@setPositiveButton
                prefs.hidden = prefs.hidden + k; refreshAll()
                Toast.makeText(this, "🙈 ${k.size} chaînes masquées", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("🗑 Effacer") { _, _ ->
                val k = chosen(); if (k.isEmpty()) return@setNegativeButton
                prefs.deleted = prefs.deleted + k; refreshAll()
                Toast.makeText(this, "🗑 ${k.size} chaînes effacées", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("Tout cocher", null)
            .create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val all = !checked.all { it }
                checked.fill(all)
                for (i in checked.indices) d.listView.setItemChecked(i, all)
            }
        }
        d.show()
    }

    /** Masquer un groupe entier (depuis la colonne des groupes ou le menu d'une chaîne). */
    private fun hideGroup(g: String) {
        store.hiddenGroups = store.hiddenGroups + g
        if (group == g) group = ALL
        val fromColumn = groupList.hasFocus()
        refreshAll { if (fromColumn) { groupList.setSelection(groups.indexOf(group).coerceAtLeast(0)); groupList.requestFocus() } }
        Toast.makeText(this, "🙈 « $g » masqué. Réglages > Groupes pour le remettre.", Toast.LENGTH_LONG).show()
    }

    private fun channelInfo(c: Channel) {
        val alts = StreamUrl.alternatives(c.url).size
        AlertDialog.Builder(this).setTitle(c.name).setMessage(
            listOfNotNull(
                "Numéro : ${numbers[c.url] ?: "-"}",
                "Groupe : ${c.group}",
                c.lang.takeIf { it.isNotEmpty() }?.let { "Langues : $it" },
                "Liens : $alts",
                "Replay : " + if (Catchup.has(c)) "${Catchup.days(c)} jours" else "non",
                "Guide : " + if (Epg.progs(c).isNotEmpty()) "oui" else "non",
            ).joinToString("\n")
        ).setPositiveButton(R.string.ok, null).show()
    }

    internal fun groupMenu(g: String) {
        if (g == SEARCH) { search(); return }
        if (g == ALL || g == RECENTS || g.startsWith(SERVER)) { dialog(label(g), listOf("📅 Guide TV de ce groupe" to { openGuide() })); return }
        if (g in ProCinema.KEYS) {
            if (ProCinemaUser.CAN_ADD) dialog(label(g), listOf("➕ Ajouter un lien" to { addCinemaLink(g) }))
            return
        }
        if (isFavGroup(g)) {
            dialog(label(g), listOf(
                "↕ Ranger : déplacer une chaîne" to { (channelsOf(g).getOrNull(if (g == group) channelList.selectedItemPosition else 0) ?: channelsOf(g).firstOrNull())?.let { c -> if (g != group) selectGroup(g, focusChannels = true); moveFavorite(c) } ?: Unit },
                "📅 Guide des favoris" to { group = g; openGuide() },
            ) + (if (g == FAVS) listOf("✏ Nouvelle liste (écrire son nom)" to { writeFavName(null) })
                else listOf("✏ Renommer la liste" to { writeFavName(g.removePrefix(FAV_DIR)) }) +
                    (if (FavFolders.isCustom(g.removePrefix(FAV_DIR))) listOf("🗑 Supprimer la liste" to { deleteFavList(g.removePrefix(FAV_DIR)) }) else emptyList())))
            return
        }
        val locked = isLockedGroup(g)
        dialog(g, listOf(
            "🙈 Masquer la catégorie" to { hideGroup(g) },
            "▲ Monter le groupe" to { moveGroup(g, -1) },
            "▼ Descendre le groupe" to { moveGroup(g, +1) },
            "⤒ Mettre en premier" to { moveGroup(g, -9999) },
            (if (locked) "🔓 Déverrouiller le groupe" else "🔒 Verrouiller le groupe (code)") to { toggleLock(g) },
            "📅 Guide TV de ce groupe" to { group = g; openGuide() },
        ))
    }

    private fun moveGroup(g: String, delta: Int) {
        val visible = groups.filter { !isSpecial(it) && it !in ProCinema.KEYS }
        val names = visible.toMutableList()
        val i = names.indexOf(g); if (i < 0) return
        names.removeAt(i)
        names.add((i + delta).coerceIn(0, names.size), g)
        store.groupOrder = names + store.groupOrder.filter { it !in names }
        refreshAll()
        groupList.setSelection(groups.indexOf(g).coerceAtLeast(0))
    }

    /**
     * Ajouter aux favoris (ou changer de dossier) : le dossier qui convient est en premier,
     * OK une seule fois suffit (le sport va au Sport, les films au Cinéma).
     */
    private fun pickFolder(c: Channel) {
        val already = c.url in favs
        val best = if (already) folderOf(c) else bestFolder(c)
        val order = listOf(best) + favKeys().filter { it != best }
        fun put(key: String) {
            if (!already) {
                prefs.favorites = prefs.favorites + c.url
                favs = prefs.favorites
                store.favOrder = store.favOrder - c.url + c.url
            }
            store.favFolders = store.favFolders + (c.url to key)
            refreshGroupsKeep()
            Toast.makeText(this, "★ ${c.name} → Favoris > ${favLabel(key)}", Toast.LENGTH_SHORT).show()
        }
        dialog(if (already) "📁 ${c.name} : quelle liste ?" else "★ ${c.name} : dans quelle liste ?", order.map { k ->
            "${favIcon(k)}  ${favLabel(k)}" + (if (k == best) (if (already) "  (actuelle)" else "  (conseillée)") else "") to { put(k) }
        } + ("✏  Nouvelle liste (écrire son nom)…" to { writeFavName(null) { put(it) } }))
    }

    /**
     * Écrire le nom d'une liste de favoris : nouvelle liste (Kids, Docu…) si [key] est null,
     * sinon nouveau nom de cette liste. [done] reçoit la clé de la liste.
     */
    private fun writeFavName(key: String?, done: (String) -> Unit = {}) {
        val input = EditText(this).apply {
            setSingleLine(); hint = "Kids, Docu, Coran, Infos…"
            if (key != null) { setText(favLabel(key)); selectAll() }
        }
        AlertDialog.Builder(this)
            .setTitle(if (key == null) "✏ Nom de la nouvelle liste" else "✏ Renommer la liste")
            .setView(input)
            .setPositiveButton(R.string.ok) { _, _ ->
                val name = input.text.toString().trim().take(40)
                if (name.isEmpty()) return@setPositiveButton
                val k = key ?: store.favNames.entries.firstOrNull { FavFolders.isCustom(it.key) && it.value.equals(name, ignoreCase = true) }?.key
                    ?: FavFolders.newKey(store.favNames)
                store.favNames = store.favNames + (k to name)
                groups = withFavDirs(groups)
                showGroups()
                done(k)
            }
            .setNegativeButton(R.string.cancel, null).show()
        input.requestFocus()
    }

    /** Supprimer une liste écrite : ses chaînes restent favorites et vont dans le dossier qui convient. */
    private fun deleteFavList(key: String) {
        store.favNames = store.favNames - key
        store.favFolders = store.favFolders.filterValues { it != key }
        groups = withFavDirs(groups)
        if (group == FAV_DIR + key) group = FAVS
        showGroups()
    }

    private fun removeFavorite(c: Channel) {
        prefs.favorites = prefs.favorites - c.url
        favs = prefs.favorites
        store.favOrder = store.favOrder - c.url
        store.favFolders = store.favFolders - c.url
        refreshGroupsKeep()
    }

    // ---------- Déplacer un favori (appuyer, monter ou descendre, déposer) ----------

    /** Favori en cours de déplacement (null : aucun). */
    private var moving: Channel? = null
    private var movedByFinger = false

    /** Prend la chaîne pour la déplacer dans son dossier de favoris (ou dans « Favoris »). */
    private fun moveFavorite(c: Channel) {
        if (c.url !in favs) return
        if (listPanel.visibility != View.VISIBLE) showList()
        if (!isFavGroup(group) || channelsOf(group).none { it.url == c.url }) selectGroup(FAV_DIR + folderOf(c), focusChannels = true)
        val i = channelAdapter.rows.indexOfFirst { it.url == c.url }
        if (i < 0) return
        moving = c; movedByFinger = false
        channelAdapter.movingUrl = c.url
        channelAdapter.notifyDataSetChanged()
        channelList.setSelection(i)
        channelList.requestFocus()
        handler.removeCallbacks(pendingPreview)
        showMessage("↕ ${c.name}\n" + (if (isTv(this)) "▲ ▼ pour monter ou descendre, OK pour déposer" else "Glissez avec le doigt, lâchez pour déposer"), 5000)
    }

    /** Monte ou descend la chaîne prise (place visible tout de suite). */
    private fun moveTo(to: Int) {
        val c = moving ?: return
        val rows = channelAdapter.rows
        val from = rows.indexOfFirst { it.url == c.url }
        if (rows.isEmpty()) return
        val target = to.coerceIn(0, rows.size - 1)
        if (from < 0 || target == from) return
        channelAdapter.rows = FavFolders.move(rows, from, target)
        channelList.setSelection(target)
        groupTitle.text = "${label(group)}  ·  ↕ ${target + 1} / ${rows.size}"
    }

    /** Lâche la chaîne sans rien changer. */
    private fun cancelMove() {
        moving = null
        channelAdapter.movingUrl = null
        channelAdapter.notifyDataSetChanged()
    }

    /** Dépose la chaîne à sa nouvelle place et garde cet ordre. */
    private fun dropMove() {
        val c = moving ?: return
        moving = null
        channelAdapter.movingUrl = null
        val now = channelAdapter.rows.map { it.url }
        val all = favChannels().map { it.url }
        store.favOrder = if (group == FAVS) now else FavFolders.reorder(all, now)
        refreshGroupsKeep()
        val pos = channelAdapter.rows.indexOfFirst { it.url == c.url }
        if (pos >= 0) channelList.setSelection(pos)
        showMessage("✓ ${c.name} : ${pos + 1}ᵉ place", 2000)
    }

    /** Doigt : la chaîne prise suit le doigt, lâcher la dépose (sans bouger : menu de la chaîne). */
    private fun onMoveTouch(e: MotionEvent): Boolean {
        val c = moving ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val y = e.y.toInt()
                var pos = channelList.pointToPosition(e.x.toInt().coerceIn(1, (channelList.width - 1).coerceAtLeast(1)), y)
                val edge = dp(48)
                if (y < edge && channelList.firstVisiblePosition > 0) pos = channelList.firstVisiblePosition - 1
                if (y > channelList.height - edge && channelList.lastVisiblePosition < channelAdapter.count - 1) pos = channelList.lastVisiblePosition + 1
                val from = channelAdapter.rows.indexOfFirst { it.url == c.url }
                if (pos != android.widget.AdapterView.INVALID_POSITION && pos != from) {
                    movedByFinger = true
                    val first = channelList.firstVisiblePosition
                    val top = channelList.getChildAt(0)?.top ?: 0
                    channelAdapter.rows = FavFolders.move(channelAdapter.rows, from, pos)
                    // La liste reste où elle est (pas de saut), sauf au bord : elle défile.
                    if (y < edge || y > channelList.height - edge) channelList.setSelection(pos) else channelList.setSelectionFromTop(first, top)
                    groupTitle.text = "${label(group)}  ·  ↕ ${pos + 1} / ${channelAdapter.count}"
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (movedByFinger) dropMove()
                else { moving = null; channelAdapter.movingUrl = null; channelAdapter.notifyDataSetChanged(); if (e.actionMasked == MotionEvent.ACTION_UP) channelMenu(c) }
            }
        }
        return true
    }

    private fun refreshGroupsKeep() {
        val keep = channelList.selectedItemPosition
        selectGroup(group, focusChannels = false)
        if (keep >= 0) channelList.setSelection(keep.coerceAtMost(channelAdapter.count - 1).coerceAtLeast(0))
    }


    // ---------- Replay, programmes, enregistrement ----------

    private fun replayList(c: Channel) {
        val now = System.currentTimeMillis()
        val past = Epg.shifted(Epg.progs(c)).filter { Catchup.available(c, it, now) }.sortedByDescending { it.start }.take(200)
        if (past.isEmpty()) {
            // Pas de guide : revenir de 1 à 6 heures en arrière.
            val hours = (1..6).map { h -> Prog(now - h * 3_600_000L, now - (h - 1) * 3_600_000L, "Il y a $h h") }
            dialog("⏪ ${c.name}", hours.map { p -> "${EpgText.hm(p.start)}  ${p.title}" to { playReplay(c, p) } })
            return
        }
        dialog("⏪ ${c.name}", past.map { p -> "${EpgText.day(p.start)} ${EpgText.hm(p.start)}  ${Epg.title(p)}" to { playReplay(c, p) } })
    }

    private fun playReplay(c: Channel, p: Prog) {
        val url = Catchup.url(c, p) ?: run { Toast.makeText(this, "Pas de replay sur cette chaîne", Toast.LENGTH_LONG).show(); return }
        if (p.adult) { cutAdult(); return }
        val replay = c.copy(name = "⏪ ${c.name} · ${Epg.title(p)} (${EpgText.hm(p.start)})", url = url, catchup = "", catchupSource = "")
        engine.stop(); resumeOnReturn = true
        startActivity(PlayerActivity.intent(this, listOf(replay), 0, replay = true))
    }

    private fun upcoming(c: Channel) {
        val now = System.currentTimeMillis()
        val next = Epg.shifted(Epg.progs(c)).filter { it.stop > now && !it.adult }.take(60)
        if (next.isEmpty()) { Toast.makeText(this, "Pas de guide pour cette chaîne", Toast.LENGTH_LONG).show(); return }
        dialog("🗓 ${c.name}", next.map { p ->
            "${EpgText.day(p.start)} ${EpgText.span(p)}  ${Epg.title(p)}" to {
                val on = prefs.reminders.any { it.url == c.url && it.start == p.start }
                dialog(Epg.title(p), listOfNotNull(
                    if (p.isOn(now)) "▶ Regarder" to { play(c) } else null,
                    if (p.start > now) (if (on) "🔕 Retirer le rappel" else "🔔 Me le rappeler") to { toggleReminder(c, p) } else null,
                    "⏺ Enregistrer cette émission" to { scheduleRecord(c, p.start.coerceAtLeast(now), p.stop + 2 * 60_000L, Epg.title(p)) },
                ))
            }
        })
    }

    private fun toggleReminder(c: Channel, p: Prog) {
        val list = prefs.reminders
        val on = list.any { it.url == c.url && it.start == p.start }
        prefs.reminders = if (on) list.filterNot { it.url == c.url && it.start == p.start } else list + Reminder(c.url, c.name, c.tvgId, Epg.title(p), p.start)
        Toast.makeText(this, if (on) "Rappel retiré" else "🔔 Rappel : ${EpgText.day(p.start)} ${EpgText.hm(p.start)}", Toast.LENGTH_LONG).show()
    }

    fun recordMenu(c: Channel) {
        val now = System.currentTimeMillis()
        val cur = Epg.nowNext(c).first
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (cur != null && !cur.adult) items += "⏺ Jusqu'à la fin de « ${Epg.title(cur)} » (${EpgText.hm(cur.stop)})" to { scheduleRecord(c, now, cur.stop + 2 * 60_000L, Epg.title(cur)) }
        listOf(30, 60, 120, 180).forEach { m -> items += "⏺ ${if (m < 60) "$m min" else "${m / 60} h"}" to { scheduleRecord(c, now, now + m * 60_000L, "") } }
        items += "🗓 Programmer une émission du guide" to { upcoming(c) }
        items += "⏰ Programmer à une heure précise" to { recordAt(c) }
        store.schedules.filter { it.url == c.url && Recorder.running.containsKey(it.id) }.forEach { j ->
            items += "⏹ Arrêter l'enregistrement en cours" to { RecordService.stop(this, j.id) }
        }
        dialog("⏺ ${c.name}", items)
    }

    private fun recordAt(c: Channel) {
        val cal = java.util.Calendar.getInstance()
        android.app.TimePickerDialog(this, { _, h, m ->
            val start = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, h); set(java.util.Calendar.MINUTE, m); set(java.util.Calendar.SECOND, 0)
                if (timeInMillis < System.currentTimeMillis() - 60_000) add(java.util.Calendar.DAY_OF_MONTH, 1)
            }.timeInMillis
            val durations = listOf(30, 60, 90, 120, 180, 240)
            dialog("Durée", durations.map { d -> "${d / 60} h ${(d % 60).toString().padStart(2, '0')}" to { scheduleRecord(c, start, start + d * 60_000L, "") } })
        }, cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE), true).show()
    }

    private fun scheduleRecord(c: Channel, start: Long, stop: Long, title: String) {
        if (Playlists.isAdult(c)) { cutAdult(); return }
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 3)
        val job = Recorder.Job("r" + System.nanoTime().toString(36), c.name, c.url, title, start, stop)
        Recorder.schedule(this, job)
        val now = System.currentTimeMillis()
        Toast.makeText(
            this,
            if (start <= now + 5_000) "⏺ Enregistrement lancé jusqu'à ${EpgText.hm(stop)}" else "⏰ Enregistrement programmé : ${EpgText.day(start)} ${EpgText.hm(start)} – ${EpgText.hm(stop)}",
            Toast.LENGTH_LONG,
        ).show()
    }

    fun recordings() {
        hideList(); hideMenu()
        val files = Recorder.files(this)
        val jobs = store.schedules
        val items = mutableListOf<Pair<String, () -> Unit>>()
        jobs.forEach { j ->
            val run = Recorder.running.containsKey(j.id)
            items += (if (run) "⏺ EN COURS  " else "⏰ ") + "${j.channel} ${j.title}  ${EpgText.day(j.start)} ${EpgText.hm(j.start)}–${EpgText.hm(j.stop)}" to {
                dialog(j.channel, listOf((if (run) "⏹ Arrêter" else "✖ Annuler") to { Recorder.cancel(this, j); recordings() }))
            }
        }
        files.forEach { f ->
            val mb = f.length() / 1_048_576
            items += "🎞 ${f.nameWithoutExtension}  ($mb Mo)" to {
                dialog(f.nameWithoutExtension, listOf(
                    "▶ Regarder" to {
                        engine.stop(); resumeOnReturn = true
                        startActivity(PlayerActivity.intent(this, listOf(Channel(f.nameWithoutExtension, Uri.fromFile(f).toString(), group = "Enregistrements")), 0, replay = true))
                    },
                    "🗑 Supprimer" to {
                        AlertDialog.Builder(this).setTitle(f.nameWithoutExtension).setMessage("Supprimer cet enregistrement ?")
                            .setPositiveButton("Supprimer") { _, _ -> f.delete(); recordings() }
                            .setNegativeButton(R.string.cancel, null).show()
                    },
                ))
            }
        }
        if (items.isEmpty()) {
            AlertDialog.Builder(this).setTitle("⏺ Enregistrements")
                .setMessage("Aucun enregistrement.\nPour enregistrer : appui long (ou Menu) sur une chaîne > ⏺ Enregistrer.")
                .setPositiveButton(R.string.ok, null).show()
            return
        }
        dialog("⏺ Enregistrements", items)
    }

    // ---------- Son et sous-titres ----------

    private fun tracks() {
        val p = engine.player
        val items = mutableListOf<Pair<String, () -> Unit>>()
        p.currentTracks.groups.forEach { g ->
            val type = g.type
            if (type != androidx.media3.common.C.TRACK_TYPE_AUDIO && type != androidx.media3.common.C.TRACK_TYPE_TEXT) return@forEach
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                val name = (if (type == androidx.media3.common.C.TRACK_TYPE_AUDIO) "🔊 " else "💬 ") +
                    (f.language?.let { Lang.name(it) } ?: f.label ?: "Piste ${i + 1}") + (if (g.isTrackSelected(i)) "  ✓" else "")
                items += name to {
                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(type, false)
                        .setOverrideForType(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, i))
                        .build()
                }
            }
        }
        items += "💬 Sans sous-titres" to {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, true).build()
        }
        items += "⛶ Format de l'image" to {
            val modes = listOf("Adapter" to AspectRatioFrameLayout.RESIZE_MODE_FIT, "Remplir" to AspectRatioFrameLayout.RESIZE_MODE_ZOOM, "Étirer" to AspectRatioFrameLayout.RESIZE_MODE_FILL)
            dialog("Format", modes.map { (n, m) -> n to { playerView.resizeMode = m } })
        }
        dialog("Son et image", items)
    }

    // ---------- Écrans ----------

    private fun openGuide(url: String? = null) {
        hideMenu(); hideList()
        if (all.isEmpty()) { showMessage("Aucune chaîne pour le guide.", 3000); return }
        Current.channels = all
        val cat = when (group) { ALL -> GuideActivity.ALL; FAVS, in favDirs() -> GuideActivity.FAVS; RECENTS -> GuideActivity.RECENTS; else -> group }
        engine.stop(); resumeOnReturn = true
        GuideActivity.open(this, cat, url ?: playing?.url)
    }

    private fun vod() {
        val shelves = prefs.vodShelves
        // Films et séries venus des playlists : rangés dans leurs groupes, après les chaînes en direct.
        val movieG = groups.firstOrNull { it.startsWith(ProGroups.MOVIE_PREFIX) }
        val seriesG = groups.firstOrNull { it.startsWith(ProGroups.SERIES_PREFIX) }
        // Rubriques du bas de la liste (Cinéma français, Cinéma anglais, Séries, Reportages).
        val bottom = ProCinema.SHELVES.map { s ->
            "${s.icon}  ${s.label}" to { showList(); selectGroup(s.key, focusChannels = false); groupList.setSelection(groups.indexOf(s.key).coerceAtLeast(0)); groupList.requestFocus(); Unit }
        }
        val items = bottom + shelves.map { s -> "${s.icon}  ${s.name}" to { engine.stop(); resumeOnReturn = true; VodActivity.open(this, s.id) } } +
            listOfNotNull(
                movieG?.let { g -> "🎬  Films des playlists" to { showList(); selectGroup(g, focusChannels = false); groupList.setSelection(groups.indexOf(g)); groupList.requestFocus(); Unit } },
                seriesG?.let { g -> "🎞  Séries des playlists" to { showList(); selectGroup(g, focusChannels = false); groupList.setSelection(groups.indexOf(g)); groupList.requestFocus(); Unit } },
            )
        if (items.isEmpty()) { showMessage(if (BuildConfig.LOCKED) "Aucun film ni série dans les listes." else "Ajoutez d'abord un serveur (Xtream) dans Playlists.", 4000); return }
        Current.channels = all
        dialog("🎬 Films et séries", items)
    }

    private fun multiView() {
        if (all.isEmpty()) { showMessage("Aucune chaîne.", 3000); return }
        Current.channels = all
        engine.stop(); resumeOnReturn = true
        startActivity(Intent(this, MultiViewActivity::class.java))
    }

    /** Index de recherche (texte simplifié de chaque chaîne), refait quand les chaînes changent. */
    private var searchCache: Pair<Map<String, List<Channel>>, List<Pair<Channel, String>>>? = null
    private var lastQuery = ""

    private fun searchIndex(): List<Pair<Channel, String>> {
        val src = byGroup
        searchCache?.takeIf { it.first === src }?.let { return it.second }
        // Chaînes en direct d'abord, puis films et séries ; aussi celles des groupes masqués.
        val seen = HashSet<String>()
        val idx = ArrayList<Pair<Channel, String>>()
        for (c in all) if (seen.add(c.url)) idx += c to ProGroups.fold(c.name + " | " + c.group)
        for (l in src.values) for (c in l) if (seen.add(c.url)) idx += c to ProGroups.fold(c.name + " | " + c.group)
        searchCache = src to idx
        return idx
    }

    private suspend fun find(text: String): List<Channel> {
        val ctx = kotlin.coroutines.coroutineContext
        val q = ProGroups.Query(text)
        if (q.isEmpty) return emptyList()
        val idx = searchIndex()
        val out = ArrayList<Channel>()
        for ((n, p) in idx.withIndex()) {
            if (n % 2000 == 0) ctx.ensureActive()
            if (q.matches(p.second)) { out += p.first; if (out.size >= 3000) break }
        }
        // Émission en cours ou suivante (guide TV) : chaînes en direct.
        if (out.size < 3000 && text.trim().length >= 3) {
            val have = out.mapTo(HashSet()) { it.url }
            if (Epg.data.isNotEmpty()) for ((n, c) in all.withIndex()) {
                if (n % 500 == 0) ctx.ensureActive()
                if (c.url !in have && runCatching { Epg.matches(c, text.trim()) }.getOrDefault(false)) { out += c; if (out.size >= 3000) break }
            }
        }
        return out
    }

    /**
     * Recherche dans toutes les chaînes chargées (direct, films, séries, groupes masqués compris) :
     * résultats à mesure qu'on tape, sans accents ni majuscules, par nom, groupe ou émission.
     */
    private fun search() {
        val results = ProUi.ChannelAdapter(this, { numbers[it.url] ?: 0 }, { store.showNumbers }) { c -> if (c.url in favs) "★ " else "" }
        val count = ProUi.text(this, 14f, ProUi.GOLD).apply { setPadding(dp(4), dp(6), dp(4), dp(6)) }
        val input = EditText(this).apply {
            hint = "Nom de chaîne, groupe ou émission"
            setSingleLine()
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setText(lastQuery)
            setSelection(text.length)
        }
        val list = ListView(this).apply { adapter = results; isFocusable = true }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(input)
            addView(count)
            addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.55f).toInt()))
        }
        val d = AlertDialog.Builder(this).setTitle("🔍 Rechercher  ·  ${searchTotal()} chaînes").setView(box)
            .setNegativeButton("Fermer", null).create()
        var job: kotlinx.coroutines.Job? = null
        fun run(now: Boolean) {
            val q = input.text.toString()
            lastQuery = q
            job?.cancel()
            if (q.isBlank()) { results.rows = emptyList(); count.text = "Tapez quelques lettres (ex. bein, canal algerie, mbc 2)"; return }
            job = lifecycleScope.launch {
                if (!now) kotlinx.coroutines.delay(300)
                count.text = "Recherche…"
                val r = try { withContext(Dispatchers.Default) { find(q) } }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { emptyList() }
                results.rows = r
                count.text = when {
                    r.isEmpty() -> "Rien trouvé pour « ${q.trim()} »"
                    r.size >= 3000 -> "Plus de 3000 résultats : précisez"
                    else -> "${r.size} résultat(s)  ·  OK pour regarder, appui long pour le menu"
                }
            }
        }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) = run(false)
        })
        input.setOnEditorActionListener { _, _, _ -> run(true); list.requestFocus(); true }
        list.setOnItemClickListener { _, _, pos, _ -> results.rows.getOrNull(pos)?.let { d.dismiss(); play(it) } }
        list.setOnItemLongClickListener { _, _, pos, _ -> results.rows.getOrNull(pos)?.let { channelMenu(it) }; true }
        d.setOnDismissListener { job?.cancel() }
        d.show()
        run(true)
    }

    private fun searchTotal(): Int = byGroup.values.sumOf { it.size }

    // ---------- Playlists ----------

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { importFile(it) } }
    private var pickForBackup = false

    /** Playlists : rubrique « Playlists » des réglages, ouverte directement sur la liste. */
    fun playlistsMenu() = settingsPanel.show(0, focusRight = true)

    private fun ago(t: Long): String {
        if (t == 0L) return "jamais"
        val m = (System.currentTimeMillis() - t) / 60_000
        return when { m < 1 -> "à l'instant"; m < 60 -> "il y a $m min"; m < 1440 -> "il y a ${m / 60} h"; else -> "il y a ${m / 1440} j" }
    }

    private fun playlistEntries(): List<ProSettings.Entry> {
        val list = store.playlists
        val out = mutableListOf<ProSettings.Entry>()
        // Mondiva IPTV Pro : listes fournies seulement, pas d'ajout de serveur, de lien ni de QR code.
        if (!BuildConfig.LOCKED) {
            out += ProSettings.Entry(R.drawable.ic_s_add, "Ajouter une playlist", "Lien M3U, serveur Xtream, fichier") { addPlaylist() }
            out += ProSettings.Entry(R.drawable.ic_s_phone, "Envoyer depuis le téléphone", "QR code") { phoneSend() }
        }
        // Listes en panne (aucune chaîne + erreur au dernier essai) : rangées dans un seul dossier, jamais effacées.
        val broken = list.filter { isBroken(it) }
        list.filterNot { isBroken(it) }.forEach { p ->
            val n = lists[p.id]?.size ?: 0
            out += ProSettings.Entry(
                if (!p.enabled) R.drawable.ic_s_off else if (n == 0) R.drawable.ic_s_loading else R.drawable.ic_s_check,
                p.name,
                if (!p.enabled) "Désactivée" else "$n chaînes · mise à jour ${ago(store.loadedAt(p.id))}",
                page = { playlistPage(p.id) },
            )
        }
        if (broken.isNotEmpty()) out += ProSettings.Entry(R.drawable.ic_s_warn, "Listes en panne", "${broken.size} liste(s) sans réponse", page = { brokenPage() })
        out += ProSettings.Entry(R.drawable.ic_s_update, "Tout mettre à jour maintenant") { refreshPlaylists(force = true); Toast.makeText(this, "Mise à jour des playlists…", Toast.LENGTH_SHORT).show() }
        out += ProSettings.Entry(R.drawable.ic_s_globe, "Chercher de nouvelles listes") { catalogue() }
        if (!BuildConfig.LOCKED) out += ProSettings.Entry(R.drawable.ic_s_import, "Importer", "TV Libre, TiviMate, fichier") { importMenu() }
        if (list.isNotEmpty()) out += ProSettings.Entry(R.drawable.ic_s_delete, "Effacer des serveurs", "Morts ou inutiles", danger = true) { deleteServers() }
        return out
    }

    private fun brokenPage() = ProSettings.Page("Listes en panne") {
        val broken = store.playlists.filter { isBroken(it) }
        listOf(
            ProSettings.Entry(R.drawable.ic_s_update, "Réessayer les ${broken.size} listes") { broken.forEach { p -> refreshPlaylists(force = true, only = p.id) } },
            ProSettings.Entry(R.drawable.ic_s_delete, "Effacer des listes en panne", danger = true) { deleteServers() },
        ) + broken.map { p -> ProSettings.Entry(R.drawable.ic_s_warn, p.name, store.lastError(p.id).take(60), page = { playlistPage(p.id) }) }
    }

    /** Liste activée qui n'a donné aucune chaîne au dernier essai (erreur notée). */
    private fun isBroken(p: ProStore.Playlist) = p.enabled && lists[p.id].isNullOrEmpty() && store.lastError(p.id).isNotEmpty() && !loading

    /**
     * Effacer plusieurs serveurs d'un coup : ❌ (sans chaîne) en tête, « Cocher les ❌ » les coche
     * tous ; rien n'est effacé sans « Effacer ». L'import depuis TV Libre ne les remet pas.
     */
    private fun deleteServers() {
        val list = store.playlists.sortedByDescending { it.enabled && lists[it.id].isNullOrEmpty() }
        if (list.isEmpty()) return
        fun dead(p: ProStore.Playlist) = p.enabled && lists[p.id].isNullOrEmpty()
        val labels = list.map { p -> "${if (dead(p)) "❌" else "✅"} ${p.name}  (${lists[p.id]?.size ?: 0})" }.toTypedArray()
        val checked = BooleanArray(list.size)
        val d = AlertDialog.Builder(this).setTitle("🗑 Effacer des serveurs")
            .setMultiChoiceItems(labels, checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("🗑 Effacer") { _, _ ->
                val chosen = list.filterIndexed { i, _ -> checked[i] }
                if (chosen.isEmpty()) return@setPositiveButton
                AlertDialog.Builder(this).setTitle("Effacer ${chosen.size} serveur(s) ?")
                    .setMessage(chosen.joinToString("\n") { it.name }.take(1500))
                    .setPositiveButton("Effacer") { _, _ ->
                        chosen.forEach { p -> store.remove(p.id); lists.remove(p.id) }
                        refreshAll()
                        Toast.makeText(this, "🗑 ${chosen.size} serveur(s) effacé(s)", Toast.LENGTH_LONG).show()
                    }
                    .setNegativeButton(R.string.cancel, null).show()
            }
            .setNeutralButton("Cocher les ❌", null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                list.forEachIndexed { i, p -> if (dead(p)) { checked[i] = true; d.listView.setItemChecked(i, true) } }
            }
        }
        d.show()
    }

    // ---------- Envoi depuis le téléphone (QR code) ----------

    private fun phoneSend() {
        if (BuildConfig.LOCKED) return
        PhoneSendDialog.show(this, "📱 Envoyer depuis le téléphone", export = { M3uParser.write(all) }) { item ->
            when (item) {
                is PhoneSend.Item.Link -> { addFromText(item.text, item.name); "🔗 Lien reçu" }
                is PhoneSend.Item.Xtream -> {
                    val s = ProStore.normalize(item.server)
                    if (!s.startsWith("http")) "❌ Serveur Xtream non reconnu"
                    else { addUrl(Xtream.m3uUrl(Xtream.Code(Xtream.base(s), item.user, item.pass)), item.name); "🔑 Compte Xtream reçu : ${Playlists.host(s)}" }
                }
                is PhoneSend.Item.Upload -> receiveFile(item.file, item.name)
            }
        }
    }

    /** Fichier reçu du téléphone : vidéo gardée dans « Mes liens », ou liste gardée comme playlist. */
    private fun receiveFile(f: File, name: String): String {
        if (BuildConfig.LOCKED) { f.delete(); return "" }
        val title = name.substringBeforeLast('.').ifBlank { name }.take(40)
        if (PhoneSend.isVideo(f)) {
            val dest = File(File(store.dir, "videos").apply { mkdirs() }, f.name)
            if (!f.renameTo(dest)) { f.copyTo(dest, overwrite = true); f.delete() }
            store.addSingle(title, Uri.fromFile(dest).toString())
            refreshAll(); refreshPlaylists(force = true, only = ProStore.LINKS_ID)
            return "🎬 $title : dans Mes liens (${PhoneSend.human(dest.length())})"
        }
        val p = store.adoptFile(title, f)
        refreshAll(); refreshPlaylists(force = true, only = p.id)
        return "📄 $title : ajoutée aux playlists, chargement…"
    }

    /**
     * Listes gratuites publiées sur GitHub (fichier playlists/catalogue.txt du dépôt) :
     * de nouvelles listes arrivent sans mise à jour de l'appli.
     */
    private fun catalogue() {
        showMessage("Recherche de nouvelles listes…")
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { Loader.download(CATALOGUE_URL) }.getOrNull() }
            message.visibility = View.GONE
            val entries = (text ?: CATALOGUE_FALLBACK).lines().map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") && '|' in it }
                .map { it.substringBefore('|').trim() to it.substringAfter('|').trim() }
                .filter { (n, u) -> u.startsWith("http") && !Playlists.isAdultText(n) && !Playlists.isAdultUrl(u) }
            val have = store.playlists.map { it.url }.toSet()
            val fresh = entries.filter { it.second !in have }
            if (fresh.isEmpty()) { Toast.makeText(this@ProActivity, "Vous avez déjà toutes les listes proposées.", Toast.LENGTH_LONG).show(); return@launch }
            val checked = BooleanArray(fresh.size)
            AlertDialog.Builder(this@ProActivity).setTitle("🌐 Nouvelles listes (${fresh.size})")
                .setMultiChoiceItems(fresh.map { it.first }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
                .setPositiveButton("Ajouter") { _, _ ->
                    var n = 0
                    fresh.forEachIndexed { i, (name, url) ->
                        if (checked[i]) { store.syncRemoved = store.syncRemoved - ChannelSync.hash(url); store.add(ProStore.Playlist(ProStore.CATALOGUE_PREFIX + store.newId() + i, name, url, autoHours = 24)); n++ }
                    }
                    if (n > 0) { Toast.makeText(this@ProActivity, "$n liste(s) ajoutée(s). Chargement…", Toast.LENGTH_LONG).show(); refreshAll(); refreshPlaylists(force = true) }
                }
                .setNegativeButton(R.string.cancel, null).show()
        }
    }

    private fun playlistPage(id: String): ProSettings.Page {
        val autos = listOf(0 to "Jamais (à la demande)", 3 to "Toutes les 3 h", 6 to "Toutes les 6 h", 12 to "Toutes les 12 h", 24 to "Chaque jour", 168 to "Chaque semaine")
        val name = store.playlists.firstOrNull { it.id == id }?.name ?: ""
        return ProSettings.Page(name) page@{
            val p = store.playlists.firstOrNull { it.id == id } ?: return@page emptyList()
            val n = lists[p.id]?.size ?: 0
            val err = store.lastError(p.id)
            listOf(
                ProSettings.Entry(R.drawable.ic_s_check, "Activée", if (err.isNotEmpty() && n == 0) "⚠ $err" else "$n chaînes", toggle = p.enabled) {
                    store.update(p.copy(enabled = !p.enabled)); refreshAll(); if (!p.enabled) refreshPlaylists(false, p.id)
                },
                ProSettings.Entry(R.drawable.ic_s_update, "Mettre à jour", "Dernière mise à jour : ${ago(store.loadedAt(p.id))}") { refreshPlaylists(force = true, only = p.id); Toast.makeText(this, "Mise à jour de « ${p.name} »…", Toast.LENGTH_SHORT).show() },
                ProSettings.Entry(R.drawable.ic_s_rename, "Nom", p.name) { askText("Nom", p.name) { store.update(p.copy(name = it)); settingsPanel.refresh() } },
                ProSettings.Entry(R.drawable.ic_s_timer, "Mise à jour automatique", autos.firstOrNull { it.first == p.autoHours }?.second ?: "${p.autoHours} h") {
                    dialog("Mise à jour automatique", autos.map { (h, l) -> l to { store.update(p.copy(autoHours = h)) } })
                },
                ProSettings.Entry(R.drawable.ic_s_guide, "Guide TV (EPG)", p.epg.ifBlank { "Automatique" }) { if (!BuildConfig.LOCKED) askText("Lien XMLTV (vide = automatique)", p.epg) { store.update(p.copy(epg = it)); refreshEpg(true); settingsPanel.refresh() } },
                ProSettings.Entry(R.drawable.ic_s_delete, "Supprimer la playlist", danger = true) {
                    AlertDialog.Builder(this).setTitle(p.name).setMessage("Supprimer cette playlist de ${getString(R.string.app_name)} ?")
                        .setPositiveButton("Supprimer") { _, _ -> store.remove(p.id); lists.remove(p.id); refreshAll(); settingsPanel.back() }
                        .setNegativeButton(R.string.cancel, null).show()
                },
            )
        }
    }

    private fun askText(title: String, value: String, ok: (String) -> Unit) {
        val input = EditText(this).apply { setText(value); setSingleLine() }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton(R.string.ok) { _, _ -> ok(input.text.toString().trim()) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /** Un seul champ : on y colle n'importe quoi (M3U, Xtream, message Smarters, lien de chaîne). */
    fun addPlaylist() {
        if (BuildConfig.LOCKED) return
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val link = EditText(this).apply {
            hint = "Colle ici le lien, le code Xtream / Smarters ou plusieurs liens"
            minLines = 2; maxLines = 6
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_VARIATION_URI
        }
        val name = EditText(this).apply { hint = "Nom (facultatif)"; setSingleLine() }
        box.addView(link); box.addView(name)
        val clip = (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip
            ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        AlertDialog.Builder(this).setTitle("➕ Ajouter").setView(box)
            .setPositiveButton("Ajouter") { _, _ -> addFromText(link.text.toString(), name.text.toString().trim()) }
            .setNeutralButton("Xtream (3 cases)") { _, _ -> addXtream() }
            .setNegativeButton(if (clip.isNotBlank()) "Coller" else "Fichier…") { _, _ ->
                if (clip.isNotBlank()) addFromText(clip, "") else { pickForBackup = false; pickFile.launch(arrayOf("*/*")) }
            }
            .show()
    }

    private fun addXtream() {
        if (BuildConfig.LOCKED) return
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        fun field(h: String, pass: Boolean = false) = EditText(this).apply {
            hint = h; setSingleLine()
            if (pass) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }.also { box.addView(it) }
        val server = field("Serveur (ex. http://serveur.com:8080)")
        val user = field("Identifiant")
        val pass = field("Mot de passe", true)
        val name = field("Nom (facultatif)")
        AlertDialog.Builder(this).setTitle("Xtream Codes").setView(box)
            .setPositiveButton("Ajouter") { _, _ ->
                val s = ProStore.normalize(server.text.toString())
                if (!s.startsWith("http") || user.text.isBlank() || pass.text.isBlank()) { Toast.makeText(this, "Serveur, identifiant et mot de passe sont nécessaires", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                val url = Xtream.m3uUrl(Xtream.Code(Xtream.base(s), user.text.toString().trim(), pass.text.toString().trim()))
                addUrl(url, name.text.toString().trim())
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /** Texte collé -> playlists (un ou plusieurs liens, code Xtream, lien de chaîne seule). */
    fun addFromText(text: String, name: String) {
        if (BuildConfig.LOCKED) return
        val t = text.trim()
        if (t.isEmpty()) return
        // Une playlist entière collée (#EXTM3U…) : gardée comme fichier.
        if (t.startsWith("#EXTM3U", true) || M3uParser.parse(t).size >= 2) {
            val p = store.addFile(name.ifBlank { "Ma liste" }, t)
            refreshAll(); refreshPlaylists(force = true, only = p.id); return
        }
        Xtream.parse(t)?.let { addUrl(Xtream.m3uUrl(it), name); return }
        val found = Regex("""[a-zA-Z][a-zA-Z0-9+.-]*://[^\s`'"<>]+""").findAll(t).map { it.value }.toList()
        val lines = t.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val links = when {
            found.size > 1 -> found
            lines.size > 1 && lines.all { ProStore.normalize(it).let { u -> "://" in u && '.' in u } } -> lines
            else -> listOf(t) // un seul lien, même mal tapé : nettoyé dans addUrl
        }
        links.forEach { addUrl(it, if (links.size == 1) name else "") }
    }

    private fun addUrl(raw: String, name: String) {
        if (BuildConfig.LOCKED) return
        val url = ProStore.normalize(raw)
        if (Playlists.isAdultUrl(url) || Playlists.isAdultText(name)) { Toast.makeText(this, "⛔ Contenu pour adultes interdit.", Toast.LENGTH_LONG).show(); return }
        // Chaîne seule (rtmp, udp, .ts, .mp4…) : dans « Mes liens ».
        val path = url.substringBefore('?').substringBefore('|').lowercase()
        val direct = StreamUrl.vlcOnly(url) || Regex("""\.(ts|mp4|mkv|flv|mov|mpd|webm|mp3|aac)$""").containsMatchIn(path) ||
            (Xtream.fromUrl(url) != null && "/live/" in path || "/movie/" in path)
        if (direct) {
            val n = name.ifBlank { ProStore.guessName(url) }
            store.addSingle(n, url)
            afterLoad = { (byUrl[url] ?: Channel(n, url, group = "Mes liens")).let { if (!isFinishing) play(it) } }
            refreshAll(); refreshPlaylists(force = true, only = ProStore.LINKS_ID)
            Toast.makeText(this, "✅ Chaîne acceptée : $n (Mes liens). Ouverture…", Toast.LENGTH_LONG).show()
            return
        }
        if (!url.startsWith("http", true)) { Toast.makeText(this, "Lien non reconnu : $raw", Toast.LENGTH_LONG).show(); return }
        val p = ProStore.Playlist(store.newId(), name.ifBlank { ProStore.guessName(url) }, url, autoHours = if (Xtream.fromUrl(url) != null) 12 else 24)
        store.add(p)
        Toast.makeText(this, "Lien accepté : ${p.name}. Téléchargement des chaînes…", Toast.LENGTH_LONG).show()
        refreshAll()
        val id = store.playlists.firstOrNull { it.url == url }?.id ?: p.id
        afterLoad = { showAdded(p.name, id) }
        refreshPlaylists(force = true, only = id)
    }

    /** Après l'ajout d'un lien : accepté (chaînes par catégorie et par pays) ou refusé. */
    private fun showAdded(name: String, id: String) {
        if (isFinishing) return
        val list = lists[id].orEmpty()
        if (list.isEmpty()) {
            AlertDialog.Builder(this).setTitle("❌ Lien refusé : $name")
                .setMessage("Aucune chaîne reçue de ce lien (serveur hors ligne, identifiant ou mot de passe faux, ou ce n'est pas une liste).")
                .setPositiveButton(R.string.ok, null).show()
            return
        }
        AlertDialog.Builder(this).setTitle("✅ Lien accepté : $name")
            .setMessage(Countries.summary(list))
            // Aller directement sur la chaîne pour voir qu'elle marche.
            .setPositiveButton("▶ Regarder") { _, _ -> (byUrl[list[0].url] ?: list[0]).let { play(it) } }
            .setNegativeButton(R.string.ok, null).show()
    }

    // ---------- Import ----------

    private fun importMenu() {
        if (BuildConfig.LOCKED) return
        dialog("📥 Importer", listOf(
            "📺 Tout importer de TV Libre (serveurs, Xtream, playlists, mes liens)" to { importAll(silent = false) },
            "💾 Sauvegarde TiviMate (ou autre lecteur)" to { pickForBackup = true; pickFile.launch(arrayOf("*/*")) },
            "🔗 Lien de ma liste TiviMate" to { addPlaylist() },
            "📄 Fichier M3U de l'appareil" to { pickForBackup = false; pickFile.launch(arrayOf("*/*")) },
        ))
    }

    /** Lit tout ce que j'ai ajouté dans TV Libre sur cet appareil (null : TV Libre absente ou ancienne). */
    private fun readTvLibre(): Transfer.Data? = runCatching {
        contentResolver.openInputStream(Uri.parse(Transfer.URI))?.use { Transfer.decode(it.readBytes().toString(Charsets.UTF_8)) }
    }.getOrNull()

    /** À faire une fois toutes les playlists chargées. */
    private var afterLoad: (() -> Unit)? = null

    /**
     * Importe d'un coup tous mes serveurs, codes Xtream, playlists, mes liens et mes playlists 📝
     * de TV Libre. Fait à chaque ouverture et toutes les 30 min : un ajout dans TV Libre arrive ici.
     */
    private fun importAll(silent: Boolean) {
        if (BuildConfig.LOCKED) { refreshPlaylists(force = false); return }
        lifecycleScope.launch {
            val d = withContext(Dispatchers.IO) { readTvLibre() }
            if (isFinishing) return@launch
            if (d == null) {
                if (silent) refreshPlaylists(force = false) else importTvLibre()
                return@launch
            }
            val m = withContext(Dispatchers.IO) { store.merge(d) }
            if (m.added > 0 || m.filesUpdated > 0) {
                Toast.makeText(this@ProActivity, "📺 TV Libre : ${m.added} serveurs / playlists ajoutés. Chargement…", Toast.LENGTH_LONG).show()
            }
            if (!silent) {
                showMessage("TV Libre : ${d.playlists.size + d.files.size} sources. Chargement des chaînes…", 8000)
                afterLoad = {
                    AlertDialog.Builder(this@ProActivity)
                        .setTitle("✅ TV Libre importée")
                        .setMessage("${d.playlists.size} serveurs et playlists, ${d.files.size} listes (mes liens, 📝).\n" +
                            "${getString(R.string.app_name)} : ${store.playlists.count { it.enabled }} playlists, ${all.size} chaînes.")
                        .setPositiveButton(R.string.ok, null).show()
                }
            }
            refreshPlaylists(force = false)
        }
    }

    /** TV Libre met toutes ses chaînes (et serveurs) à disposition sur la box : 127.0.0.1:8089. */
    private fun importTvLibre() {
        if (BuildConfig.LOCKED) return
        val existing = store.playlists.firstOrNull { it.url == ProStore.TV_LIBRE_LOCAL }
        if (existing == null) store.add(ProStore.Playlist("tvlibre", "TV Libre (mes chaînes, mes serveurs)", ProStore.TV_LIBRE_LOCAL, autoHours = 6))
        else if (!existing.enabled) store.update(existing.copy(enabled = true))
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { Loader.download(ProStore.TV_LIBRE_LOCAL).contains("#EXTINF") }.getOrDefault(false) }
            if (ok) { refreshPlaylists(force = true, only = "tvlibre"); Toast.makeText(this@ProActivity, "TV Libre : chaînes importées", Toast.LENGTH_LONG).show() }
            else AlertDialog.Builder(this@ProActivity).setTitle("TV Libre")
                .setMessage("Ouvrez TV Libre sur cette box, puis Réglages > « 📤 Envoyer toutes mes chaînes vers TiviMate ». Revenez ici et refaites Importer : toutes vos chaînes et vos serveurs arrivent.")
                .setPositiveButton("Ouvrir TV Libre") { _, _ ->
                    packageManager.getLaunchIntentForPackage("com.tvlibre.app")?.let { startActivity(it) }
                        ?: Toast.makeText(this@ProActivity, "TV Libre n'est pas installée sur cet appareil", Toast.LENGTH_LONG).show()
                }
                .setNegativeButton(R.string.cancel, null).show()
        }
    }

    private fun importFile(uri: Uri) {
        if (BuildConfig.LOCKED) return
        lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() }
            if (bytes == null || bytes.isEmpty()) { Toast.makeText(this@ProActivity, "Fichier illisible", Toast.LENGTH_LONG).show(); return@launch }
            val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.take(40) ?: "Fichier"
            val text = withContext(Dispatchers.IO) { runCatching { Archive.text(bytes) }.getOrNull() }
            // Une vraie playlist : gardée entière.
            if (text != null && M3uParser.parse(text).isNotEmpty() && !pickForBackup) {
                val p = store.addFile(name, text)
                refreshAll(); refreshPlaylists(force = true, only = p.id)
                return@launch
            }
            val found = withContext(Dispatchers.IO) { runCatching { Importer.scan(bytes, cacheDir) }.getOrDefault(emptyList()) }
            if (found.isEmpty()) {
                if (text != null && M3uParser.parse(text).isNotEmpty()) {
                    val p = store.addFile(name, text); refreshAll(); refreshPlaylists(force = true, only = p.id)
                } else AlertDialog.Builder(this@ProActivity).setTitle("Import").setMessage("Aucune playlist ni serveur trouvé dans ce fichier.").setPositiveButton(R.string.ok, null).show()
                return@launch
            }
            val labels = found.map { "${it.name}\n${it.url.take(60)}" }.toTypedArray()
            val checked = BooleanArray(found.size) { true }
            AlertDialog.Builder(this@ProActivity).setTitle("📥 ${found.size} trouvé(s)")
                .setMultiChoiceItems(labels, checked) { _, i, on -> checked[i] = on }
                .setPositiveButton("Importer") { _, _ ->
                    var n = 0
                    found.forEachIndexed { i, f ->
                        if (checked[i] && store.playlists.none { it.url == f.url }) {
                            store.add(ProStore.Playlist(store.newId() + i, f.name, f.url, autoHours = 12)); n++
                        }
                    }
                    Toast.makeText(this@ProActivity, "$n playlist(s) ajoutée(s). Chargement…", Toast.LENGTH_LONG).show()
                    refreshAll(); refreshPlaylists(force = true)
                }
                .setNegativeButton(R.string.cancel, null).show()
        }
    }

    // ---------- Réglages ----------

    /** Réglages en plein écran (rubriques à gauche, options à droite). */
    fun settings() = settingsPanel.show(1)

    private fun onOff(b: Boolean) = if (b) "Activé" else "Désactivé"

    /** Rubriques des réglages ; chaque page relit les valeurs à l'ouverture. */
    private fun settingsSections(): List<ProSettings.Section> = listOf(
        ProSettings.Section(R.drawable.ic_s_playlist, "Playlists", ProSettings.Page("Playlists") { playlistEntries() }),
        ProSettings.Section(R.drawable.ic_s_general, "Général", ProSettings.Page("Général") { listOf(
            ProSettings.Entry(R.drawable.ic_s_last, "Ouvrir sur la dernière chaîne", toggle = store.startOnLast) { store.startOnLast = !store.startOnLast },
            ProSettings.Entry(R.drawable.ic_s_eye, "Aperçu en descendant dans la liste", "La chaîne choisie passe dans la petite fenêtre", toggle = prefs.previewOnMove) { prefs.previewOnMove = !prefs.previewOnMove },
            ProSettings.Entry(R.drawable.ic_s_number, "Numéros des chaînes", toggle = store.showNumbers) { store.showNumbers = !store.showNumbers; channelAdapter.notifyDataSetChanged() },
            ProSettings.Entry(R.drawable.ic_s_updown, "Touche Haut", if (store.upIsNext) "Chaîne suivante" else "Chaîne précédente") { store.upIsNext = !store.upIsNext },
        ) }),
        ProSettings.Section(R.drawable.ic_s_groups, "Chaînes et groupes", ProSettings.Page("Chaînes et groupes") { listOf(
            ProSettings.Entry(R.drawable.ic_s_tidy, "Rangement automatique", if (store.tidy) "Groupes fusionnés et rangés, chaînes par nom" else "Ordre des serveurs", toggle = store.tidy) { store.tidy = !store.tidy; refreshAll() },
            ProSettings.Entry(R.drawable.ic_s_warn, "Masquer les chaînes qui ne marchent pas", "Listes gratuites de l'appli seulement (vos serveurs restent tels quels). ${DeadChannels.deadCount()} masquée(s)", toggle = store.hideDead) {
                store.hideDead = !store.hideDead; refreshAll(); startDeadCheck()
            },
            ProSettings.Entry(R.drawable.ic_s_update, "Revérifier toutes les chaînes", "Remet toutes les chaînes, puis masque de nouveau celles qui ne marchent pas") {
                deadJob?.cancel(); DeadChannels.clear(); DeadChannels.save(filesDir); refreshAll(); startDeadCheck()
                Toast.makeText(this, "Toutes les chaînes sont remises ; vérification en cours…", Toast.LENGTH_LONG).show()
            },
            ProSettings.Entry(R.drawable.ic_s_dup, "Masquer les chaînes en double", "Une seule ligne par chaîne, les autres serveurs servent de secours", toggle = store.hideDuplicates) { store.hideDuplicates = !store.hideDuplicates; refreshAll() },
            ProSettings.Entry(R.drawable.ic_s_eye, "Groupes : afficher / masquer", "${store.hiddenGroups.size} masqué(s)") { hideGroups() },
            ProSettings.Entry(R.drawable.ic_s_sort, "Groupes : ordre") { orderGroups() },
            ProSettings.Entry(R.drawable.ic_s_eye_off, "Chaînes masquées / effacées", "${prefs.hidden.size + prefs.deleted.size}") { restoreHidden() },
        ) }),
        ProSettings.Section(R.drawable.ic_s_play, "Lecture", ProSettings.Page("Lecture") { listOf(
            ProSettings.Entry(R.drawable.ic_s_quality, "Qualité", prefs.quality.label) {
                dialog("Qualité", Quality.Mode.values().map { m -> m.label to { prefs.quality = m; Quality.mode = m; playing?.let { play(it) }; Unit } })
            },
            ProSettings.Entry(R.drawable.ic_s_audio, "Langue du son", prefs.audioLang.ifEmpty { "Celle de la chaîne" }) {
                val langs = listOf("fr" to "Français", "ar" to "العربية", "en" to "English", "" to "Celle de la chaîne")
                dialog("Langue du son", langs.map { (c, n) -> n to { prefs.audioLang = c } })
            },
        ) }),
        ProSettings.Section(R.drawable.ic_s_guide, "Guide TV", ProSettings.Page("Guide TV") { listOf(
            ProSettings.Entry(R.drawable.ic_s_update, "Mettre à jour le guide maintenant") { refreshEpg(true); Toast.makeText(this, "Mise à jour du guide…", Toast.LENGTH_SHORT).show() },
            ProSettings.Entry(R.drawable.ic_s_guide, "⚽ Voir les matchs beIN (24 h)") { eventsNow() },
            ProSettings.Entry(R.drawable.ic_s_timer, "Alertes matchs et grands événements beIN", toggle = store.eventAlerts) {
                store.eventAlerts = !store.eventAlerts
                if (store.eventAlerts) askNotifications()
                eventsChanged(); settingsPanel.refresh()
            },
            ProSettings.Entry(R.drawable.ic_s_timer, "Notification avant le match", "${store.eventLead} min") {
                dialog("Prévenir avant le début", listOf(5, 10, 15, 30, 60).map { m -> "$m min" to { store.eventLead = m; EventAlarms.arm(this); settingsPanel.refresh() } })
            },
        ) + (if (BuildConfig.LOCKED) emptyList() else listOf(
            ProSettings.Entry(R.drawable.ic_s_add, "Ajouter un lien de guide (XMLTV)") { askText("Lien XMLTV (.xml ou .xml.gz)", "") { if (it.startsWith("http")) { prefs.epgUrls = prefs.epgUrls + it; refreshEpg(true) } } },
            ProSettings.Entry(R.drawable.ic_s_delete, "Retirer un lien de guide", "${prefs.epgUrls.size} lien(s)") {
                val urls = prefs.epgUrls
                if (urls.isEmpty()) Toast.makeText(this, "Aucun lien ajouté", Toast.LENGTH_SHORT).show()
                else dialog("Retirer", urls.map { u -> u to { prefs.epgUrls = urls - u; refreshEpg(true) } })
            },
        )) + listOf(
            ProSettings.Entry(R.drawable.ic_s_globe, "Guides gratuits intégrés", toggle = prefs.epgBuiltIn) { prefs.epgBuiltIn = !prefs.epgBuiltIn; refreshEpg(true) },
            ProSettings.Entry(R.drawable.ic_s_timer, "Décalage horaire", "${prefs.epgShiftHours} h") {
                dialog("Décalage", (-6..6).map { h -> "${if (h > 0) "+" else ""}$h h" to { prefs.epgShiftHours = h; Epg.shiftMs = h * 3_600_000L; onEpg() } })
            },
        ) }),
        ProSettings.Section(R.drawable.ic_s_lock, "Contrôle parental", ProSettings.Page("Contrôle parental") { listOf(
            ProSettings.Entry(R.drawable.ic_s_lock, if (store.pin.isEmpty()) "Choisir un code" else "Changer le code", if (store.pin.isEmpty()) "Aucun code" else "Code enregistré") { askPin { setPin { settingsPanel.refresh() } } },
            ProSettings.Entry(R.drawable.ic_s_groups, "Groupes verrouillés", "${store.lockedGroups.size}") { askPin { lockGroups() } },
            ProSettings.Entry(R.drawable.ic_s_off, "Supprimer le code (tout déverrouiller)") { askPin { store.pin = ""; store.lockedGroups = emptySet(); unlocked = false; refreshAll(); settingsPanel.refresh() } },
        ) }),
        ProSettings.Section(R.drawable.ic_s_info, "Autres", ProSettings.Page("Autres") { listOf(
            ProSettings.Entry(R.drawable.ic_s_update, "Mise à jour de l'appli", "Version ${BuildConfig.VERSION_NAME}") { checkForUpdate(manual = true) },
            ProSettings.Entry(R.drawable.ic_s_log, "Journal des erreurs") { errorLog() },
            ProSettings.Entry(R.drawable.ic_s_info, "À propos", "${getString(R.string.app_name)} ${BuildConfig.VERSION_NAME}" + getString(R.string.signature).let { if (it.isBlank()) "" else " · $it" }) {
                AlertDialog.Builder(this).setTitle(getString(R.string.app_name))
                    .setMessage("Version ${BuildConfig.VERSION_NAME}\nToutes les fonctions incluses, gratuites, pour toujours.\n${getString(R.string.signature)}".trimEnd())
                    .setPositiveButton(R.string.ok, null).show()
            },
        ) }),
    ) + (if (BuildConfig.LOCKED) listOf(
        ProSettings.Section(R.drawable.ic_s_phone, "Téléphone et box", ProSettings.Page("Téléphone et box") { syncEntries() }),
    ) else emptyList())

    // ---------- Téléphone et box (Mondiva) : gestion synchronisée, caster ----------

    private fun syncEntries(): List<ProSettings.Entry> {
        val out = mutableListOf<ProSettings.Entry>()
        if (store.syncTopic.isEmpty()) {
            out += ProSettings.Entry(R.drawable.ic_s_tv, "Afficher un code sur cet appareil", "Puis tapez-le sur l'autre (téléphone ou box)") { pairShow() }
            out += ProSettings.Entry(R.drawable.ic_s_number, "Taper le code de l'autre appareil") { pairType() }
        } else {
            out += ProSettings.Entry(R.drawable.ic_s_check, "Synchronisation active", "Favoris, chaînes masquées ou effacées, groupes, listes effacées · ${ago(store.syncAt)}")
            out += ProSettings.Entry(R.drawable.ic_s_update, "Synchroniser maintenant") { syncNow(manual = true) }
            out += ProSettings.Entry(R.drawable.ic_s_off, "Arrêter la synchronisation", danger = true) {
                store.syncTopic = ""; store.syncStamp = 0; store.syncDigest = ""; settingsPanel.refresh()
            }
        }
        if (!isTv(this)) out += ProSettings.Entry(R.drawable.ic_s_multi, "Caster sur un écran", "Chromecast, Smart View, Miracast…") { castScreen() }
        return out
    }

    /** Ce qui se gère ici et passe sur l'autre appareil (jamais de serveur ni de lien). */
    private fun syncState(): ChannelSync.State = ChannelSync.State(
        stamp = store.syncStamp, device = store.deviceId,
        favorites = prefs.favorites, favOrder = store.favOrder,
        hidden = prefs.hidden, deleted = prefs.deleted,
        hiddenGroups = store.hiddenGroups, groupOrder = store.groupOrder,
        removed = store.syncRemoved + store.removedUrls.map { ChannelSync.hash(it) },
        favFolders = store.favFolders,
        favNames = store.favNames,
    )

    private fun applySync(st: ChannelSync.State) {
        prefs.favorites = st.favorites; favs = prefs.favorites
        store.favOrder = st.favOrder
        // Un appareil encore à l'ancienne version n'envoie pas les dossiers : on garde les nôtres.
        if (st.favFolders.isNotEmpty()) store.favFolders = st.favFolders
        if (st.favNames.isNotEmpty()) store.favNames = st.favNames
        prefs.hidden = st.hidden
        prefs.deleted = st.deleted
        store.hiddenGroups = st.hiddenGroups
        store.groupOrder = st.groupOrder
        store.syncRemoved = st.removed
        store.playlists.filter { ChannelSync.hash(it.url) in st.removed }.forEach { p -> store.remove(p.id); lists.remove(p.id) }
        refreshAll()
    }

    private var syncing = false

    /** Envoie ce qui a changé ici, puis prend ce que l'autre appareil a changé après. */
    private fun syncNow(manual: Boolean = false) {
        val topic = store.syncTopic
        if (!BuildConfig.LOCKED || topic.isEmpty() || syncing || !store.activated) return
        syncing = true
        lifecycleScope.launch {
            val ok = runCatching {
                val now = System.currentTimeMillis()
                val local = syncState()
                val d = ChannelSync.digest(local)
                if (d != store.syncDigest) {
                    store.syncDigest = d; store.syncStamp = now
                    withContext(Dispatchers.IO) { ChannelSync.publish(topic, local.copy(stamp = now)) }
                    store.syncSentAt = now
                }
                val remote = withContext(Dispatchers.IO) { ChannelSync.latest(topic) }
                if (remote != null && remote.stamp > store.syncStamp && remote.device != store.deviceId) {
                    applySync(remote)
                    store.syncStamp = remote.stamp
                    store.syncDigest = ChannelSync.digest(syncState())
                } else if (now - store.syncSentAt > 6 * 3_600_000L) {
                    // ntfy.sh garde 12 h : on redépose l'état pour l'appareil resté éteint.
                    withContext(Dispatchers.IO) { ChannelSync.publish(topic, syncState()) }
                    store.syncSentAt = now
                }
                store.syncAt = System.currentTimeMillis()
            }.isSuccess
            syncing = false
            if (manual) {
                Toast.makeText(this@ProActivity, if (ok) "✅ Synchronisé" else "❌ Pas de connexion, réessayez", Toast.LENGTH_SHORT).show()
                settingsPanel.refresh()
            }
        }
    }

    private val syncLoop = object : Runnable {
        override fun run() { syncNow(); handler.postDelayed(this, 60_000L) }
    }

    /** Cet appareil montre un code ; son état devient celui de départ pour les deux. */
    private fun pairShow() {
        val code = Sync.newPairCode()
        val topic = Sync.newTopic()
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { Sync.publishPair(code, topic) }.isSuccess }
            if (!ok) { Toast.makeText(this@ProActivity, "❌ Pas de connexion Internet", Toast.LENGTH_LONG).show(); return@launch }
            store.syncTopic = topic; store.syncDigest = ""; store.syncStamp = 0
            syncNow()
            AlertDialog.Builder(this@ProActivity).setTitle("Code de jumelage")
                .setMessage("Sur l'autre appareil : Réglages > Téléphone et box > « Taper le code », puis :\n\n${code.substring(0, 3)} ${code.substring(3)}\n\nValable 30 minutes.")
                .setPositiveButton(R.string.ok) { _, _ -> settingsPanel.refresh() }.show()
        }
    }

    /** Cet appareil tape le code : il prend l'état de l'autre. */
    private fun pairType() {
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "123 456" }
        AlertDialog.Builder(this).setTitle("Code affiché sur l'autre appareil").setView(input)
            .setPositiveButton(R.string.ok) { _, _ ->
                val code = input.text.toString().filter { it.isDigit() }
                if (code.length != 6) { Toast.makeText(this, "Le code a 6 chiffres", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                lifecycleScope.launch {
                    val topic = withContext(Dispatchers.IO) { runCatching { Sync.readPair(code) }.getOrNull() }
                    if (topic == null) { Toast.makeText(this@ProActivity, "❌ Code inconnu ou expiré", Toast.LENGTH_LONG).show(); return@launch }
                    store.syncTopic = topic
                    store.syncStamp = 0
                    store.syncDigest = ChannelSync.digest(syncState())
                    syncNow(manual = true)
                }
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /** Caster l'écran du téléphone (Chromecast, Smart View, Miracast…) : réglage « Caster » d'Android. */
    private fun castScreen() {
        val tries = listOf("android.settings.CAST_SETTINGS", "android.settings.WIFI_DISPLAY_SETTINGS", "com.samsung.android.smartmirroring.SETTINGS")
        for (action in tries) {
            try {
                startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                Toast.makeText(this, R.string.cast, Toast.LENGTH_SHORT).show()
                return
            } catch (_: Exception) {}
        }
        Toast.makeText(this, R.string.cast_help, Toast.LENGTH_LONG).show()
    }

    /** Dernières erreurs (fermetures, écrans noirs, serveurs cassés) : à photographier pour les corriger. */
    private fun errorLog() {
        val text = Guard.journal(this).ifEmpty { "Aucune erreur notée." }
        val view = ScrollView(this).apply {
            addView(TextView(this@ProActivity).apply {
                this.text = text
                textSize = 12f
                setTextIsSelectable(true)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                isFocusable = true
            })
        }
        AlertDialog.Builder(this).setTitle("🧾 Journal des erreurs").setView(view)
            .setPositiveButton(R.string.ok, null)
            .setNeutralButton("Effacer") { _, _ -> Guard.clear(this) }
            .show()
    }

    /** Groupes en direct (masqués compris), tels qu'affichés, dans l'ordre affiché. */
    private fun realGroups(): List<String> = liveGroups

    private fun isHiddenGroup(g: String, hidden: Set<String>): Boolean {
        if (g in hidden) return true
        val k = ProGroups.key(g)
        return hidden.any { ProGroups.key(it) == k }
    }

    private fun hideGroups() {
        val names = realGroups()
        if (names.isEmpty()) return
        val hidden = store.hiddenGroups
        val hiddenKeys = hidden.mapTo(HashSet()) { ProGroups.key(it) }
        val nameKeys = names.map { groupKey(it) }
        val checked = BooleanArray(names.size) { names[it] !in hidden && nameKeys[it] !in hiddenKeys }
        AlertDialog.Builder(this).setTitle("Groupes affichés")
            .setMultiChoiceItems(names.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton(R.string.ok) { _, _ ->
                val nk = nameKeys.toHashSet()
                store.hiddenGroups = names.filterIndexed { i, _ -> !checked[i] }.toSet() + hidden.filter { ProGroups.key(it) !in nk }
                refreshAll()
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun orderGroups() {
        val names = realGroups()
        dialog("Choisissez un groupe à déplacer", names.map { g -> g to {
            dialog(g, listOf(
                "▲ Monter" to { val l = names.toMutableList(); val i = l.indexOf(g); l.removeAt(i); l.add((i - 1).coerceAtLeast(0), g); store.groupOrder = l; refreshAll(); orderGroups() },
                "▼ Descendre" to { val l = names.toMutableList(); val i = l.indexOf(g); l.removeAt(i); l.add((i + 1).coerceAtMost(l.size), g); store.groupOrder = l; refreshAll(); orderGroups() },
                "⤒ En premier" to { store.groupOrder = listOf(g) + names.filter { it != g }; refreshAll(); orderGroups() },
                "⤓ En dernier" to { store.groupOrder = names.filter { it != g } + g; refreshAll(); orderGroups() },
            ))
        } } + ("↺ Ordre d'origine" to { store.groupOrder = emptyList(); refreshAll() }))
    }

    private fun restoreHidden() {
        val keys = prefs.hidden.toList().sorted()
        val deleted = prefs.deleted
        if (keys.isEmpty() && deleted.isEmpty()) { Toast.makeText(this, "Aucune chaîne masquée", Toast.LENGTH_SHORT).show(); return }
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (keys.isNotEmpty()) items += "↺ Tout remettre (${keys.size})" to { prefs.hidden = emptySet(); refreshAll() }
        items += keys.map { k -> k.replace("|", " · ") to { prefs.hidden = prefs.hidden - k; refreshAll() } }
        if (deleted.isNotEmpty()) items += "🗑 Rétablir les chaînes effacées (${deleted.size})" to {
            AlertDialog.Builder(this).setTitle("Rétablir ${deleted.size} chaînes effacées ?")
                .setPositiveButton(R.string.ok) { _, _ -> prefs.deleted = emptySet(); refreshAll() }
                .setNegativeButton(R.string.cancel, null).show()
        }
        dialog("Remettre une chaîne", items)
    }

    // ---------- Contrôle parental ----------

    private fun askPin(onOk: () -> Unit) {
        if (store.pin.isEmpty()) { onOk(); return }
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD; hint = "Code" }
        AlertDialog.Builder(this).setTitle("🔒 Code parental").setView(input)
            .setPositiveButton(R.string.ok) { _, _ ->
                if (input.text.toString() == store.pin) onOk() else Toast.makeText(this, "Code faux", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun setPin(then: () -> Unit = {}) {
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD; hint = "4 chiffres" }
        AlertDialog.Builder(this).setTitle("Nouveau code").setView(input)
            .setPositiveButton(R.string.ok) { _, _ ->
                val v = input.text.toString()
                if (v.length < 4) Toast.makeText(this, "4 chiffres au moins", Toast.LENGTH_LONG).show()
                else { store.pin = v; unlocked = false; Toast.makeText(this, "Code enregistré", Toast.LENGTH_SHORT).show(); then() }
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun toggleLock(g: String) {
        if (store.pin.isEmpty()) { setPin { toggleLock(g) }; return }
        askPin {
            val k = ProGroups.key(g)
            store.lockedGroups = if (isLockedGroup(g)) store.lockedGroups.filter { it != g && ProGroups.key(it) != k }.toSet() else store.lockedGroups + g
            unlocked = false
            refreshAll()
        }
    }

    private fun lockGroups() {
        if (store.pin.isEmpty()) { setPin { lockGroups() }; return }
        val names = realGroups()
        val locked = store.lockedGroups
        val checked = BooleanArray(names.size) { isLockedGroup(names[it]) }
        AlertDialog.Builder(this).setTitle("Groupes verrouillés")
            .setMultiChoiceItems(names.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton(R.string.ok) { _, _ ->
                val nk = names.mapTo(HashSet()) { groupKey(it) }
                store.lockedGroups = names.filterIndexed { i, _ -> checked[i] }.toSet() + locked.filter { ProGroups.key(it) !in nk }
                unlocked = false; refreshAll()
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    // ---------- Mise à jour de l'appli ----------


    private fun checkForUpdate(manual: Boolean = false) {
        lifecycleScope.launch {
            val latest = withContext(Dispatchers.IO) { runCatching { Loader.download(UPDATE_VERSION_URL).trim().toInt() }.getOrNull() }
            if (latest == null || latest <= BuildConfig.VERSION_CODE) {
                if (manual) Toast.makeText(this@ProActivity, "${getString(R.string.app_name)} est à jour (v${BuildConfig.VERSION_NAME})", Toast.LENGTH_LONG).show()
                return@launch
            }
            if (isFinishing) return@launch
            AlertDialog.Builder(this@ProActivity).setTitle("⬆ Nouvelle version")
                .setMessage("Une nouvelle version de ${getString(R.string.app_name)} est prête. Vos playlists, favoris et réglages sont gardés.")
                .setPositiveButton("Installer") { _, _ -> installUpdate() }
                .setNeutralButton("📥 Par Downloader") { _, _ -> Downloader.open(this@ProActivity, UPDATE_APK_URL) }
                .setNegativeButton("Plus tard", null).show()
        }
    }

    private fun installUpdate() = AppInstaller.install(this, UPDATE_APK_URL, getString(R.string.app_name))

}
