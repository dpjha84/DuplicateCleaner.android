package com.dpjha.cloneout.ads

import android.app.Activity
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform

/** Google's User Messaging Platform: shows the EU/UK/etc. consent form when required, before any ad is requested. */
object ConsentManager {

    /**
     * Calls [onReady] once ads may be requested (also when consent info can't be fetched but was granted
     * before). [onFinished] always runs at the end, with whether it is ready, so a failed attempt
     * (e.g. offline at first launch) can be retried later.
     */
    fun gather(activity: Activity, onReady: () -> Unit, onFinished: (Boolean) -> Unit = {}) {
        val info = UserMessagingPlatform.getConsentInformation(activity)
        info.requestConsentInfoUpdate(
            activity,
            ConsentRequestParameters.Builder().build(),
            {
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                    val ok = info.canRequestAds()
                    if (ok) onReady()
                    onFinished(ok)
                }
            },
            {
                val ok = info.canRequestAds()
                if (ok) onReady()
                onFinished(ok)
            }
        )
    }

    fun privacyOptionsRequired(activity: Activity): Boolean =
        UserMessagingPlatform.getConsentInformation(activity).privacyOptionsRequirementStatus ==
            ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    fun showPrivacyOptions(activity: Activity) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { }
    }
}
