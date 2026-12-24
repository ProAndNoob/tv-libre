package com.tvlibre.app

import android.content.Context

/** Stockage local : dernière playlist, favoris, cache de la playlist. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("tvlibre", Context.MODE_PRIVATE)
    private val cacheFile = java.io.File(context.cacheDir, "playlist.m3u")

    init {
        // Version 2 : « Mes chaînes » devient la playlist par défaut (une seule fois).
        if (sp.getInt("defaults", 1) < 2) {
            sp.edit().putString("playlist", Playlists.default).putInt("defaults", 2).apply()
            cacheFile.delete()
        }
    }

    var playlistUrl: String
        get() = sp.getString("playlist", null) ?: Playlists.default
        set(v) = sp.edit().putString("playlist", v).apply()

    var quality: Quality.Mode
        get() = runCatching { Quality.Mode.valueOf(sp.getString("quality", null) ?: "SD") }.getOrDefault(Quality.Mode.SD)
        set(v) = sp.edit().putString("quality", v.name).apply()

    /** Langue audio préférée ("" = celle de la chaîne). */
    var audioLang: String
        // Le français est la langue audio par défaut (nouvelle clé : s'applique aussi aux anciennes installations).
        get() = sp.getString("audioLang2", "fr") ?: "fr"
        set(v) = sp.edit().putString("audioLang2", v).apply()

    /** Langue des sous-titres ("" = pas de sous-titres). */
    /** Dédicace affichée en bas à droite (ex. un prénom), choisie sur l'appareil ; "" = aucune. */
    var dedication: String
        get() = sp.getString("dedication", "") ?: ""
        set(v) = sp.edit().putString("dedication", v.trim().take(40)).apply()

    /** La dédicace cadeau a déjà été proposée sur cet appareil (une seule fois). */
    var giftSeeded: Boolean
        get() = sp.getBoolean("giftSeeded", false)
        set(v) = sp.edit().putBoolean("giftSeeded", v).apply()

    /** Dédicace en arabe, affichée en haut au milieu ; "" = aucune. */
    var dedicationAr: String
        get() = sp.getString("dedicationAr", "") ?: ""
        set(v) = sp.edit().putString("dedicationAr", v.trim().take(40)).apply()

    var subtitleLang: String
        get() = sp.getString("subtitleLang", "") ?: ""
        set(v) = sp.edit().putString("subtitleLang", v).apply()

    var favorites: Set<String>
        get() = sp.getStringSet("favorites", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("favorites", v).apply()

    fun toggleFavorite(url: String): Boolean {
        val f = favorites.toMutableSet()
        val added = f.add(url) || run { f.remove(url); false }
        favorites = f
        return added
    }

    /** Chaînes supprimées par l'utilisateur (voir Playlists.channelKey), gardées après les mises à jour. */
    var hidden: Set<String>
        get() = sp.getStringSet("hidden", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("hidden", v).apply()

    fun hide(key: String) { hidden = hidden + key }

    /**
     * Chaînes effacées par l'utilisateur (choix « Effacer », pas « Masquer ») : elles ne sont plus
     * dans la liste des chaînes masquées à remettre. Seul « Rétablir les chaînes effacées » les rend.
     */
    var deleted: Set<String>
        get() = sp.getStringSet("deleted", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("deleted", v).apply()

    /** Chaînes ajoutées à nouveau à la main : elles réapparaissent (masquées ou effacées). */
    fun unhide(keys: Collection<String>) {
        val k = keys.toHashSet()
        if (hidden.any { it in k }) hidden = hidden - k
        if (deleted.any { it in k }) deleted = deleted - k
    }

    /** Catégories masquées en entier (TV Libre) : aussi les chaînes qu'un serveur y ajoute plus tard. */
    var hiddenGroups: Set<String>
        get() = sp.getStringSet("hiddenGroups", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("hiddenGroups", v).apply()

    /** Masquées + effacées : tout ce qui ne s'affiche pas. */
    val notShown: Set<String> get() = hidden + deleted

    /** Aperçu en direct de la chaîne choisie en descendant dans la liste (sans appuyer sur OK). */
    var previewOnMove: Boolean
        get() = sp.getBoolean("previewOnMove", true)
        set(v) = sp.edit().putBoolean("previewOnMove", v).apply()

    /**
     * Serveurs / playlists qui ne répondent plus (vérifiés automatiquement) : cachés des menus,
     * jamais effacés. Ils reviennent tout seuls dès qu'ils répondent à nouveau.
     */
    var deadPlaylists: Set<String>
        get() = sp.getStringSet("deadPlaylists", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("deadPlaylists", v).apply()

    /** Serveurs morts à la dernière vérification (cachés à la deuxième de suite). */
    var suspectPlaylists: Set<String>
        get() = sp.getStringSet("suspectPlaylists", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("suspectPlaylists", v).apply()

    /** Dernière vérification automatique des serveurs (ms). */
    var deadCheckedAt: Long
        get() = sp.getLong("deadCheckedAt", 0L)
        set(v) = sp.edit().putLong("deadCheckedAt", v).apply()

    /**
     * Playlists et serveurs ajoutés par l'utilisateur (liens), les plus récents d'abord.
     * Jamais effacés par une mise à jour : ils restent dans le menu Playlist.
     */
    /** Rubriques Films / Séries de l'accueil (nom, icône, contenu, serveurs ajoutés). */
    var vodShelves: List<VodShelves.Shelf>
        get() = VodShelves.decode(sp.getString("vodShelves", null))
        set(v) = sp.edit().putString("vodShelves", VodShelves.encode(v)).apply()

    var userPlaylists: List<String>
        get() = sp.getString("userPlaylists", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("userPlaylists", v.distinct().take(5000).joinToString("\n")).apply()

    /**
     * Chaînes seules (un lien = une chaîne) ajoutées par l'utilisateur, au format M3U.
     * Affichées en tête de « Mes chaînes », jamais effacées par une mise à jour.
     */
    var userChannels: List<Channel>
        get() = M3uParser.parse(sp.getString("userChannels", "").orEmpty())
        set(v) = sp.edit().putString("userChannels", M3uParser.write(v.distinctBy { it.url })).apply()

    /** Canal secret de la synchro auto téléphone <-> télé ("" = pas jumelé). */
    var syncTopic: String
        get() = sp.getString("syncTopic", "") ?: ""
        set(v) = sp.edit().putString("syncTopic", v).putLong("syncSent", 0).apply()

    /** Dernier dépôt de nos chaînes sur le canal (ms). */
    var syncSent: Long
        get() = sp.getLong("syncSent", 0)
        set(v) = sp.edit().putLong("syncSent", v).apply()

    private var syncListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null

    /** Appelé quand mes chaînes, mes playlists ou mes favoris changent (pour la synchro auto). */
    fun onSyncedChange(cb: () -> Unit) {
        syncListener?.let { sp.unregisterOnSharedPreferenceChangeListener(it) }
        syncListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "userChannels" || key == "userPlaylists" || key == "favorites") cb()
        }.also { sp.registerOnSharedPreferenceChangeListener(it) }
    }

    // ---------- Guide des programmes (EPG) ----------

    /** Liens de guides XMLTV ajoutés par l'utilisateur (jamais effacés). */
    var epgUrls: List<String>
        get() = sp.getString("epgUrls", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("epgUrls", v.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")).apply()

    /** Guides annoncés en tête de la playlist chargée (url-tvg). */
    var epgHeader: List<String>
        get() = sp.getString("epgHeader", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("epgHeader", v.distinct().joinToString("\n")).apply()

    /** Guides gratuits intégrés (France, arabe, Belgique, Suisse, Canada) : activés par défaut. */
    var epgBuiltIn: Boolean
        get() = sp.getBoolean("epgBuiltIn", true)
        set(v) = sp.edit().putBoolean("epgBuiltIn", v).apply()

    /** Décalage du guide en heures (-12 à +12). */
    var epgShiftHours: Int
        get() = sp.getInt("epgShift", 0)
        set(v) = sp.edit().putInt("epgShift", v.coerceIn(-12, 12)).apply()

    // ---------- Confort ----------

    /** Chaînes regardées récemment (adresses), la plus récente d'abord. */
    var recents: List<String>
        get() = sp.getString("recents", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("recents", v.distinct().take(30).joinToString("\n")).apply()

    fun addRecent(url: String) { recents = listOf(url) + recents.filter { it != url } }

    /** Au lancement, reprendre directement la dernière chaîne regardée. */
    var autoPlayLast: Boolean
        get() = sp.getBoolean("autoPlayLast", false)
        set(v) = sp.edit().putBoolean("autoPlayLast", v).apply()

    /** Dernière chaîne regardée (format M3U d'une ligne, pour la reprendre). */
    var lastChannel: Channel?
        get() = M3uParser.parse(sp.getString("lastChannel", "").orEmpty()).firstOrNull()
        set(v) = sp.edit().putString("lastChannel", v?.let { M3uParser.write(listOf(it)) } ?: "").apply()

    /** Rappels d'émissions à venir. */
    var reminders: List<Reminder>
        get() = Reminders.decode(sp.getString("reminders", "").orEmpty())
        set(v) = sp.edit().putString("reminders", Reminders.encode(v)).apply()

    /** Ordre des chaînes : celui de la playlist (false) ou alphabétique (true). */
    var sortAz: Boolean
        get() = sp.getBoolean("sortAz", false)
        set(v) = sp.edit().putBoolean("sortAz", v).apply()

    /** Liste TiviMate gardée à jour sur la box (service démarré à l'allumage). */
    var tivimateAuto: Boolean
        get() = sp.getBoolean("tivimateAuto", false)
        set(v) = sp.edit().putBoolean("tivimateAuto", v).apply()

    /** Code d'activation tapé (gardé après les mises à jour). */
    var activationCode: String
        get() = sp.getString("activationCode", "") ?: ""
        set(v) = sp.edit().putString("activationCode", v).apply()

    fun rememberPlaylist(url: String) {
        userPlaylists = listOf(url) + userPlaylists.filter { it != url }
        // Serveur effacé autrefois puis rajouté à la main : il revient.
        if (url in removedPlaylists) removedPlaylists = removedPlaylists - url
    }

    /**
     * Serveurs / playlists effacés par l'utilisateur : la synchro avec l'autre appareil ne les
     * remet pas. Seul un nouvel ajout à la main les fait revenir.
     */
    var removedPlaylists: Set<String>
        get() = sp.getStringSet("removedPlaylists", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("removedPlaylists", v).apply()

    /** Mes playlists 📝 effacées (noms) : la synchro ne les remet pas. */
    var removedMade: Set<String>
        get() = sp.getStringSet("removedMade", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("removedMade", v).apply()


    var cachedPlaylist: String?
        get() = if (cacheFile.exists()) cacheFile.readText() else null
        set(v) { if (v == null) cacheFile.delete() else cacheFile.writeText(v) }
}
