package com.cubit.game

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Renders the cube with a hand-rolled perspective projection on Canvas and runs the tap/slide rules. */
class GameView(ctx: Context) : View(ctx) {

    interface Listener {
        fun onArrowRemoved(left: Int, total: Int)
        fun onMistake()
        fun onTargetFreed()
        /** Every counted tap, before its outcome callback; ranked runs send these to the server for replay. */
        fun onTap(arrow: Int)
        /** Two fingers tapped without moving: Clean mode's undo, since it has no buttons. */
        fun onTwoFingerTap() {}
        /** Twist mode: the player twisted face [f]. */
        fun onTwist(f: Int) {}
        /** A bomb arrow left and took [count] other arrows with it, set off by [bombs] bombs (more than one: a chain). */
        fun onBomb(count: Int, bombs: Int) {}
        /** The pink arrow's way out just came clear: it can leave now. Once per opening; an undo that blocks it again
         *  re-arms it. */
        fun onTargetReady() {}
    }

    var listener: Listener? = null
    /** The clock the animations run on. A clip of a solve is drawn frame by frame on a clock of its own (shareClip). */
    var clock: (() -> Long)? = null
    private fun clockMs() = clock?.invoke() ?: SystemClock.uptimeMillis()
    var theme: Theme = THEMES[0]
    var tintSides = true
    var sideMarkers = true
    var arrowColor = 0
    var thickness = 5
    /** Taps are ignored once the round is over (win, out of lives, time up). */
    var inputEnabled = true
    /** Slow idle turn, used for the home-screen cube. */
    var autoSpin = false
    /** Clean mode's look: a see-through cube on the colourway's ground, flat arrows that fade with depth. */
    var glass = false
    /** No background of its own: for a preview sitting on a card. */
    var transparent = false
    /** Full-clear goal: the pink arrow only leaves once every other arrow is gone. */
    var pinkLast = false
        set(v) { field = v; if (::puzzle.isInitialized) targetReady = wayOf(puzzle.target) != Puzzle.STUCK } // set after load()
    /** Accessibility: a white stripe down the pink arrow, so it doesn't rely on colour alone. */
    var markTarget = false
    /** Older phones: no arrow shadows, a still glow on the pink arrow instead of a beat, fewer particles.
     *  Mostly it lets the view stop redrawing once nothing moves, instead of 60 frames a second all round. */
    var lite = false

    // ---- character (You → Fun). All of it is looks: the rules and what a ranked run records never change. ----

    /** What a blocked arrow says when it's tapped again and again. Empty: arrows keep it to themselves. */
    var moods: List<String> = emptyList()
    var exitStyle = ExitStyle.SLIDE
    /** What the boss does on this cube, or null. */
    var boss: Boss? = null
    /** April 1: the pink arrow has a moustache. */
    var moustache = false
    private var fireworksUntil = 0L
    private var nextFirework = 0L
    fun fireworks() { fireworksUntil = clockMs() + 1600; nextFirework = 0L; invalidate() }

    /** The arrow last bumped, how often in a row, and the one that has had enough. */
    private var bumped = -1
    private var bumps = 0
    private var sulking = -1
    private var sulkAt = 0L
    private var sulkLine = ""
    private val sulks get() = sulking >= 0 && !removed[sulking] && clockMs() - sulkAt < SULK_MS

    /** The boss has painted the pink arrow like the rest: until half the cube is clear, or its way out is. */
    private val disguised get() = boss?.disguise == true && inputEnabled && !targetReady && remaining > total / 2
    /** The one face with its lights on, or -1 when all of them are. */
    private val litFace get() = if (boss?.dark == true && inputEnabled && !glass) (0 until 6).maxBy { facing(it) } else -1

    private lateinit var puzzle: Puzzle
    private lateinit var occ: IntArray
    private lateinit var removed: BooleanArray
    private lateinit var tracks: Array<Track>
    /** Two-way arrows' and hydras' tracks run backwards too: tail first, for leaving that way and for the second arrowhead. */
    private lateinit var revTracks: Array<Track?>
    var remaining = 0; private set
    /** Whether the pink arrow's way out is clear, as last told to the listener ([Listener.onTargetReady]). */
    private var targetReady = false
    val total get() = puzzle.paths.size

    /** [rev]: leaving tail first, along the reversed track. [split]: one half of a hydra, which comes apart in the middle. */
    private class Anim(val arrow: Int, val escape: Boolean, val start: Long, val dist: Float, val rev: Boolean = false, val nope: Boolean = false, val split: Boolean = false)
    private val anims = ArrayList<Anim>()
    private var hintArrow = -1
    /** What each tap removed, in order, for undo: the arrow, then any a bomb took with it. */
    private val history = ArrayList<IntArray>()
    /** Ghost race: another player's run replayed on a private copy of the board; arrows it has cleared draw faintly. */
    var ghostOn = false
    private lateinit var ghostOcc: IntArray
    private lateinit var ghostGone: BooleanArray
    private val ghostHist = ArrayList<IntArray>()
    var ghostLeft = 0; private set
    /** Faces each track touches (bit per face), so glass mode only builds an arrow in the passes that need it. */
    private lateinit var faceMask: IntArray
    private var scanUntil = 0L

    // Camera: rotation matrix (row-major 3×3), zoom and screen-space pan.
    private val rot = FloatArray(9)
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private val camDist = 6f
    /** Coasting spin in radians per second about the screen axes (tilt, turn). */
    private var spinX = 0f
    private var spinY = 0f

    /** One arrow's full route: its body, the straight run to the face edge (on Nightmare a lap of the cube first), then off into space. */
    private class Track(val x: FloatArray, val y: FloatArray, val z: FloatArray, val t: FloatArray, val segFace: IntArray, val headT: Float, val headFace: Int, val rayCells: IntArray,
                        /** Through a wormhole: where the way out carries on, from the far portal (t = 0) to that face's edge and off. */
                        val out: Track? = null,
                        /** Steps from the head to the far portal: the head is there once the arrow has slid this far. */
                        val outAt: Int = 0)

    fun load(p: Puzzle) {
        puzzle = p; armed = -1; bumped = -1; bumps = 0; sulking = -1
        half = FloatArray(3) { p.cube.dims[it] / p.cube.n.toFloat() }
        roomy = kotlin.math.sqrt(3f / half.fold(0f) { a, x -> a + x * x }).coerceIn(1f, 1.35f)
        val cube = p.cube
        occ = IntArray(cube.size) { -1 }
        p.paths.forEachIndexed { i, path -> path.forEach { occ[it] = i } }
        removed = BooleanArray(p.paths.size)
        remaining = p.paths.size
        targetReady = wayOf(p.target) != Puzzle.STUCK // a pink arrow that starts free gets no chime
        anims.clear(); hintArrow = -1; scanUntil = 0L; history.clear(); blocker = -1; clearPreview(); turnStart = 0L; lastMissAt = 0L
        ghostOcc = occ.copyOf(); ghostGone = BooleanArray(p.paths.size); ghostHist.clear(); ghostOn = false; ghostLeft = p.paths.size
        wormholes = (0 until cube.size).filter { p.warp[it] > it }
        tracks = Array(p.paths.size) { buildTrack(p.paths[it], p.dirs[it], p.exit(it)) }
        revTracks = Array(p.paths.size) { if (p.twoWay[it] || p.hydra[it]) buildTrack(p.paths[it].reversedArray(), p.tailDir(it), p.tailExit(it)) else null }
        // The faces an arrow's body lies on (not its way out, which on Nightmare goes all round the cube).
        faceMask = IntArray(tracks.size) { a -> p.paths[a].fold(0) { m, c -> m or (1 shl cube.face[c]) } }
        inputEnabled = true
        resetView()
        // Intro: start half-size and turned away, then coast into the resting pose.
        rotateBy(0f, -1.2f); spinY = 6f // coasts 6/5 = 1.2 rad back to rest
        introStart = clockMs()
    }

    /** Turns the cube so a face with arrows still on it faces you (free ones first), for finding the last few. */
    fun findNext() {
        val left = puzzle.paths.indices.filter { !removed[it] }
        val a = left.firstOrNull { it != puzzle.target && wayOf(it) != Puzzle.STUCK } ?: left.firstOrNull { it != puzzle.target } ?: left.firstOrNull() ?: return
        faceOn(tracks[a].headFace, rot)
        // Recentre too, or a zoomed/panned view could leave the face it just turned to off-screen.
        zoom = 1f; panX = 0f; panY = 0f
        spinX = 0f; spinY = 0f; hintArrow = a
        invalidate()
    }

    /** The camera rotation that shows face [f] head on, with the usual three-quarter tilt, written into [out]. */
    private fun faceOn(f: Int, out: FloatArray, ta: Float = 0.5f, tb: Float = -0.65f) {
        val ax = f / 2; val s = if (f % 2 == 0) 1f else -1f
        // Base rotation with the face normal as the view axis, then the tilt.
        val n = FloatArray(3).also { it[ax] = s }
        val u = FloatArray(3).also { it[(ax + 1) % 3] = 1f }
        val v = floatArrayOf(n[1] * u[2] - n[2] * u[1], n[2] * u[0] - n[0] * u[2], n[0] * u[1] - n[1] * u[0])
        val base = floatArrayOf(u[0], u[1], u[2], v[0], v[1], v[2], n[0], n[1], n[2])
        val ry = floatArrayOf(cos(tb), 0f, sin(tb), 0f, 1f, 0f, -sin(tb), 0f, cos(tb))
        val rx = floatArrayOf(1f, 0f, 0f, 0f, cos(ta), -sin(ta), 0f, sin(ta), cos(ta))
        mul(rx, ry, m); mul(m, base, out)
    }

    /** Skips the spin-in, for drawing a still (the share card). */
    fun settle() { introStart = 0L; resetView() }

    fun resetView() {
        val a = 0.5f; val b = -0.65f
        // rot = Rx(a) * Ry(b)
        val ry = floatArrayOf(cos(b), 0f, sin(b), 0f, 1f, 0f, -sin(b), 0f, cos(b))
        val rx = floatArrayOf(1f, 0f, 0f, 0f, cos(a), -sin(a), 0f, sin(a), cos(a))
        mul(rx, ry, rot)
        zoom = 1f; panX = 0f; panY = 0f; spinX = 0f; spinY = 0f
        invalidate()
    }

    private fun buildTrack(path: IntArray, dir: Int, ray: IntArray): Track {
        val cube = puzzle.cube; val n = cube.n.toFloat()
        // Through a wormhole the arrow is drawn only as far as the portal, where it sinks out of sight.
        val jump = ray.indexOfFirst { puzzle.warp[it] >= 0 }
        val cells = path + (if (jump >= 0) ray.copyOf(jump + 1) else ray)
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>(); val zs = ArrayList<Float>(); val ts = ArrayList<Float>(); val fs = ArrayList<Int>()
        fun add(x: Int, y: Int, z: Int, t: Float, f: Int) { xs.add(x / n); ys.add(y / n); zs.add(z / n); ts.add(t); fs.add(f) }
        add(cube.px[cells[0]], cube.py[cells[0]], cube.pz[cells[0]], 0f, cube.face[cells[0]])
        for (i in 1 until cells.size) {
            val p = cells[i - 1]; val c = cells[i]; val fc = cube.face[c]
            if (cube.face[p] != fc) add(cube.px[p] + DX[fc], cube.py[p] + DY[fc], cube.pz[p] + DZ[fc], i - 0.5f, cube.face[p])
            add(cube.px[c], cube.py[c], cube.pz[c], i.toFloat(), fc)
        }
        val last = cells.last(); val lt = (cells.size - 1).toFloat(); val fl = cube.face[last]
        if (jump >= 0) {
            // Straight down into the portal: edge-on to the face, so the ribbon narrows to nothing as it goes.
            val deep = 2 * cube.n
            add(cube.px[last] - DX[fl] * deep, cube.py[last] - DY[fl] * deep, cube.pz[last] - DZ[fl] * deep, lt + path.size + 8f, -1)
            return Track(xs.toFloatArray(), ys.toFloatArray(), zs.toFloatArray(), ts.toFloatArray(), fs.toIntArray(),
                (path.size - 1).toFloat(), cube.face[path.last()], ray, outTrack(ray.copyOfRange(jump + 1, ray.size), dir, path.size), jump + 2)
        }
        add(cube.px[last] + DX[dir], cube.py[last] + DY[dir], cube.pz[last] + DZ[dir], lt + 0.5f, fl)
        val fly = path.size + 8
        add(cube.px[last] + DX[dir] * (1 + 2 * fly), cube.py[last] + DY[dir] * (1 + 2 * fly), cube.pz[last] + DZ[dir] * (1 + 2 * fly), lt + 0.5f + fly, -1)
        return Track(xs.toFloatArray(), ys.toFloatArray(), zs.toFloatArray(), ts.toFloatArray(), fs.toIntArray(),
            (path.size - 1).toFloat(), cube.face[path.last()], ray)
    }

    /** The far side of a wormhole: out of the portal ([cells] starts there), on in [dir], the way the arrow was
     *  already going, to that face's edge and off into space. */
    private fun outTrack(cells: IntArray, dir: Int, len: Int): Track {
        val cube = puzzle.cube; val n = cube.n.toFloat(); val f = cube.face[cells[0]]; val k = cells.size + 2
        val x = FloatArray(k); val y = FloatArray(k); val z = FloatArray(k); val t = FloatArray(k); val fs = IntArray(k) { f }
        for (i in cells.indices) { x[i] = cube.px[cells[i]] / n; y[i] = cube.py[cells[i]] / n; z[i] = cube.pz[cells[i]] / n; t[i] = i.toFloat() }
        val last = cells.last(); val m = cells.size - 1; val fly = len + 8
        x[m + 1] = (cube.px[last] + DX[dir]) / n; y[m + 1] = (cube.py[last] + DY[dir]) / n; z[m + 1] = (cube.pz[last] + DZ[dir]) / n; t[m + 1] = m + 0.5f
        x[m + 2] = (cube.px[last] + DX[dir] * (1 + 2 * fly)) / n; y[m + 2] = (cube.py[last] + DY[dir] * (1 + 2 * fly)) / n; z[m + 2] = (cube.pz[last] + DZ[dir] * (1 + 2 * fly)) / n
        t[m + 2] = m + 0.5f + fly; fs[m + 2] = -1
        return Track(x, y, z, t, fs, (len - 1).toFloat(), f, cells)
    }

    // ---- rules ----

    /** How [a] can leave right now ([Puzzle.HEAD], [Puzzle.TAIL]) or [Puzzle.STUCK]: locks, two-way arrows, and on a
     *  full clear the pink arrow stays put until it's alone. */
    private fun wayOf(a: Int) =
        if (pinkLast && a == puzzle.target && remaining > 1) Puzzle.STUCK else puzzle.way(a, occ, removed)

    /** Every way out arrow [a] needs clear: its head's, and a hydra's tail's too. */
    private fun needs(a: Int) = if (puzzle.hydra[a]) listOfNotNull(tracks[a], revTracks[a]) else listOf(tracks[a])
    private fun blockerOn(tr: Track, a: Int) = tr.rayCells.firstOrNull { occ[it] >= 0 && occ[it] != a }?.let { occ[it] } ?: -1

    /** How far a stuck arrow nudges before it bounces back: up to whatever blocks its head (a locked one barely moves). */
    private fun bounceAt(a: Int) = tracks[a].rayCells.indexOfFirst { occ[it] >= 0 && occ[it] != a }.coerceAtLeast(0)

    /** The first arrow standing in [a]'s way out, or -1 (nothing in the way: the pink arrow waiting to go last). */
    private fun blockerOf(a: Int) = needs(a).firstNotNullOfOrNull { tr -> blockerOn(tr, a).takeIf { it >= 0 } } ?: -1

    /** After a bump, the arrow that was in the way glows red for a moment, so you see what stopped it. */
    private var blocker = -1
    private var blockerAt = 0L
    private val blockerFlashing get() = blocker >= 0 && clockMs() - blockerAt < BLOCKER_MS

    private fun tapArrow(a: Int) {
        if (anims.any { it.arrow == a }) return
        if (a == hintArrow) hintArrow = -1
        listener?.onTap(a)
        val way = wayOf(a)
        val now = clockMs()
        if (way != Puzzle.STUCK) {
            val group = take(a, occ, removed)
            remaining -= group.size; history.add(group)
            if (hintArrow in group) hintArrow = -1
            if (preview in group) preview = -1
            group.forEach {
                anims.add(Anim(it, true, now, 0f, rev = it == a && way == Puzzle.TAIL, split = puzzle.hydra[it]))
                if (puzzle.hydra[it]) anims.add(Anim(it, true, now, 0f, rev = true, split = true))
            }
            // Out through a wormhole: a flash where it comes out, on the far side.
            (if (way == Puzzle.TAIL) revTracks[a]?.rayCells else tracks[a].rayCells)?.firstOrNull { puzzle.warp[it] >= 0 }?.let { pIn ->
                val q = puzzle.warp[pIn]; val n = puzzle.cube.n.toFloat()
                if (faceVisible(puzzle.cube.face[q])) { project(puzzle.cube.px[q] / n, puzzle.cube.py[q] / n, puzzle.cube.pz[q] / n, p1); burst(p1[0], p1[1], WORMHOLE_COLORS[0], 18, 1f) }
            }
            pointAt(tracks[a], tracks[a].headT, p1)
            if (a == puzzle.target) {
                burst(p1[0], p1[1], PINK, 46, 1.6f)
                confetti()
            } else if (puzzle.bombs[a]) {
                burst(p1[0], p1[1], BOMB, 40, 1.8f); burst(p1[0], p1[1], Color.WHITE, 14, 1.2f)
                shakeStart = now - 120 // a short jolt, without the red flash of a bump
                listener?.onBomb(group.size - 1, group.count { puzzle.bombs[it] })
            } else burst(p1[0], p1[1], theme.accent, 12, 1f)
            listener?.onArrowRemoved(remaining, total)
            if (a == puzzle.target) listener?.onTargetFreed()
            else if (!targetReady && !removed[puzzle.target] && wayOf(puzzle.target) != Puzzle.STUCK) { targetReady = true; listener?.onTargetReady() }
        } else {
            if (a == bumped) bumps++ else { bumped = a; bumps = 1 }
            val nope = moods.isNotEmpty() && bumps > 1
            if (nope) { sulking = a; sulkAt = now; sulkLine = moods.random() }
            anims.add(Anim(a, false, now, if (nope) 0f else bounceAt(a) + 0.12f, nope = nope))
            blocker = blockerOf(a); blockerAt = now
            val key = puzzle.keys[a]
            if (key >= 0 && !removed[key]) hintArrow = key // a locked arrow points out its key
            shakeStart = now
            listener?.onMistake()
        }
        invalidate()
    }

    /** The last hint is still on the cube and that arrow can still leave. */
    val hintShowing get() = hintArrow >= 0 && !removed[hintArrow] && wayOf(hintArrow) != Puzzle.STUCK

    /** The lit hint again: turns the cube to it if it's out of sight. */
    fun showHintAgain() { if (hintShowing && !faceVisible(tracks[hintArrow].headFace)) demoLookAt(hintArrow) else invalidate() }

    /** Highlights a free arrow, preferring one on a face the player can see. */
    fun showHint(): Boolean {
        val free = puzzle.paths.indices.filter { !removed[it] && anims.none { an -> an.arrow == it } && wayOf(it) != Puzzle.STUCK }
        if (free.isEmpty()) return false
        hintArrow = free.firstOrNull { faceVisible(tracks[it].headFace) } ?: free.first()
        invalidate()
        return true
    }

    /** Puts the most recently removed arrow back (and what a bomb took with it). Returns it, or -1 if there's nothing to undo. */
    fun undoLast(): Int {
        val group = history.removeLastOrNull() ?: return -1
        for (b in group) { puzzle.paths[b].forEach { occ[it] = b }; removed[b] = false }
        remaining += group.size
        targetReady = wayOf(puzzle.target) != Puzzle.STUCK
        anims.removeAll { it.arrow in group }
        invalidate()
        return group[0]
    }

    /** Removes arrow [a] from a board, with whatever it blasts if it's a bomb. Returns every arrow it removed, [a] first. */
    private fun take(a: Int, board: IntArray, gone: BooleanArray): IntArray {
        val group = puzzle.cleared(a, gone)
        for (b in group) { puzzle.paths[b].forEach { board[it] = -1 }; gone[b] = true }
        return group
    }

    /** World Cube: arrows other players cleared. They fly off (or just vanish when [animate] is off), with no callbacks. */
    fun removeExternal(list: List<Int>, animate: Boolean) {
        val now = clockMs()
        for (a in list) {
            if (a !in tracks.indices || removed[a]) continue
            puzzle.paths[a].forEach { occ[it] = -1 }; removed[a] = true; remaining--
            if (a == hintArrow) hintArrow = -1
            if (animate) anims.add(Anim(a, true, now, 0f))
        }
        if (!animate) introStart = 0L
        invalidate()
    }

    /** Restores a saved level: applies its recorded taps instantly, without animation, sound or callbacks. */
    fun applyInstant(moves: List<LongArray>) {
        for (m in moves) {
            val a = m[0].toInt()
            if (a == UNDO_TAP) { undoLast(); continue }
            if (a <= TWIST_TAP && a > TWIST_TAP - 6) { twist(TWIST_TAP - a, show = false); continue }
            if (a !in tracks.indices || removed[a] || wayOf(a) == Puzzle.STUCK) continue
            val group = take(a, occ, removed)
            remaining -= group.size; history.add(group)
        }
        // Where the saved level stood, so the "now!" chime doesn't sound for a way out that was already clear.
        targetReady = !removed[puzzle.target] && wayOf(puzzle.target) != Puzzle.STUCK
        introStart = 0L
        invalidate()
    }

    /** Plays one of the ghost's moves on its own board. Returns true when that move freed the pink arrow. */
    fun ghostTap(a: Int): Boolean {
        if (a == UNDO_TAP) {
            val group = ghostHist.removeLastOrNull() ?: return false
            for (b in group) { puzzle.paths[b].forEach { ghostOcc[it] = b }; ghostGone[b] = false }
            ghostLeft += group.size
            invalidate(); return false
        }
        if (a !in tracks.indices || ghostGone[a]) return false
        if (pinkLast && a == puzzle.target && ghostLeft > 1) return false
        if (puzzle.way(a, ghostOcc, ghostGone) == Puzzle.STUCK) return false
        val group = take(a, ghostOcc, ghostGone); ghostHist.add(group); ghostLeft -= group.size
        invalidate()
        return a == puzzle.target
    }

    private fun ghosted(a: Int) = ghostOn && ghostGone[a]

    /** The win: a slow turntable spin while the confetti falls. */
    fun celebrate() { autoSpin = true; invalidate() }

    /** Replays drive taps directly, bypassing [inputEnabled]. */
    fun playTap(a: Int) { if (a in tracks.indices && !removed[a]) tapArrow(a) }

    /** Scan powerup: every arrow that could leave right now glows for a few seconds. */
    fun scan() { scanUntil = clockMs() + 3000; invalidate() }

    // ---- projection ----

    private var introStart = 0L
    private val introScale: Float get() {
        val t = ((clockMs() - introStart) / 700f).coerceIn(0f, 1f) - 1f
        return 0.5f + 0.5f * (1f + 2.70158f * t * t * t + 1.70158f * t * t) // ease-out-back
    }
    /** Height the screen's header and footer cover where this view runs under them (the play screen); in landscape
     *  they eat enough of it that a cube sized to the full height ran under the header. */
    var chromeY = 0f
    private val fit get() = min(width.toFloat(), height - chromeY) * roomy
    /** A box is slimmer than the cube around it, so it can come closer before its corners leave the screen. */
    private var roomy = 1f
    private val focal get() = 1.55f * fit * zoom * introScale
    private val tmp = FloatArray(2)

    private fun project(x: Float, y: Float, z: Float, out: FloatArray = tmp): FloatArray {
        val vx = rot[0] * x + rot[1] * y + rot[2] * z
        val vy = rot[3] * x + rot[4] * y + rot[5] * z
        val vz = rot[6] * x + rot[7] * y + rot[8] * z
        val s = focal / (camDist - vz)
        out[0] = width / 2f + panX + vx * s
        out[1] = height / 2f + panY - vy * s
        return out
    }

    /** How far each pair of faces is from the middle: 1 on a cube, less on a box's shorter axes. */
    private var half = floatArrayOf(1f, 1f, 1f)

    /** Face f (plane at distance [half] along its normal) faces the camera when the camera sits beyond that plane. */
    private fun faceVisible(f: Int): Boolean = facing(f) > 0f
    private fun facing(f: Int): Float {
        val sign = if (f % 2 == 0) 1f else -1f
        return camDist * sign * rot[6 + f / 2] - half[f / 2]
    }

    // ---- drawing ----

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val head = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; strokeJoin = Paint.Join.ROUND }
    private val shape = Path()
    private val p1 = FloatArray(2)
    private val p2 = FloatArray(2)

    /** Turntable: turns the cube by [a] radians about its own vertical axis, not the screen's. */
    fun spinBy(a: Float) { mul(rot, floatArrayOf(cos(a), 0f, sin(a), 0f, 1f, 0f, -sin(a), 0f, cos(a)), r2); r2.copyInto(rot) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        // The glow fades out before the view's edges, so no box shows on the home screen.
        bgPaint.shader = RadialGradient(w / 2f, h / 2f, minOf(w, h) * 0.5f, mix(theme.bg, if (theme.isLight) Color.WHITE else theme.face, 0.14f), theme.bg, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        if (transparent) {} else if (glass) canvas.drawColor(theme.bg) else canvas.drawPaint(bgPaint)
        if (!::puzzle.isInitialized || width == 0) return
        val now = clockMs()
        val dt = ((now - lastFrame).coerceIn(0, 50)) / 1000f
        lastFrame = now
        val shakeT = now - shakeStart
        canvas.save()
        if (shakeT < 320) {
            val k = 1f - shakeT / 320f
            canvas.translate(sin(shakeT * 0.11f) * dp * 9f * k, 0f)
        }
        if (!glass) drawShadow(canvas)
        stepSpin(dt)
        stepTurn(now)
        if (autoSpin && !dragging) {
            spinBy(0.005f)
        } else if (boss?.restless == true && inputEnabled && !dragging && !turning && preview < 0 && previewPortal < 0 && spinX == 0f && spinY == 0f) spinBy(0.16f * dt)

        if (glass) { drawGlass(canvas, now, dt, shakeT); return }
        for (f in 0 until 6) if (faceVisible(f)) drawFace(canvas, f)
        drawDots(canvas)
        drawWormholes(canvas, now)

        val w = 2f / puzzle.cube.n * (0.06f + thickness * 0.018f)
        baseLift = w * 0.55f
        val ink = if (arrowColor == 0) theme.ink else ARROW_COLORS[arrowColor]
        val busy = HashSet<Int>()
        anims.forEach { busy.add(it.arrow) }
        val scanning = now < scanUntil
        val hidden = disguised; val lamp = litFace; val sulky = if (sulks) sulking else -1
        for (a in tracks.indices) {
            if (removed[a] || a in busy) continue
            val tr = tracks[a]
            if (a == puzzle.target && !hidden) continue
            val lit = a == hintArrow || scanning && wayOf(a) != Puzzle.STUCK
            if (lit) {
                val pulse = 0.5f + 0.5f * sin(now / 140f)
                drawSnake(canvas, tr, 0f, tr.headT, w * (2.4f + pulse), withAlpha(theme.accent, 80), lift = 0f, shadow = false)
                drawSnake(canvas, tr, 0f, tr.headT, w, theme.accent)
            } else if (ghosted(a)) drawSnake(canvas, tr, 0f, tr.headT, w, withAlpha(ink, 80), shadow = false)
            else if (lamp >= 0 && faceMask[a] and (1 shl lamp) == 0) { drawSnake(canvas, tr, 0f, tr.headT, w, withAlpha(ink, 38), shadow = false); continue }
            else drawSnake(canvas, tr, 0f, tr.headT, w, if (a == sulky) mix(ink, SULK, 0.65f) else ink)
            // A lit two-way arrow's second head is lit too.
            if (lit || !ghosted(a)) drawMarks(canvas, a, w, if (lit) theme.accent else ink, baseLift)
        }
        val tg = puzzle.target
        if (!removed[tg] && tg !in busy && !hidden) {
            // Once its way out is clear the pink arrow beats faster and brighter: "now!".
            val ready = inputEnabled && wayOf(tg) != Puzzle.STUCK
            val beat = if (lite) (if (ready) 1f else 0.5f) else 0.5f + 0.5f * sin(now / (if (ready) 110f else 260f))
            if (ready) drawSnake(canvas, tracks[tg], 0f, tracks[tg].headT, w * (4.6f + 1.6f * beat), withAlpha(PINK, (40 + 50 * beat).toInt()), lift = 0f, shadow = false)
            drawSnake(canvas, tracks[tg], 0f, tracks[tg].headT, w * (3.2f + 1.2f * beat), withAlpha(PINK, (30 + 40 * beat).toInt()), lift = 0f, shadow = false)
            drawSnake(canvas, tracks[tg], 0f, tracks[tg].headT, w * 2.3f, theme.bg)
            drawSnake(canvas, tracks[tg], 0f, tracks[tg].headT, w * 1.45f, PINK, lift = baseLift * 1.05f, shadow = false)
            if (markTarget) drawSnake(canvas, tracks[tg], 0f, tracks[tg].headT - 0.6f, w * 0.4f, Color.WHITE, lift = baseLift * 1.1f, shadow = false)
            if (moustache) drawMoustache(canvas, tracks[tg])
        }

        drawBlocker(canvas, now, w)
        drawPreview(canvas, w)
        drawPortalPreview(canvas, now)
        drawAnims(canvas, now, w)
        finishFrame(canvas, now, dt, shakeT, scanning)
    }

    private fun drawAnims(canvas: Canvas, now: Long, w: Float) {
        val it = anims.iterator()
        while (it.hasNext()) {
            val an = it.next(); val tr = (if (an.rev) revTracks[an.arrow] else null) ?: tracks[an.arrow]
            val e = (now - an.start) / 1000f
            if (an.escape) {
                val off = 7f * e + 40f * e * e
                val end = tr.t.last()
                val out = tr.out; val diving = off <= end - tr.headT - 1f
                val len = if (an.split) tr.headT / 2 else tr.headT // what trails behind the head
                // Through a wormhole the arrow has two parts: the one sinking into the portal and the one coming out
                // of the far side, the way it was already going.
                val far = if (out != null) off - tr.outAt else -1f
                if (!diving && (out == null || far > out.t.last() - out.headT - 1f)) { it.remove(); continue }
                val beyond = (off + tr.headT - (tr.rayCells.size + tr.headT + 0.5f)).coerceAtLeast(0f)
                val alpha = (255 * (1f - beyond / 10f)).toInt().coerceIn(0, 255)
                val c = if (an.arrow == puzzle.target) targetColor else if (glass) (if (arrowColor == 0) theme.ink else ARROW_COLORS[arrowColor]) else theme.accent
                val aw = if (an.arrow == puzzle.target && !glass) w * 1.5f else w
                if (diving) drawLeaving(canvas, tr, off + tr.headT - len, off + tr.headT, aw, withAlpha(c, alpha), beyond > 0f)
                if (out != null && far > 0.05f) {
                    // Clean's cube is glass: an arrow coming out on the far side shows through it, fainter.
                    val behind = glass && !faceVisible(out.headFace)
                    if (behind) faceMode = HIDDEN
                    drawLeaving(canvas, out, (far - len).coerceAtLeast(0f), far, aw, withAlpha(if (behind) mix(theme.bg, c, 0.4f) else c, alpha), false)
                    faceMode = SEEN
                }
            } else {
                val dur = if (an.nope) 0.5f else 0.22f + an.dist * 0.05f
                if (e > dur) { it.remove(); continue }
                // One that has had enough doesn't even try: it only shakes its head.
                val off = if (an.nope) 0.16f * sin(e * 38f) * (1f - e / dur) else an.dist * sin(Math.PI * e / dur).toFloat()
                drawSnake(canvas, tr, off, off + tr.headT, w, BUMP_RED, if (glass) 0f else baseLift, !glass)
            }
        }
    }

    /** An arrow on its way off the cube, in the style the player picked. [flying]: its head has left the surface. */
    private fun drawLeaving(canvas: Canvas, tr: Track, t0: Float, t1: Float, w: Float, color: Int, flying: Boolean) {
        val lift = if (glass) 0f else baseLift
        when (exitStyle) {
            ExitStyle.TRAIN -> {
                var front = t1
                do { drawSnake(canvas, tr, maxOf(t0, front - 0.72f), front, w * 1.7f, color, lift, !glass, head = front == t1); front -= 1f } while (front > t0 + 0.2f)
            }
            ExitStyle.PLANE -> if (flying) drawSnake(canvas, tr, maxOf(t0, t1 - 0.5f), t1, w * 2.4f, mix(color, Color.WHITE, 0.6f).let { withAlpha(it, Color.alpha(color)) }, lift, false)
                else drawSnake(canvas, tr, t0, t1, w, color, lift, !glass)
            else -> drawSnake(canvas, tr, t0, t1, w, color, lift, !glass)
        }
        if (exitStyle == ExitStyle.SPARKS && faceMode == SEEN && (flying || faceVisible(tr.headFace))) { pointAt(tr, t1, p2); burst(p2[0], p2[1], LINE_COLORS.random(), if (lite) 1 else 3, 0.3f) }
    }

    private val moustachePath = Path()
    /** Under the pink arrow's nose, always upright, whichever way the arrow points. */
    private fun drawMoustache(canvas: Canvas, tr: Track) {
        if (!faceVisible(tr.headFace)) return
        pointAt(tr, tr.headT - 0.35f, p2)
        val s = cellPx() * 0.95f
        moustachePath.reset()
        for (k in intArrayOf(-1, 1)) {
            moustachePath.moveTo(0f, -0.12f * s)
            moustachePath.cubicTo(0.25f * s * k, -0.34f * s, 0.5f * s * k, 0.1f * s, 0.85f * s * k, -0.2f * s)
            moustachePath.cubicTo(0.7f * s * k, 0.32f * s, 0.22f * s * k, 0.3f * s, 0f, 0.06f * s)
            moustachePath.close()
        }
        canvas.save(); canvas.translate(p2[0], p2[1])
        edge.strokeWidth = maxOf(1f, s * 0.08f); edge.color = Color.WHITE; canvas.drawPath(moustachePath, edge)
        fill.color = Color.rgb(38, 26, 20); canvas.drawPath(moustachePath, fill)
        canvas.restore()
    }

    private val sayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    /** What the sulking arrow has to say, in a bubble over its head. */
    private fun drawSulk(canvas: Canvas, now: Long) {
        if (!sulks) return
        val tr = tracks[sulking]
        if (!faceVisible(tr.headFace)) return
        pointAt(tr, tr.headT, p2)
        val left = SULK_MS - (now - sulkAt); val a = (255 * (left / 400f).coerceIn(0f, 1f)).toInt()
        sayPaint.textSize = 15f * dp * resources.configuration.fontScale; sayPaint.typeface = Fonts.bodyMedium
        val hw = sayPaint.measureText(sulkLine) / 2 + 12f * dp; val h = sayPaint.textSize + 14f * dp
        val x = p2[0].coerceIn(hw + 4f * dp, maxOf(hw + 4f * dp, width - hw - 4f * dp)); val y = p2[1] - h - 14f * dp
        fill.color = withAlpha(Color.WHITE, a)
        canvas.drawRoundRect(x - hw, y, x + hw, y + h, 10f * dp, 10f * dp, fill)
        shape.reset(); shape.moveTo(p2[0] - 6f * dp, y + h - 1f); shape.lineTo(p2[0] + 6f * dp, y + h - 1f); shape.lineTo(p2[0], y + h + 8f * dp); shape.close()
        canvas.drawPath(shape, fill)
        sayPaint.color = withAlpha(Color.rgb(14, 27, 61), a)
        canvas.drawText(sulkLine, x, y + h / 2 - (sayPaint.ascent() + sayPaint.descent()) / 2, sayPaint)
    }

    private fun finishFrame(canvas: Canvas, now: Long, dt: Float, shakeT: Long, scanning: Boolean) {
        drawSulk(canvas, now)
        canvas.restore()
        if (now < fireworksUntil && now >= nextFirework) {
            nextFirework = now + 170
            burst(width * (0.12f + 0.76f * rnd.nextFloat()), height * (0.08f + 0.5f * rnd.nextFloat()), LINE_COLORS.random(), 44, 1.5f)
        }
        drawRing(canvas, now)
        if (shakeT < 260) canvas.drawColor(withAlpha(Color.rgb(255, 40, 60), (70 * (1f - shakeT / 260f)).toInt()))
        drawParticles(canvas, dt)

        val pulsing = !lite && inputEnabled && !removed[puzzle.target]
        if (pulsing || turning || now < fireworksUntil || sulks || boss?.restless == true && inputEnabled || preview >= 0 || previewPortal >= 0 || showTaps && now - ringAt < 500 || particles.isNotEmpty() || shakeT < 320 || now - introStart < 700 || autoSpin || anims.isNotEmpty() || hintArrow >= 0 || scanning || blockerFlashing || spinX != 0f || spinY != 0f) postInvalidateOnAnimation()
    }

    private val targetColor get() = PINK

    /** Restricts [buildRibbon] to one face (glass mode draws face by face, back to front, each with its own fade). */
    private var onlyFace = -1
    /** Which faces [buildRibbon] draws on: the ones turned towards you ([SEEN], the usual), or only the ones turned away
     *  ([HIDDEN]), for what shows through the cube: the hidden part of a way out, an arrow leaving the far side of glass. */
    private var faceMode = SEEN
    private fun drawsOn(f: Int) = if (onlyFace >= 0) f == onlyFace else faceVisible(f) == (faceMode == SEEN)

    private fun drawGlass(canvas: Canvas, now: Long, dt: Float, shakeT: Long) {
        val w = 2f / puzzle.cube.n * (0.06f + thickness * 0.018f) // same weight as the other modes
        val busy = HashSet<Int>(); anims.forEach { busy.add(it.arrow) }
        val ink = if (arrowColor == 0) theme.ink else ARROW_COLORS[arrowColor]
        val ground = theme.bg; val hidden = disguised
        // Far faces first so near ones paint over them; facing() runs from about -(camDist+1) (away) to camDist-1 (toward us).
        val order = (0 until 6).sortedBy { facing(it) }
        for (f in order) {
            val fc = facing(f)
            val depth = if (fc > 0) 0.45f + 0.55f * (fc / (camDist - 1f)).coerceIn(0f, 1f) else 0.10f + 0.12f * (1f + fc / (camDist + 1f)).coerceIn(0f, 1f)
            drawGlassEdges(canvas, f)
            onlyFace = f
            val col = mix(ground, ink, depth)
            for (a in tracks.indices) {
                if (removed[a] || a in busy || faceMask[a] and (1 shl f) == 0) continue
                val tr = tracks[a]; val pink = a == puzzle.target && !hidden
                val c0 = if (pink) mix(ground, targetColor, (depth * 1.4f).coerceAtMost(1f)) else col
                val c = if (ghosted(a)) mix(ground, c0, 0.35f) else c0
                drawSnake(canvas, tr, 0f, tr.headT, w, c, lift = 0f, shadow = false)
                if (markTarget && pink && fc > 0) drawSnake(canvas, tr, 0f, tr.headT - 0.6f, w * 0.35f, ground, lift = 0f, shadow = false)
                drawMarks(canvas, a, w, c, 0f, ground, depth)
            }
        }
        onlyFace = -1
        drawDots(canvas)
        drawWormholes(canvas, now)
        drawBlocker(canvas, now, w)
        drawPreview(canvas, w)
        drawPortalPreview(canvas, now)
        drawAnims(canvas, now, w)
        finishFrame(canvas, now, dt, shakeT, false)
    }

    private fun drawGlassEdges(canvas: Canvas, f: Int) {
        val a = f / 2; val u = (a + 1) % 3; val v = (a + 2) % 3
        val s = if (f % 2 == 0) 1f else -1f
        val c = FloatArray(3)
        shape.reset()
        arrayOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).forEachIndexed { i, (cu, cv) ->
            c[a] = s * half[a]; c[u] = cu * half[u]; c[v] = cv * half[v]
            project(c[0], c[1], c[2])
            if (i == 0) shape.moveTo(tmp[0], tmp[1]) else shape.lineTo(tmp[0], tmp[1])
        }
        shape.close()
        edge.strokeWidth = maxOf(1f, focal / camDist * 0.004f)
        edge.color = withAlpha(theme.text, 34)
        canvas.drawPath(shape, edge)
        drawPicture(canvas, f, withAlpha(theme.accent, if (facing(f) > 0f) 90 else 26))
    }

    // ---- eye candy ----

    private val dp = ctx.resources.displayMetrics.density
    private val bgPaint = Paint()
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowAt = FloatArray(3)
    private var lastFrame = 0L
    private var shakeStart = 0L

    private class Particle(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val max: Float,
                           val color: Int, val size: Float, val confetti: Boolean, var spin: Float)
    private val particles = ArrayList<Particle>()
    private val rnd = kotlin.random.Random

    private fun burst(x: Float, y: Float, color: Int, count: Int, power: Float) {
        repeat(if (lite) (count + 2) / 3 else count) {
            val ang = rnd.nextFloat() * 6.2832f
            val sp = (120f + rnd.nextFloat() * 380f) * power * dp / 2.5f
            particles.add(Particle(x, y, cos(ang) * sp, sin(ang) * sp, 0f, 0.45f + rnd.nextFloat() * 0.45f,
                if (rnd.nextFloat() < 0.3f) Color.WHITE else color, (2f + rnd.nextFloat() * 3f) * dp, false, 0f))
        }
    }

    private fun confetti() {
        val colors = intArrayOf(PINK, theme.accent, Color.WHITE, LINE_COLORS[0], LINE_COLORS[1])
        repeat(if (lite) 40 else 110) {
            particles.add(Particle(rnd.nextFloat() * width, -rnd.nextFloat() * height * 0.4f,
                (rnd.nextFloat() - 0.5f) * 160f * dp / 2.5f, (80f + rnd.nextFloat() * 200f) * dp / 2.5f, 0f, 2.2f + rnd.nextFloat(),
                colors[it % colors.size], (4f + rnd.nextFloat() * 4f) * dp, true, rnd.nextFloat() * 6f))
        }
    }

    private fun drawParticles(canvas: Canvas, dt: Float) {
        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.life += dt
            if (p.life >= p.max) { it.remove(); continue }
            p.x += p.vx * dt; p.y += p.vy * dt
            if (p.confetti) { p.vy += 260f * dp / 2.5f * dt; p.spin += dt * 7f }
            else { p.vx *= 0.9f; p.vy *= 0.9f }
            val fade = 1f - p.life / p.max
            fill.color = withAlpha(p.color, (255 * fade.coerceAtMost(1f)).toInt())
            if (p.confetti) {
                canvas.save(); canvas.translate(p.x, p.y); canvas.rotate(p.spin * 57f)
                canvas.drawRect(-p.size / 2, -p.size / 4 * (1.2f + sin(p.spin * 2f)), p.size / 2, p.size / 4 * (1.2f + sin(p.spin * 2f)), fill)
                canvas.restore()
            } else canvas.drawCircle(p.x, p.y, p.size * (0.4f + 0.6f * fade), fill)
        }
    }

    /** Soft contact shadow under the cube. */
    private fun drawShadow(canvas: Canvas) {
        val r = focal / camDist * 1.35f
        val cx = width / 2f + panX; val cy = height / 2f + panY + r * 1.08f
        // Rebuilt only when the cube moves on screen, not every frame.
        if (cx != shadowAt[0] || cy != shadowAt[1] || r != shadowAt[2]) {
            shadowAt[0] = cx; shadowAt[1] = cy; shadowAt[2] = r
            shadowPaint.shader = RadialGradient(cx, cy, r, withAlpha(Color.rgb(20, 30, 60), 70), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.save(); canvas.scale(1f, 0.22f, cx, cy)
        canvas.drawCircle(cx, cy, r, shadowPaint)
        canvas.restore()
    }

    private fun drawFace(canvas: Canvas, f: Int) {
        val a = f / 2; val u = (a + 1) % 3; val v = (a + 2) % 3
        val s = if (f % 2 == 0) 1f else -1f
        val c = FloatArray(3)
        shape.reset()
        val corners = arrayOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)
        corners.forEachIndexed { i, (cu, cv) ->
            c[a] = s * half[a]; c[u] = cu * half[u]; c[v] = cv * half[v]
            project(c[0], c[1], c[2])
            if (i == 0) shape.moveTo(tmp[0], tmp[1]) else shape.lineTo(tmp[0], tmp[1])
        }
        shape.close()
        val base = if (tintSides) theme.tints[f] else theme.face
        // Fixed light from upper-left-front, so each side gets its own clear shade.
        val sg = if (f % 2 == 0) 1f else -1f
        val light = (sg * (-0.35f * rot[a] + 0.75f * rot[3 + a] + 0.56f * rot[6 + a])).coerceIn(0f, 1f)
        fill.color = mix(base, if (theme.isLight) Color.rgb(90, 105, 135) else Color.BLACK, (1f - light) * if (theme.isLight) 0.30f else 0.38f)
        val lamp = litFace
        if (lamp >= 0 && f != lamp) fill.color = mix(fill.color, Color.BLACK, 0.62f)
        canvas.drawPath(shape, fill)
        edge.strokeWidth = focal / camDist * 0.022f
        edge.color = withAlpha(Color.WHITE, (40 + 110 * light).toInt())
        canvas.drawPath(shape, edge)
        edge.strokeWidth = focal / camDist * 0.008f
        edge.color = withAlpha(theme.ink, 50)
        canvas.drawPath(shape, edge)

        drawPicture(canvas, f, mix(base, theme.accent, 0.75f).let { if (lamp >= 0 && f != lamp) mix(it, Color.BLACK, 0.62f) else it })
        if (sideMarkers && puzzle.cube.blank == null) {
            val r = 0.13f * minOf(half[u], half[v])
            fill.color = withAlpha(theme.ink, 26)
            for ((pu, pv) in PIPS[PIP_COUNT[f] - 1]) {
                shape.reset()
                for (k in 0 until 16) {
                    val ang = k * Math.PI.toFloat() / 8f
                    c[a] = s * half[a]; c[u] = pu * half[u] + r * cos(ang); c[v] = pv * half[v] + r * sin(ang)
                    project(c[0], c[1], c[2])
                    if (k == 0) shape.moveTo(tmp[0], tmp[1]) else shape.lineTo(tmp[0], tmp[1])
                }
                shape.close()
                canvas.drawPath(shape, fill)
            }
        }
    }

    /** The blank cells of a picture on face [f], painted as one shape. */
    private fun drawPicture(canvas: Canvas, f: Int, color: Int) {
        val cube = puzzle.cube; val blank = cube.blank ?: return
        val a = f / 2; val u = (a + 1) % 3; val v = (a + 2) % 3; val n = cube.n.toFloat(); val c = FloatArray(3)
        shape.reset()
        for (i in blank.indices) if (blank[i] && cube.face[i] == f) for (k in 0 until 4) {
            c[0] = cube.px[i] / n; c[1] = cube.py[i] / n; c[2] = cube.pz[i] / n
            c[u] += (if (k == 0 || k == 3) -1.02f else 1.02f) / n; c[v] += (if (k < 2) -1.02f else 1.02f) / n
            project(c[0], c[1], c[2])
            if (k == 0) shape.moveTo(tmp[0], tmp[1]) else shape.lineTo(tmp[0], tmp[1])
            if (k == 3) shape.close()
        }
        shape.fillType = Path.FillType.WINDING
        fill.color = color
        canvas.drawPath(shape, fill)
    }

    /** World-space point at track position [t]; returns the segment index it falls in. */
    private fun pointAt3(tr: Track, t: Float, out: FloatArray): Int {
        val ts = tr.t
        var i = 1
        while (i < ts.size - 1 && ts[i] < t) i++
        val k = ((t - ts[i - 1]) / (ts[i] - ts[i - 1]))
        out[0] = lerp(tr.x[i - 1], tr.x[i], k); out[1] = lerp(tr.y[i - 1], tr.y[i], k); out[2] = lerp(tr.z[i - 1], tr.z[i], k)
        return i
    }

    private fun pointAt(tr: Track, t: Float, out: FloatArray) {
        pointAt3(tr, t, w3a); project(w3a[0], w3a[1], w3a[2], out)
    }

    private fun segFace(tr: Track, i: Int) = tr.segFace[i].let { if (it < 0) tr.headFace else it }
    private fun segVisible(tr: Track, i: Int) = faceVisible(segFace(tr, i))

    private var baseLift = 0f
    private val w3a = FloatArray(3); private val w3b = FloatArray(3)
    private val poly = FloatArray(40)
    private val shadowPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    /** Appends a world-space polygon (xyz triples) to [shape], projected, always wound the same way on screen
     *  so overlapping pieces of one arrow never cancel under the nonzero fill rule. */
    private fun addPoly(pts: FloatArray, n: Int) {
        var area = 0f
        for (k in 0 until n) {
            project(pts[k * 3], pts[k * 3 + 1], pts[k * 3 + 2], p1); poly[k * 2] = p1[0]; poly[k * 2 + 1] = p1[1]
        }
        for (k in 0 until n) { val j = (k + 1) % n; area += poly[k * 2] * poly[j * 2 + 1] - poly[j * 2] * poly[k * 2 + 1] }
        for (m in 0 until n) {
            val k = if (area >= 0) m else n - 1 - m
            if (m == 0) shape.moveTo(poly[k * 2], poly[k * 2 + 1]) else shape.lineTo(poly[k * 2], poly[k * 2 + 1])
        }
        shape.close()
    }

    private val q = FloatArray(30)

    /** Round joint lying in the face plane spanned by (px,py,pz) and (ux,uy,uz). */
    private fun addDisc(cx: Float, cy: Float, cz: Float, px: Float, py: Float, pz: Float, ux: Float, uy: Float, uz: Float) {
        for (k in 0 until 10) {
            val a = k * 0.6283f; val c = cos(a); val sn = sin(a)
            q[k * 3] = cx + px * c + ux * sn; q[k * 3 + 1] = cy + py * c + uy * sn; q[k * 3 + 2] = cz + pz * c + uz * sn
        }
        addPoly(q, 10)
    }

    /** Builds the arrow between [t0, t1] as strips in each face's plane, lifted [lift] off the surface. */
    private fun buildRibbon(tr: Track, t0: Float, t1: Float, hw: Float, lift: Float, surfaceOnly: Boolean, withHead: Boolean) {
        val ts = tr.t
        var prevFace = -2
        for (i in 1 until ts.size) {
            if (ts[i] <= t0 || ts[i - 1] >= t1) continue
            val raw = tr.segFace[i]
            if (surfaceOnly && raw < 0) continue
            val f = segFace(tr, i)
            if (!drawsOn(f)) { prevFace = -2; continue }
            val ta = maxOf(t0, ts[i - 1]); val tb = min(t1, ts[i])
            pointAt3(tr, ta, w3a); pointAt3(tr, tb, w3b)
            val nx = DX[f].toFloat(); val ny = DY[f].toFloat(); val nz = DZ[f].toFloat()
            var ux = w3b[0] - w3a[0]; var uy = w3b[1] - w3a[1]; var uz = w3b[2] - w3a[2]
            val len = sqrt(ux * ux + uy * uy + uz * uz)
            if (len < 1e-5f) continue
            ux /= len; uy /= len; uz /= len
            // perp = n × u, scaled to half-width; lift pushes the strip off the face along its normal
            val px = (ny * uz - nz * uy) * hw; val py = (nz * ux - nx * uz) * hw; val pz = (nx * uy - ny * ux) * hw
            val lx = nx * lift; val ly = ny * lift; val lz = nz * lift
            val ax = w3a[0] + lx; val ay = w3a[1] + ly; val az = w3a[2] + lz
            val bx = w3b[0] + lx; val by = w3b[1] + ly; val bz = w3b[2] + lz
            if (prevFace >= 0 && prevFace != f && raw >= 0) {
                // Crossing a cube edge: bridge the two lifted strips so the arrow wraps over the corner.
                val ox = DX[prevFace] * lift; val oy = DY[prevFace] * lift; val oz = DZ[prevFace] * lift
                val ex = w3a[0]; val ey = w3a[1]; val ez = w3a[2]
                q[0] = ex + px + ox; q[1] = ey + py + oy; q[2] = ez + pz + oz
                q[3] = ex + px + lx; q[4] = ey + py + ly; q[5] = ez + pz + lz
                q[6] = ex - px + lx; q[7] = ey - py + ly; q[8] = ez - pz + lz
                q[9] = ex - px + ox; q[10] = ey - py + oy; q[11] = ez - pz + oz
                addPoly(q, 4)
            }
            q[0] = ax + px; q[1] = ay + py; q[2] = az + pz
            q[3] = bx + px; q[4] = by + py; q[5] = bz + pz
            q[6] = bx - px; q[7] = by - py; q[8] = bz - pz
            q[9] = ax - px; q[10] = ay - py; q[11] = az - pz
            addPoly(q, 4)
            val ex = ux * hw; val ey = uy * hw; val ez = uz * hw
            if (prevFace == -2) addDisc(ax, ay, az, px, py, pz, ex, ey, ez) // rounded tail / restart after a hidden face
            if (!(withHead && tb >= t1)) addDisc(bx, by, bz, px, py, pz, ex, ey, ez)
            prevFace = f
        }
        if (!withHead) return
        // Head: ahead of t1 the track is straight on one face (or flying straight off it), so the tip is safe. A Nightmare
        // lap crosses edges with the head too; there the tip skews for a frame as it wraps, which reads fine.
        val hi = pointAt3(tr, t1 + 0.4f, w3b)
        if (surfaceOnly && tr.segFace[hi] < 0) return
        val f = segFace(tr, hi)
        if (!drawsOn(f)) return
        pointAt3(tr, t1 - 0.05f, w3a)
        val nx = DX[f].toFloat(); val ny = DY[f].toFloat(); val nz = DZ[f].toFloat()
        var ux = w3b[0] - w3a[0]; var uy = w3b[1] - w3a[1]; var uz = w3b[2] - w3a[2]
        val len = sqrt(ux * ux + uy * uy + uz * uz); if (len < 1e-5f) return
        ux /= len; uy /= len; uz /= len
        val hh = hw * 3.3f
        val px = (ny * uz - nz * uy) * hh; val py = (nz * ux - nx * uz) * hh; val pz = (nx * uy - ny * ux) * hh
        val lx = nx * lift; val ly = ny * lift; val lz = nz * lift
        q[0] = w3b[0] + lx; q[1] = w3b[1] + ly; q[2] = w3b[2] + lz
        q[3] = w3a[0] + px + lx; q[4] = w3a[1] + py + ly; q[5] = w3a[2] + pz + lz
        q[6] = w3a[0] - px + lx; q[7] = w3a[1] - py + ly; q[8] = w3a[2] - pz + lz
        addPoly(q, 3)
    }

    /**
     * Draws an arrow (body between [t0, t1], head at t1) as a raised strip: a soft shadow on the face, then the strip
     * itself lifted off it. Both are real geometry in the face plane, so they foreshorten and shift with rotation.
     */
    /**
     * What makes a special arrow readable by shape as well as colour: a bomb's solid orange core, a locked arrow's
     * dashed core (gone once its key has left), a second arrowhead on a two-way arrow's tail, and on a hydra that and a
     * stripe from head to head. [ground] and [depth] fade them like the rest of the arrow in Clean's glass mode.
     */
    private fun drawMarks(canvas: Canvas, a: Int, w: Float, body: Int, lift: Float, ground: Int = 0, depth: Float = 1f) {
        val tr = tracks[a]; val core = lift * 1.1f
        fun col(c: Int) = if (depth < 1f) mix(ground, c, depth) else c
        if (puzzle.bombs[a]) drawSnake(canvas, tr, 0f, tr.headT - 0.6f, w * 0.45f, col(BOMB), lift = core, shadow = false)
        val key = puzzle.keys[a]
        if (key >= 0 && !removed[key]) {
            // Only in replays of runs from 1.7.0 to 1.7.3, which had locked arrows. The dashes stand out against the
            // arrow itself: a near-white dash vanished on the near-white arrows of the dark colourways.
            val dash = col(if (Color.luminance(body) > 0.5f) LOCK_DARK else LOCK)
            var t = 0.1f
            while (t < tr.headT - 0.5f) { drawSnake(canvas, tr, t, minOf(t + 0.28f, tr.headT - 0.5f), w * 0.42f, dash, lift = core, shadow = false, head = false); t += 0.55f }
        }
        revTracks[a]?.let { rv -> drawSnake(canvas, rv, rv.headT - 0.3f, rv.headT, w, body, lift = lift, shadow = false) }
        if (puzzle.hydra[a]) drawSnake(canvas, tr, 0.15f, tr.headT - 0.15f, w * 0.45f, col(if (Color.luminance(body) > 0.5f) LOCK_DARK else LOCK), lift = core, shadow = false, head = false)
    }

    private fun drawSnake(canvas: Canvas, tr: Track, t0: Float, t1: Float, w: Float, color: Int, lift: Float = baseLift, shadow: Boolean = true, head: Boolean = true) {
        val hw = w / 2f
        if (shadow && !lite) {
            shape.reset(); shape.fillType = Path.FillType.WINDING
            buildRibbon(tr, t0, t1, hw * 1.08f, 0f, surfaceOnly = true, withHead = head)
            shadowPaint2.color = withAlpha(Color.BLACK, ((if (theme.isLight || Color.luminance(theme.face) > 0.5f) 60 else 90) * Color.alpha(color) / 255))
            canvas.drawPath(shape, shadowPaint2)
        }
        shape.reset(); shape.fillType = Path.FillType.WINDING
        buildRibbon(tr, t0, t1, hw, lift, surfaceOnly = false, withHead = head)
        this.head.color = color
        canvas.drawPath(shape, this.head)
    }

    // ---- input ----

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    /** Finger-sized margin for arrow taps. In dp, not raw pixels: 12 px is only 4 dp on a 3× screen. */
    private val hitSlop = 12f * ctx.resources.displayMetrics.density
    /** An edge-on face thinner than this on screen can't be aimed at with a finger, so it takes no taps. */
    private val sliverMin = 24f * ctx.resources.displayMetrics.density
    private var downX = 0f; private var downY = 0f; private var lastX = 0f; private var lastY = 0f
    private var downTime = 0L
    private var moved = false
    private var multi = false
    private var dragging = false

    private var lastMoveTime = 0L
    /** The touch landed on a spinning cube: it only stops the spin, it never taps an arrow. */
    private var caught = false

    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val nz = (zoom * d.scaleFactor).coerceIn(0.6f, 6f)
            val k = nz / zoom
            // Zoom about the pinch point so the spot under your fingers stays put.
            panX = d.focusX + (width / 2f + panX - d.focusX) * k - width / 2f
            panY = d.focusY + (height / 2f + panY - d.focusY) * k - height / 2f
            zoom = nz
            clampPan()
            invalidate()
            return true
        }
    }).apply {
        // Quick scale (double-tap then drag) zooms when you tap and then start turning the cube; pinch only.
        isQuickScaleEnabled = false
    }

    private fun clampPan() {
        val lim = fit * 0.6f * zoom
        panX = panX.coerceIn(-lim, lim); panY = panY.coerceIn(-lim, lim)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaler.onTouchEvent(e)
        val cx = (0 until e.pointerCount).map { e.getX(it) }.average().toFloat()
        val cy = (0 until e.pointerCount).map { e.getY(it) }.average().toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = cx; lastY = cy
                caught = abs(spinX) + abs(spinY) > 0.6f || turning
                turnStart = 0L // a touch takes the cube over from a flip
                downTime = e.eventTime; lastMoveTime = e.eventTime; moved = false; multi = false; dragging = true; spinX = 0f; spinY = 0f
                removeCallbacks(longPress); postDelayed(longPress, 450)
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                multi = true; lastX = cx; lastY = cy; spinX = 0f; spinY = 0f
                if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                    // Re-anchor on the fingers that stay down so the view doesn't jump.
                    val up = e.actionIndex
                    val rest = (0 until e.pointerCount).filter { it != up }
                    lastX = rest.map { e.getX(it) }.average().toFloat(); lastY = rest.map { e.getY(it) }.average().toFloat()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = cx - lastX; val dy = cy - lastY
                lastX = cx; lastY = cy
                // A way out that's already showing stays while the cube turns, so you can follow it round the back.
                if (!moved && hypot(e.x - downX, e.y - downY) > slop) { moved = true; removeCallbacks(longPress) }
                if (!moved && !multi) return true
                if (e.pointerCount >= 2) { panX += dx; panY += dy; clampPan() }
                else if (!multi) {
                    // One finger turns the cube. The finger left over after a pinch does nothing, so lifting
                    // one finger of a pinch doesn't jerk the cube round.
                    val k = TURN_GAIN / grabRadius
                    val ax = dy * k; val ay = dx * k
                    rotateBy(ax, ay)
                    // Track the drag speed (rad/s), smoothed over a few events, for the coast after release.
                    val ms = (e.eventTime - lastMoveTime).coerceIn(4L, 50L) / 1000f
                    spinX = lerp(spinX, ax / ms, 0.5f); spinY = lerp(spinY, ay / ms, 0.5f)
                }
                lastMoveTime = e.eventTime
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                dragging = false
                removeCallbacks(longPress)
                if (!moved && !multi && e.eventTime - downTime < 450) { spinX = 0f; spinY = 0f; if (!caught) tap(e.x, e.y) }
                else if (multi && !moved && e.eventTime - downTime < 350 && inputEnabled) { spinX = 0f; spinY = 0f; listener?.onTwoFingerTap() }
                // No coast after a pinch, or when the finger paused before lifting.
                else if (multi || e.eventTime - lastMoveTime > 60 || abs(spinX) + abs(spinY) < 0.15f) { spinX = 0f; spinY = 0f }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { dragging = false; spinX = 0f; spinY = 0f; removeCallbacks(longPress) }
        }
        return true
    }

    /** On-screen radius of the cube's near surface, in pixels: a drag this long turns the cube one radian at gain 1,
     *  which is the cube staying under the finger. Following the screen size and zoom keeps the feel the same on a
     *  small phone, a tablet, and zoomed right in (where a fixed angle per pixel threw the cube round). */
    private val grabRadius get() = 1.55f * fit * zoom / (camDist - 1f)

    private fun stepSpin(dt: Float) {
        if (spinX == 0f && spinY == 0f) return
        if (dragging) return // coast only after the finger lifts
        // Time-based so the coast feels the same at any frame or touch rate.
        // Integrates v·e^(-5t) exactly, so a spin of v always travels v/5 radians in total.
        val decay = exp(-5f * dt.coerceAtMost(1f / 30f))
        val k = (1f - decay) / 5f
        rotateBy(spinX * k, spinY * k)
        spinX *= decay; spinY *= decay
        if (abs(spinX) + abs(spinY) < 0.03f) { spinX = 0f; spinY = 0f }
    }

    private fun tap(x: Float, y: Float) {
        if (!inputEnabled || !::puzzle.isInitialized) return
        clearPreview() // any tap puts a held way out away
        if (twistArmed) { val f = faceAt(x, y); if (f >= 0) { twistArmed = false; listener?.onTwist(f) }; return }
        val a = arrowAt(x, y)
        if (a >= 0) {
            // Careful taps: the first tap only shows the arrow's way out. A second tap on the same arrow sends it.
            if (carefulTaps && a != armed) {
                armed = a; preview = a; previewAt = clockMs()
                performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); invalidate(); return
            }
            armed = -1; tapArrow(a); return
        }
        armed = -1
        // Two quick taps beside the cube flip it round to its far side.
        if (faceUnder(x, y, faceOutlines()) >= 0) return
        val now = clockMs()
        if (now - lastMissAt < DOUBLE_TAP_MS) { lastMissAt = 0L; flip() } else lastMissAt = now
    }

    private var lastMissAt = 0L
    /** You → Accessibility → Careful taps: nothing leaves on a single tap, so a slip of the finger costs nothing. */
    var carefulTaps = false
    private var armed = -1

    /** Turns the cube half way round, about the screen's upright axis: what was straight through the cube from a
     *  spot is now where that spot was, mirrored left to right. */
    fun flip() {
        // Half a turn about y, as a quaternion product, so the cube always turns the same way round.
        quat(rot, turnFrom)
        turnTo[0] = -turnFrom[2]; turnTo[1] = turnFrom[3]; turnTo[2] = turnFrom[0]; turnTo[3] = -turnFrom[1]
        turnStart = clockMs(); spinX = 0f; spinY = 0f
        invalidate()
    }

    /** The on-screen width of one cell at the cube's mid-depth. */
    private fun cellPx() = focal / camDist * 2f / puzzle.cube.n

    /** How much each face counts for hit-testing, indexed by face. */
    private fun faceWeights() = FloatArray(6) { faceWeight(facing(it), camDist) }

    /** Each face the camera can see as its outline on screen (four corners in order), or null. */
    private fun faceOutlines(): Array<FloatArray?> = Array(6) { f ->
        if (!faceVisible(f)) return@Array null
        val axis = f / 2; val sign = if (f % 2 == 0) 1f else -1f
        val p = FloatArray(3); val out = FloatArray(8)
        for (i in 0 until 4) {
            p[axis] = sign * half[axis]; p[(axis + 1) % 3] = half[(axis + 1) % 3] * if (i < 2) 1f else -1f; p[(axis + 2) % 3] = half[(axis + 2) % 3] * if (i == 0 || i == 3) 1f else -1f
            project(p[0], p[1], p[2]); out[2 * i] = tmp[0]; out[2 * i + 1] = tmp[1]
        }
        out
    }

    /** Picks among [hits] for a tap at ([x], [y]): the face under the finger comes first, and an edge-on sliver
     *  only counts when it was tapped on purpose (HitTest.kt). */
    private fun pick(x: Float, y: Float, hits: List<HitCandidate>, reachCells: Float = REACH_CELLS): Int {
        val weights = faceWeights(); val outlines = faceOutlines()
        val under = faceUnder(x, y, outlines)
        return pickTarget(x, y, cellPx(), hitSlop, weights, hits, reachCells, under, tappableFaces(under, weights, outlines, sliverMin))
    }

    /** Calls [each] for every cell on a face the camera can see, with its projected screen position. */
    private inline fun eachVisibleCell(each: (cell: Int, face: Int, x: Float, y: Float) -> Unit) {
        val cube = puzzle.cube; val n = cube.n.toFloat()
        for (c in 0 until cube.size) {
            val f = cube.face[c]
            if (!faceVisible(f)) continue
            project(cube.px[c] / n, cube.py[c] / n, cube.pz[c] / n)
            each(c, f, tmp[0], tmp[1])
        }
    }

    /** The arrow under screen point (x, y), or -1: the best nearby visible arrow cell. */
    private fun arrowAt(x: Float, y: Float): Int {
        val hits = ArrayList<HitCandidate>()
        eachVisibleCell { c, f, sx, sy ->
            val a = occ[c]
            if (a >= 0) hits.add(HitCandidate(a, f, sx, sy))
        }
        return pick(x, y, hits)
    }

    // ---- wormholes ----

    /** Pairs in a fixed order (by their lower cell), for colours that match on both sides. */
    private var wormholes = emptyList<Int>()
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    /** Each portal: a coloured ring with a dark middle, flat on its face, slowly breathing. */
    private fun drawWormholes(canvas: Canvas, now: Long) {
        if (wormholes.isEmpty()) return
        val cube = puzzle.cube; val n = cube.n.toFloat()
        val beat = 0.85f + 0.15f * sin(now / 300f)
        wormholes.forEachIndexed { i, c0 ->
            for (c in intArrayOf(c0, puzzle.warp[c0])) {
                val f = cube.face[c]
                if (!faceVisible(f)) continue
                val ax = f / 2
                val u = FloatArray(3).also { it[(ax + 1) % 3] = 1f / n }; val v = FloatArray(3).also { it[(ax + 2) % 3] = 1f / n }
                val cx = cube.px[c] / n + DX[f] * 0.004f; val cy = cube.py[c] / n + DY[f] * 0.004f; val cz = cube.pz[c] / n + DZ[f] * 0.004f
                for ((k, col) in listOf(0.82f * beat to WORMHOLE_COLORS[i % WORMHOLE_COLORS.size], 0.5f to theme.bg)) {
                    shape.reset(); addDisc(cx, cy, cz, u[0] * k, u[1] * k, u[2] * k, v[0] * k, v[1] * k, v[2] * k)
                    ring.color = if (glass) withAlpha(col, 200) else col
                    canvas.drawPath(shape, ring)
                }
            }
        }
    }

    private val linkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

    private var linkDash = 0f

    private fun drawPortalPreview(canvas: Canvas, now: Long) { if (previewPortal >= 0) drawLink(canvas, now, previewPortal) }

    /** Where the wormhole at [c0] leads: both of its rings lit, the far one showing through the cube, and a line
     *  straight through the cube between them. An arrow comes out of the far ring still heading the way it went in. */
    private fun drawLink(canvas: Canvas, now: Long, c0: Int) {
        val cube = puzzle.cube; val n = cube.n.toFloat(); val c1 = puzzle.warp[c0]
        if (c1 < 0) return
        val col = WORMHOLE_COLORS[wormholes.indexOf(minOf(c0, c1)).coerceAtLeast(0) % WORMHOLE_COLORS.size]
        val beat = 0.5f + 0.5f * sin((now - previewAt) / 160f)
        project(cube.px[c0] / n, cube.py[c0] / n, cube.pz[c0] / n, p1); project(cube.px[c1] / n, cube.py[c1] / n, cube.pz[c1] / n, p2)
        linkPaint.color = withAlpha(col, 190); linkPaint.strokeWidth = maxOf(2f * dp, cellPx() * 0.14f)
        val dash = cellPx() * 0.35f + 2f * dp
        if (dash != linkDash) { linkDash = dash; linkPaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(dash, dash + dp), 0f) }
        canvas.drawLine(p1[0], p1[1], p2[0], p2[1], linkPaint)
        for (c in intArrayOf(c0, c1)) {
            val f = cube.face[c]; val ax = f / 2; val seen = faceVisible(f)
            val k = (1.15f + 0.3f * beat) / n
            val u = FloatArray(3).also { it[(ax + 1) % 3] = k }; val v = FloatArray(3).also { it[(ax + 2) % 3] = k }
            val cx = cube.px[c] / n + DX[f] * 0.006f; val cy = cube.py[c] / n + DY[f] * 0.006f; val cz = cube.pz[c] / n + DZ[f] * 0.006f
            shape.reset(); addDisc(cx, cy, cz, u[0], u[1], u[2], v[0], v[1], v[2])
            ring.color = withAlpha(col, if (seen) 230 else 120)
            canvas.drawPath(shape, ring)
            shape.reset(); addDisc(cx, cy, cz, u[0] * 0.55f, u[1] * 0.55f, u[2] * 0.55f, v[0] * 0.55f, v[1] * 0.55f, v[2] * 0.55f)
            ring.color = withAlpha(theme.bg, if (seen) 255 else 150)
            canvas.drawPath(shape, ring)
        }
    }

    // ---- grid dots ----

    /** A faint dot on every empty cell (You → Look): the lanes arrows run along, so a way out is easy to follow. */
    var gridDots = false
    private var dotPts = FloatArray(0)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

    private fun drawDots(canvas: Canvas) {
        if (!gridDots) return
        val cube = puzzle.cube
        if (dotPts.size < cube.size * 2) dotPts = FloatArray(cube.size * 2)
        var k = 0
        eachVisibleCell { c, _, x, y -> if (occ[c] < 0 && puzzle.warp[c] < 0 && cube.blank?.get(c) != true) { dotPts[k++] = x; dotPts[k++] = y } }
        dotPaint.strokeWidth = maxOf(1.5f * dp, cellPx() * 0.17f)
        dotPaint.color = withAlpha(if (glass) theme.text else theme.ink, if (glass) 60 else 64)
        canvas.drawPoints(dotPts, 0, k, dotPaint)
    }

    // ---- twist mode ----

    /** The next tap twists the face under the finger instead of tapping an arrow. */
    var twistArmed = false

    /** Turns every arrowhead on face [f] a quarter turn (Twist mode; the puzzle must be a [Puzzle.forPlay] copy).
     *  [show]: the burst of light on that face, skipped when restoring a saved level. */
    fun twist(f: Int, show: Boolean = true) {
        puzzle.turn(f)
        for (a in tracks.indices) if (puzzle.cube.face[puzzle.paths[a].last()] == f) tracks[a] = buildTrack(puzzle.paths[a], puzzle.dirs[a], puzzle.exit(a))
        // A twist can open the pink arrow's way out, or shut it again.
        val ready = !removed[puzzle.target] && wayOf(puzzle.target) != Puzzle.STUCK
        val opened = ready && !targetReady
        targetReady = ready
        if (show) {
            project(DX[f] * half[0], DY[f] * half[1], DZ[f] * half[2], p1)
            burst(p1[0], p1[1], theme.accent, 28, 1.3f)
            if (opened) listener?.onTargetReady()
        }
        invalidate()
    }

    /** The face under screen point (x, y), or -1. Slivers follow the same rule as arrows. */
    private fun faceAt(x: Float, y: Float): Int {
        val hits = ArrayList<HitCandidate>()
        eachVisibleCell { _, f, sx, sy -> hits.add(HitCandidate(f, f, sx, sy)) }
        return pick(x, y, hits, reachCells = 1.5f)
    }

    // ---- long-press preview ----

    /** Holding an arrow shows its way out (green when clear, red when not) without tapping it. It stays up after the
     *  finger lifts, while the cube turns, until the next tap. */
    private var preview = -1
    /** Holding a wormhole instead shows where it leads: this portal cell, or -1. */
    private var previewPortal = -1
    private val longPress = Runnable {
        if (dragging && !moved && !multi && inputEnabled && ::puzzle.isInitialized) {
            // Arrows and portals together: whichever the finger is nearest to.
            val hits = ArrayList<HitCandidate>()
            eachVisibleCell { c, f, sx, sy ->
                val a = occ[c]
                if (a >= 0) hits.add(HitCandidate(a, f, sx, sy)) else if (puzzle.warp[c] >= 0) hits.add(HitCandidate(PORTAL_HIT + c, f, sx, sy))
            }
            val hit = pick(downX, downY, hits)
            preview = if (hit in 0 until PORTAL_HIT) hit else -1
            previewPortal = if (hit >= PORTAL_HIT) hit - PORTAL_HIT else -1
            previewAt = clockMs()
            if (hit >= 0) performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            invalidate()
        }
    }
    private var previewAt = 0L
    private fun clearPreview() { preview = -1; previewPortal = -1 }

    private fun drawBlocker(canvas: Canvas, now: Long, w: Float) {
        val b = blocker
        if (!blockerFlashing || removed[b]) return
        val tr = tracks[b]
        val k = 1f - (now - blockerAt).toFloat() / BLOCKER_MS
        drawSnake(canvas, tr, 0f, tr.headT, w * 3.2f, withAlpha(BUMP_RED, (150 * k).toInt()), lift = 0f, shadow = false)
    }

    /**
     * The held arrow's way out, the way it would really leave (a two-way arrow tail first when only that's clear): to
     * the face edge, round the cube on Nightmare, and through a wormhole out of the far side. The part on faces turned
     * away shows through the cube, fainter, so you see where it goes without turning the cube; it stays while you do.
     * A hydra shows both its ways out, each in its own colour; a bomb that can leave also lights up what it would take,
     * with the count in a tag over it.
     */
    private fun drawPreview(canvas: Canvas, w: Float) {
        val a = preview
        if (a < 0 || removed[a]) return
        val way = wayOf(a); val free = way != Puzzle.STUCK
        // Blocked: outline what's in the way, too.
        if (!free) needs(a).map { blockerOn(it, a) }.filter { it >= 0 }.distinct().forEach { b -> drawSnake(canvas, tracks[b], 0f, tracks[b].headT, w * 2.6f, withAlpha(BUMP_RED, 120), lift = 0f, shadow = false) }
        val taken = if (free && puzzle.bombs[a]) puzzle.cleared(a, removed).filter { it != a } else emptyList()
        for (b in taken) for (mode in intArrayOf(HIDDEN, SEEN)) {
            faceMode = mode
            drawSnake(canvas, tracks[b], 0f, tracks[b].headT, w * 2.6f, withAlpha(BOMB, if (mode == SEEN) 150 else 60), lift = 0f, shadow = false)
        }
        faceMode = SEEN
        val c = if (free) CLEAR_GREEN else BUMP_RED
        drawSnake(canvas, tracks[a], 0f, tracks[a].headT, w * 2.6f, withAlpha(c, 70), lift = 0f, shadow = false)
        if (puzzle.hydra[a]) for (tr in needs(a)) drawWayOut(canvas, tr, w, if (blockerOn(tr, a) < 0) CLEAR_GREEN else BUMP_RED)
        else drawWayOut(canvas, (if (way == Puzzle.TAIL) revTracks[a] else null) ?: tracks[a], w, c)
        if (taken.isNotEmpty()) drawCount(canvas, tracks[a], "+${taken.size}")
    }

    /** A tag over arrow track [tr], high enough to clear the finger holding it. */
    private fun drawCount(canvas: Canvas, tr: Track, text: String) {
        pointAt(tr, tr.headT / 2, p2)
        sayPaint.textSize = 20f * dp * resources.configuration.fontScale; sayPaint.typeface = Fonts.bodyMedium
        val hw = sayPaint.measureText(text) / 2 + 12f * dp; val h = sayPaint.textSize + 12f * dp
        val x = p2[0].coerceIn(hw + 4f * dp, maxOf(hw + 4f * dp, width - hw - 4f * dp)); val y = (p2[1] - h - 48f * dp).coerceAtLeast(4f * dp)
        fill.color = BOMB; canvas.drawRoundRect(x - hw, y, x + hw, y + h, h / 2, h / 2, fill)
        sayPaint.color = Color.rgb(14, 27, 61)
        canvas.drawText(text, x, y + h / 2 - (sayPaint.ascent() + sayPaint.descent()) / 2, sayPaint)
    }

    private fun drawWayOut(canvas: Canvas, tr: Track, w: Float, c: Int) {
        val out = tr.out; val lift = if (glass) 0f else baseLift
        // Up to the face edge, or to the portal it dives into.
        val end = if (out != null) tr.headT + tr.outAt - 1 else tr.headT + tr.rayCells.size + 0.5f
        for (mode in intArrayOf(HIDDEN, SEEN)) {
            faceMode = mode
            val line = withAlpha(c, if (mode == SEEN) 170 else 105)
            drawSnake(canvas, tr, tr.headT, end, w * 0.7f, line, lift = lift, shadow = false, head = out == null)
            if (out != null) drawSnake(canvas, out, 0f, out.rayCells.size - 0.5f, w * 0.7f, line, lift = lift, shadow = false)
        }
        faceMode = SEEN
        // Through a wormhole: the two rings it passes, joined straight through the cube.
        if (out != null) drawLink(canvas, clockMs(), tr.rayCells[tr.outAt - 2])
    }

    // ---- demo autoplay (debug builds only, for recording footage) ----

    /** Draws a fading ring where the demo "taps", so viewers can follow along. */
    var showTaps = false
    private var ringX = 0f; private var ringY = 0f; private var ringAt = 0L

    /** Whether arrow [a] is in plain view: its whole body on faces turned towards you, its head's face well so. */
    fun demoSees(a: Int) = facing(tracks[a].headFace) > 2f && puzzle.paths[a].all { facing(puzzle.cube.face[it]) > 0.8f }

    /** A good arrow for the demo to tap: free, in plain view, bombs first; the pink one once [pinkOk]. One that's out of
     *  view only when the pink arrow needs it, and then the demo turns the cube to it first ([demoLookAt]). */
    fun demoPick(pinkOk: Boolean): Int {
        val free = puzzle.paths.indices.filter { !removed[it] && anims.none { an -> an.arrow == it } && wayOf(it) != Puzzle.STUCK }
        val seen = free.filter { demoSees(it) }
        if (pinkOk && puzzle.target in free) return puzzle.target
        if (pinkOk) {
            // Dig towards the pink arrow: the arrows in its way, the ones in theirs, and any keys they need.
            val need = HashSet<Int>(); val queue = ArrayDeque(listOf(puzzle.target))
            while (queue.isNotEmpty()) {
                val b = queue.removeFirst()
                val cells = tracks[b].rayCells.toList() + (revTracks[b]?.rayCells?.toList() ?: emptyList())
                val next = cells.map { occ[it] }.filter { it >= 0 && it != b } + listOfNotNull(puzzle.keys[b].takeIf { it >= 0 && !removed[it] })
                for (x in next) if (need.add(x)) queue.add(x)
            }
            val dig = free.filter { it in need }
            (dig.firstOrNull { it in seen } ?: dig.firstOrNull())?.let { return it }
        }
        val pool = seen.filter { it != puzzle.target }
        return pool.firstOrNull { puzzle.bombs[it] } ?: pool.randomOrNull() ?: free.firstOrNull { it != puzzle.target } ?: -1
    }

    // A smooth turn for the demo (quaternion slerp), so the camera never jumps on video.
    private val turnFrom = FloatArray(4); private val turnTo = FloatArray(4)
    private var turnStart = 0L
    private val turnMs = 650L
    /** The demo is turning the cube to an arrow; it waits for that before tapping. */
    val turning get() = clockMs() - turnStart < turnMs

    /** Turns the cube smoothly until arrow [a]'s head face is towards you. */
    fun demoLookAt(a: Int) {
        val to = FloatArray(9); faceOn(tracks[a].headFace, to, tb = -0.65f + (rnd.nextFloat() - 0.5f) * 0.5f)
        quat(rot, turnFrom); quat(to, turnTo)
        turnStart = clockMs(); spinX = 0f; spinY = 0f
        invalidate()
    }

    /** The camera as numbers, for a clip that follows it: the turn as a quaternion (w, x, y, z), the zoom, and the pan
     *  as a share of the cube's room on screen, so it fits a view of another size. */
    fun pose(): FloatArray {
        val q = FloatArray(4); quat(rot, q)
        val s = fit.coerceAtLeast(1f)
        return floatArrayOf(q[0], q[1], q[2], q[3], zoom, panX / s, panY / s)
    }

    /** Puts the camera [t] of the way from pose [a] to pose [b], turning the short way round. */
    fun setPose(a: FloatArray, b: FloatArray, t: Float) {
        var d = 0f; for (i in 0 until 4) d += a[i] * b[i]
        val sign = if (d < 0f) -1f else 1f
        val q = FloatArray(4) { a[it] + (sign * b[it] - a[it]) * t }
        val l = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]); for (i in 0 until 4) q[i] /= l
        matrix(q, rot)
        zoom = lerp(a[4], b[4], t); panX = lerp(a[5], b[5], t) * fit; panY = lerp(a[6], b[6], t) * fit
        spinX = 0f; spinY = 0f; turnStart = 0L
    }

    /** The pose that looks straight at arrow [a]'s head, as [demoLookAt] turns to, with the zoom and pan at rest. */
    fun lookPose(a: Int): FloatArray {
        val to = FloatArray(9); faceOn(tracks[a].headFace, to, tb = -0.65f)
        val q = FloatArray(4); quat(to, q)
        return floatArrayOf(q[0], q[1], q[2], q[3], 1f, 0f, 0f)
    }

    private fun stepTurn(now: Long) {
        val e = (now - turnStart).toFloat() / turnMs
        if (e < 0f || e > 1.05f || turnStart == 0L) return
        val t = e.coerceAtMost(1f).let { it * it * (3f - 2f * it) } // ease in and out
        val q = FloatArray(4)
        var d = (0 until 4).sumOf { (turnFrom[it] * turnTo[it]).toDouble() }.toFloat()
        val to = turnTo.copyOf(); if (d < -1e-4f) { d = -d; for (i in 0 until 4) to[i] = -to[i] } // the short way round (a half turn has none)
        if (d > 0.9995f) for (i in 0 until 4) q[i] = lerp(turnFrom[i], to[i], t)
        else { val th = kotlin.math.acos(d); val sn = sin(th); val a = sin((1 - t) * th) / sn; val b = sin(t * th) / sn; for (i in 0 until 4) q[i] = a * turnFrom[i] + b * to[i] }
        val l = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]); for (i in 0 until 4) q[i] /= l
        matrix(q, rot)
    }

    /** Row-major rotation matrix to quaternion (w, x, y, z). */
    private fun quat(r: FloatArray, q: FloatArray) {
        val tr = r[0] + r[4] + r[8]
        if (tr > 0f) { val s = sqrt(tr + 1f) * 2f; q[0] = 0.25f * s; q[1] = (r[7] - r[5]) / s; q[2] = (r[2] - r[6]) / s; q[3] = (r[3] - r[1]) / s }
        else if (r[0] > r[4] && r[0] > r[8]) { val s = sqrt(1f + r[0] - r[4] - r[8]) * 2f; q[0] = (r[7] - r[5]) / s; q[1] = 0.25f * s; q[2] = (r[1] + r[3]) / s; q[3] = (r[2] + r[6]) / s }
        else if (r[4] > r[8]) { val s = sqrt(1f + r[4] - r[0] - r[8]) * 2f; q[0] = (r[2] - r[6]) / s; q[1] = (r[1] + r[3]) / s; q[2] = 0.25f * s; q[3] = (r[5] + r[7]) / s }
        else { val s = sqrt(1f + r[8] - r[0] - r[4]) * 2f; q[0] = (r[3] - r[1]) / s; q[1] = (r[2] + r[6]) / s; q[2] = (r[5] + r[7]) / s; q[3] = 0.25f * s }
    }

    private fun matrix(q: FloatArray, r: FloatArray) {
        val (w, x, y, z) = q
        r[0] = 1 - 2 * (y * y + z * z); r[1] = 2 * (x * y - z * w); r[2] = 2 * (x * z + y * w)
        r[3] = 2 * (x * y + z * w); r[4] = 1 - 2 * (x * x + z * z); r[5] = 2 * (y * z - x * w)
        r[6] = 2 * (x * z - y * w); r[7] = 2 * (y * z + x * w); r[8] = 1 - 2 * (x * x + y * y)
    }

    fun isBomb(a: Int) = puzzle.bombs[a]

    /** The demo's tap: the ring, then the real tap. */
    fun demoTap(a: Int) {
        pointAt(tracks[a], tracks[a].headT - 0.5f, p1)
        ringX = p1[0]; ringY = p1[1]; ringAt = clockMs()
        playTap(a)
    }

    /** Turns the cube a little, for the demo's slow camera drift. */
    fun demoTurn(ax: Float, ay: Float) { if (!turning) { rotateBy(ax, ay); invalidate() } }

    private fun drawRing(canvas: Canvas, now: Long) {
        val e = (now - ringAt) / 450f
        if (!showTaps || e > 1f) return
        ringPaint.color = withAlpha(Color.WHITE, (200 * (1f - e)).toInt())
        canvas.drawCircle(ringX, ringY, dp * (14f + 26f * e), ringPaint)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * ctx.resources.displayMetrics.density }

    private val m = FloatArray(9)
    private val r2 = FloatArray(9)
    private var rotations = 0

    /** Spins about the screen axes: ax tilts (drag up/down), ay turns (drag left/right). */
    private fun rotateBy(ax: Float, ay: Float) {
        val ry = floatArrayOf(cos(ay), 0f, sin(ay), 0f, 1f, 0f, -sin(ay), 0f, cos(ay))
        val rx = floatArrayOf(1f, 0f, 0f, 0f, cos(ax), -sin(ax), 0f, sin(ax), cos(ax))
        mul(rx, ry, m); mul(m, rot, r2); r2.copyInto(rot)
        if (++rotations % 60 == 0) orthonormalize(rot)
    }
}

/** How far the cube's surface travels for the finger's travel. A little over 1, so a swipe across the cube turns it a
 *  bit more than a quarter turn without it running away from the finger. */
private const val TURN_GAIN = 1.4f
/** A bump: the arrow that bounced, and the glow on whatever stopped it. */
private const val BUMP_RED = 0xFFEB283C.toInt()
private const val BLOCKER_MS = 700L
/** How long an arrow stays offended, and how blue it gets. */
private const val SULK_MS = 2600L
private const val SULK = 0xFF6C86B8.toInt()
private const val SEEN = 0
private const val HIDDEN = 1
/** Holding an arrow: its way out in green when it's clear. */
private const val CLEAR_GREEN = 0xFF50DC8C.toInt()
/** Long-press targets from this up are portal cells, below it arrows. */
private const val PORTAL_HIT = 1 shl 20
private const val DOUBLE_TAP_MS = 320L
const val PINK = 0xFFFF3D7F.toInt()
/** Bomb arrows' core and blast. */
const val BOMB = 0xFFFF8A1F.toInt()
/** Locked arrows' dashed core (replays of 1.7.0 to 1.7.3 only): light on dark arrows, dark on light ones. */
const val LOCK = 0xFFE8EEF8.toInt()
const val LOCK_DARK = 0xFF141A2E.toInt()
/** Move code for "undo the last removal" (Zen and Clean only); the server replays it too. */
const val UNDO_TAP = -6
/** Twist mode: move code TWIST_TAP - f twists face f (0..5). Mirrors twistTap in server/verify.go. */
const val TWIST_TAP = -10
/** Wormhole pairs, told apart by colour as well as by sitting exactly opposite each other. */
val WORMHOLE_COLORS = intArrayOf(0xFFB06EFF.toInt(), 0xFF2ED3C6.toInt(), 0xFFB4E83C.toInt())
private val PIP_COUNT = intArrayOf(3, 4, 2, 5, 1, 6) // opposite faces sum to 7, like a die
private val PIPS = arrayOf(
    listOf(0f to 0f),
    listOf(-0.5f to -0.5f, 0.5f to 0.5f),
    listOf(-0.5f to -0.5f, 0f to 0f, 0.5f to 0.5f),
    listOf(-0.5f to -0.5f, 0.5f to -0.5f, -0.5f to 0.5f, 0.5f to 0.5f),
    listOf(-0.5f to -0.5f, 0.5f to -0.5f, 0f to 0f, -0.5f to 0.5f, 0.5f to 0.5f),
    listOf(-0.5f to -0.5f, 0.5f to -0.5f, -0.5f to 0f, 0.5f to 0f, -0.5f to 0.5f, 0.5f to 0.5f),
)

private fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k
fun withAlpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)
fun mix(a: Int, b: Int, k: Float) = Color.rgb(
    lerp(Color.red(a).toFloat(), Color.red(b).toFloat(), k).toInt(),
    lerp(Color.green(a).toFloat(), Color.green(b).toFloat(), k).toInt(),
    lerp(Color.blue(a).toFloat(), Color.blue(b).toFloat(), k).toInt(),
)

private fun mul(a: FloatArray, b: FloatArray, out: FloatArray) {
    for (r in 0 until 3) for (c in 0 until 3) out[r * 3 + c] = a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
}

private fun orthonormalize(m: FloatArray) {
    fun norm(o: Int) { val l = sqrt(m[o] * m[o] + m[o + 1] * m[o + 1] + m[o + 2] * m[o + 2]); m[o] /= l; m[o + 1] /= l; m[o + 2] /= l }
    norm(0)
    val d = m[0] * m[3] + m[1] * m[4] + m[2] * m[5]
    m[3] -= d * m[0]; m[4] -= d * m[1]; m[5] -= d * m[2]; norm(3)
    m[6] = m[1] * m[5] - m[2] * m[4]; m[7] = m[2] * m[3] - m[0] * m[5]; m[8] = m[0] * m[4] - m[1] * m[3]
}
