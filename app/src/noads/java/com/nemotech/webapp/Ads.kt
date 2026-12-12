package com.nemotech.webapp

import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity

/** Used when ADMOB_APP_ID is empty: no ads SDK in the app at all. */
@Suppress("UNUSED_PARAMETER")
class Ads(
    activity: AppCompatActivity,
    container: FrameLayout,
    onPrivacyOptionsRequired: (Boolean) -> Unit
) {
    fun start() {}
    fun showPrivacyOptions() {}
    fun setKeyboardVisible(visible: Boolean) {}
    fun onPageChanged() {}
    fun resume() {}
    fun pause() {}
    fun destroy() {}
}
