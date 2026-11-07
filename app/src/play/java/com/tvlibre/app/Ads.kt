package com.tvlibre.app

import android.app.Activity
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Publicité Google AdMob (version Play Store seulement) :
 * une bannière en bas de la liste, et une pub plein écran au plus toutes les [INTERSTITIAL_EVERY_MS]
 * quand on ouvre une chaîne. Le consentement (Europe…) est demandé avant toute pub.
 */
object Ads {
    private const val INTERSTITIAL_EVERY_MS = 5 * 60_000L

    private lateinit var consent: ConsentInformation
    private val started = AtomicBoolean(false)
    private var interstitial: InterstitialAd? = null
    private var lastShown = SystemClock.elapsedRealtime() // pas de pub plein écran dès l'ouverture

    fun start(activity: Activity, banner: FrameLayout) {
        consent = UserMessagingPlatform.getConsentInformation(activity)
        consent.requestConsentInfoUpdate(activity, ConsentRequestParameters.Builder().build(), {
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { _ -> init(activity, banner) }
        }, { _ -> init(activity, banner) })
        // Consentement déjà donné lors d'une ouverture précédente : on n'attend pas.
        if (consent.canRequestAds()) init(activity, banner)
    }

    private fun init(activity: Activity, banner: FrameLayout) {
        if (!consent.canRequestAds() || activity.isFinishing) return
        if (started.compareAndSet(false, true)) MobileAds.initialize(activity.applicationContext) {}
        if (banner.childCount == 0) {
            val view = AdView(activity).apply {
                adUnitId = BuildConfig.ADMOB_BANNER_ID
                val widthDp = (activity.resources.displayMetrics.run { widthPixels / density }).toInt()
                setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, widthDp))
                adListener = object : AdListener() {
                    override fun onAdLoaded() { banner.visibility = View.VISIBLE }
                }
            }
            banner.addView(view)
            view.loadAd(AdRequest.Builder().build())
        }
        loadInterstitial(activity)
    }

    private fun loadInterstitial(activity: Activity) {
        if (interstitial != null || !consent.canRequestAds()) return
        InterstitialAd.load(activity, BuildConfig.ADMOB_INTERSTITIAL_ID, AdRequest.Builder().build(),
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: InterstitialAd) { interstitial = ad }
                override fun onAdFailedToLoad(error: LoadAdError) { interstitial = null }
            })
    }

    /** Montre parfois une pub plein écran, puis lance [then] (la chaîne). */
    fun beforePlay(activity: Activity, then: () -> Unit) {
        val ad = interstitial
        val due = SystemClock.elapsedRealtime() - lastShown >= INTERSTITIAL_EVERY_MS
        if (ad == null || !due) return then()
        interstitial = null
        lastShown = SystemClock.elapsedRealtime()
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() { then(); loadInterstitial(activity) }
            override fun onAdFailedToShowFullScreenContent(e: com.google.android.gms.ads.AdError) { then(); loadInterstitial(activity) }
        }
        ad.show(activity)
    }

    /** Europe : la personne doit pouvoir changer son choix de consentement. */
    fun privacyOptionsAvailable(): Boolean =
        ::consent.isInitialized &&
            consent.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    fun showPrivacyOptions(activity: Activity) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { _ -> }
    }
}
