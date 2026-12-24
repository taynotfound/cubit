package com.cubit.game

import android.app.Activity
import android.content.Intent
import android.net.Uri
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability

/**
 * Where this build's updates come from. Each store's build has its own copy of this file (src/github, src/fdroid,
 * src/play), so a build only ever asks the place it was installed from. This one: Google Play, through Play's own
 * in-app update library, the only Google code in Cubit and only in this build. It asks the Play Store app on the
 * phone, which knows whether this account has been offered the new version yet (a rollout reaches people in stages).
 */
object StoreUpdates {
    const val STORE = "Google Play"
    /** The button on the update card and on the About page. */
    val GET get() = tr("Update")
    val WHATS_NEW: String? = null
    private const val REQUEST = 7412

    /**
     * Asks the Play Store app what it offers this install. Play gives a build number and no name, so [done] gets
     * that number (this build's own when there's nothing newer), or null if Play can't be asked.
     */
    fun latest(activity: Activity, done: (String?) -> Unit) {
        runCatching {
            AppUpdateManagerFactory.create(activity.applicationContext).appUpdateInfo
                .addOnSuccessListener { info -> done((if (offered(info.updateAvailability())) info.availableVersionCode() else BuildConfig.VERSION_CODE).toString()) }
                .addOnFailureListener { done(null) }
        }.onFailure { done(null) }
    }

    private fun offered(availability: Int) =
        availability == UpdateAvailability.UPDATE_AVAILABLE || availability == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS

    /** True when [latest], as [latest] gave it, is newer than this install. */
    fun newer(latest: String, appVersion: String) = (latest.toIntOrNull() ?: 0) > BuildConfig.VERSION_CODE

    fun notice(latest: String) = tr("A new version of Cubit is on Google Play.")
    fun detail(latest: String) = tr("A new version is on Google Play. It installs over this one and keeps your progress.")
    fun button(latest: String) = GET

    /** Play's own update screen, right over the game. If Play won't show it, its store page for Cubit instead. */
    fun open(activity: Activity) {
        fun storePage() {
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${BuildConfig.APPLICATION_ID}")).setPackage("com.android.vending")) }
                .onFailure { runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${BuildConfig.APPLICATION_ID}"))) } }
        }
        runCatching {
            val manager = AppUpdateManagerFactory.create(activity.applicationContext)
            manager.appUpdateInfo.addOnSuccessListener { info ->
                val started = offered(info.updateAvailability()) && info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE) && runCatching {
                    manager.startUpdateFlowForResult(info, activity, AppUpdateOptions.newBuilder(AppUpdateType.IMMEDIATE).build(), REQUEST)
                }.getOrDefault(false)
                if (!started) storePage()
            }.addOnFailureListener { storePage() }
        }.onFailure { storePage() }
    }
}
