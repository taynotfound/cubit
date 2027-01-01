package com.cubit.game

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.File

/**
 * Crash reports, to Cubit's own server only. A crash writes its stack trace to a file; the next start sends it, but only
 * if global rankings are on and "Send crash reports" is too. The report has no token, friend code or name: just the
 * app version, Android version, phone model and the trace. With either switch off, the file is simply deleted.
 */
object CrashReports {
    private const val FILE = "last-crash.json"

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            keep(app, e)
            previous?.uncaughtException(thread, e)
        }
    }

    /** Writes [e] down for the next start to send. Also for a failure Cubit carried on from, so it isn't lost. */
    fun keep(ctx: Context, e: Throwable) {
        runCatching {
            val trace = android.util.Log.getStackTraceString(e).take(16_000)
            val o = JSONObject().put("version", BuildConfig.VERSION_NAME).put("android", Build.VERSION.SDK_INT)
                .put("model", "${Build.MANUFACTURER} ${Build.MODEL}".take(60)).put("trace", trace)
            File(ctx.filesDir, FILE).writeText(o.toString())
        }
    }

    /** Sends the crash from the last run, if there was one and the player allows it. */
    fun sendPending(ctx: Context, prefs: Prefs) {
        val f = File(ctx.filesDir, FILE)
        if (!f.exists()) return
        if (!prefs.postOnline || !prefs.crashReports) { f.delete(); return }
        val body = runCatching { f.readText() }.getOrNull() ?: run { f.delete(); return }
        Net.crash(body) { ok -> if (ok) f.delete() }
    }
}
