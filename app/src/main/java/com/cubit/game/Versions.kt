package com.cubit.game

/** Reading version numbers out of what the stores answer (StoreUpdates). Plain Kotlin, so the tests run on a JVM. */
object Versions {
    /** True when version [a] is newer than [b], comparing dotted numbers ("1.10.0" > "1.9.2"). */
    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }; val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
        return false
    }

    /** The newest release in GitHub's answer ("1.2.0"): its tag, without the v. */
    fun github(body: String) = Regex(""""tag_name"\s*:\s*"v?([^"]+)"""").find(body)?.groupValues?.get(1)

    /**
     * The version F-Droid offers, in its answer: {"suggestedVersionCode":30,"packages":[{"versionName":"1.11.0",
     * "versionCode":30},…]}. The suggested one is what the F-Droid app installs, which can trail the newest it lists.
     */
    fun fdroid(body: String): String? {
        val code = Regex(""""suggestedVersionCode"\s*:\s*(\d+)""").find(body)?.groupValues?.get(1) ?: return null
        for (m in Regex("""\{[^{}]*\}""").findAll(body)) {
            if (Regex(""""versionCode"\s*:\s*$code\b""").containsMatchIn(m.value))
                return Regex(""""versionName"\s*:\s*"([^"]+)"""").find(m.value)?.groupValues?.get(1)
        }
        return null
    }
}
