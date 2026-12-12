package com.nemotech.webapp

import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.ads.AdError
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

/**
 * AdMob: consent first (UMP, required for EU/UK users), then an adaptive banner
 * above the bottom bar and an optional, rate-limited interstitial between pages.
 * Compiled only when ADMOB_APP_ID is set in app.properties.
 */
class Ads(
    private val activity: AppCompatActivity,
    private val container: FrameLayout,
    private val onPrivacyOptionsRequired: (Boolean) -> Unit
) {
    private val consent: ConsentInformation = UserMessagingPlatform.getConsentInformation(activity)
    private var started = false
    private var banner: AdView? = null
    private var bannerLoaded = false
    private var keyboardVisible = false
    private var interstitial: InterstitialAd? = null
    private var interstitialLoading = false
    private var pagesSinceAd = 0
    private var lastFullScreenAt = 0L

    // Debug builds always use Google's test units, so you never click your own real ads.
    private val bannerId =
        if (BuildConfig.DEBUG && BuildConfig.ADMOB_BANNER_ID.isNotEmpty()) TEST_BANNER else BuildConfig.ADMOB_BANNER_ID
    private val interstitialId =
        if (BuildConfig.DEBUG && BuildConfig.ADMOB_INTERSTITIAL_ID.isNotEmpty()) TEST_INTERSTITIAL else BuildConfig.ADMOB_INTERSTITIAL_ID

    fun start() {
        val params = ConsentRequestParameters.Builder().build()
        consent.requestConsentInfoUpdate(
            activity,
            params,
            {
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { _ ->
                    updatePrivacyButton()
                    if (consent.canRequestAds()) startAds()
                }
            },
            { _ -> if (consent.canRequestAds()) startAds() }
        )
        // Returning users who already answered can see ads immediately
        if (consent.canRequestAds()) startAds()
    }

    private fun updatePrivacyButton() {
        onPrivacyOptionsRequired(
            consent.privacyOptionsRequirementStatus ==
                ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        )
    }

    fun showPrivacyOptions() {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { _ -> updatePrivacyButton() }
    }

    private fun startAds() {
        if (started || activity.isFinishing || activity.isDestroyed) return
        started = true
        // No full-screen ad in the first minutes after launch (AdMob policy + UX)
        lastFullScreenAt = SystemClock.elapsedRealtime()
        MobileAds.initialize(activity) {}
        if (bannerId.isNotEmpty()) loadBanner()
        if (interstitialId.isNotEmpty() && BuildConfig.INTERSTITIAL_EVERY > 0) loadInterstitial()
    }

    private fun loadBanner() {
        val metrics = activity.resources.displayMetrics
        val widthDp = (metrics.widthPixels / metrics.density).toInt()
        val adView = AdView(activity).apply {
            adUnitId = bannerId
            setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, widthDp))
            adListener = object : AdListener() {
                override fun onAdLoaded() {
                    bannerLoaded = true
                    refreshBannerVisibility()
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    bannerLoaded = false
                    refreshBannerVisibility()
                }
            }
        }
        container.removeAllViews()
        container.addView(adView)
        banner = adView
        adView.loadAd(AdRequest.Builder().build())
    }

    /** Hide the banner while typing so it can't be tapped by accident. */
    fun setKeyboardVisible(visible: Boolean) {
        keyboardVisible = visible
        refreshBannerVisibility()
    }

    private fun refreshBannerVisibility() {
        container.visibility = if (bannerLoaded && !keyboardVisible) View.VISIBLE else View.GONE
    }

    private fun loadInterstitial() {
        if (interstitialLoading || interstitial != null) return
        interstitialLoading = true
        InterstitialAd.load(
            activity,
            interstitialId,
            AdRequest.Builder().build(),
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: InterstitialAd) {
                    interstitialLoading = false
                    interstitial = ad
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    interstitialLoading = false
                    interstitial = null
                }
            }
        )
    }

    /** Call after each successful page load: a natural break between screens. */
    fun onPageChanged() {
        if (!started || BuildConfig.INTERSTITIAL_EVERY <= 0) return
        pagesSinceAd++
        val ad = interstitial ?: run { loadInterstitial(); return }
        val now = SystemClock.elapsedRealtime()
        if (pagesSinceAd < BuildConfig.INTERSTITIAL_EVERY || now - lastFullScreenAt < MIN_GAP_MS) return
        if (activity.isFinishing || activity.isDestroyed) return

        pagesSinceAd = 0
        lastFullScreenAt = now
        interstitial = null
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                lastFullScreenAt = SystemClock.elapsedRealtime()
                loadInterstitial()
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                loadInterstitial()
            }
        }
        ad.show(activity)
    }

    fun resume() = banner?.resume()
    fun pause() = banner?.pause()

    fun destroy() {
        banner?.destroy()
        banner = null
        interstitial = null
    }

    private companion object {
        const val MIN_GAP_MS = 120_000L
        const val TEST_BANNER = "ca-app-pub-3940256099942544/9214589741"
        const val TEST_INTERSTITIAL = "ca-app-pub-3940256099942544/1033173712"
    }
}
