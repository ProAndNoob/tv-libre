package com.tvlibre.app

import android.app.Activity
import android.widget.FrameLayout

/** Version « direct » (APK) : pas de publicité. */
object Ads {
    fun start(activity: Activity, banner: FrameLayout) {}
    fun beforePlay(activity: Activity, then: () -> Unit) = then()
    fun privacyOptionsAvailable(): Boolean = false
    fun showPrivacyOptions(activity: Activity) {}
}
