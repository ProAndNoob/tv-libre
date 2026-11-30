package com.tvlibre.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.SvgDecoder
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Chargeur d'images partagé pour les logos des chaînes :
 *  - lit aussi les logos SVG (Wikimedia…), que Coil ne sait pas afficher seul ;
 *  - se présente comme un navigateur, car certains hébergeurs refusent les autres clients.
 */
class TvLibreApp : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader {
        val client = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("User-Agent", StreamUrl.USER_AGENT)
                        .build(),
                )
            }
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(client)
            .components { add(SvgDecoder.Factory()) }
            .crossfade(true)
            .build()
    }
}
