package com.cubit.game

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.view.View

/**
 * Long-press on Cubit's icon: today's cube and the next level (or the saved one), one tap from the home screen.
 * Android 7.1 and later. They open the same cubit:// links the widget and the reminder use.
 */
object Shortcuts {
    /** [level] is the next campaign level; [saved] is whether a level is waiting to be continued. */
    fun refresh(ctx: Context, level: Int, saved: Boolean, dailyDone: Boolean) {
        if (Build.VERSION.SDK_INT < 25) return
        val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return
        fun one(id: String, short: String, long: String, glyph: Glyph, link: String) = ShortcutInfo.Builder(ctx, id)
            .setShortLabel(short).setLongLabel(long).setIcon(icon(ctx, glyph))
            .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(link), ctx, MainActivity::class.java)).build()
        // The launcher may refuse (a work profile, a rate limit while in the background): the shortcuts just stay as they were.
        runCatching {
            sm.dynamicShortcuts = listOf(
                one("play", if (saved) tr("Continue") else tr("Level {0}", level), if (saved) tr("Continue saved level") else tr("Play level {0}", level), Glyph.CUBE, "cubit://play/next"),
                one("daily", tr("Daily cube"), if (dailyDone) tr("Daily cube · solved today") else tr("Play today's cube"), Glyph.FLAME, "cubit://daily/today"),
            )
        }
    }

    /** A line icon on the house blue, in the size launchers ask for. */
    private fun icon(ctx: Context, glyph: Glyph): Icon {
        val dp = ctx.resources.displayMetrics.density
        val adaptive = Build.VERSION.SDK_INT >= 26
        val size = ((if (adaptive) 108 else 48) * dp).toInt(); val mark = ((if (adaptive) 40 else 26) * dp).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); val house = THEMES[0]
        if (adaptive) c.drawColor(house.bg) else c.drawCircle(size / 2f, size / 2f, size / 2f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = house.bg })
        val v = IconView(ctx, glyph, house.accent, (mark / dp).toInt())
        v.measure(View.MeasureSpec.makeMeasureSpec(mark, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(mark, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, mark, mark)
        c.translate((size - mark) / 2f, (size - mark) / 2f); v.draw(c)
        return if (adaptive) Icon.createWithAdaptiveBitmap(bmp) else Icon.createWithBitmap(bmp)
    }
}
