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
        versionCode = 6
        versionName = "1.5"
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

    flavorDimensions += "store"
    productFlavors {
        // APK à installer directement, avec les playlists prêtes (« Mes chaînes »…).
        create("direct") {
            dimension = "store"
            buildConfigField("boolean", "WITH_PRESETS", "true")
            signingConfig = signingConfigs.getByName("debug")
        }
        // Version Google Play : simple lecteur, aucune chaîne fournie.
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "WITH_PRESETS", "false")
            // Publicité AdMob. Ce sont les identifiants de TEST de Google :
            // à remplacer par ceux du compte AdMob avant de publier.
            manifestPlaceholders["admobAppId"] = "ca-app-pub-3940256099942544~3347511713"
            buildConfigField("String", "ADMOB_BANNER_ID", "\"ca-app-pub-3940256099942544/9214589741\"")
            buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"ca-app-pub-3940256099942544/1033173712\"")
            signingConfig = if (uploadKeystore != null) signingConfigs.getByName("upload") else null
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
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

    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil:2.7.0")

    // Publicité : seulement dans la version Play Store.
    "playImplementation"("com.google.android.gms:play-services-ads:23.6.0")
    "playImplementation"("com.google.android.ump:user-messaging-platform:3.1.0")

    testImplementation("junit:junit:4.13.2")
}
