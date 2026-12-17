package com.cubit.game

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import kotlin.random.Random

/** Sound effects (Kenney CC0 packs, see assets/licenses). Variants plus slight pitch drift keep repeats from grating. */
object Sfx {
    var enabled = true
    private var pool: SoundPool? = null
    private val ids = HashMap<String, IntArray>()
    private var lastFlap = 0L

    fun init(ctx: Context) {
        if (pool != null) return
        val p = SoundPool.Builder().setMaxStreams(8).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        ).build()
        fun load(name: String, vararg res: Int) { ids[name] = IntArray(res.size) { p.load(ctx, res[it], 1) } }
        load("slide", R.raw.sfx_slide_1, R.raw.sfx_slide_2, R.raw.sfx_slide_3)
        load("bump", R.raw.sfx_bump_1, R.raw.sfx_bump_2, R.raw.sfx_bump_3)
        // Clacks cut from a real split-flap recording supplied by the user.
        load("flap", R.raw.sfx_flap_1, R.raw.sfx_flap_2, R.raw.sfx_flap_3, R.raw.sfx_flap_4, R.raw.sfx_flap_5)
        load("click", R.raw.sfx_click); load("toggle", R.raw.sfx_toggle); load("hint", R.raw.sfx_hint)
        load("start", R.raw.sfx_start); load("win", R.raw.sfx_win); load("lose", R.raw.sfx_lose)
        // Synthesized by tools/chimes.py, in the play music's key.
        load("combo", R.raw.sfx_combo); load("ready", R.raw.sfx_ready); load("boom", R.raw.sfx_boom)
        pool = p
    }

    private fun play(name: String, vol: Float, drift: Float = 0f, rate: Float = 1f) {
        val p = pool ?: return
        if (!enabled) return
        val v = ids[name] ?: return
        p.play(v[Random.nextInt(v.size)], vol, vol, 1, 0, (rate * (1f + (Random.nextFloat() * 2 - 1) * drift)).coerceIn(0.5f, 2f))
    }

    /** Semitones from the bell's G4 for each step of a combo: C major pentatonic from C4 up to G5, so quick clears
     *  climb like a little tune in the music's key, and hold at the top. */
    private val LADDER = intArrayOf(-7, -5, -3, 0, 2, 5, 7, 9, 12)
    fun ladderRate(step: Int) = Math.pow(2.0, LADDER[(step - 1).coerceIn(0, LADDER.size - 1)] / 12.0).toFloat()

    /** Clear number [step] of a combo (1 = the first clear after a pause or a bump). */
    fun combo(step: Int) = play("combo", 0.16f + 0.02f * minOf(step, 8), rate = ladderRate(step))

    fun slide() = play("slide", 0.45f, 0.05f)
    fun bump() = play("bump", 0.55f, 0.06f)
    fun click() = play("click", 0.3f)
    fun toggle() = play("toggle", 0.25f)
    fun hint() = play("hint", 0.45f)
    fun start() = play("start", 0.4f)
    fun win() = play("win", 0.6f)
    fun lose() = play("lose", 0.5f)
    /** The pink arrow can go now. */
    fun ready() = play("ready", 0.5f)
    fun boom() = play("boom", 0.6f, 0.08f)

    /** Split-flap clack; throttled so a whole board flipping reads as a rattle, not a wall of noise. */
    fun flap(vol: Float = 0.11f) {
        val now = SystemClock.uptimeMillis()
        if (now - lastFlap < 70) return
        lastFlap = now
        play("flap", vol, 0.05f)
    }
}

/** Background loops, synthesized by tools/music.py: a slow one for the menus, one with a little pulse for play. */
object Music {
    var enabled = true; set(v) { field = v; if (v) resume() else player?.pause() }
    private var ctx: Context? = null
    private var player: android.media.MediaPlayer? = null
    private var current = 0

    fun init(c: Context) { ctx = c.applicationContext }

    fun menu() = play(R.raw.music_menu, 0.22f)
    fun game() = play(R.raw.music_play, 0.18f)

    private var next: android.media.MediaPlayer? = null
    private var vol = 1f

    private fun play(res: Int, vol: Float) {
        if (res == current && player != null) { resume(); return }
        player?.release(); next?.release(); player = null; next = null; current = res; this.vol = vol
        player = make(res) ?: return
        queueNext()
        resume()
    }

    /** The player's music volume (Settings), 0 to 1, on top of each track's own level. */
    var level = 1f
        set(v) { field = v.coerceIn(0f, 1f); listOfNotNull(player, next).forEach { it.setVolume(vol * field, vol * field) } }

    private fun make(res: Int) = ctx?.let { android.media.MediaPlayer.create(it, res) }?.apply { setVolume(vol * level, vol * level) }

    // isLooping seeks back to the start when the track ends, which leaves an audible gap on many phones. A second
    // player queued with setNextMediaPlayer starts the moment the first ends, so the (seamless) loop plays without one.
    private fun queueNext() {
        val p = player ?: return
        val res = current
        next = make(res)?.also { p.setNextMediaPlayer(it) } ?: run { p.isLooping = true; return } // no second player: loop with the gap
        p.setOnCompletionListener { done ->
            if (res != current) return@setOnCompletionListener
            done.release(); player = next; next = null; queueNext()
        }
    }

    /** False while the app is in the background: nothing that happens there (a World Cube update, a level that
     *  finishes loading) may start the music. */
    var foreground = true
    fun resume() { if (enabled && foreground) player?.takeIf { !it.isPlaying }?.start() }
    fun pause() { player?.takeIf { it.isPlaying }?.pause() }
}
