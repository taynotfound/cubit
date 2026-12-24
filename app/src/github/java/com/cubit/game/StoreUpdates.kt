package com.cubit.game

import android.app.Activity
import android.content.Intent
import android.net.Uri

/**
 * Where this build's updates come from. Each store's build has its own copy of this file (src/github, src/fdroid,
 * src/play), so a build only ever asks the place it was installed from. This one: GitHub releases. The clone build
 * (a second Cubit under its own package name) uses this file too and downloads its own APK.
 */
object StoreUpdates {
    const val STORE = "GitHub"
    /** The button on the update card and on the About page. */
    const val GET = "Get it"
    val WHATS_NEW: String? = "https://github.com/taynotfound/cubit/releases/latest"

    /** Asks GitHub for its newest release. [done] gets its version ("1.12.0"), or null if GitHub can't be reached. */
    fun latest(activity: Activity, done: (String?) -> Unit) =
        Net.get("https://api.github.com/repos/taynotfound/cubit/releases/latest") { done(it?.let(Versions::github)) }

    /** True when [latest], as [latest] gave it, is newer than this install. */
    fun newer(latest: String, appVersion: String) = Net.newer(latest, appVersion)

    fun notice(latest: String) = "Cubit $latest is out."
    fun detail(latest: String) = "Version $latest is out. It installs over this one and keeps your progress."
    fun button(latest: String) = "Download $latest"

    fun open(activity: Activity) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/taynotfound/cubit/releases/latest/download/${BuildConfig.APK}"))) }
    }
}
