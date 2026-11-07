# 📺 TV Libre — application IPTV Android

Application Android (téléphone, tablette, Android TV / box) pour regarder des
**chaînes de télévision gratuites** diffusées légalement sur Internet, à partir
de playlists M3U publiques (projet [iptv-org](https://github.com/iptv-org/iptv))
ou de ta propre playlist.

## Fonctions
- Playlists prêtes : Algérie, France, Maroc, Tunisie, langue arabe, langue française, infos, sport gratuit, enfants
- Playlist personnalisée par URL ou fichier `.m3u` du téléphone
- Recherche par nom, filtre par catégorie
- Favoris (★ ou appui long sur une chaîne)
- Lecteur plein écran ExoPlayer (Media3) : HLS `.m3u8`, MP4, DASH
- Android TV : navigation à la télécommande, CH+/CH- ou haut/bas pour zapper
- Dernière playlist gardée en cache (démarrage instantané)

## Obtenir l'APK

### Option 1 : compilation automatique sur GitHub (sans rien installer)
1. Mets ce dossier dans un dépôt GitHub (branche `main`).
2. L'action **« Compiler l'APK »** se lance toute seule (onglet *Actions*).
3. À la fin, télécharge l'artefact **TVLibre-apk** : il contient `app-release.apk`.
4. Copie l'APK sur le téléphone, ouvre-le et autorise « sources inconnues ».

### Option 2 : Android Studio
1. Installe [Android Studio](https://developer.android.com/studio).
2. *File → Open* sur ce dossier, attends la synchronisation Gradle.
3. *Build → Build App Bundle(s) / APK(s) → Build APK(s)*,
   ou branche ton téléphone et clique sur ▶.

### Option 3 : ligne de commande
```bash
./gradlew assembleDirectRelease   # APK dans app/build/outputs/apk/direct/release/
./gradlew testDirectDebugUnitTest # tests du lecteur de playlist
```
(nécessite le SDK Android, variable `ANDROID_HOME`).

> L'APK « release » est signée avec la clé de debug pour s'installer directement.

## Deux versions
- **direct** : l'APK à installer soi-même, avec les playlists prêtes (« Mes chaînes »…).
- **play** : la version Google Play. Simple lecteur, aucune chaîne fournie
  (seulement une démo avec des vidéos de test). L'action **« Fichier Play Store (AAB) »**
  la construit et la signe si les secrets `TVLIBRE_KEYSTORE_BASE64` et
  `TVLIBRE_KEYSTORE_PASSWORD` existent. Textes de la fiche et politique de
  confidentialité : dossier `docs/play-store/`.

## Structure
```
app/src/main/java/com/tvlibre/app/
  M3uParser.kt      lecture des playlists M3U
  Playlists.kt      liste des playlists proposées (à modifier librement)
  MainActivity.kt   liste des chaînes, recherche, catégories, favoris
  PlayerActivity.kt lecteur vidéo plein écran (ExoPlayer)
  ChannelAdapter.kt affichage d'une ligne (logo, nom, catégorie)
  Prefs.kt          favoris, dernière playlist, cache
```

## Note légale
L'application ne fournit aucun contenu : elle lit les playlists qu'on lui
donne. Utilise uniquement des chaînes gratuites et diffusées légalement
(comme celles d'iptv-org). Certaines chaînes peuvent être hors ligne ou
bloquées dans ton pays ; c'est normal, essaie-en une autre.
