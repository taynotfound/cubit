package com.cubit.game

import android.app.Activity
import android.content.Intent
import android.net.Uri

/**
 * Where this build's updates come from. Each store's build has its own copy of this file (src/github, src/fdroid,
 * src/play), so a build only ever asks the place it was installed from. This one: F-Droid, which builds each release
 * itself and so has it a few days after GitHub. Cubit never downloads an update here: the card opens F-Droid.
 */
object StoreUpdates {
    const val STORE = "F-Droid"
    /** The button on the update card and on the About page. */
    val GET get() = tr("Open F-Droid")
    val WHATS_NEW: String? = null

    /** Asks F-Droid which version it offers. [done] gets it ("1.12.0"), or null if F-Droid can't be reached. */
    fun latest(activity: Activity, done: (String?) -> Unit) =
        Net.get("https://f-droid.org/api/v1/packages/${BuildConfig.APPLICATION_ID}") { done(it?.let(Versions::fdroid)) }

    /** True when [latest], as [latest] gave it, is newer than this install. */
    fun newer(latest: String, appVersion: String) = Net.newer(latest, appVersion)

    fun notice(latest: String) = tr("Cubit {0} is on F-Droid.", latest)
    fun detail(latest: String) = tr("Version {0} is on F-Droid. Update it there, like any other app.", latest)
    fun button(latest: String) = GET

    /** The F-Droid app opens its own links; without it, the browser shows the page. */
    fun open(activity: Activity) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/${BuildConfig.APPLICATION_ID}/"))) }
    }
}
