import java.io.FileInputStream
import java.security.KeyStore
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tvlibre.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.tvlibre.app"
        minSdk = 21
        targetSdk = 36
        versionCode = 57
        versionName = "3.1"
        // Moteur VLC en version ARM 32 bits seulement (APK ~2 fois plus léger) : elle tourne aussi
        // sur presque tous les appareils 64 bits (Fire TV, box, téléphones).
        ndk { abiFilters += listOf("armeabi-v7a") }
        // Secret des codes d'activation : secret GitHub TVLIBRE_CODE_SECRET, jamais dans le dépôt.
        // Absent (compilation ailleurs) : aucun code n'est demandé.
        val codeSecret = (System.getenv("TVLIBRE_CODE_SECRET") ?: "").filter { it.isLetterOrDigit() }
        buildConfigField("String", "CODE_SECRET", "\"$codeSecret\"")
        // Release GitHub où l'appli trouve ses mises à jour, et nom de l'APK.
        buildConfigField("String", "RELEASE_TAG", "\"latest\"")
        buildConfigField("String", "APK_NAME", "\"TVLibre.apk\"")
        // Mondiva IPTV Pro : listes fournies seulement (aucun serveur ni lien ajouté par l'utilisateur).
        buildConfigField("boolean", "LOCKED", "false")
        // Codes Mondiva à durée limitée : clé tirée de la clé de signature (vide = refusés).
        buildConfigField("String", "TIME_KEY", "\"\"")
    }

    buildFeatures {
        buildConfig = true
    }

    // Clé d'envoi Play Store : fournie par GitHub Actions (secrets), jamais dans le dépôt.
    val uploadKeystore = System.getenv("TVLIBRE_KEYSTORE")?.takeIf { it.isNotBlank() }
    signingConfigs {
        create("upload") {
            if (uploadKeystore != null) {
                storeFile = file(uploadKeystore)
                storePassword = System.getenv("TVLIBRE_KEYSTORE_PASSWORD")
                keyAlias = "tvlibre"
                keyPassword = System.getenv("TVLIBRE_KEYSTORE_PASSWORD")
            }
        }
    }

    // SABEG IPTV et Mondiva IPTV Pro : mêmes numéros de version.
    val proCode = 24
    val proName = "3.6"

    flavorDimensions += "store"
    productFlavors {
        // APK à installer directement, avec les playlists prêtes (« Mes chaînes »…).
        create("direct") {
            dimension = "store"
            buildConfigField("boolean", "WITH_PRESETS", "true")
            // Toujours la même clé : chaque nouvelle version s'installe par-dessus l'ancienne.
            signingConfig = signingConfigs.getByName(if (uploadKeystore != null) "upload" else "debug")
        }
        // M'toussa TV : lecteur façon box IPTV (toutes les fonctions), appli à part qui s'installe
        // à côté de TV Libre. Même clé : chaque version s'installe par-dessus la précédente.
        create("pro") {
            dimension = "store"
            applicationId = "com.tvlibre.player"
            versionCode = proCode
            versionName = proName
            buildConfigField("boolean", "WITH_PRESETS", "true")
            buildConfigField("String", "RELEASE_TAG", "\"lecteur\"")
            buildConfigField("String", "APK_NAME", "\"Lecteur.apk\"")
            signingConfig = signingConfigs.getByName(if (uploadKeystore != null) "upload" else "debug")
        }
        // Mondiva IPTV Pro : le même lecteur que SABEG IPTV, sans le nom SABEG (version publique).
        // Appli à part (autre identifiant), release « mondiva ».
        create("mondiva") {
            dimension = "store"
            applicationId = "com.mondiva.iptv"
            versionCode = proCode
            versionName = proName
            buildConfigField("boolean", "WITH_PRESETS", "true")
            buildConfigField("String", "RELEASE_TAG", "\"mondiva\"")
            buildConfigField("String", "APK_NAME", "\"Mondiva.apk\"")
            buildConfigField("boolean", "LOCKED", "true")
            val tk = timeKey(uploadKeystore)
            if (uploadKeystore != null && tk.isEmpty()) error("Clé des codes Mondiva à durée introuvable dans la clé de signature")
            buildConfigField("String", "TIME_KEY", "\"$tk\"")
            signingConfig = signingConfigs.getByName(if (uploadKeystore != null) "upload" else "debug")
        }
        // Version Google Play : simple lecteur, aucune chaîne fournie.
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "WITH_PRESETS", "false")
            signingConfig = if (uploadKeystore != null) signingConfigs.getByName("upload") else null
        }
    }

    sourceSets {
        // Nom et signature à part : SABEG IPTV (pro) ou Mondiva IPTV Pro (sans SABEG).
        getByName("pro") { res.srcDir("src/pro/brand") }
        getByName("mondiva") {
            java.srcDir("src/pro/java")
            res.srcDirs("src/pro/res", "src/mondiva/res")
            manifest.srcFile("src/pro/AndroidManifest.xml")
        }
    }

    // FFmpeg et VLC apportent chacun la même bibliothèque C++ : on n'en garde qu'une.
    packaging {
        jniLibs {
            pickFirsts += "**/libc++_shared.so"
            // Bibliothèques compressées dans l'APK : fichier à télécharger bien plus petit.
            useLegacyPackaging = true
            // Moteur VLC (~20 Mo) hors de l'APK : téléchargé une seule fois par l'appli (VlcLib),
            // release GitHub « vlc ».
            excludes += listOf("**/libvlc.so", "**/libvlcjni.so")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "3g" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    // Décodeur audio FFmpeg : son des chaînes en MP2 / AC3 (EPTV…) que le téléphone ne sait pas lire.
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
    // Moteur de VLC (secours) : rtmp, rtsp, udp, vieux formats, codecs rares.
    implementation("org.videolan.android:libvlc-all:3.6.5")

    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // QR code affiché sur la télé (envoi depuis le téléphone).
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    // M'toussa TV : chaque écran et chaque bouton essayés sur ordinateur (Android simulé).
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}

// Android simulé des tests (Robolectric) : téléchargé par Gradle (cache CI, nouvelles tentatives)
// plutôt que par Robolectric pendant les tests (Maven Central refuse parfois : 429).
// Une configuration par version : sinon Gradle n'en garde qu'une (la plus récente).
val robolectricVersions = listOf("14-robolectric-10818077-i7", "15-robolectric-12650502-i7")
val robolectricConfigs = robolectricVersions.mapIndexed { i, v ->
    configurations.create("robolectricJars$i").also { c ->
        c.isTransitive = false
        dependencies.add(c.name, "org.robolectric:android-all-instrumented:$v")
    }
}
val robolectricDir = layout.buildDirectory.dir("robolectric-jars")
val copyRobolectric by tasks.registering(Copy::class) {
    robolectricConfigs.forEach { from(it) }
    into(robolectricDir)
}
// Seuls les tests de M'toussa TV utilisent Robolectric.
tasks.withType<Test>().matching { it.name.startsWith("testPro") || it.name.startsWith("testMondiva") }.configureEach {
    dependsOn(copyRobolectric)
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", robolectricDir.get().asFile.absolutePath)
}

/**
 * Clé des codes Mondiva à durée : SHA-256 de « mondiva-duree-v1: » + clé privée de signature
 * (secret GitHub). Rien dans le dépôt ; la page de l'auteur qui fait les codes a la même clé.
 */
fun timeKey(keystore: String?): String {
    if (keystore == null) return ""
    val pass = System.getenv("TVLIBRE_KEYSTORE_PASSWORD")?.toCharArray() ?: return ""
    return runCatching {
        val ks = KeyStore.getInstance("PKCS12")
        FileInputStream(keystore).use { ks.load(it, pass) }
        val md = MessageDigest.getInstance("SHA-256")
        md.update("mondiva-duree-v1:".toByteArray())
        md.update(ks.getKey("tvlibre", pass).encoded)
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault("")
}
