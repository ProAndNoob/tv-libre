# Noms gardés : messages d'erreur lisibles, aucune surprise à l'exécution.
-dontobfuscate

# Code de l'appli : gardé en entier (adaptateurs, réglages, tests sur appareil).
-keep class com.tvlibre.app.** { *; }

# VLC : appelé depuis sa bibliothèque native (JNI) ; VlcLib modifie LibVLC.sLoaded.
-keep class org.videolan.** { *; }

# Lecteur et décodeur FFmpeg (chargé par réflexion dans Media3).
-keep class androidx.media3.** { *; }

-dontwarn org.videolan.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn org.jetbrains.annotations.**
