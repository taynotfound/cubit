package com.cubit.game

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.random.Random

class MainActivity : Activity(), GameView.Listener {

    private enum class Tab(private val en: String, val glyph: Glyph) {
        PLAY("Play", Glyph.CUBE), EXPLORE("Explore", Glyph.ROAM), RANKS("Ranks", Glyph.RANKS), YOU("You", Glyph.PERSON);
        val label get() = tr(en)
    }

    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private lateinit var shell: LinearLayout
    private lateinit var content: FrameLayout
    private var tab = Tab.PLAY
    private val handler = Handler(Looper.getMainLooper())
    private val th get() = prefs.theme

    // Current round
    private var gameLayer: FrameLayout? = null
    private var game: GameView? = null
    private var freeRoam = false
    /** A campaign level being played again from the Levels page, for a better medal. */
    private var replayLevel: Int? = null
    /** UTC day when the current round is the daily cube. */
    private var dailyDay: Int? = null
    private var spec = specForLevel(1)
    private var roundLabel = ""
    private var diff = Difficulty.NORMAL
    private var livesLeft = 0
    private var mistakes = 0
    private var timeLimit = 0
    private var elapsedMs = 0L
    private var resumedAt = 0L
    private var running = false
    private var hud: Hud? = null
    // Ranked run: id from the server, and every tap as [arrow, game-clock ms] for it to replay.
    private var runId: String? = null
    private var roundSerial = 0
    private val moves = ArrayList<LongArray>()
    /** Where the camera was at each of [moves], by index, so a clip of the solve can follow it. Only kept for the
     *  round being played: a level picked up again has none for the taps before, and no replay from a board has any. */
    private val poses = HashMap<Int, FloatArray>()
    // Powerups left Cubit in 1.12. A level saved before that keeps the ones it had used, so its replay still matches.
    private val usedPowerups = HashSet<Powerup>()
    private var shield = false
    /** A hint was used this round (the Purist badge wants ten wins without one). */
    private var hinted = false
    /** The player chose to start a new level over the saved one ([startRound] asks first). */
    private var replaceSaved = false
    /** This round's goal (fixed at start, so changing the setting mid-level doesn't matter). */
    private var roundFull = false
    private var baseLabel = ""
    private var tutorial = false
    /** Weekly challenge round: its week number. */
    private var weekNo: Int? = null
    /** Puzzle pack round: the pack and the level index in it. */
    private var packRun: Pair<Pack, Int>? = null
    /** The advent door being played: calendar year and door (1–24). */
    private var adventRun: Pair<Int, Int>? = null
    /** The monthly series cube being played: the month's id (202701) and the cube, 1–10 (Series.kt). */
    private var seriesRun: Pair<Int, Int>? = null
    /** The speedrun being played (Speedrun.kt): one clock over its three cubes, never saved. Today's has a board. */
    private var speed: Speedrun? = null
    /** The lesson being played (Lessons.kt). A lesson runs like the tutorial, so [tutorial] is on as well. */
    private var lesson: Lesson? = null
    /** Fewest taps that can win this cube (everything blocking the pink one, plus the pink one; or every arrow). */
    private var par = 0
    /** The cube has bombs, which can take several arrows in one tap and so beat [par]. */
    private var parBombs = false
    // Ghost race: someone's recorded run, replayed by the game clock.
    private var ghost: List<LongArray> = emptyList()
    private var ghostAt = 0
    private var ghostName = ""
    private var ghostDoneMs = -1L
    private var ghostLabel: TextView? = null
    private var coach: TextView? = null
    /** A friend's shared run: this round is played on its cube, rules and goal, against its ghost. */
    private var challenge: Challenge? = null
    /** Endless run: cubes cleared so far, or -1 when not in one. Lives carry from cube to cube via [carryLives]. */
    private var endless = -1
    private var endlessSeed = 0L
    private var carryLives = -1
    /** Seconds bought in the endless shop, added to the next cube's clock. */
    private var carryBonus = 0
    /** Daily endless: everyone gets the same cubes today. */
    private var endlessDay: Int? = null
    /** The server's id for this endless run, when it's ranked. */
    private var endlessId: String? = null
    /** Bumped whenever a level starts or the player leaves one, so a late server reply can tell it's still wanted. */
    private var screenNo = 0
    /** Twist mode's button, lit while a twist is armed. */
    private var twistButton: FrameLayout? = null
    /** This round's biggest blast and longest bomb chain, for the badges. */
    private var maxBlast = 0
    private var maxChain = 0
    /** Clears in quick succession with no bump between: the combo shown over the cube, and this round's best. */
    private var combo = 0
    private var bestCombo = 0
    private var lastClearAt = 0L
    /** A past daily cube played from the archive: free-roam rules, no streak, marked solved in the calendar. */
    private var archiveDay: Int? = null
    /** The ghost is your own best run on this cube. */
    private var ownGhost = false
    private val bg = java.util.concurrent.Executors.newSingleThreadExecutor()

    private class Hud(val level: FlapView, val timer: FlapView, val lamps: LampsView?, val cleared: FlapView, val hints: TextView, val sheet: FrameLayout)

    override fun onCreate(savedInstanceState: Bundle?) {
        I18n.init(this) // already loaded when the app started (ShareProvider); this is for a process that skipped it
        Fun.init(this); splash = Fun.line("splash")
        super.onCreate(savedInstanceState)
        CrashReports.install(this)
        prefs = Prefs(this)
        Fonts.use(this, prefs.lettering); Shape.k = Looks.CORNERS[prefs.corners]
        CrashReports.sendPending(this, prefs)
        Sfx.init(this); Sfx.enabled = prefs.sound
        Haptics.init(this); Haptics.enabled = prefs.haptics
        Music.init(this); Music.enabled = prefs.music; Music.level = prefs.musicVolume / 100f; Music.menu()
        root = FrameLayout(this)
        setContentView(root)
        fitSystemBars()
        if (android.os.Build.VERSION.SDK_INT >= 33)
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        buildShell()
        // Opening screen on a cold start (not on rotation or when Android brings the activity back).
        ReminderReceiver.schedule(this, prefs.streakReminder)
        if (startDemo(intent)) return
        // Reopened from Recents, the intent is still the link that first started the app: don't follow it a second time.
        val fromRecents = intent.flags and android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        // A newcomer plays first: the tutorial cube, then one sheet (a name, and whether to join the boards).
        // And on Easy: five lives and no clock, the way the genre starts people off. A few levels in, a win offers the step up.
        if (!prefs.tutorialDone && prefs.solved == 0 && !prefs.modePicked) prefs.difficulty = Difficulty.EASY
        val firstRun = { if (prefs.tutorialDone) showSetup { handleLink(intent) } else startTutorial() }
        if (savedInstanceState == null) showIntro { if (!prefs.onboarded) firstRun() else { if (!fromRecents) handleLink(intent); maybeWhatsNew() } } else if (!prefs.onboarded) firstRun()
    }

    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); setIntent(intent); if (!startDemo(intent)) handleLink(intent) }

    // ---------- World Cube ----------

    private var worldLayer: FrameLayout? = null
    private var worldSerial = 0

    /** Opens the shared World Cube (it needs the board, so rankings get switched on). */
    private fun openWorld() {
        if (!prefs.postOnline) {
            // Joining is the point here, so it's the big button (confirm() would make it look risky).
            val c = openSheet()
            c.add(display(tr("Join the World Cube?"), 30f))
            c.add(body(tr("It's played on the Cubit board, so this turns on global rankings: your name and level go on the board too."), th.muted), 8)
            c.add(primary(tr("Turn on and join"), Glyph.CUBE) { closeSheet(); prefs.postOnline = true; openWorld() }, 20)
            c.add(secondary(tr("Not now")) { closeSheet() }, 10)
            return
        }
        val serial = ++worldSerial
        toast(tr("Fetching the World Cube…"))
        // A level started while this was loading keeps the screen.
        Net.world(null, 0) { st -> if (serial == worldSerial && gameLayer == null) { if (st == null) toast(tr("Couldn't reach the World Cube ({0})", Net.lastError)) else showWorld(st) } }
    }

    private fun closeWorld() {
        worldSerial++
        worldLayer?.let { root.removeView(it) }; worldLayer = null
        shell.visibility = View.VISIBLE; systemBars(th.bg, th.bg, th.isLight); Music.menu(); refresh()
    }

    /** The World Cube screen: the cube, how many arrows are left, who's clearing it, polled every couple of seconds. */
    private fun showWorld(first: WorldState) {
        if (!PuzzleCache.has(first.spec)) { whenBuilt(first.spec) { showWorld(first) }; return }
        worldLayer?.let { root.removeView(it) }
        val serial = ++worldSerial
        var id = first.id; var v = first.v
        val layer = FrameLayout(this); worldLayer = layer
        shell.visibility = View.GONE
        val gv = GameView(this).apply { applyStyle(this); markTarget = prefs.markTarget; load(PuzzleCache.get(first.spec)); removeExternal(first.removed, animate = false) }
        layer.addView(gv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val ui = column()
        val strip = row().apply { setBackgroundColor(th.panel); setPadding(dp(10), dp(10), dp(10), dp(10)) }
        strip.add(iconButton(Glyph.CLOSE, tr("Leave the World Cube")) { closeWorld() }, 0, dp(48), dp(48))
        val compactWorld = resources.configuration.screenWidthDp < 350 && resources.configuration.fontScale > 1.5f
        val tBox = column().apply { setPadding(dp(14), 0, 0, 0) }
        tBox.add(hudLabel(tr("World Cube"), compactWorld)); tBox.add(flap(5, hudFlapSp(24f)).apply { setInstant("#%04d".format(id % 10000)) }, 4, WRAP_CONTENT)
        strip.add(tBox, 0, WRAP_CONTENT); strip.space(0, 1f)
        val leftFlap = flap(5, hudFlapSp(24f), right = true).apply { haptics = false; sound = false; setInstant("%5d".format(first.left)) }
        val lBox = column().apply { gravity = Gravity.END; setPadding(0, 0, dp(6), 0) }
        lBox.add(hudLabel(tr("Arrows left"), compactWorld), 0, WRAP_CONTENT); lBox.add(leftFlap, 4, WRAP_CONTENT)
        strip.add(lBox, 0, WRAP_CONTENT)
        ui.add(strip)
        val who = tv("", 14f, Fonts.body, th.muted).apply { setPadding(dp(16), dp(10), dp(16), 0) }
        ui.add(who)
        ui.space(0, 1f)
        val foot = row().apply { setPadding(dp(16), dp(10), dp(12), dp(16)) }
        foot.add(tv(tr("Every arrow you clear is gone for everyone. Free the pink one to win the cube."), 14f, Fonts.body, th.muted), 0, 0, WRAP_CONTENT, 1f)
        foot.add(iconButton(Glyph.RECENTER, tr("Reset camera, or find the last arrows")) { if (gv.remaining <= 6) gv.findNext() else gv.resetView() }, 0, dp(48), dp(48))
        ui.add(foot)
        layer.addView(ui, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(layer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        systemBars(th.panel, th.bg, th.isLight); Music.game()
        fun describe(st: WorldState) {
            who.text = (if (st.players == 0) tr("Nobody has cleared an arrow on this cube yet. Be first.") else (if (st.players == 1) tr("{0} player on this cube", st.players) else tr("{0} players on this cube", st.players))) +
                (st.top.takeIf { it.isNotEmpty() }?.joinToString(", ", tr(" · most: ")) { (n, k) -> "$n $k" } ?: "") +
                (st.lastWinner?.let { tr(" · #{0} was freed by {1}", st.lastId, it) } ?: "")
            leftFlap.text = "%5d".format(st.left)
        }
        describe(first)
        gv.listener = object : GameView.Listener {
            override fun onArrowRemoved(left: Int, total: Int) { Sfx.slide(); Haptics.click() }
            override fun onMistake() { Sfx.bump(); Haptics.bump() }
            override fun onTargetFreed() { Sfx.win(); Haptics.win() }
            override fun onBomb(count: Int, bombs: Int) { Sfx.boom(); Sfx.hint(); Haptics.bump() }
            override fun onTargetReady() { Sfx.ready() }
            override fun onTap(arrow: Int) {
                Net.worldTap(prefs, id, arrow) { res ->
                    if (serial != worldSerial || res == null) return@worldTap
                    if (res.optBoolean("won")) {
                        gv.celebrate(); gv.inputEnabled = false
                        toast(tr("You freed World Cube #{0}! Your name is on it for good.", id))
                        handler.postDelayed({ if (serial == worldSerial) openWorld() }, 3000) // then the next one
                    } else if (res.optString("why") == "new cube") { toast(tr("Someone just freed that one. Here's the new World Cube.")); openWorld() }
                }
            }
        }
        // Live: what everyone else clears flies off your screen too.
        val poll = object : Runnable {
            override fun run() {
                if (serial != worldSerial) return
                Net.world(id, v) { st ->
                    if (serial != worldSerial) return@world
                    if (st != null && st.id != id) { toast(tr("World Cube #{0} was freed{1}. On to #{2}.", id, st.lastWinner?.let { tr(" by {0}", it) } ?: "", st.id)); showWorld(st); return@world }
                    if (st != null) { gv.removeExternal(st.removed, animate = true); v = st.v; describe(st) }
                    handler.postDelayed(this, 2500)
                }
            }
        }
        handler.postDelayed(poll, 2500)
    }

    // ---------- demo autoplay (debug builds only) ----------

    private var demoTaps = 0
    private var demoMinTaps = 0
    private var demoPace = 1f
    /** Set by [startDemo]: every round that starts plays itself. */
    private var demoOn = false

    /**
     * Records promo footage: `adb shell am start -n de.taymaerz.cubit/com.cubit.game.MainActivity --es demo <scene>`
     * with scene "level:12", "free:<n>:<maxLen>:<seed>", "endless", "speedrun" or "home", and optional --es mode NORMAL|CLEAN|…,
     * --ez full true, --ei taps <before pink>, --ef pace <tap speed>. The app plays itself with a slow camera drift and
     * a ring on each tap. Rankings are switched off so demo runs never reach the board. Release builds ignore it.
     */
    private fun startDemo(i: android.content.Intent?): Boolean {
        val scene = i?.getStringExtra("demo") ?: return false
        if (!BuildConfig.DEBUG) return false
        i.removeExtra("demo")
        prefs.onboarded = true; prefs.tutorialDone = true; prefs.postOnline = false; prefs.bombSeen = true; prefs.seenVersion = appVersion
        if (prefs.name == "Player") prefs.name = "Cubit"
        i.getStringExtra("mode")?.let { m -> Difficulty.entries.firstOrNull { it.name == m }?.let { prefs.difficulty = it } }
        prefs.fullClear = i.getBooleanExtra("full", false)
        demoMinTaps = i.getIntExtra("taps", 30); demoPace = i.getFloatExtra("pace", 1f); demoTaps = 0; demoOn = true
        closeSheet(); root.findViewWithTag<View>("welcome")?.let { root.removeView(it) }
        if (gameLayer != null) leaveGame()
        val f = scene.split(":")
        when (f[0]) {
            "level" -> { prefs.level = f.getOrNull(1)?.toIntOrNull() ?: prefs.level; startCampaign() }
            "free" -> startFree(LevelSpec(f[1].toInt(), f[2].toInt(), f[3].toLong()))
            "endless" -> startEndless()
            "speedrun" -> startSpeedrun(daily = true)
            else -> { showTab(Tab.PLAY); return true }
        }
        return true
    }

    private val demoStep: Runnable = object : Runnable {
        override fun run() {
            val g = game ?: return
            if (!running) {
                // Endless: take the next cube after the win sheet has been seen.
                // The win is counted 1.7 s after the pink arrow leaves, so look again once the sheet is up.
                if (endless >= 0) handler.postDelayed({ if (endless > 0 && !running) { carryLives = livesLeft; demoTaps = 0; startRound(endlessSpec(endlessSeed, endless), endlessLabel(endless)) } }, 4300)
                return
            }
            g.showTaps = true
            if (g.turning) { handler.postDelayed(this, 100); return }
            val a = g.demoPick(pinkOk = demoTaps >= demoMinTaps)
            // Only ever tap what the viewer can see: an arrow out of view gets the cube turned to it first.
            if (a >= 0 && !g.demoSees(a)) { g.demoLookAt(a); handler.postDelayed(this, 800); return }
            if (a >= 0) { android.util.Log.i("CubitDemo", if (g.isBomb(a)) "bomb" else "tap"); g.demoTap(a); demoTaps++ }
            // Between taps the camera drifts; the gaps vary like a person's.
            val gap = ((380 + Random.nextInt(420)) / demoPace).toLong()
            var t = 0L
            while (t < gap) { handler.postDelayed({ if (running) g.demoTurn(0f, 0.003f) }, t); t += 16 }
            handler.postDelayed(this, gap)
        }
    }

    /** cubit://daily/<day>, week/<week>, challenge/<run>, speedrun/<run>, pack/<pack>, friend/<code>, name/<name> and world, from shared links and the streak reminder. */
    private fun handleLink(i: android.content.Intent?) {
        val u = i?.data ?: return
        if (u.scheme != "cubit" || gameLayer != null || !prefs.onboarded) return
        val arg = u.lastPathSegment ?: return
        i.data = null // handle once
        val n = arg.toIntOrNull()
        when (u.host) {
            // "today": the widget and the reminder, which may be tapped after midnight UTC and must not open yesterday's.
            "daily" -> if (arg == "today" || n == utcDay()) startDaily() else if (n == null) return else startFree(dailySpec(n), "Daily " + dailyDate(n))
            "week" -> if (n == null) return else if (n == utcWeek()) startWeekly() else startFree(weekSpec(n), "Week of " + dailyDate(weekStart(n)))
            // The home-screen shortcut: the level that was left half done, or else the next one.
            "play" -> prefs.savedRun?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }?.let { resumeRun(it) } ?: startCampaign()
            "challenge" -> Links.parseChallenge(arg)?.let { startChallenge(it) } ?: toast(tr("That challenge link is broken"))
            // The clock starts with the first cube, so say what's coming before it does.
            "speedrun" -> Links.parseSpeedrun(arg)?.let { r ->
                val c = openSheet()
                c.add(display(tr("{0}'s speedrun", r.name), 30f))
                c.add(body(tr("{0} ran these three cubes in {1}. Same cubes, one clock. Every bump adds {2} seconds, and leaving Cubit ends the run.", r.name, Speedrun.time(r.splits.sum()), Speedrun.BUMP_MS / 1000), th.muted), 8)
                c.add(primary(tr("Race {0}", r.name), Glyph.FREEZE) { closeSheet(); startSpeedrun(rival = r) }, 20)
                c.add(secondary(tr("Not now")) { closeSheet() }, 10)
            } ?: toast(tr("That speedrun link is broken"))
            "pack" -> {
                val pk = Links.parsePack(arg) ?: run { toast(tr("That pack link is broken")); return }
                when {
                    prefs.allPacks().any { it.name == pk.name && it.levels == pk.levels } -> {}
                    prefs.allPacks().any { it.name == pk.name } -> { toast(tr("You already have a pack called {0}", pk.title)); return }
                    else -> prefs.sharedPacks = prefs.sharedPacks + arg
                }
                toast(tr("{0} is in your puzzle packs", pk.title)); showTab(Tab.EXPLORE); packsPage()
            }
            // Any page can open this link, and adding someone tells them your name and code: ask first.
            "friend" -> Links.cleanCode(arg)?.let { code ->
                // Adding is what the link is for, so it's the big button (confirm() would make it look risky).
                val c = openSheet()
                c.tag = "friendLink"
                c.add(display(tr("Add as a friend"), 30f))
                c.add(body(fmtCode(code), th.muted), 8)
                c.add(primary(tr("Add")) { closeSheet(); addFriend(code) { ranksMode = 5; showTab(Tab.RANKS) } }, 20)
                c.add(secondary(tr("Not now")) { closeSheet() }, 10)
            }
            "name" -> arg.trim().take(32).takeIf { it.isNotEmpty() }?.let { startFree(nameSpec(it), "Cube of $it") }
            "look" -> Looks.decode(arg)?.let { tryLook(it) } ?: toast(tr("That look link is broken"))
            "world" -> openWorld()
        }
    }

    private fun startChallenge(c: Challenge) {
        plainRound()
        freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = c
        startRound(c.spec, "${c.name}'s challenge")
    }

    /** Friend requests (people who added you and wait to be added back), from the last [syncFriends]; null before. */
    private var friendInbox: List<FriendRequest>? = null

    private fun fmtCode(c: String) = c.chunked(4).joinToString("-")

    /** Adds a friend: on this phone, and on the board, which sends them a request to add you back (or accepts the one
     *  they sent you). A code nobody has isn't added. [then] runs once it's settled. */
    private fun addFriend(code: String, then: () -> Unit = {}) {
        if (code == prefs.friendCode) { toast(tr("That's your own code")); return }
        if (!prefs.postOnline) { prefs.friends = prefs.friends + code; toast(tr("Friend added. Turn on global rankings to see their runs.")); then(); return }
        Net.addFriend(prefs, code) { r ->
            when {
                r == null -> { prefs.friends = prefs.friends + code; toast(tr("Friend added. They'll get your request once Cubit reaches the board.")) }
                r.error != null -> { toast(if (r.error.startsWith("no player")) tr("No player has the code {0}. Check it with your friend.", fmtCode(code)) else r.error.replaceFirstChar { it.uppercase() }); return@addFriend }
                else -> {
                    prefs.friends = prefs.friends + code; prefs.friendsToDrop = prefs.friendsToDrop - code
                    friendInbox = friendInbox?.filter { it.code != code }
                    maybeInvitedBy(code)
                    toast(if (r.mutual) tr("You and {0} are friends now", r.name) else tr("Added {0} · they'll get a request to add you back", r.name))
                }
            }
            then()
        }
    }

    /** Removes a friend here and on the board (later, if the board can't be reached now). */
    private fun removeFriend(code: String) {
        prefs.friends = prefs.friends - code
        if (prefs.postOnline) Net.dropFriend(prefs, code) { ok -> if (!ok) prefs.friendsToDrop = prefs.friendsToDrop + code }
    }

    /** Ignores a friend request: it goes away here and on the board. */
    private fun ignoreRequest(code: String) {
        friendInbox = friendInbox?.filter { it.code != code }
        prefs.requestsSeen = prefs.requestsSeen + code
        Net.dropFriend(prefs, code)
    }

    /**
     * Brings this phone's friends and the board's together, then fetches the friend requests waiting for you. Friends
     * added before 1.8 or while offline go to the board now (which tells them you added them); friends the board has
     * and this phone doesn't (a backup restored on a new phone) come back; ones removed offline are removed there.
     */
    private fun syncFriends(done: () -> Unit = {}) {
        if (!prefs.postOnline) return
        Net.myFriends(prefs) { r ->
            if (r == null) return@myFriends
            val board = r.friends; val reqs = r.requests
            friendFeed = r.feed
            prefs.friendsToDrop.forEach { c -> Net.dropFriend(prefs, c) { ok -> if (ok) prefs.friendsToDrop = prefs.friendsToDrop - c } }
            val local = prefs.friends
            prefs.friends = local + (board - prefs.friendsToDrop - listOfNotNull(prefs.friendCode).toSet())
            (local - board).take(20).forEach { Net.addFriend(prefs, it) {} }
            friendInbox = reqs.filter { it.code !in prefs.friends }
            renderNav()
            done()
        }
        claimInviteRewards()
        if (playerCount == null) Net.stats { st -> st?.let { (n, goal) ->
            playerCount = n; playerGoal = goal
            if (n >= goal && !prefs.goalReached) { prefs.goalReached = true; toast(tr("Cubit reached {0} players! The {1} colourway is yours: You → Look", goal, tr(GOLD_THEME))) }
        } }
    }

    /** What your friends did this week, from the last [syncFriends]. */
    private var friendFeed: List<FeedItem> = emptyList()
    /** Ranked players and the goal for Road to 1,000, fetched once a session. */
    private var playerCount: Int? = null
    private var playerGoal = PLAYER_GOAL

    /** Pays out invite rewards the board is holding: 2 hints and a streak freeze each. */
    private fun claimInviteRewards() {
        if (!prefs.postOnline) return
        Net.claimRewards(prefs) { r ->
            val n = r?.first ?: return@claimRewards
            if (n <= 0) return@claimRewards
            prefs.hints = prefs.hints + 2 * n
            prefs.addFreezes(n, utcDay())
            toast(tr("Invite reward: +{0} hints and {1}. Thanks for bringing a friend!", 2 * n, if (n == 1) tr("a streak freeze") else tr("{0} streak freezes", n)))
        }
    }

    /** A new player's first friend added by code is who invited them: told to the board once, for the invite reward. */
    private fun maybeInvitedBy(code: String) {
        if (prefs.inviteSent || prefs.solved > 30) return
        prefs.inviteSent = true
        Net.invitedBy(prefs, code) {}
    }

    /** Hands a link to the system share sheet. */
    private fun shareText(text: String, title: String) = startActivity(android.content.Intent.createChooser(
        android.content.Intent(android.content.Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, text) }, title))

    private fun sharePack(pk: Pack) =
        shareText(tr("A Cubit puzzle pack for you: {0}, {1} cubes. {2}?pack={3}", pk.name, pk.levels.size, Links.WEB, Links.packPayload(pk.name, pk.levels)), tr("Share {0}", pk.title))

    /**
     * The opening: a small cube spins in, CUBIT clatters onto the flap board, the line fades up, then it all fades
     * into the home screen. About two seconds; a tap skips it, and "Remove animations" skips it entirely.
     */
    private fun showIntro(then: () -> Unit) {
        if (!motionEnabled()) { then(); return }
        val layer = FrameLayout(this).apply { tag = "intro"; setBackgroundColor(th.bg); isClickable = true }
        val col = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        // Only decoration: if the cube can't be built, the app opens without it rather than not at all.
        val cube = runCatching { GameView(this).apply {
            applyStyle(this); markTarget = prefs.markTarget
            load(PuzzleCache.get(LevelSpec(4, 3, 2026))); inputEnabled = false; autoSpin = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        } }.getOrElse { CrashReports.keep(this, it); then(); return }
        col.add(cube, 0, dp(280), dp(280))
        val sign = FlapView(this, 5, 46f, th.tile, th.text, false).apply { haptics = prefs.haptics; setInstant("     "); contentDescription = tr("Cubit") }
        col.add(sign, 18, WRAP_CONTENT)
        val joke = if (prefs.funTitle) splashLine() else null
        joke?.let { col.add(it, 14, WRAP_CONTENT) }
        val line = label(tr("Free the pink arrow"), th.muted).apply { alpha = 0f }
        col.add(line, 16, WRAP_CONTENT)
        layer.addView(col, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER).apply { bottomMargin = dp(40) })
        root.addView(layer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        var done = false
        val finish = {
            if (!done) {
                done = true
                layer.animate().alpha(0f).setDuration(280).withEndAction { root.removeView(layer); then() }.start()
            }
        }
        handler.postDelayed({ sign.text = "CUBIT" }, 380)
        handler.postDelayed({ line.animate().alpha(1f).translationY(0f).setDuration(320).start() }, 1050)
        line.translationY = dp(6).toFloat()
        handler.postDelayed(finish, 2200)
        layer.setOnClickListener { finish() }
    }

    /**
     * A big level that isn't cached yet is built off the main thread. If that takes more than a blink, a loading board
     * covers the wait; quick builds never show it.
     */
    private fun whenBuilt(s: LevelSpec, go: () -> Unit) {
        if (PuzzleCache.has(s)) { go(); return }
        val layer = FrameLayout(this).apply { tag = "loading"; setBackgroundColor(th.bg); isClickable = true; alpha = 0f }
        val col = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        val sign = FlapView(this, 7, 34f, th.tile, th.text, false).apply { haptics = false; setInstant("       ") }
        col.add(sign, 0, WRAP_CONTENT)
        val fun_ = prefs.funLoading; var shownAt = 0L
        if (fun_ && motionEnabled()) col.addView(LoaderView(this, th.text, th.accent, th.hairline), 0, LinearLayout.LayoutParams(dp(260), dp(150)).apply { bottomMargin = dp(18) })
        col.add(label(tr("Building a {0}×{1} cube", s.n, s.n)), 16, WRAP_CONTENT)
        if (fun_) {
            val joke = tv(Fun.line("loading") ?: "", 16f, Fonts.body, th.muted).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.25f) }
            col.add(joke, 12, dp(300))
            // A long wait gets more than one.
            lateinit var next: Runnable
            next = Runnable { if (layer.parent != null) { joke.text = Fun.line("loading") ?: ""; handler.postDelayed(next, 1900) } }
            handler.postDelayed(next, 2100)
        }
        layer.addView(col, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        val show = Runnable {
            shownAt = SystemClock.uptimeMillis()
            root.addView(layer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            layer.animate().alpha(1f).setDuration(160).start()
            sign.text = tr("LOADING")
        }
        handler.postDelayed(show, 150)
        bg.execute {
            PuzzleCache.get(s)
            handler.post {
                handler.removeCallbacks(show)
                // Once the show is on, leave it up long enough to read the line.
                val rest = if (fun_ && shownAt > 0) (900 - (SystemClock.uptimeMillis() - shownAt)).coerceAtLeast(0) else 0
                val done = Runnable {
                    if (layer.parent != null) layer.animate().alpha(0f).setDuration(200).withEndAction { root.removeView(layer) }.start()
                    go()
                }
                if (rest > 0) handler.postDelayed(done, rest) else done.run()
            }
        }
    }

    // The tick stops while we're in the background, or it would count that time and could end the level.
    override fun onPause() { super.onPause(); if (speed == null) pauseClock(); handler.removeCallbacks(tick); Music.foreground = false; Music.pause(); TodayWidget.refresh(this); if (worthSaving()) saveRun(); if (prefs.onboarded) Shortcuts.refresh(this, prefs.level, prefs.savedRun != null, prefs.dailyDone == utcDay()) }
    override fun onResume() {
        super.onResume()
        if (running && !tipOpen) { if (speed == null) resumedAt = SystemClock.uptimeMillis(); handler.post(tick) } // a speedrun's clock never stopped
        Music.foreground = true; Music.resume()
        // Once a day, so a result sheet can say what the server costs.
        if (prefs.postOnline && prefs.newsDay != utcDay()) withNews {}
        Habits.report(prefs, utcDay())
    }

    override fun onStop() { super.onStop(); stopSpeedrun() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = handleBack()

    /** Back, from the key or the gesture. Apps targeting Android 16 don't get onBackPressed, so the callback in onCreate calls this too. */
    private fun handleBack() {
        when {
            root.findViewWithTag<View>("intro") != null || root.findViewWithTag<View>("loading") != null -> {}
            // Setup has to be finished once; Back only closes a sheet opened from it (Restore a backup).
            root.findViewWithTag<View>("welcome") != null -> if (root.indexOfChild(root.findViewWithTag("sheet")) > root.indexOfChild(root.findViewWithTag("welcome"))) closeSheet()
            root.findViewWithTag<View>("replay") != null -> closeReplay()
            root.findViewWithTag<View>("details") != null -> root.removeView(root.findViewWithTag("details"))
            root.findViewWithTag<View>("sheet") != null -> closeSheet()
            worldLayer != null -> closeWorld()
            gameLayer != null -> askLeave()
            pages.isNotEmpty() -> closePage()
            tab != Tab.PLAY -> showTab(Tab.PLAY)
            android.os.Build.VERSION.SDK_INT >= 33 -> if (isTaskRoot) moveTaskToBack(true) else finish()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ---------- kit ----------

    private fun dp(v: Number) = (v.toFloat() * resources.displayMetrics.density).toInt()

    /** The spacing scale, in dp: tight inside a group, generous between groups, and more above a heading than below it. */
    private object Gap {
        const val TIGHT = 4      // a title and its own line of detail
        const val ITEM = 12      // siblings: card to card, button to button, a heading to what it heads
        const val BLOCK = 20     // a page's opening paragraph to its first block
        const val SECTION = 32   // above a section heading
    }

    private fun tv(s: String, sp: Float, face: Typeface, color: Int = th.text, caps: Boolean = false, track: Float = 0f) = TextView(this).apply {
        text = if (caps) s.caps() else s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * Fonts.scale); typeface = face; setTextColor(color); letterSpacing = track
        includeFontPadding = false
    }
    private fun display(s: String, sp: Float = 40f, color: Int = th.text) = tv(s, sp, Fonts.display, color, caps = true, track = 0.01f)

    /** Keep a single-line label inside its plate at large font scales (auto-size is API 26+). */
    private fun TextView.fitWidth(maxSp: Float): TextView {
        val max = (maxSp * Fonts.scale).toInt()
        // Android rejects a min == max range; five tabs at 2× font scale deliberately reach that point.
        if (android.os.Build.VERSION.SDK_INT >= 26 && max > 8)
            setAutoSizeTextTypeUniformWithConfiguration(8, max, 1, TypedValue.COMPLEX_UNIT_SP)
        else
            setTextSize(TypedValue.COMPLEX_UNIT_SP, (maxSp / resources.configuration.fontScale).coerceAtLeast(8f))
        return this
    }
    private fun headline(s: String) = tv(s, 30f, Fonts.display, caps = true)
    private fun title(s: String) = tv(s, 19f, Fonts.label, caps = true, track = 0.03f)
    private fun body(s: String, color: Int = th.text) = tv(s, 16f, Fonts.body, color).apply {
        setLineSpacing(0f, 1.35f); breakStrategy = android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY
    }
    /** The line of detail under a title. Balanced breaks: two even lines rather than one long line and an orphan. */
    private fun detail(s: String, lines: Int = 2) = tv(s, 13.5f, Fonts.body, th.muted).apply {
        setLineSpacing(0f, 1.25f); maxLines = lines; ellipsize = android.text.TextUtils.TruncateAt.END
        // Balancing suits a line or two; a longer note would turn into a narrow column beside its switch.
        breakStrategy = if (lines <= 3) android.text.Layout.BREAK_STRATEGY_BALANCED else android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY
    }
    private fun label(s: String, color: Int = th.muted) = tv(s, 13f, Fonts.label, color, caps = true, track = 0.08f)
    /** HUD labels shrink on a narrow screen at large font scale, where the split-flaps need the width. */
    private fun hudLabel(s: String, compact: Boolean) = tv(s, if (compact) 9f else 13f, Fonts.label, th.muted, caps = true, track = 0.08f)

    private fun rect(color: Int, radius: Int = 6, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius) * Shape.k
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun View.pressable(onClick: () -> Unit): View {
        isClickable = true; isFocusable = true
        setOnClickListener { Sfx.click(); Haptics.tick(); onClick() }
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(70).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setInterpolator(DecelerateInterpolator(2f)).setDuration(180).start()
            }
            false
        }
        return this
    }

    private fun primary(text: String, glyph: Glyph = Glyph.ARROW, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), 0, dp(16), 0); minimumHeight = dp(60)
        background = rect(th.accent)
        addView(tv(text, 22f, Fonts.display, th.onAccent, caps = true, track = 0.02f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(IconView(this@MainActivity, glyph, th.onAccent, 26))
        contentDescription = text
        pressable(onClick)
    }

    private fun secondary(text: String, color: Int = th.text, glyph: Glyph? = null, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        setPadding(dp(16), 0, dp(16), 0); minimumHeight = dp(52)
        background = rect(th.panel, stroke = th.hairline)
        if (glyph != null) addView(IconView(this@MainActivity, glyph, color, 20), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) })
        addView(tv(text, 17f, Fonts.label, color, caps = true, track = 0.04f))
        contentDescription = text
        pressable(onClick)
    }

    private fun iconButton(glyph: Glyph, desc: String, onClick: () -> Unit) = FrameLayout(this).apply {
        background = rect(th.panel, stroke = th.hairline)
        addView(IconView(this@MainActivity, glyph, th.text), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        contentDescription = desc
        pressable(onClick)
    }

    private fun LinearLayout.add(v: View, top: Int = 0, w: Int = MATCH_PARENT, h: Int = WRAP_CONTENT, weight: Float = 0f): View {
        addView(v, LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top) })
        return v
    }
    /** Zero-height filler: a WRAP_CONTENT plain View would stretch its row to full height. */
    private fun LinearLayout.space(w: Int, weight: Float = 0f) = addView(View(this@MainActivity), LinearLayout.LayoutParams(w, 0, weight))
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun panel() = column().apply { background = rect(th.panel); setPadding(dp(16), dp(14), dp(16), dp(16)) }

    /** Tabs in a strip. More than six don't fit a phone side by side, so then the strip scrolls sideways instead. */
    private fun segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit): View {
        val scrolls = options.size > 6
        val r = row().apply { background = rect(th.panel); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        val baseSp = if (options.size > 5) 13f else 15f
        // Five tabs share 360dp on a narrow phone. Keep their labels on one line at large font scales
        // rather than wrapping mid-word; the physical size still stays at least the normal base.
        val maxSp = (baseSp / maxOf(1f, if (options.size >= 5) resources.configuration.fontScale else 1f)).coerceAtLeast(8f)
        // Five labels of very different lengths (Best, Players): equal widths would leave the long ones touching.
        // Each takes its own width and an equal share of the room left over.
        val natural = options.size >= 5 && !scrolls
        val items = options.map { tv(it, maxSp, Fonts.label, caps = true, track = if (natural) 0.03f else 0.04f).apply {
            gravity = Gravity.CENTER; minHeight = dp(48); maxLines = 1; if (!natural) fitWidth(maxSp)
        } }
        fun paint(sel: Int) = items.forEachIndexed { i, t ->
            t.background = if (i == sel) rect(th.accent) else null
            t.setTextColor(if (i == sel) th.onAccent else th.muted)
            t.contentDescription = options[i] + if (i == sel) tr(", selected") else ""
        }
        items.forEachIndexed { i, t ->
            t.setOnClickListener { Sfx.click(); Haptics.tick(); paint(i); onSelect(i) }
            if (scrolls) { t.setPadding(dp(14), 0, dp(14), 0); r.addView(t, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)) }
            else r.addView(t, LinearLayout.LayoutParams(if (natural) WRAP_CONTENT else 0, WRAP_CONTENT, 1f))
        }
        paint(selected)
        if (!scrolls) return r
        return android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(r)
            post { items.getOrNull(selected)?.let { smoothScrollTo((it.left - dp(40)).coerceAtLeast(0), 0) } } // keep the open tab in view
        }
    }

    private fun slider(min: Int, max: Int, value: Int, onChange: (Int) -> Unit) = SeekBar(this).apply {
        this.max = max - min; progress = value - min
        progressTintList = ColorStateList.valueOf(th.accent); thumbTintList = ColorStateList.valueOf(th.accent)
        progressBackgroundTintList = ColorStateList.valueOf(th.hairline)
        minimumHeight = dp(48)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) = onChange(p + min)
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

    private fun switchRow(title: String, sub: String, value: Boolean, onChange: (Boolean) -> Unit): View {
        val sw = Switch(this).apply {
            isChecked = value
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(th.accent, th.muted))
            trackTintList = ColorStateList(states, intArrayOf(withAlpha(th.accent, 110), th.hairline))
            setOnCheckedChangeListener { _, b -> onChange(b); Sfx.toggle(); Haptics.tick() }
            contentDescription = title
        }
        val r = row().apply { minimumHeight = dp(64); setPadding(0, dp(12), 0, dp(12)) }
        val texts = column()
        texts.add(tv(title, 16.5f, Fonts.bodyMedium))
        if (sub.isNotEmpty()) texts.add(detail(sub, 6), Gap.TIGHT)
        r.add(texts, 0, 0, WRAP_CONTENT, 1f)
        r.add(sw, 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(16) }
        r.setOnClickListener { sw.toggle() }
        return r
    }

    private fun field(value: String, hint: String, number: Boolean = false) = EditText(this).apply {
        setText(value); this.hint = hint; setSingleLine()
        inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        typeface = Fonts.bodyMedium; setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        setTextColor(th.text); setHintTextColor(th.muted)
        background = rect(th.tile, stroke = th.hairline)
        setPadding(dp(14), 0, dp(14), 0); minHeight = dp(52)
        if (android.os.Build.VERSION.SDK_INT >= 29) textCursorDrawable = rect(th.accent, 1).apply { setSize(dp(2), dp(20)) }
        highlightColor = withAlpha(th.accent, 90)
    }

    private fun flap(cells: Int, sp: Float, right: Boolean = false) = FlapView(this, cells, sp, th.tile, th.text, right).apply { haptics = prefs.haptics }

    /** HUD split-flaps keep their normal physical size at large font scales; their labels still scale. */
    private fun hudFlapSp(sp: Float) = sp / maxOf(1f, resources.configuration.fontScale)

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun longToast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---------- shell ----------

    private fun buildShell() {
        val y = if (::content.isInitialized) scrollOf(content) else 0
        // Only the shell and any sheet over it are rebuilt. What sits on top (the World Cube, a replay, first-run setup,
        // run details) stays: turning the phone used to take those off the screen while they carried on underneath.
        val covered = ::shell.isInitialized && shell.visibility != View.VISIBLE
        if (::shell.isInitialized) root.removeView(shell)
        closeSheet()
        root.background?.invalidateSelf() // the root paints the theme behind the screens (see fitSystemBars)
        systemBars(th.bg, th.bg, th.isLight)

        shell = column()
        content = FrameLayout(this)
        shell.add(content, 0, MATCH_PARENT, 0, 1f)
        shell.add(View(this).apply { setBackgroundColor(th.hairline) }, 0, MATCH_PARENT, 1)
        navBar = row().apply { setBackgroundColor(th.bg) }
        shell.add(navBar, 0, MATCH_PARENT, WRAP_CONTENT)
        root.addView(shell, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (covered) shell.visibility = View.GONE
        if (pages.isEmpty()) showTab(tab, y) else { renderNav(); showPage(y) }
        if (friendInbox == null) syncFriends()
    }

    private lateinit var navBar: LinearLayout

    /** The bottom bar: every tab one tap away, with a count on Ranks when friend requests wait. Tapping the open tab
     *  goes back to its first page. */
    private fun renderNav() {
        if (!::navBar.isInitialized) return
        navBar.removeAllViews()
        val asks = friendInbox.orEmpty().count { it.code !in prefs.friends }
        Tab.entries.forEach { t ->
            val on = t == tab
            val color = if (on) th.accent else th.muted
            val badge = if (t == Tab.RANKS && asks > 0) asks else 0
            val item = FrameLayout(this).apply {
                contentDescription = t.label + (if (badge > 0) (if (badge == 1) tr(", {0} friend request", badge) else tr(", {0} friend requests", badge)) else "") + if (on) tr(", selected") else ""
                minimumHeight = dp(48)
                pressable { if (tab != t || pages.isNotEmpty()) showTab(t, 0) }
            }
            // A platform-edge rule over the open tab, so the bar reads as a departure strip, not a stock tab bar.
            if (on) item.addView(View(this).apply { setBackgroundColor(th.accent) }, FrameLayout.LayoutParams(MATCH_PARENT, dp(2), Gravity.TOP))
            val inner = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
            inner.add(IconView(this, t.glyph, color, 22), 0, WRAP_CONTENT)
            inner.add(tv(t.label, 12f, Fonts.label, color, caps = true, track = 0.06f).apply {
                gravity = Gravity.CENTER; maxLines = 1; setPadding(dp(2), 0, dp(2), 0); fitWidth(12f)
            }, 3, MATCH_PARENT)
            item.addView(inner, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
            if (badge > 0) item.addView(tv("$badge", 11f, Fonts.bodyMedium, th.bg).apply {
                gravity = Gravity.CENTER; background = rect(Color.rgb(255, 61, 127), 9); minWidth = dp(18); setPadding(dp(4), 0, dp(4), 0)
            }, FrameLayout.LayoutParams(WRAP_CONTENT, dp(18), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = dp(4); leftMargin = dp(22) })
            navBar.add(item, 0, 0, dp(60), 1f)
        }
    }

    private var barStatus = Color.BLACK
    private var barNav = Color.BLACK
    private var barInsets = android.graphics.Rect()

    /**
     * Android 15+ draws every app edge to edge and ignores the bar colours, so the screens sit inside the system bars
     * (and any camera cutout) as padding, and the root paints the bars' strips itself: status colour on top and at the
     * sides, the navigation colour along the bottom. Older versions get no insets here and keep using the bar colours.
     */
    private fun fitSystemBars() {
        root.background = object : android.graphics.drawable.Drawable() {
            private val paint = android.graphics.Paint()
            override fun draw(canvas: android.graphics.Canvas) {
                val b = bounds
                val l = b.left.toFloat(); val t = b.top.toFloat(); val r = b.right.toFloat(); val bt = b.bottom.toFloat()
                paint.color = th.bg; canvas.drawRect(b, paint)
                paint.color = barStatus
                canvas.drawRect(l, t, r, t + barInsets.top, paint)
                canvas.drawRect(l, t, l + barInsets.left, bt, paint); canvas.drawRect(r - barInsets.right, t, r, bt, paint)
                if (barInsets.bottom > 0) { paint.color = barNav; canvas.drawRect(l, bt - barInsets.bottom, r, bt, paint) }
                // An open sheet dims the screen; the bar strips sit outside it, so they take the same shade here.
                val dim = scrimAlpha(root, 2)
                if (dim > 0) { paint.color = withAlpha(Color.BLACK, dim); canvas.drawRect(b, paint) }
                // Before Android 15 the system draws the bars from the window colours, so those follow too.
                if (dim != barDim) { barDim = dim; root.post { paintWindowBars() } }
            }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
            @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
        }
        // A sheet opening or closing changes the layout; the bars re-check their shade then.
        root.viewTreeObserver.addOnGlobalLayoutListener { root.background?.invalidateSelf() }
        if (android.os.Build.VERSION.SDK_INT < 30) return
        root.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            barInsets = android.graphics.Rect(i.left, i.top, i.right, i.bottom)
            v.setPadding(i.left, i.top, i.right, i.bottom)
            v.background?.invalidateSelf()
            android.view.WindowInsets.CONSUMED
        }
    }

    /** The strongest black scrim showing among [v]'s children, [depth] levels down (sheets sit on the root or a screen layer). */
    private fun scrimAlpha(v: android.view.ViewGroup, depth: Int): Int {
        var a = 0
        for (i in 0 until v.childCount) {
            val c = v.getChildAt(i)
            if (c.visibility != View.VISIBLE) continue
            val bg = c.background
            if (bg is android.graphics.drawable.ColorDrawable && (bg.color and 0xFFFFFF) == 0) a = maxOf(a, Color.alpha(bg.color))
            if (depth > 1 && c is android.view.ViewGroup) a = maxOf(a, scrimAlpha(c, depth - 1))
        }
        return a
    }

    private var barDim = 0

    private fun paintWindowBars() {
        val k = 1f - barDim / 255f // black over the colour at the scrim's alpha
        fun shade(c: Int) = Color.rgb((Color.red(c) * k).toInt(), (Color.green(c) * k).toInt(), (Color.blue(c) * k).toInt())
        @Suppress("DEPRECATION") run {
            window.statusBarColor = shade(barStatus)
            window.navigationBarColor = shade(barNav)
        }
    }

    private fun systemBars(status: Int, nav: Int, light: Boolean) {
        barStatus = status; barNav = nav; root.background?.invalidateSelf()
        paintWindowBars()
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val both = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) both else 0, both)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        }
    }

    private fun scrollOf(box: FrameLayout) = (box.getChildAt(0) as? ScrollView)?.scrollY ?: 0

    /** A page opened over a tab (puzzle packs, the archive, a settings group): its heading, what fills it, and where
     *  it was scrolled to when another page opened over it. */
    private class Page(val name: String, val fill: (LinearLayout) -> Unit) { var y = 0 }
    private val pages = ArrayList<Page>()
    /** Where the tab under the pages was scrolled to. */
    private var tabY = 0

    /** Redrawing the same tab (a setting that rebuilds the page) keeps its scroll place; a new tab starts at the top. */
    private fun showTab(t: Tab, y: Int = if (t == tab && pages.isEmpty()) scrollOf(content) else 0) {
        tab = t; pages.clear()
        val page = when (t) { Tab.PLAY -> playTab(); Tab.EXPLORE -> exploreTab(); Tab.RANKS -> ranksTab(); Tab.YOU -> youTab() }
        renderNav()
        put(page, y)
    }

    private fun put(page: View, y: Int) {
        content.removeAllViews()
        content.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (y > 0) {
            // Scroll as part of the page's first layout: a post could run before layout (clamped to 0) or after a frame at
            // the top. The listener sits on the page itself, so a page replaced before it was ever drawn takes it along; as
            // a pre-draw listener on the window it stayed behind and held back every frame from then on (issue #13).
            page.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) { v.removeOnLayoutChangeListener(this); v.scrollTo(0, y) }
            })
            return
        }
        if (motionEnabled()) { page.alpha = 0f; page.translationY = dp(10).toFloat(); page.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(DecelerateInterpolator(2f)).start() }
    }

    /**
     * Opens a page over the current tab: a back arrow and a heading, then whatever [fill] adds. Everything you browse
     * (packs, past dailies, community cubes, stats, each settings group) is a page, so Back always leads to where you
     * came from; sheets are kept for short questions. Opening the page that's already open redraws it.
     */
    private fun openPage(name: String, fill: (LinearLayout) -> Unit) {
        closeSheet()
        if (pages.lastOrNull()?.name == name) { pages[pages.size - 1] = Page(name, fill); showPage(); return }
        val y = scrollOf(content)
        if (pages.isEmpty()) tabY = y else pages.last().y = y
        pages.add(Page(name, fill))
        showPage()
    }

    private fun showPage(y: Int = 0) {
        val pg = pages.last()
        val (scroll, col) = page()
        val head = row()
        head.add(plainIcon(Glyph.ARROW, tr("Back")) { closePage() }.apply { rotation = 180f }, 0, dp(48), dp(48))
        head.add(header(pg.name).apply { setPadding(dp(4), 0, 0, 0); maxLines = 1; fitWidth(34f) }, 0, 0, dp(48), 1f) // a long heading shrinks to fit rather than being cut
        col.add(head)
        (head.layoutParams as LinearLayout.LayoutParams).marginStart = -dp(12) // the arrow lines up with the page's text, its touch target reaches past it
        pg.fill(col)
        put(scroll, y)
    }

    private fun closePage() {
        if (pages.isEmpty()) return
        pages.removeAt(pages.size - 1)
        if (pages.isEmpty()) showTab(tab, tabY) else showPage(pages.last().y)
    }

    /** Redraws what's on screen (the open page, or the tab) where it is, after something on it changed. */
    private fun refresh() { if (pages.isEmpty()) showTab(tab) else showPage(scrollOf(content)) }


    /** Side gap for sheets: 12dp on a phone, wider on a tablet or in landscape so they stay a readable width. */
    private fun side() = maxOf(dp(12), (resources.displayMetrics.widthPixels - dp(620)) / 2)

    /** Rotating, resizing on a tablet, or a system dark mode or font size change rebuilds the menus; a game in progress
 *  just re-lays itself out, rather than Android restarting the activity and dropping the player on Home. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (gameLayer == null) buildShell()
    }

    private fun pageGap() = maxOf(dp(20), (resources.displayMetrics.widthPixels - dp(640)) / 2)

    /** Largest split-flap text size whose [cells] tiles still fit the page at the current font scale. */
    private fun fitFlapSp(cells: Int, maxSp: Float): Float {
        val d = resources.displayMetrics
        val available = (d.widthPixels - 2 * pageGap()).toFloat()
        val gaps = FlapView.GAP_DP * d.density * (cells - 1)
        val perCell = (available - gaps - 1f) / cells
        return (perCell / (FlapView.CELL_RATIO * d.scaledDensity)).coerceAtMost(maxSp).coerceAtLeast(8f)
    }

    private fun page(): Pair<ScrollView, LinearLayout> {
        val gap = pageGap()
        val col = column().apply { setPadding(gap, dp(20), gap, dp(24)) }
        return ScrollView(this).apply { isFillViewport = true; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(28)); addView(col) } to col
    }

    // ---------- Play ----------

    /** A bare icon with a 48dp touch target, for the quiet corners of the screen. */
    private fun plainIcon(glyph: Glyph, desc: String, color: Int = th.text, onClick: () -> Unit) = FrameLayout(this).apply {
        minimumWidth = dp(48); minimumHeight = dp(48)
        addView(IconView(this@MainActivity, glyph, color, 26), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        contentDescription = desc
        pressable(onClick)
    }

    /** Page title; the bottom bar is the way between pages. */
    private fun header(name: String) = tv(name, 34f, Fonts.display, caps = true).apply { minHeight = dp(44); gravity = Gravity.CENTER_VERTICAL }

    private fun playTab(): View {
        val (scroll, col) = page()

        // Top: the wordmark, and you (level and XP) on a plate that opens the You tab.
        val top = row()
        top.add(IconView(this, Glyph.CUBE, th.accent, 26), 0, WRAP_CONTENT)
        val name = column().apply { setPadding(dp(8), 0, dp(10), 0) }
        name.add(display(tr("Cubit"), 30f))
        if (prefs.funTitle) splash?.let { s ->
            name.add(tv(s, 14f, Fonts.bodyMedium, th.accent).apply {
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.15f)
                pressable { splash = Fun.line("splash"); text = splash }
            }, 5)
        }
        top.add(name, 0, 0, WRAP_CONTENT, 1f)
        val (lvl, into, need) = playerLevel(prefs.xp)
        val me = row().apply {
            background = rect(th.panel, stroke = th.hairline); setPadding(dp(5), dp(5), dp(14), dp(5)); minimumHeight = dp(48)
            contentDescription = tr("{0}, level {1}. Your stats, badges and settings", prefs.name, lvl); pressable { showTab(Tab.YOU) }
        }
        me.add(avatar(prefs.name, 34), 0, dp(34), dp(34))
        val meText = column().apply { setPadding(dp(8), 0, 0, 0) }
        meText.add(tv(tr("LV {0}", lvl), 14f, Fonts.label, th.text, caps = true, track = 0.06f))
        meText.add(xpBar(into.toFloat() / need), 4, dp(60), dp(3))
        me.add(meText, 0, WRAP_CONTENT)
        top.add(me, 0, WRAP_CONTENT)
        col.add(top, 4)

        // The cube is the screen: open the app, see the next level, tap Play.
        val saved = prefs.savedRun?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
        val level = prefs.level
        val demo = GameView(this).apply { applyStyle(this); markTarget = prefs.markTarget; contentDescription = tr("Preview of level {0}", level); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        val cubeH = (resources.displayMetrics.heightPixels * 0.33f).toInt().coerceIn(dp(190), dp(400))
        col.add(demo, 6, MATCH_PARENT, cubeH)
        if (saved != null) col.add(label(tr("Saved level")).apply { gravity = Gravity.CENTER }, 2)
        // The split-flap sign is Cubit's signature; the next level clatters into place like a departure board.
        val sign = flap(9, fitFlapSp(9, 30f)).apply {
            setInstant("         ")
            contentDescription = if (saved != null) tr("Saved level") else tr("Level {0}", level)
        }
        col.add(row().apply { gravity = Gravity.CENTER_HORIZONTAL; addView(sign) }, 2)
        if (saved != null && saved.optString("label").isNotEmpty())
            col.add(tv(trLabel(saved.optString("label")), 18f, Fonts.label, th.text, caps = true, track = 0.03f).apply {
                gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            }, 4)
        handler.postDelayed({ sign.text = if (saved != null) tr("SAVED RUN") else tr("LEVEL %03d").format(level % 1000) }, if (saved == null && season() == Season.APRIL) 2600 else 200)
        if (saved == null && season() == Season.APRIL) handler.postDelayed({ sign.text = "+%d MIN".format((40..940).random()) }, 200)
        val rules = tv("", 14f, Fonts.body, th.muted).apply { gravity = Gravity.CENTER }
        col.add(rules, 6)
        if (saved == null) col.add(climbStrip(level), 2)
        col.add(primary(if (saved != null) tr("Continue") else tr("Play")) {
            if (saved != null) resumeRun(saved) else if (prefs.tutorialDone) startCampaign() else startTutorial()
        }.apply { minimumHeight = dp(64) }, if (saved != null) 16 else 8)
        var puzzle: Puzzle? = null
        fun describe() {
            if (saved != null) { rules.text = if (saved.optBoolean("shop")) saved.optInt("endless").let { (if (it == 1) tr("{0} cube cleared", it) else tr("{0} cubes cleared", it)) } else tr("{0} arrows left", saved.optInt("left")); return }
            val pz = puzzle ?: run { rules.text = tr("Building the cube…"); return }
            val d = prefs.difficulty; val n = pz.cube.n
            val t = d.timeLimitSec(pz.paths.size)
            rules.text = listOfNotNull(if (prefs.bosses && Boss.isBoss(level)) tr("Boss cube") else null, "$n×$n", tr("{0} arrows", pz.paths.size), tr("par {0}", if (prefs.fullClear) pz.paths.size else mustClear(pz) + 1),
                if (d == Difficulty.CLEAN) null else if (d.lives == 0) tr("no lives") else if (d.lives == 1) tr("{0} life", d.lives) else tr("{0} lives", d.lives),
                if (t > 0) "%d:%02d".format(t / 60, t % 60) else null).joinToString("  ·  ")
        }
        describe()
        // Big cubes take a moment to build: do it off the main thread, then hand the cube to the preview.
        bg.execute {
            val pz = PuzzleCache.get(specForLevel(level).let { it.copy(lap = prefs.difficulty == Difficulty.NIGHTMARE, hydra = prefs.difficulty == Difficulty.HYDRA, special = it.special && !prefs.plainCubes) })
            handler.post { puzzle = pz; demo.load(pz); demo.inputEnabled = false; demo.autoSpin = true; demo.glass = prefs.difficulty == Difficulty.CLEAN; describe() }
        }
        if (saved != null) col.add(tv(tr("Discard saved level"), 13f, Fonts.label, th.muted, caps = true, track = 0.06f).apply {
            gravity = Gravity.CENTER; minHeight = dp(48)
            pressable { confirm(tr("Discard saved level?"), tr("Its progress is lost."), tr("Keep it"), tr("Discard")) { closeSheet(); prefs.savedRun = null; showTab(Tab.PLAY) } }
        }, 4)
        // How you play, in one place: the mode (Clean included) and Full clear.
        col.add(modePlate(), if (saved != null) 0 else Gap.ITEM)

        todaySection(col)
        homeNotices(col)
        return scroll
    }

    /** The mode you play on, as one plate that opens the only mode picker there is. */
    private fun modePlate(): View {
        val d = prefs.difficulty
        val r = row().apply {
            background = rect(th.panel, stroke = th.hairline); setPadding(dp(16), 0, dp(10), 0); minimumHeight = dp(52)
            contentDescription = tr("Mode: {0}", d.title) + (if (prefs.fullClear) tr(", full clear") else "") + tr(". {0}. Change it", d.blurb)
            pressable { modeSheet() }
        }
        r.add(label(tr("Mode")), 0, WRAP_CONTENT)
        r.add(tv(d.title + if (prefs.fullClear) tr(" · Full clear") else "", 17f, Fonts.label, th.text, caps = true, track = 0.03f).apply {
            setPadding(dp(12), 0, dp(8), 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }, 0, 0, WRAP_CONTENT, 1f)
        r.add(tv(tr("Change"), 13f, Fonts.label, th.accent, caps = true, track = 0.06f).apply { setPadding(0, 0, dp(2), 0) }, 0, WRAP_CONTENT)
        r.add(IconView(this, Glyph.CHEVRON, th.accent, 18), 0, WRAP_CONTENT)
        return r
    }

    /** Today on the home screen: the streak and this week's solved days, then the cubes everyone shares today. */
    private fun todaySection(col: LinearLayout) {
        val day = utcDay(); val week = utcWeek(); val streak = prefs.liveStreak(day)
        val head = row()
        head.add(label(tr("Today")), 0, 0, WRAP_CONTENT, 1f)
        if (streak > 0) {
            head.add(IconView(this, Glyph.FLAME, th.accent, 16), 0, WRAP_CONTENT)
            head.add(label(tr("{0}-day streak", streak), th.accent).apply { setPadding(dp(5), 0, 0, 0) }, 0, WRAP_CONTENT)
        }
        col.add(head, Gap.SECTION)
        col.add(weekStrip(day), Gap.ITEM)
        val dailyDone = prefs.dailyDone == day
        card(col, Glyph.FLAME, tr("Daily cube #{0}", day - FIRST_DAILY + 1), when {
            dailyDone -> tr("Done · next in {0}", untilNextDay())
            streak > 0 -> tr("Streak ends in {0}", untilNextDay())
            else -> tr("One cube for everyone")
        }, highlight = !dailyDone, action = if (dailyDone) tr("Again") else tr("Play")) { startDaily() }
        val weekDone = prefs.weeklyDone == week
        card(col, Glyph.RANKS, tr("Weekly challenge"), if (weekDone) tr("Done · resets Monday") else tr("16×16 · earns a streak freeze"),
            action = if (weekDone) tr("Again") else tr("Play")) { startWeekly() }
        col.add(goalsPanel(day), Gap.ITEM)
        Advent.season(day)?.let { (year, open) ->
            val done = prefs.adventDoors(year)
            card(col, Glyph.CALENDAR, tr("Advent calendar"), Advent.status(open, done), highlight = open !in done) { adventPage() }
        }
        Series.on(day)?.let { m ->
            val done = prefs.seriesDone(m.id)
            card(col, Glyph.BADGE, tr("{0} series", m.title), Series.status(m.open, done), highlight = m.open !in done) { seriesPage() }
        }
        WrappedYear.season(day)?.let { y ->
            card(col, Glyph.BADGE, tr("Your {0} in Cubit", y), if (prefs.wrappedSeen == y) tr("Your year in numbers") else tr("Your year is ready!"), highlight = prefs.wrappedSeen != y) { wrappedPage(y) }
        }
    }

    /** Three small goals a day, the same for everyone: one for playing, one for playing well, one somewhere else. */
    private fun goalsPanel(day: Int): View {
        val goals = Goals.forDay(day); val p = prefs.goalProgress(day); val done = Goals.done(goals, p)
        val c = column().apply { background = rect(th.panel, stroke = th.hairline); setPadding(dp(16), dp(16), dp(12), dp(8)) }
        val head = row()
        head.add(label(tr("Today's goals"), th.text), 0, 0, WRAP_CONTENT, 1f)
        head.add(label(if (done == goals.size) tr("All done · +{0} hint", Goals.HINTS) else tr("{0} of {1} · +{2} XP each", done, goals.size, Goals.XP), if (done == goals.size) th.accent else th.muted).apply { setPadding(0, 0, dp(4), 0) }, 0, WRAP_CONTENT)
        c.add(head)
        goals.forEachIndexed { i, g ->
            val ok = p[i] >= g.target; val place = g.place?.takeIf { !ok }
            val r = row().apply {
                minimumHeight = dp(48)
                contentDescription = g.text + (if (ok) tr(", done") else if (g.target > 1) tr(", {0} of {1}", p[i], g.target) else tr(", not done yet")) + if (place != null) tr(". Opens it") else ""
            }
            r.add(if (ok) IconView(this, Glyph.CHECK, th.onAccent, 20).apply { background = rect(th.accent, 4) } else View(this).apply { background = rect(th.bg, 4, stroke = th.hairline) }, 0, dp(20), dp(20))
            r.add(tv(g.text, 15f, Fonts.body, if (ok) th.muted else th.text).apply { setPadding(dp(12), 0, dp(8), 0) }, 0, 0, WRAP_CONTENT, 1f)
            if (ok) r.add(label(tr("Done"), th.accent).apply { setPadding(0, 0, dp(4), 0) }, 0, WRAP_CONTENT)
            else if (g.target > 1) r.add(label("${p[i]} / ${g.target}").apply { setPadding(0, 0, dp(4), 0) }, 0, WRAP_CONTENT)
            // A goal that lives somewhere else takes you there; the others the next cube does by itself.
            if (place != null) { r.add(IconView(this, Glyph.CHEVRON, th.muted, 18), 0, WRAP_CONTENT); r.pressable { openPlace(place) } }
            c.add(r, if (i == 0) 6 else 0)
        }
        return c
    }

    private fun openPlace(p: GoalPlace) {
        showTab(Tab.EXPLORE)
        when (p) { GoalPlace.ENDLESS -> endlessPage(); GoalPlace.PACKS -> packsPage(); GoalPlace.ARCHIVE -> { archiveBack = 0; archivePage() }; GoalPlace.CUSTOM -> customPage() }
    }

    /** How many levels until [m], as it reads on the Play screen and the win sheet. */
    private fun toGo(m: Milestone, level: Int) = (m.level - level + 1).let { if (it == 1) tr("Win this for {0}", m.name) else tr("{0} levels to {1}", it, m.name) }

    /** Where the campaign is heading: the levels left on this cube size before it grows. Opens the page of sizes. */
    private fun climbStrip(level: Int): View {
        val m = Climb.next(level); val left = m.level - level + 1
        val r = row().apply {
            gravity = Gravity.CENTER; minimumHeight = dp(48)
            contentDescription = (if (m.star > 0) tr("Next star: {0}", m.name) else tr("Next cube size: {0}", m.name)) + (if (left == 1) tr(", {0} level away. It earns {1}. Opens cube sizes", left, m.reward) else tr(", {0} levels away. It earns {1}. Opens cube sizes", left, m.reward))
            pressable { climbPage() }
        }
        r.add(LegView(this, Climb.done(level), Climb.legLength(level), th.accent, th.hairline, th.text, th.bg), 0, WRAP_CONTENT)
        r.add(tv(toGo(m, level), 13f, Fonts.label, th.accent, caps = true, track = 0.06f).apply {
            setPadding(dp(8), 0, dp(2), 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }, 0, WRAP_CONTENT)
        r.add(IconView(this, Glyph.CHEVRON, th.accent, 16), 0, WRAP_CONTENT)
        return r
    }

    /** The campaign as the cube growing: every size from the first to the full one, then the stars. */
    private fun climbPage() = openPage(tr("Cube sizes")) { c ->
        val level = prefs.level; val next = Climb.next(level); val left = next.level - level + 1
        val sizes = Climb.sizes; val small = sizes.first().size; val big = Climb.maxSize
        c.add(body(tr("The cube grows as you win, from {0}×{1} to {2}×{3}. A new size earns a hint, and the halfway and full sizes earn two and a streak freeze. At full size, every {4} levels earn a star.", small, small, big, big, Climb.STAR_LEG), th.muted), 6)
        val box = column().apply {
            background = rect(th.panel, stroke = th.accent); setPadding(dp(16), dp(14), dp(16), dp(16))
            contentDescription = (if (left == 1) tr("Next: {0}, {1} level away, {2}", next.name, left, next.reward) else tr("Next: {0}, {1} levels away, {2}", next.name, left, next.reward))
        }
        box.add(label(if (next.star > 0) tr("Next star") else tr("Next size"), th.accent))
        box.add(display(next.name, 30f), 4)
        box.add(tv((if (left == 1) tr("{0} level away · {1}", left, next.reward) else tr("{0} levels away · {1}", left, next.reward)), 14f, Fonts.body, th.muted), 4)
        box.add(LegView(this, Climb.done(level), Climb.legLength(level), th.accent, th.hairline, th.text, th.panel), 12, WRAP_CONTENT)
        c.add(box, Gap.BLOCK)
        c.add(primary(tr("Play level {0}", level)) { startCampaign() }, Gap.ITEM)
        if (level > 1) Medals.counts(prefs.medals, level).let { (bronze, silver, gold) ->
            boardLine(board(c, Gap.BLOCK), Glyph.BADGE, tr("Levels and medals"), tr("{0} gold · {1} silver · {2} bronze", gold, silver, bronze)) { levelsPage() }
        }
        c.add(label(tr("Sizes")), Gap.SECTION)
        sizes.forEachIndexed { i, st ->
            val reached = level >= st.first; val current = reached && (st.last == null || level <= st.last)
            val reward = if (i == 0) tr("where it starts") else Milestone(st.first - 1, st.size, 0, st.size == big || st.size == (small + big) / 2).reward
            val r = row().apply {
                minimumHeight = dp(52)
                contentDescription = tr("{0} by {1}, ", st.size, st.size) + (if (st.last != null) tr("levels {0} to {1}", st.first, st.last) else tr("from level {0}", st.first)) + if (current) tr(", you are here") else if (reached) tr(", reached") else ", $reward"
            }
            r.add(SizeMark(this, (st.size - small).toFloat() / (big - small).coerceAtLeast(1), reached, current, th.accent, th.hairline), 0, dp(40), dp(40))
            val t = column().apply { setPadding(dp(12), dp(4), dp(8), dp(4)) }
            t.add(tv("${st.size}×${st.size}", 17f, Fonts.label, if (reached) th.text else th.muted, caps = true, track = 0.03f))
            t.add(tv((if (st.last != null) tr("Levels {0}–{1}", st.first, st.last) else tr("From level {0}", st.first)) + if (reached) "" else " · $reward", 13.5f, Fonts.body, th.muted), 1)
            r.add(t, 0, 0, WRAP_CONTENT, 1f)
            if (current) r.add(label(tr("You are here"), th.accent), 0, WRAP_CONTENT)
            c.add(r, if (i == 0) 6 else 0)
        }
        c.add(label(tr("Stars")), Gap.SECTION)
        val stars = Climb.stars(level)
        c.add(body(when {
            level < Climb.full -> tr("Stars start at {0}×{1}: one for every {2} levels you win there.", big, big, Climb.STAR_LEG)
            stars == 0 -> (if (left == 1) tr("No stars yet. The first is {0} level away.", left) else tr("No stars yet. The first is {0} levels away.", left))
            else -> (if (stars == 1) tr("{0} star so far. Every fourth one earns two hints and a streak freeze.", stars) else tr("{0} stars so far. Every fourth one earns two hints and a streak freeze.", stars))
        }, th.muted), 6)
    }

    /** Every campaign level won so far, size by size, each with its medal. A tap plays it again for a better one. */
    private fun levelsPage() = openPage(tr("Levels")) { c ->
        val next = prefs.level; val marks = prefs.medals
        c.add(body(tr("Every level you win keeps a medal: bronze for a win, silver for one without a bump, gold for one without a bump or a hint in par taps. Tap a level to play it again for a better one."), th.muted), 6)
        if (next <= 1) { c.add(body(tr("Win your first level and it shows up here."), th.muted), Gap.BLOCK); return@openPage }
        val (bronze, silver, gold) = Medals.counts(marks, next)
        val totals = row().apply { contentDescription = tr("{0} gold · {1} silver · {2} bronze", gold, silver, bronze) }
        listOf(gold to tr("Gold"), silver to tr("Silver"), bronze to tr("Bronze")).forEachIndexed { i, (n, name) ->
            val t = column().apply { background = rect(th.panel, stroke = th.hairline); setPadding(dp(12), dp(10), dp(12), dp(12)) }
            t.add(tv(name, 13f, Fonts.label, LevelCell.COLORS[2 - i].let { if (th.isLight) mix(it, th.text, 0.45f) else it }, caps = true, track = 0.06f))
            t.add(display("$n", 26f), 2)
            totals.addView(t, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(8) })
        }
        c.add(totals, Gap.BLOCK)
        // The earliest level that isn't gold yet: the next thing to go for.
        (1 until next).firstOrNull { Medals.shown(marks, it, next) < Medals.GOLD }
            ?.let { lv -> c.add(secondary(tr("Level {0} · go for gold", lv), glyph = Glyph.ARROW) { startLevelAgain(lv) }, Gap.ITEM) }
            ?: c.add(body(tr("Every level is gold. Win the next one to add to them."), th.accent), Gap.ITEM)
        val cols = (resources.configuration.screenWidthDp - 40).let { if (it >= 560) 10 else if (it >= 296) 6 else 5 }
        for (st in Climb.sizes) {
            if (st.first >= next) break
            val last = minOf(st.last ?: Int.MAX_VALUE, next - 1)
            val golds = (st.first..last).count { Medals.get(marks, it) == Medals.GOLD }
            val head = row()
            head.add(label(tr("{0}×{1} · levels {2}–{3}", st.size, st.size, st.first, last)), 0, 0, WRAP_CONTENT, 1f)
            head.add(label(tr("{0} of {1} gold", golds, last - st.first + 1), if (golds == last - st.first + 1) th.accent else th.muted), 0, WRAP_CONTENT)
            c.add(head, Gap.SECTION)
            var line: LinearLayout? = null
            for (lv in st.first..last) {
                if ((lv - st.first) % cols == 0) line = row().also { c.add(it, if (lv == st.first) 8 else 0) }
                val m = Medals.shown(marks, lv, next)
                line!!.addView(LevelCell(this, lv, m, th.text, th.panel, th.hairline).apply {
                    contentDescription = tr("Level {0}, ", lv) + (when (m) { Medals.GOLD -> tr("gold medal"); Medals.SILVER -> tr("silver medal"); else -> tr("bronze medal") }) + tr(". Plays it again")
                    pressable { startLevelAgain(lv) }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }
            // Keep the cells of a short last row the same width as the others.
            line?.let { l -> repeat((cols - l.childCount % cols) % cols) { l.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) } }
        }
    }

    /** Monday to Sunday: filled when that day's cube was solved on the day, ringed for today. A streak you can see. */
    private fun weekStrip(today: Int): View {
        val solved = prefs.dailyDays; val first = weekStart(utcWeek(today))
        val r = row().apply { contentDescription = tr("This week: {0} of 7 daily cubes solved", (first until first + 7).count { it in solved }) }
        tr("MTWTFSS").forEachIndexed { i, ch ->
            val d = first + i; val on = d in solved
            val cell = tv("$ch", 13f, Fonts.label, if (on) th.onAccent else if (d == today) th.text else th.muted).apply {
                gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                background = when { on -> rect(th.accent, 4); d == today -> rect(th.panel, 4, stroke = th.accent); d < today -> rect(th.tile, 4); else -> rect(th.bg, 4, stroke = th.hairline) }
            }
            r.addView(cell, LinearLayout.LayoutParams(0, dp(30), 1f).apply { if (i > 0) marginStart = dp(6) })
        }
        return r
    }

    /** How long until the next daily cube (midnight UTC), as "5h 12m" or "12m". */
    private fun untilNextDay(): String {
        val mins = ((86_400_000L - System.currentTimeMillis() % 86_400_000L) / 60_000L).toInt().coerceAtLeast(1)
        return if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins}m"
    }

    /**
     * Every way to play beyond the next level and today's cubes. Each card opens its own page; nothing here starts a
     * level by itself except the World Cube, which says so on its button.
     */
    private fun exploreTab(): View {
        val (scroll, col) = page()
        col.add(header(tr("Explore")))
        val day = utcDay()
        col.add(label(tr("Together")), Gap.BLOCK)
        val together = board(col)
        boardLine(together, Glyph.CUBE, tr("World Cube"), tr("One giant cube, cleared by everyone"), action = tr("Join")) { openWorld() }
        boardLine(together, Glyph.PERSON, tr("Community cubes"), tr("Made by players. Make your own too")) { communityPage(0) }

        col.add(label(tr("On your own")), Gap.SECTION)
        val solo = board(col)
        val best = maxOf(prefs.endlessBest, if (prefs.dailyEndlessDay == day) prefs.dailyEndlessBest else 0)
        boardLine(solo, Glyph.BOLT, tr("Endless"), if (best > 0) tr("Cube after cube · best {0}", best) else tr("Cube after cube, each a little bigger")) { endlessPage() }
        val fastest = prefs.speedBestFor(null)
        boardLine(solo, Glyph.FREEZE, tr("Speedrun"), if (fastest > 0) tr("Three cubes, one clock · best {0}", Speedrun.time(fastest)) else tr("Three cubes, one clock")) { speedrunPage() }
        val packs = prefs.allPacks(); val packsDone = packs.count { prefs.packSolved(it) >= it.levels.size }
        boardLine(solo, Glyph.BADGE, tr("Puzzle packs"), tr("{0} packs of picked cubes", packs.size) + if (packsDone > 0) tr(" · {0} done", packsDone) else "") { packsPage() }
        val missed = (maxOf(FIRST_DAILY, day - 30) until day).count { it !in prefs.dailyDays && it !in prefs.archiveDays }
        boardLine(solo, Glyph.CALENDAR, tr("Past dailies"), if (missed > 0) tr("{0} still open from the last 30 days", missed) else tr("All caught up")) { archiveBack = 0; archivePage() }
        val shapes = Form.ALL.count { prefs.formDone(it.key) > 0 }
        boardLine(solo, Glyph.ROAM, tr("Shapes"), tr("Boxes, and cubes with a picture") + if (shapes > 0) tr(" · {0} of {1} tried", shapes, Form.ALL.size) else "") { shapesPage() }
        boardLine(solo, Glyph.DICE, tr("Custom cube"), tr("Any size, from a name, or a level again")) { customPage() }

        col.add(label(tr("Help")), Gap.SECTION)
        boardLine(board(col), Glyph.HINT, tr("How to play"), tr("The tutorial and every gesture")) { helpPage() }
        return scroll
    }


    /** Every shape that isn't a plain cube, each with its next puzzle a tap away. */
    private fun shapesPage() = openPage(tr("Shapes")) { c ->
        c.add(body(tr("The same rules on something that isn't a cube. Just for fun: these aren't ranked."), th.muted), 6)
        for ((name, list) in listOf(tr("Boxes") to Form.BOXES, tr("Pictures") to Form.PICTURES)) {
            c.add(label(name), Gap.SECTION)
            val b = board(c)
            list.forEach { f ->
                val n = prefs.formDone(f.key)
                boardLine(b, Glyph.CUBE, f.title, f.about + if (n > 0) tr(" · {0} done", n) else "", action = tr("Play")) { startForm(f) }
            }
        }
    }

    private fun startForm(f: Form) = startFree(f.spec(prefs.formDone(f.key)), f.label)

    // ---------- character ----------

    /** The line under the name: one for the whole visit, and another at a tap. */
    private var splash: String? = null
    private fun season() = if (prefs.funSeasons) Season.now() else Season.NONE

    /** The title screen's line, a little askew and breathing. */
    private fun splashLine(): View? {
        val t = tv(splash ?: return null, 17f, Fonts.bodyMedium, th.accent).apply { gravity = Gravity.CENTER; maxWidth = dp(300); setLineSpacing(0f, 1.2f); rotation = -5f }
        t.scaleX = 0f; t.scaleY = 0f
        t.animate().scaleX(1f).scaleY(1f).setStartDelay(700).setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(2f)).withEndAction {
            t.startAnimation(android.view.animation.ScaleAnimation(1f, 1.06f, 1f, 1.06f, android.view.animation.Animation.RELATIVE_TO_SELF, 0.5f, android.view.animation.Animation.RELATIVE_TO_SELF, 0.5f)
                .apply { duration = 420; repeatCount = -1; repeatMode = android.view.animation.Animation.REVERSE })
        }.start()
        return t
    }

    private fun funPage() = openPage(tr("Fun")) { c ->
        prefs.funSeen = true
        c.add(body(tr("Cubit's jokes, its story and its bosses. Switch off whatever you don't like: the cubes, the rules and the rankings are the same either way."), th.muted), 6)
        c.add(label(tr("Campaign")), Gap.SECTION)
        c.add(switchRow(tr("Story"), tr("Now and then a page of it before a level."), prefs.story) { prefs.story = it }, 4)
        if (Fun.story.any { it.level <= prefs.level }) c.add(secondary(tr("Read the story so far")) { storyPage() }, Gap.TIGHT)
        c.add(switchRow(tr("Boss cubes"), tr("Every 25th level someone meddles with the cube. Winning earns two hints."), prefs.bosses) { prefs.bosses = it })
        c.add(label(tr("Jokes")), Gap.SECTION)
        c.add(switchRow(tr("Line under the name"), tr("A different one each time you open Cubit. Tap it for another."), prefs.funTitle) { prefs.funTitle = it }, 4)
        c.add(switchRow(tr("Loading screens"), tr("Something to watch while a big cube is built."), prefs.funLoading) { prefs.funLoading = it })
        c.add(switchRow(tr("Announcements"), tr("A word from the stationmaster after a level."), prefs.funNews) { prefs.funNews = it })
        c.add(switchRow(tr("Arrows with feelings"), tr("Tap a blocked arrow twice and it takes it personally."), prefs.funMoods) { prefs.funMoods = it })
        c.add(switchRow(tr("Silly badges"), tr("For things nobody should be proud of."), prefs.funBadges) { prefs.funBadges = it })
        c.add(switchRow(tr("Surprises on special days"), tr("On a few days a year. No spoilers."), prefs.funSeasons) { prefs.funSeasons = it })
        c.add(label(tr("How arrows leave")), Gap.SECTION)
        val styles = plates(); val golds = prefs.golds
        ExitStyle.entries.forEach { s ->
            val open = golds >= s.golds
            styles.addView(plate(s.title, s == prefs.exitStyle, if (open) s.title else tr("{0}, locked", s.title)) {
                if (open) { prefs.exitStyle = s; refresh() } else toast(tr("{0} opens with {1} gold medals. You have {2}.", s.title, s.golds, golds))
            }.apply { if (!open) alpha = 0.4f })
        }
        c.add(styles, 10)
        c.add(secondary(if (prefs.allFun) tr("Plain Cubit: switch it all off") else tr("Switch it all on")) { prefs.allFun = !prefs.allFun; refresh() }, Gap.SECTION)
    }

    private fun storyPage() = openPage(tr("Story")) { c ->
        val told = Fun.story.filter { it.level <= prefs.level }
        if (told.isEmpty()) c.add(body(tr("It starts with level 1."), th.muted), 6)
        told.forEachIndexed { i, p ->
            c.add(label(tr("Level {0}", p.level), th.accent), if (i == 0) 10 else Gap.SECTION)
            c.add(display(p.title, 26f), 4)
            c.add(body(p.text), 8)
        }
        if (told.isNotEmpty() && told.size < Fun.story.size) c.add(body(tr("To be continued."), th.muted), Gap.SECTION)
    }

    /** The boss on the cube being played, if any. */
    private var boss: Boss? = null

    private fun bossOf(level: Int?, mode: Difficulty) =
        if (level == null || !prefs.bosses) null else Boss.of(level, still = !motionEnabled(), marked = prefs.markTarget, glass = mode == Difficulty.CLEAN)

    /** What has to be said before the next campaign level: a page of the story, a boss, both, or nothing. Then [go]. */
    private fun beforeLevel(go: () -> Unit) {
        val level = prefs.level
        val page = if (prefs.story) Chapter.next(Fun.story, level, prefs.storySeen, prefs.bosses) else null
        val b = if (prefs.bossSeen != level) bossOf(level, prefs.difficulty) else null
        if (demoOn || page == null && b == null) { go(); return }
        val late = page != null && prefs.storySeen == 0 && page.level > 1
        // Told only once they go on: closed some other way, it comes up again before the level.
        fun told() { if (page != null) prefs.storySeen = page.level }
        val c = openSheet().apply { tag = "ahead" }
        c.add(label(if (b != null) tr("Boss cube · level {0}", level) else tr("Story"), th.accent))
        c.add(display(page?.title ?: tr("Someone is meddling"), 32f), 6)
        page?.let { c.add(body(it.text), 12) }
        b?.let { c.add(body(it.rule, th.muted), 12) }
        c.add(primary(if (b != null) tr("Bring it on") else tr("Play level {0}", level)) { told(); if (b != null) prefs.bossSeen = level; closeSheet(); go() }, 22)
        // The story arrived with an update and this player is well into the campaign: the beginning is a tap away.
        if (late && gameLayer == null) c.add(secondary(tr("Read from the start")) { told(); closeSheet(); storyPage() }, 10)
    }

    private fun xpBar(frac: Float): View {
        val bar = FrameLayout(this).apply { background = rect(th.hairline, 2) }
        val fill = View(this).apply { background = rect(th.accent, 2) }
        bar.addView(fill, FrameLayout.LayoutParams(0, MATCH_PARENT))
        bar.post { fill.layoutParams = FrameLayout.LayoutParams((bar.width * frac.coerceIn(0.03f, 1f)).toInt(), MATCH_PARENT) }
        return bar
    }

    /** A slim card on the home screen; [onClose] dismisses it for good. */
    private fun notice(col: LinearLayout, head: String, text: String, action: String?, onAction: () -> Unit, onClose: () -> Unit) {
        val r = row().apply { background = rect(th.panel, stroke = th.hairline); setPadding(dp(16), dp(14), dp(8), dp(14)) }
        val t = column()
        t.add(label(head, th.accent)); t.add(tv(text, 15f, Fonts.body).apply { setLineSpacing(0f, 1.25f) }, 6)
        r.add(t, 0, 0, WRAP_CONTENT, 1f)
        if (action != null) r.add(tv(action, 16f, Fonts.label, th.accent, caps = true, track = 0.05f).apply {
            setPadding(dp(10), dp(12), dp(6), dp(12)); contentDescription = action; pressable(onAction)
        }, 0, WRAP_CONTENT)
        val x = plainIcon(Glyph.CLOSE, tr("Dismiss"), th.muted) { onClose(); r.visibility = View.GONE }
        r.add(x, 0, dp(48), dp(48))
        col.add(r, Gap.ITEM)
    }

    /** At most one quiet card on the home screen: a new version, or how yesterday's daily cube went. */
    private fun homeNotices(col: LinearLayout) {
        val today = utcDay()
        val latest = prefs.latestVersion
        // Every build asks the store it came from, and only that one: GitHub, F-Droid or Google Play (StoreUpdates).
        if (latest != null && StoreUpdates.newer(latest, appVersion) && latest != prefs.dismissedVersion) {
            notice(col, tr("New version"), StoreUpdates.notice(latest), StoreUpdates.GET, { StoreUpdates.open(this) }) { prefs.dismissedVersion = latest }
            return
        }
        if (prefs.autoUpdate && prefs.updateCheckedDay != today) StoreUpdates.latest(this) { v ->
            if (v != null) { prefs.latestVersion = v; prefs.updateCheckedDay = today }
            if (v != null && StoreUpdates.newer(v, appVersion) && tab == Tab.PLAY && pages.isEmpty() && gameLayer == null) showTab(Tab.PLAY)
        }
        // GitHub build only, once, after a few wins: Google Play needs testers before Cubit can be listed there.
        // Never in the F-Droid build (no nudging towards a proprietary store) or the Play build itself.
        if (BuildConfig.TESTER_ASK && !prefs.testerAsked && prefs.solved >= 5) {
            notice(col, tr("Testers wanted"), tr("Cubit needs testers to get onto Google Play: 15 people who keep it installed for 14 days. Got a minute? The link to join comes by email from {0}.", TESTER_MAIL), tr("Help out"), {
                prefs.testerAsked = true; prefs.testerMailNoted = true
                runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://taynotfound.github.io/cubit/#testers"))) }
            }) { prefs.testerAsked = true; prefs.testerMailNoted = true }
            return
        }
        // Once, for everyone who saw that ask before it said where the invitation comes from: many signed up and never
        // joined, because the email with the link sat in their spam folder.
        if (BuildConfig.TESTER_ASK && prefs.testerAsked && !prefs.testerMailNoted) {
            notice(col, tr("Signed up to test?"), tr("The link to join the Google Play test comes by email from {0}. Not in your inbox? Look in spam. You only count as a tester once you've joined through that link.", TESTER_MAIL), tr("How"), {
                prefs.testerMailNoted = true
                runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://taynotfound.github.io/cubit/#joined"))) }
            }) { prefs.testerMailNoted = true }
            return
        }
        // Yesterday's daily: once, the morning after you played it.
        if (prefs.postOnline && prefs.dailyDone == today - 1 && prefs.summarySeen != today) {
            val holder = column(); col.add(holder)
            Net.daily(today - 1) { board ->
                if (board == null || holder.parent == null) return@daily
                val me = board.indexOfFirst { it.name == prefs.name }
                val text = if (me >= 0) tr("You finished #{0} of {1} on yesterday's cube.", me + 1, board.size) else tr("{0} players solved yesterday's cube.", board.size)
                notice(holder, tr("Yesterday"), tr("{0} Today's is waiting.", text), tr("Play"), { prefs.summarySeen = today; startDaily() }) { prefs.summarySeen = today }
            }
            return
        }
        // Someone added you as a friend: once per request, with Add back right here.
        if (prefs.postOnline) {
            val holder = column(); col.add(holder)
            fun show() {
                val reqs = friendInbox.orEmpty().filter { it.code !in prefs.friends }
                val q = reqs.firstOrNull { it.code !in prefs.requestsSeen } ?: return
                if (holder.parent == null || holder.childCount > 0) return
                val more = reqs.size - 1
                notice(holder, tr("Friends"), tr("{0} added you as a friend.", q.name) + if (more > 0) tr(" {0} more in Ranks → Friends.", more) else "", tr("Add back"),
                    { prefs.requestsSeen = prefs.requestsSeen + q.code; holder.removeAllViews(); addFriend(q.code) }) { prefs.requestsSeen = prefs.requestsSeen + q.code }
            }
            if (friendInbox != null) show() else syncFriends { show() }
        }
    }

    // ---------- sheets ----------

    /** A bottom sheet over everything; tap outside or press back to close. Returns its content column. */
    private fun openSheet(): LinearLayout {
        closeSheet()
        val scrim = FrameLayout(this).apply { tag = "sheet"; setBackgroundColor(withAlpha(Color.BLACK, 150)); isClickable = true; setOnClickListener { closeSheet() } }
        val c = column().apply { setPadding(dp(24), dp(24), dp(24), dp(24)); isClickable = true }
        // The panel is the scroll view, so a sheet taller than the screen keeps its rounded corners while it scrolls.
        val sv = ScrollView(this).apply { background = rect(th.panel, 10); clipToOutline = true; addView(c) }
        scrim.addView(sv, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(side(), dp(40), side(), dp(12)) })
        root.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (motionEnabled()) { sv.translationY = dp(60).toFloat(); sv.alpha = 0f; sv.animate().translationY(0f).alpha(1f).setDuration(260).setInterpolator(DecelerateInterpolator(2.5f)).start() }
        return c
    }

    /** A yes/no question as a sheet; the safe choice is the big button. */
    private fun confirm(title: String, msg: String, safe: String, risky: String, onRisky: () -> Unit) {
        val c = openSheet()
        c.add(display(title, 30f))
        c.add(body(msg, th.muted), 8)
        c.add(primary(safe) { closeSheet() }, 24)
        c.add(secondary(risky, Color.rgb(255, 107, 94)) { onRisky() }, Gap.ITEM)
    }

    private fun closeSheet() { root.findViewWithTag<View>("sheet")?.let { root.removeView(it) } }

    /** The one place the mode is picked: lives and time (Clean included), then the goal. It applies everywhere. */
    private fun modeSheet() {
        val c = openSheet()
        c.add(display(tr("Mode"), 32f))
        c.add(body(tr("How many lives and how much time you get. It applies to every cube you start."), th.muted), 8)
        val cur = prefs.difficulty
        // Nightmare is earned: it opens with a win on Expert, and stays for anyone who already plays it.
        val nightmare = cur == Difficulty.NIGHTMARE || prefs.stats(Difficulty.NIGHTMARE)[0] > 0 || prefs.stats(Difficulty.EXPERT)[0] > 0
        listOf(Difficulty.ZEN, Difficulty.EASY, Difficulty.NORMAL, Difficulty.HARD, Difficulty.EXPERT, Difficulty.TWIST, Difficulty.HYDRA, Difficulty.NIGHTMARE, Difficulty.CLEAN)
            .filter { it != Difficulty.NIGHTMARE || nightmare }.forEach { d ->
            val on = d == cur
            val r = column().apply {
                background = rect(if (on) withAlpha(th.accent, 40) else th.tile, stroke = if (on) th.accent else th.hairline)
                setPadding(dp(16), dp(12), dp(16), dp(12)); contentDescription = "${d.title}: ${d.blurb}" + if (on) tr(", selected") else ""
                pressable { prefs.difficulty = d; closeSheet(); refresh() }
            }
            val head = row()
            head.add(title(d.title), 0, 0, WRAP_CONTENT, 1f)
            head.add(label(tr("×%.1f XP").format(d.xpMult), if (on) th.accent else th.muted), 0, WRAP_CONTENT)
            r.add(head); r.add(detail(d.blurb), Gap.TIGHT)
            c.add(r, if (d == Difficulty.ZEN) 16 else 8)
        }
        if (!nightmare) c.add(tv(tr("Win a level on Expert and Nightmare opens: every arrow runs a full lap of the cube before it leaves."), 13.5f, Fonts.body, th.muted).apply { setLineSpacing(0f, 1.25f) }, 10)
        c.add(label(tr("Goal")), 24)
        c.add(switchRow(tr("Full clear"), tr("Clear every arrow, not just the way out. The pink one has to leave last."), prefs.fullClear) {
            prefs.fullClear = it; handler.postDelayed({ if (tab == Tab.PLAY && pages.isEmpty() && gameLayer == null) showTab(Tab.PLAY) }, 200)
        }, 2)
    }


    /** A row card: an icon on its own plate, title and status. With an [action] label it does that right away (Play
     *  starts the cube); without one it shows a chevron and opens a page. [highlight] marks what's waiting for you. */
    private fun card(c: LinearLayout, glyph: Glyph, name: String, status: String, highlight: Boolean = false, action: String? = null, top: Int = Gap.ITEM, onClick: () -> Unit) {
        val r = row().apply {
            background = rect(th.panel, stroke = if (highlight) th.accent else th.hairline)
            setPadding(dp(16), dp(16), dp(if (action != null) 12 else 14), dp(16)); minimumHeight = dp(80); contentDescription = "$name. $status"
        }
        r.add(iconPlate(glyph, highlight), 0, dp(40), dp(40))
        val t = column().apply { setPadding(dp(14), 0, dp(12), 0) }
        // One line on any ordinary phone; a small screen at a large font size wraps rather than cuts "Daily cube #53" short.
        t.add(title(name).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
        t.add(detail(status, 3), Gap.TIGHT)
        r.add(t, 0, 0, WRAP_CONTENT, 1f)
        if (action != null) r.add(tv(action, 15f, Fonts.label, if (highlight) th.onAccent else th.text, caps = true, track = 0.05f).apply {
            gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); minHeight = dp(48)
            background = if (highlight) rect(th.accent) else rect(th.bg, stroke = th.hairline)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, 0, WRAP_CONTENT)
        else r.add(IconView(this, Glyph.CHEVRON, th.muted, 18), 0, WRAP_CONTENT)
        r.pressable(onClick)
        c.add(r, top)
    }

    /**
     * A directory board: rows that are all the same kind of thing (places to go, groups of settings) share one plate,
     * with a hairline between them, instead of each sitting in a box of its own. Add rows with [boardLine].
     */
    private fun board(c: LinearLayout, top: Int = Gap.ITEM): LinearLayout {
        val b = column().apply { background = rect(th.panel, stroke = th.hairline); setPadding(dp(1), dp(1), dp(1), dp(1)) }
        c.add(b, top)
        return b
    }

    /** One line of a [board]: icon, name and a line of detail. A chevron and a page, or an [action] it does right away.
     *  Without a [glyph] and [status] it is a plain link, one line tall. */
    private fun boardLine(b: LinearLayout, glyph: Glyph?, name: String, status: String = "", action: String? = null, onClick: () -> Unit) {
        if (b.childCount > 0) b.addView(View(this).apply { setBackgroundColor(th.hairline) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { marginStart = dp(if (glyph != null) 56 else 16); marginEnd = dp(16) })
        val r = row().apply {
            setPadding(dp(16), dp(14), dp(if (action != null) 12 else 14), dp(14)); minimumHeight = dp(if (status.isEmpty()) 56 else 72)
            contentDescription = if (status.isEmpty()) name else "$name. $status"
        }
        if (glyph != null) r.add(IconView(this, glyph, th.accent, 24), 0, dp(24), dp(24))
        val t = column().apply { setPadding(dp(if (glyph != null) 16 else 0), 0, dp(12), 0) }
        t.add(title(name).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
        if (status.isNotEmpty()) t.add(detail(status, 3), Gap.TIGHT)
        r.add(t, 0, 0, WRAP_CONTENT, 1f)
        if (action != null) r.add(tv(action, 15f, Fonts.label, th.text, caps = true, track = 0.05f).apply {
            gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); minHeight = dp(48); background = rect(th.bg, stroke = th.hairline)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, 0, WRAP_CONTENT)
        else r.add(IconView(this, Glyph.CHEVRON, th.muted, 18), 0, WRAP_CONTENT)
        r.pressable(onClick)
        b.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    /** A glyph on a small enamel plate: accent when [lit]. */
    private fun iconPlate(glyph: Glyph, lit: Boolean = false, size: Int = 22) = FrameLayout(this).apply {
        background = rect(if (lit) th.accent else th.bg)
        addView(IconView(this@MainActivity, glyph, if (lit) th.onAccent else th.accent, size), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** An enamel plate for picking one of a few things; [on] fills it with the accent. */
    private fun plate(text: String, on: Boolean, desc: String = text, onClick: () -> Unit) = tv(text, 15f, Fonts.label, if (on) th.onAccent else th.text, caps = true, track = 0.04f).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(16), 0, dp(16), 0)
        background = if (on) rect(th.accent) else rect(th.panel, stroke = th.hairline)
        contentDescription = desc + if (on) tr(", selected") else ""
        pressable(onClick)
    }

    private fun plates(): FlowLayout = FlowLayout(this, dp(8), dp(8))

    /** How to play: the tutorial again, and every gesture the cube knows. Most are found by accident otherwise, the hold above all. */
    private fun helpPage() = openPage(tr("How to play")) { c ->
        c.add(body(tr("Tap an arrow and it slides off the cube, if nothing is in its way. Clear a way out for the pink one, then tap it to win."), th.muted), 6)
        c.add(primary(tr("Play the tutorial")) { startTutorial() }, Gap.BLOCK)
        // The special arrows first turn up together on an 11×11. Here each one has a small cube to itself.
        c.add(label(tr("Lessons · the special arrows")), Gap.SECTION)
        val lessons = board(c)
        Lesson.entries.forEach { l -> boardLine(lessons, Glyph.HINT, l.title, l.about + if (l.name in prefs.lessonsDone) tr(" · done") else "", action = tr("Play")) { startLesson(l) } }
        c.add(label(tr("Controls")), Gap.SECTION)
        listOf(
            tr("Tap an arrow") to tr("It slides off the cube if its way out is clear. If not, it bumps, and what stopped it glows red."),
            tr("Hold an arrow") to tr("Shows its way out without tapping it: green when it's clear, red when something is in the way. It shows through the cube, and it stays while you turn the cube, until your next tap."),
            tr("Hold a bomb") to tr("When it can leave, every arrow it would take along lights up orange, chain reactions too."),
            tr("Hold a wormhole") to tr("Shows the ring it leads to, straight through the cube. An arrow comes out of that ring still heading the way it went in."),
            tr("Drag") to tr("Turns the cube. Let go mid-swipe and it coasts."),
            tr("Pinch") to tr("Zooms in and out. Two fingers together move the cube around."),
            tr("Double-tap beside the cube") to tr("Flips it round, so you see the three sides that were hidden."),
            tr("Two-finger tap") to tr("In Zen and Clean: takes back your last move."),
            tr("The lamp button") to tr("A hint: it lights an arrow that can leave and turns the cube to it. Hints are earned with every new cube size, by levelling up, with perfect runs, on daily cubes and by finishing the day's three goals."),
            tr("The target button") to tr("Resets the camera. With six arrows or fewer left, it turns the cube to them instead."),
        ).forEachIndexed { i, (what, how) ->
            c.add(title(what), if (i == 0) 10 else 18)
            c.add(body(how, th.muted), 4)
        }
        c.add(body(tr("You → Look has a Grid: a dot on every empty cell, to follow an arrow's way to the edge. You → Accessibility has Careful taps: the first tap shows an arrow's way out, the second sends it."), th.muted), 22)
    }

    private fun packsPage() = openPage(tr("Puzzle packs")) { c ->
        c.add(body(tr("Ten picked cubes each, easiest first, with the pink arrow buried deep."), th.muted), 6)
        prefs.allPacks().forEach { pk ->
            val done = prefs.packSolved(pk).coerceAtMost(pk.levels.size)
            val all = done >= pk.levels.size
            val r = row().apply {
                background = rect(th.panel, stroke = th.hairline); setPadding(dp(16), dp(16), dp(12), dp(16)); minimumHeight = dp(80)
                contentDescription = tr("{0}, {1} of {2} done. Play ", pk.title, done, pk.levels.size) + if (all) tr("it again") else tr("cube {0}", done + 1)
            }
            val t = column(); t.add(title(pk.title)); t.add(detail(pk.blurb, 3), Gap.TIGHT)
            t.add(label(if (all) tr("All {0} done", pk.levels.size) else tr("{0} of {1} done", done, pk.levels.size), if (all) th.accent else th.muted), 10)
            r.add(t, 0, 0, WRAP_CONTENT, 1f)
            r.add(tv(if (all) tr("Again") else tr("Play"), 15f, Fonts.label, th.text, caps = true, track = 0.05f).apply {
                gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); minHeight = dp(48); background = rect(th.bg, stroke = th.hairline)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(12) }
            r.pressable { startPack(pk, if (all) 0 else done) }
            c.add(r, if (pk === prefs.allPacks().first()) Gap.BLOCK else Gap.ITEM)
            // Your own packs (saved cubes, or one a friend shared) can be passed on or removed.
            if (pk !in PACKS) {
                val own = row()
                own.add(secondary(tr("Share"), glyph = Glyph.SHARE) { sharePack(pk) }, 0, 0, WRAP_CONTENT, 1f)
                own.add(secondary(tr("Remove"), Color.rgb(255, 107, 94)) {
                    confirm(tr("Remove {0}?", pk.title), tr("Its cubes and progress go. You can open its link again to get it back."), tr("Keep it"), tr("Remove")) {
                        if (pk.name == MY_PACK) prefs.myPack = emptyList() else prefs.sharedPacks = prefs.sharedPacks.filter { Links.parsePack(it)?.name != pk.name }
                        prefs.setPackSolved(pk, 0); closeSheet(); refresh()
                    }
                }, 0, 0, WRAP_CONTENT, 1f).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
                c.add(own, 8)
            }
        }
        if (prefs.myPack.isEmpty()) c.add(body(tr("Save any cube you've won into My pack from the win sheet, then share the pack as a link."), th.muted), Gap.BLOCK)
    }

    /** Any cube you like: a size you pick, the cube a name makes, or a campaign level again. All free roam. */
    private fun customPage() = openPage(tr("Custom cube")) { c ->
        c.add(body(tr("Any cube you like. It doesn't move your level and earns 60% XP."), th.muted), 6)
        c.add(label(tr("Pick a size")), Gap.SECTION)
        val sizeFlap = flap(5, 22f).apply { setInstant("%02d×%02d".format(prefs.freeSize, prefs.freeSize)) }
        val lenFlap = flap(2, 22f).apply { setInstant("%02d".format(prefs.freeLen)) }
        val r1 = row(); r1.add(tv(tr("Cube size"), 16.5f, Fonts.bodyMedium), 0, 0, WRAP_CONTENT, 1f); r1.add(sizeFlap, 0, WRAP_CONTENT); c.add(r1, Gap.ITEM)
        c.add(slider(2, 18, prefs.freeSize) { prefs.freeSize = it; sizeFlap.text = "%02d×%02d".format(it, it) }.apply { contentDescription = tr("Cube size") }, 4)
        val r2 = row(); r2.add(tv(tr("Longest arrow"), 16.5f, Fonts.bodyMedium), 0, 0, WRAP_CONTENT, 1f); r2.add(lenFlap, 0, WRAP_CONTENT); c.add(r2, 10)
        c.add(slider(2, 20, prefs.freeLen) { prefs.freeLen = it; lenFlap.text = "%02d".format(it) }.apply { contentDescription = tr("Longest arrow") }, 4)
        c.add(primary(tr("Play a random cube"), Glyph.DICE) { startFree(LevelSpec(prefs.freeSize, prefs.freeLen, Random.nextLong())) }, 12)

        c.add(label(tr("From a name")), Gap.SECTION)
        c.add(body(tr("Any name makes a cube: the same one for everyone who types it. Try yours, then dare a friend to beat you on it."), th.muted), 8)
        val nameBox = field("", tr("A name, like {0}", prefs.name))
        fun typed() = nameBox.text.toString().trim().take(32).ifEmpty { null }
        c.add(nameBox, 10)
        val nr = row()
        nr.add(secondary(tr("Play"), glyph = Glyph.ARROW) { typed()?.let { startFree(nameSpec(it), "Cube of $it") } ?: toast(tr("Type a name first")) }, 0, 0, WRAP_CONTENT, 1f)
        nr.add(secondary(tr("Share"), glyph = Glyph.SHARE) {
            typed()?.let { shareText(tr("Can you clear the Cubit cube made from \"{0}\"? {1}?n={2}", it, Links.WEB, java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20")), tr("Share this name cube")) } ?: toast(tr("Type a name first"))
        }, 0, 0, WRAP_CONTENT, 1f).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
        c.add(nr, 8)

        c.add(label(tr("A level again")), Gap.SECTION)
        c.add(body(tr("Any level you've reached, as free roam."), th.muted), 8)
        val lr = row()
        val num = field("", tr("Level 1 to {0}", prefs.level), number = true)
        lr.add(num, 0, 0, WRAP_CONTENT, 1f)
        lr.add(secondary(tr("Play"), glyph = Glyph.ARROW) {
            val l = num.text.toString().toIntOrNull()
            if (l == null || l !in 1..prefs.level) toast(tr("Pick a level from 1 to {0}", prefs.level)) else startFree(specForLevel(l), "Level $l")
        }, 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
        c.add(lr, 10)
    }

    /** Endless: today's shared run and a run of your own, each with its board right under it. */
    private fun endlessPage() = openPage(tr("Endless")) { c ->
        c.add(body(tr("Cube after cube, each a little bigger. Your lives carry over, and between cubes you pick a life, 15 seconds or a hint."), th.muted), 6)
        val day = utcDay()
        val todayBest = if (prefs.dailyEndlessDay == day) prefs.dailyEndlessBest else 0
        fun cubes(n: Int) = (if (n == 1) tr("{0} cube", n) else tr("{0} cubes", n))
        fun board(list: LinearLayout, rows: List<EndlessEntry>?, empty: String, limit: Int) {
            list.removeAllViews()
            when {
                rows == null -> list.add(body(tr("Can't reach the board ({0}).", Net.lastError), th.muted), 8)
                rows.isEmpty() -> list.add(body(empty, th.muted), 8)
                else -> rows.take(limit).forEachIndexed { i, e ->
                    boardRow(list, i + 1, e.name, tr("Player LV {0}", e.level), "${e.cubes}", if (e.cubes == 1) tr("cube") else tr("cubes"), me = e.name == prefs.name,
                        profile = e.code.isNotEmpty(), onClick = e.code.takeIf { it.isNotEmpty() }?.let { code -> { profileSheet(code) } })
                }
            }
        }
        c.add(label(tr("Today's run · the same cubes for everyone")), Gap.SECTION)
        c.add(primary(if (todayBest > 0) tr("Today's run again") else tr("Play today's run"), Glyph.BOLT) { startEndless(daily = true) }, Gap.ITEM)
        if (todayBest > 0) c.add(body(tr("Your best today: {0}.", cubes(todayBest)), th.muted), 8)
        val todayList = column(); c.add(todayList, 4)
        c.add(label(tr("A run of your own · random cubes")), Gap.SECTION)
        c.add(secondary(tr("New endless run"), glyph = Glyph.DICE) { startEndless() }, Gap.ITEM)
        if (prefs.endlessBest > 0) c.add(body(tr("Your best: {0}.", cubes(prefs.endlessBest)), th.muted), 8)
        val allList = column(); c.add(allList, 4)
        if (!prefs.postOnline) { todayList.add(body(tr("With global rankings on (You → Rankings and privacy), today's board shows up here."), th.muted), 8); return@openPage }
        todayList.add(body(tr("Loading today's board…"), th.muted), 8)
        Net.endless(day) { e -> if (todayList.parent != null) board(todayList, e, tr("Nobody has played today's run yet. Be first."), 10) }
        Net.endless(null) { e -> if (allList.parent != null && !e.isNullOrEmpty()) { board(allList, e, "", 10) } }
    }


    /** This phone's [year] in Cubit. Runs and dailies are counted for that year; the totals kept without dates
     *  (wins, arrows, level, badges) are all-time, which for 2026, the launch year, is the same thing. */
    private fun buildWrapped(year: Int): Wrapped {
        val days = WrappedYear.days(year)
        val runs = prefs.scores().filter { java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = it.time }.get(java.util.Calendar.YEAR) == year }
        val modes = Difficulty.entries.map { it to prefs.stats(it) }
        return Wrapped(year, prefs.solved, prefs.totalArrows, (prefs.dailyDays + prefs.archiveDays).count { it in days }, prefs.bestStreak,
            playerLevel(prefs.xp).first, prefs.achievements.size, prefs.parWins,
            modes.filter { it.second[0] > 0 }.maxByOrNull { it.second[0] }?.first?.label,
            runs.filter { it.ms > 0 && it.arrows >= 10 }.minByOrNull { it.ms }?.let { it.label to it.ms },
            runs.maxByOrNull { it.score }?.let { it.label to it.score },
            prefs.adventDoors(year).size, prefs.endlessBest, modes.sumOf { it.second[3] }, playerCount ?: 0)
    }

    private fun wrappedPage(year: Int) = openPage(tr("Your {0}", year)) { c ->
        prefs.wrappedSeen = year
        val w = buildWrapped(year)
        c.add(label(tr("Cubit Wrapped"), th.accent), 6)
        if (w.players > 0) c.add(body(tr("You were one of %,d players on the board. Thank you for playing!").format(I18n.locale, w.players), th.muted), 6)
        WrappedYear.lines(w).forEachIndexed { i, (k, v) ->
            val r = row().apply { minimumHeight = dp(52) }
            r.add(label(k), 0, 0, WRAP_CONTENT, 1f)
            r.add(tv(v, 26f, Fonts.display, if (i < 2) th.accent else th.text), 0, WRAP_CONTENT)
            c.add(r, if (i == 0) 14 else 0)
        }
        c.add(secondary(tr("Share my year"), glyph = Glyph.SHARE) { shareWrapped(w) }, 16)
    }


    /** The recap as a 4:5 picture with the friend code, for the share sheet. */
    private fun shareWrapped(w: Wrapped) {
        val bmp = android.graphics.Bitmap.createBitmap(1080, 1350, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawColor(th.bg)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        fun text(s: String, x: Float, y: Float, size: Float, color: Int, face: Typeface, align: android.graphics.Paint.Align = android.graphics.Paint.Align.LEFT) {
            p.textSize = size; p.color = color; p.typeface = face; p.textAlign = align; p.letterSpacing = 0.02f; c.drawText(s.caps(), x, y, p)
        }
        p.color = th.accent; c.drawRect(90f, 90f, 130f, 130f, p)
        text(tr("Cubit"), 150f, 130f, 64f, th.text, Fonts.display)
        text(tr("My {0}", w.year), 90f, 290f, 150f, th.accent, Fonts.display)
        text(tr("Cubit Wrapped"), 90f, 350f, 40f, th.muted, Fonts.label)
        val lines = WrappedYear.lines(w).take(8)
        lines.forEachIndexed { i, (k, v) ->
            val x = if (i % 2 == 0) 90f else 570f; val y = 520f + (i / 2) * 190f
            text(v, x, y, 76f, if (i < 2) th.accent else th.text, Fonts.display)
            text(k, x, y + 48f, 32f, th.muted, Fonts.label)
        }
        text(prefs.name, 90f, 1285f, 40f, th.muted, Fonts.label)
        prefs.friendCode?.let { text(tr("Add me · {0}", fmtCode(it)), 990f, 1285f, 40f, th.muted, Fonts.label, android.graphics.Paint.Align.RIGHT) }
        val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
        java.io.File(dir, "cubit-wrapped.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val uri = android.net.Uri.parse("content://${ShareProvider.AUTHORITY}/cubit-wrapped.png")
        val link = prefs.friendCode?.let { "${Links.WEB}?f=$it" } ?: "https://taynotfound.github.io/cubit/"
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "image/png"; putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_TEXT, WrappedYear.shareText(w, link))
            clipData = android.content.ClipData.newRawUri(tr("Cubit Wrapped"), uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(android.content.Intent.createChooser(send, tr("Share your year")))
    }

    /** The cube being made, kept while its page is left for a test play. */
    private var makerSpec: LevelSpec? = null
    private var makerTitle = ""

    /**
     * The cube maker: pick a size, an arrow length and whether special arrows are in, then reroll until the cube
     * looks right. Play it, share it as a link, or publish it to Community cubes for everyone.
     */
    private fun makerPage() = openPage(tr("Cube maker")) { c ->
        c.add(body(tr("Pick the rules, reroll until you like it, then publish it for everyone or send it to a friend."), th.muted), 6)
        var spec = makerSpec ?: LevelSpec(9, 7, Random.nextLong(), special = false)
        val preview = GameView(this).apply { applyStyle(this); transparent = true; markTarget = true; inputEnabled = false; contentDescription = tr("Preview of your cube") }
        c.add(preview, 12, MATCH_PARENT, dp(240))
        val facts = tv("", 14f, Fonts.body, th.muted).apply { gravity = Gravity.CENTER }
        c.add(facts, 8)
        var serial = 0
        fun rebuild() {
            makerSpec = spec
            val mine = ++serial
            facts.text = tr("Building…")
            val s = spec
            bg.execute {
                val pz = PuzzleCache.get(s)
                handler.post {
                    if (mine != serial) return@post
                    preview.load(pz); preview.inputEnabled = false; preview.autoSpin = true
                    facts.text = tr("{0}×{1}  ·  {2} arrows  ·  par {3}", s.n, s.n, pz.paths.size, mustClear(pz) + 1) + if (s.special) tr("  ·  special arrows") else ""
                }
            }
        }
        val sizeFlap = flap(5, 22f).apply { setInstant("%02d×%02d".format(spec.n, spec.n)) }
        val lenFlap = flap(2, 22f).apply { setInstant("%02d".format(spec.maxLen)) }
        val r1 = row(); r1.add(tv(tr("Cube size"), 16.5f, Fonts.bodyMedium), 0, 0, WRAP_CONTENT, 1f); r1.add(sizeFlap, 0, WRAP_CONTENT); c.add(r1, 12)
        c.add(slider(MAKER_SIZES.first, MAKER_SIZES.last, spec.n) { spec = spec.copy(n = it); sizeFlap.text = "%02d×%02d".format(it, it); rebuild() }.apply { contentDescription = tr("Cube size") }, 4)
        val r2 = row(); r2.add(tv(tr("Longest arrow"), 16.5f, Fonts.bodyMedium), 0, 0, WRAP_CONTENT, 1f); r2.add(lenFlap, 0, WRAP_CONTENT); c.add(r2, 10)
        c.add(slider(MAKER_LENGTHS.first, MAKER_LENGTHS.last, spec.maxLen) { spec = spec.copy(maxLen = it); lenFlap.text = "%02d".format(it); rebuild() }.apply { contentDescription = tr("Longest arrow") }, 4)
        c.add(switchRow(tr("Special arrows"), tr("Bombs, two-way arrows and wormholes."), spec.special) { spec = spec.copy(special = it); rebuild() }, 6)
        c.add(secondary(tr("Reroll"), glyph = Glyph.DICE) { spec = spec.copy(seed = Random.nextLong()); rebuild() }, 10)
        val titleBox = field(makerTitle, tr("Give it a title")).apply { filters = arrayOf(android.text.InputFilter.LengthFilter(16)) }
        c.add(titleBox, 16)
        fun named(): String? = titleBox.text.toString().trim().also { makerTitle = it }.takeIf { it.length >= 2 }
        c.add(primary(tr("Play it")) { startFree(spec, named() ?: "Your cube") }, 14)
        c.add(secondary(tr("Publish to Community cubes"), glyph = Glyph.PERSON) {
            val t = named() ?: run { toast(tr("Give it a title first (2 letters or more)")); return@secondary }
            if (!prefs.postOnline) { toast(tr("Publishing needs global rankings: You → Rankings and privacy")); return@secondary }
            Net.publishCube(prefs, t, spec) { why ->
                if (why != null) toast(why) else {
                    toast(tr("Now playtest {0}: clear it once and it goes live", t))
                    val s = spec; makerSpec = null; makerTitle = ""; startCommunity(s, t, playtest = true)
                }
            }
        }, 8)
        c.add(tv(tr("Before a cube goes live, you clear it once yourself: your playtest. Your time shows on its card."), 13f, Fonts.body, th.muted), 6)
        c.add(secondary(tr("Send as a link"), glyph = Glyph.SHARE) {
            val t = named() ?: tr("A cube for you")
            shareText(tr("I made a Cubit cube: {0}. Can you clear it?\n{1}?pack={2}", t, Links.WEB, Links.packPayload(t, listOf(spec))), tr("Share your cube"))
        }, 8)
        rebuild()
    }

    /** Community cubes, as last looked at: 0 top, 1 new, 2 your own; and the page of the list. */
    private var communityView = 0
    private var communityAt = 0

    /** Community cubes: tap one to play it; like it, or report a bad title. */
    private fun communityPage(view: Int = communityView, at: Int = 0) {
        communityView = view; communityAt = at
        openPage(tr("Community cubes")) { c ->
            c.add(body(tr("Cubes players made in the cube maker, each one cleared by its maker first. Tap one to play it, then say how hard it was."), th.muted), 6)
            c.add(segmented(listOf(tr("Top"), tr("New"), tr("Mine")), view) { communityPage(it) }, Gap.BLOCK)
            val status = tv(tr("Loading…"), 14f, Fonts.body, th.muted)
            c.add(status, 12)
            val list = column(); c.add(list, 4)
            c.add(secondary(tr("Make a cube"), glyph = Glyph.CUBE) { makerPage() }, 16)
            if (!prefs.postOnline && view == 2) { status.text = tr("Your cubes live on the board: turn on global rankings (You → Rankings and privacy) to publish."); return@openPage }
            Net.cubes(prefs, if (view == 1) "new" else "top", at, view == 2) { pg ->
                if (list.parent == null) return@cubes
                if (pg == null) { status.text = tr("Can't reach the board ({0}). Try again later.", Net.lastError); return@cubes }
                status.text = when {
                    pg.total == 0 && view == 2 -> tr("You haven't published a cube yet.")
                    pg.total == 0 -> tr("No cubes yet. Make the first one!")
                    else -> (if (pg.total == 1) tr("{0} cube", pg.total) else tr("{0} cubes", pg.total)) + if (pg.total > pg.size) tr(" · page {0} of {1}", at + 1, (pg.total + pg.size - 1) / pg.size) else ""
                }
                pg.cubes.forEach { cube -> cubeCard(list, cube) { communityPage(view, at) } }
                val nav = row()
                if (at > 0) nav.add(secondary(tr("Previous")) { communityPage(view, at - 1) }, 0, 0, WRAP_CONTENT, 1f)
                if ((at + 1) * pg.size < pg.total) nav.add(secondary(tr("More")) { communityPage(view, at + 1) }, 0, 0, WRAP_CONTENT, 1f)
                    .let { if (at > 0) (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
                if (nav.childCount > 0) list.add(nav, 12)
            }
        }
    }

    /** One community cube: tap to play. Likes, report or remove, and once you've cleared it, how hard it felt. */
    private fun cubeCard(list: LinearLayout, cube: CommunityCube, reload: () -> Unit) {
        val testing = cube.mine && cube.state == "testing"
        val box = column().apply {
            background = rect(th.tile, stroke = if (testing || cube.featured) th.accent else if (cube.won) withAlpha(th.accent, 120) else th.hairline)
            setPadding(dp(14), dp(12), dp(4), dp(12))
        }
        val r = row().apply {
            minimumHeight = dp(56)
            contentDescription = tr("{0} by {1}, {2} by {3}, {4} likes", cube.title, cube.author, cube.spec.n, cube.spec.n, cube.likes) + (if (cube.won) tr(", cleared") else "") + if (testing) tr(", needs your playtest") else ""
        }
        val t = column()
        val head = row().apply { gravity = Gravity.CENTER_VERTICAL }
        head.add(title(cube.title).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, 0, 0, WRAP_CONTENT, 1f)
        if (cube.featured) head.add(tv(tr("★ Pick"), 11f, Fonts.label, th.onAccent, caps = true, track = 0.06f).apply {
            background = rect(th.accent, 3); setPadding(dp(6), dp(2), dp(6), dp(2))
        }, 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(6) }
        t.add(head)
        val by = row().apply { gravity = Gravity.CENTER_VERTICAL }
        by.add(tv(tr("by {0}", cube.author), 13f, Fonts.bodyMedium, th.muted).apply { maxLines = 1 }, 0, WRAP_CONTENT)
        if (cube.dev) by.add(devTag(), 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(6) }
        t.add(by, 3)
        val f = feel(cube.rating)
        t.add(tv(listOfNotNull("${cube.spec.n}×${cube.spec.n}", tr("{0} arrows", cube.arrows), tr("par {0}", cube.par),
            cube.authorMs.takeIf { it > 0 }?.let { tr("maker %d:%02d").format(it / 60000, it / 1000 % 60) },
            f.takeIf { it.isNotEmpty() }?.let { tr("feels {0} ({1})", it, cube.votes) },
            cube.wins.takeIf { it > 0 }?.let { tr("{0} cleared", it) }, tr("✓ you").takeIf { cube.won }).joinToString(" · "), 13f, Fonts.body, th.muted).apply { maxLines = 2 }, 3)
        if (cube.mine) when (cube.state) {
            "testing" -> tr("Needs your playtest · tap to play it. It goes live once you clear it")
            "review" -> tr("Playtested · waiting for a moderator before it goes live")
            "hidden" -> tr("Hidden after reports · a moderator will look")
            else -> null
        }?.let { t.add(tv(it, 13f, Fonts.bodyMedium, if (cube.state == "testing") th.accent else th.muted).apply { maxLines = 2 }, 5) }
        r.add(t, 0, 0, WRAP_CONTENT, 1f)
        var liked = cube.liked; var likes = cube.likes
        val heart = tv("", 15f, Fonts.label, th.text, caps = true).apply { gravity = Gravity.CENTER; setPadding(dp(8), 0, dp(8), 0) }
        fun paint() { heart.text = (if (liked) "♥ " else "♡ ") + likes; heart.setTextColor(if (liked) PINK else th.muted) }
        paint()
        if (!cube.mine) {
            heart.contentDescription = if (liked) tr("Unlike") else tr("Like")
            heart.pressable {
                if (!prefs.postOnline) { toast(tr("Likes need global rankings")); return@pressable }
                liked = !liked; likes += if (liked) 1 else -1; paint()
                Net.likeCube(prefs, cube.id, liked) { why -> if (why != null) { liked = !liked; likes += if (liked) 1 else -1; paint(); toast(why) } }
            }
        }
        if (cube.state.isEmpty()) r.add(heart, 0, WRAP_CONTENT, dp(48))
        r.add(plainIcon(if (cube.mine) Glyph.CLOSE else Glyph.MORE, if (cube.mine) tr("Remove {0}", cube.title) else tr("Report {0}", cube.title), th.muted) {
            if (cube.mine) confirm(tr("Remove {0}?", cube.title), tr("It leaves Community cubes for everyone."), tr("Keep it"), tr("Remove")) {
                closeSheet(); Net.removeCube(prefs, cube.id) { why -> if (why != null) toast(why); reload() }
            } else confirm(tr("Report {0}?", cube.title), tr("If its title is rude or hurtful, it's hidden after a few reports until a moderator looks."), tr("Cancel"), tr("Report")) {
                closeSheet(); Net.reportCube(prefs, cube.id) { why -> toast(why ?: tr("Thanks, reported")) }; reload()
            }
        }, 0, dp(48), dp(48))
        r.pressable { closeSheet(); startCommunity(cube.spec, cube.title, playtest = testing) }
        box.add(r)
        // Cleared it: how hard was it? One tap, change it any time.
        if (cube.won && !cube.mine) {
            box.add(label(tr("How hard was it?")), 10)
            val opts = plates()
            var mineVote = cube.myRating
            val views = mutableListOf<View>()
            fun build() {
                opts.removeAllViews(); views.clear()
                listOf(tr("Easy"), tr("Just right"), tr("Hard")).forEachIndexed { i, name ->
                    opts.addView(plate(name, mineVote == i + 1, tr("{0}, rate {1}", name, cube.title)) {
                        val before = mineVote; mineVote = i + 1; build()
                        Net.rateCube(prefs, cube.id, i + 1) { why -> if (why != null) { mineVote = before; build(); toast(why) } }
                    })
                }
            }
            build()
            box.add(opts, 6)
        }
        list.add(box, 8)
    }

    /** The month the archive shows, counted back from this one. */
    private var archiveBack = 0

    /**
     * Every daily cube since the first one, a month at a time. Past ones play with free-roam rules (60% XP, no streak)
     * and get a ring once solved; days solved on the day are filled in, as in Stats.
     */
    private fun archivePage() = openPage(tr("Past dailies")) { c ->
        val today = utcDay()
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = today * 86_400_000L; add(java.util.Calendar.MONTH, -archiveBack); set(java.util.Calendar.DAY_OF_MONTH, 1)
        }
        val first = (cal.timeInMillis / 86_400_000L).toInt()
        val days = cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
        c.add(body(tr("Tap a day to play its cube. Past ones don't touch your streak."), th.muted), 6)
        val head = row()
        head.add(title(I18n.monthYear().apply { timeZone = cal.timeZone }.format(cal.time)), 0, 0, WRAP_CONTENT, 1f)
        if (first > FIRST_DAILY) head.add(plainIcon(Glyph.CHEVRON, tr("Earlier month")) { archiveBack++; refresh() }.apply { rotation = 180f }, 0, dp(48), dp(48))
        if (archiveBack > 0) head.add(plainIcon(Glyph.CHEVRON, tr("Later month")) { archiveBack--; refresh() }, 0, dp(48), dp(48))
        c.add(head, Gap.BLOCK)
        val solved = prefs.dailyDays; val late = prefs.archiveDays
        val names = row()
        tr("MTWTFSS").forEach { names.add(label("$it").apply { gravity = Gravity.CENTER }, 0, 0, WRAP_CONTENT, 1f) }
        c.add(names, 8)
        val lead = (first + 3) % 7 // day 0 was a Thursday; Monday is column 0
        var r = row()
        repeat(lead) { r.space(0, 1f) }
        for (d in first until first + days) {
            val open = d in FIRST_DAILY..today
            val cell = tv("${d - first + 1}", 16f, Fonts.bodyMedium, if (d in solved) th.onAccent else if (open) th.text else th.muted).apply {
                gravity = Gravity.CENTER
                background = when { d in solved -> rect(th.accent, 3); d in late -> rect(th.tile, 3, stroke = th.accent); open -> rect(th.tile, 3, stroke = if (d == today) th.text else 0); else -> null }
                contentDescription = "${dayText(d)}: " + when { d in solved -> tr("solved on the day"); d in late -> tr("solved later"); open -> tr("not solved, tap to play"); else -> tr("not available") }
                if (open) pressable { if (d == today) startDaily() else startArchive(d) }
            }
            r.addView(cell, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            if ((lead + d - first + 1) % 7 == 0) { c.add(r); r = row() }
        }
        if (r.childCount > 0) { repeat(7 - r.childCount) { r.space(0, 1f) }; c.add(r) }
        val inMonth = (first until first + days).count { it in solved || it in late }
        val missed = (maxOf(first, FIRST_DAILY)..minOf(first + days - 1, today - 1)).count { it !in solved && it !in late }
        c.add(body(tr("{0} solved this month", inMonth) + (if (missed > 0) tr(" · {0} missed, still open", missed) else "") + tr(" · filled: on the day · ring: later"), th.muted), 10)
    }

    /** Your numbers, wins and times per mode, and a five-week calendar of daily solves. All from this phone. */
    private fun statsPage() = openPage(tr("Stats")) { c ->
        val today = utcDay(); val solved = prefs.dailyDays
        listOf(tr("Cubes cleared") to "${prefs.solved}", tr("Arrows cleared") to "${prefs.totalArrows}", tr("Campaign level") to "${prefs.level}", tr("Gold medals") to "${Medals.counts(prefs.medals, prefs.level)[2]}", tr("Full-size stars") to "${Climb.stars(prefs.level)}", tr("Monthly series finished") to "${prefs.seriesStamps.size}", tr("Days with all goals done") to "${prefs.goalDays}",
            tr("Wins on par") to "${prefs.parWins}", tr("Best daily streak") to "${prefs.bestStreak}").forEachIndexed { i, (k, v) ->
            val r = row().apply { minimumHeight = dp(44) }
            r.add(title(k).apply { setTextColor(th.muted) }, 0, 0, WRAP_CONTENT, 1f)
            r.add(tv(v, 22f, Fonts.display), 0, WRAP_CONTENT)
            c.add(r, if (i == 0) 8 else 2)
        }
        c.add(label(tr("Daily cube · last five weeks")), Gap.SECTION)
        val head = row()
        tr("MTWTFSS").forEach { head.add(label("$it").apply { gravity = Gravity.CENTER }, 0, 0, WRAP_CONTENT, 1f) }
        c.add(head, 8)
        for (w in utcWeek(today) - 4..utcWeek(today)) {
            val r = row()
            for (d in weekStart(w) until weekStart(w) + 7) {
                val on = d in solved
                val cell = View(this).apply {
                    background = when { d > today -> null; on -> rect(th.accent, 3); else -> rect(th.tile, 3, stroke = if (d == today) th.accent else 0) }
                    contentDescription = "${dayText(d)}: " + if (on) tr("solved") else if (d > today) tr("not yet") else tr("not solved")
                }
                r.addView(cell, LinearLayout.LayoutParams(0, dp(28), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            c.add(r)
        }
        val streak = prefs.liveStreak(today)
        c.add(body((if (solved.size == 1) tr("{0} daily cube solved", solved.size) else tr("{0} daily cubes solved", solved.size)) + " · " + tr("{0}-day streak (best {1})", streak, prefs.bestStreak) + " · " +
            (if (prefs.streakFreezes == 1) tr("{0} streak freeze", prefs.streakFreezes) else tr("{0} streak freezes", prefs.streakFreezes)) +
            if (prefs.dailyBest > 0) tr(" · best {0} on {1}", prefs.dailyBest, dayText(prefs.dailyBestDay)) else "", th.muted), 8)
        c.add(label(tr("By mode")), Gap.SECTION)
        val played = Difficulty.entries.map { it to prefs.stats(it) }.filter { (_, s) -> s[0] + s[1] > 0 }
        if (played.isEmpty()) c.add(body(tr("Finish a level and your record shows up here."), th.muted), 8)
        played.forEach { (d, s) ->
            val r = row().apply { minimumHeight = dp(56) }
            val t = column()
            t.add(title(d.title))
            val avg = if (s[0] > 0) s[3] / s[0] else 0
            t.add(tv(listOfNotNull(tr("{0} won · {1} lost", s[0], s[1]),
                s[4].takeIf { it > 0 }?.let { tr("best %d:%02d").format(it / 60, it % 60) }, if (s[0] > 0) tr("avg %d:%02d").format(avg / 60, avg % 60) else null,
                if (s[0] > 0) tr("%.1f bumps a win").format(s[2].toFloat() / s[0]) else null).joinToString(" · "), 14f, Fonts.body, th.muted), 2)
            r.add(t, 0, 0, WRAP_CONTENT, 1f)
            r.add(tv(if (s[0] + s[1] > 0) "${100 * s[0] / (s[0] + s[1])}%" else "", 22f, Fonts.display), 0, WRAP_CONTENT)
            c.add(r, 4)
        }
    }

    /** What you've earned, and what's left. */
    private fun badgesPage() = openPage(tr("Badges")) { c ->
        val st = tv("", 14f, Fonts.body, th.muted)
        c.add(st, 6)
        val l = column()
        c.add(l, 14)
        renderBadges(l, st)
    }

    // ---------- Rankings ----------

    private var ranksMode = 2 // 0 players, 1 best runs, 2 today (the daily and weekly cubes), 5 friends, 6 league

    // ---------- board rows ----------

    /** A round badge with the player's initial, its colour picked from the name so it's the same everywhere. */
    private fun avatar(name: String, sizeDp: Int): View = TextView(this).apply {
        text = name.trim().firstOrNull()?.uppercase() ?: "?"
        typeface = Fonts.display; textSize = sizeDp * 0.42f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(LINE_COLORS[(name.hashCode() and 0x7fffffff) % LINE_COLORS.size]) }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Gold, silver and bronze for the top three; plain after that. */
    private fun medal(rank: Int) = when (rank) { 1 -> th.accent; 2 -> Color.rgb(196, 206, 224); 3 -> Color.rgb(222, 140, 82); else -> th.muted }

    /**
     * One row of a board: rank, avatar, name over a quiet line, and the number that ranks it with its unit. Your own row
     * is lit. [onClick] opens the run or the player's profile; a small "Profile" tag shows when there's one to open.
     */
    private fun boardRow(list: LinearLayout, rank: Int, name: String, sub: String, value: String, unit: String, me: Boolean = false,
                         profile: Boolean = false, trailing: View? = null, top: Int = 8, dev: Boolean = false, onClick: (() -> Unit)? = null) {
        val r = row().apply {
            background = rect(if (me) withAlpha(th.accent, 34) else th.tile, stroke = if (me) th.accent else 0)
            setPadding(dp(12), dp(12), dp(12), dp(12)); minimumHeight = dp(68)
            contentDescription = "$rank. $name${if (me) tr(", you") else ""}, $value $unit. $sub" + if (profile) tr(". Has a profile") else ""
        }
        r.add(tv("$rank", 20f, Fonts.display, medal(rank)).apply { gravity = Gravity.CENTER }, 0, dp(34), WRAP_CONTENT)
        r.add(avatar(name, 40), 0, dp(40), dp(40)).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(4) }
        val mid = column().apply { setPadding(dp(12), 0, dp(8), 0) }
        val nameRow = row()
        nameRow.add(tv(if (me) tr("{0} (you)", name) else name, 17f, Fonts.bodyMedium).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, 0, 0, WRAP_CONTENT, 1f)
        if (dev) nameRow.add(devTag(), 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(6) }
        if (profile) nameRow.add(tv(tr("Profile"), 11f, Fonts.label, th.accent, caps = true, track = 0.06f).apply {
            background = rect(withAlpha(th.accent, 30), 3); setPadding(dp(6), dp(2), dp(6), dp(2))
        }, 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(6) }
        mid.add(nameRow)
        mid.add(tv(sub, 13f, Fonts.body, th.muted).apply { maxLines = 2 }, 3)
        r.add(mid, 0, 0, WRAP_CONTENT, 1f)
        val v = column().apply { gravity = Gravity.END }
        v.add(tv(value, 22f, Fonts.display), 0, WRAP_CONTENT); v.add(tv(unit, 11f, Fonts.label, th.muted, caps = true, track = 0.06f), 0, WRAP_CONTENT)
        r.add(v, 0, WRAP_CONTENT)
        trailing?.let { r.add(it, 0, dp(48), dp(48)) }
        onClick?.let { r.pressable(it) }
        list.add(r, top)
    }

    /** The pink DEV tag on the developer's name, wherever it shows. */
    private fun devTag() = tv(tr("Dev"), 11f, Fonts.label, Color.WHITE, caps = true, track = 0.08f).apply {
        background = rect(PINK, 3); setPadding(dp(6), dp(2), dp(6), dp(2)); contentDescription = tr("Cubit's developer")
    }

    /** A line under a name in a sheet: the DEV tag and who that is. */
    private fun devLine(): View = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        add(devTag(), 0, WRAP_CONTENT)
        add(tv(tr("Made Cubit"), 13f, Fonts.body, th.muted).apply { setPadding(dp(8), 0, 0, 0) }, 0, WRAP_CONTENT)
    }

    /** "Add the developer": Tay's friend code, one tap to add. Hidden once you're friends (or you are Tay). */
    private fun devCard(c: LinearLayout, top: Int, then: () -> Unit) {
        if (prefs.friendCode == DEV_CODE || DEV_CODE in prefs.friends) return
        card(c, Glyph.BADGE, tr("Add the developer"), tr("{0} made Cubit and would love to be your friend · {1}", DEV_NAME, fmtCode(DEV_CODE)), action = tr("Add"), top = top) {
            addFriend(DEV_CODE, then)
        }
    }

    /** The top three side by side, first in the middle and tallest. */
    private fun podium(list: LinearLayout, top: List<Triple<String, String, Boolean>>, unit: String, onClick: (Int) -> Unit) {
        if (top.size < 3) return
        val p = row().apply { gravity = Gravity.BOTTOM }
        for (i in intArrayOf(1, 0, 2)) {
            val (name, value, profile) = top[i]
            val col = column().apply {
                gravity = Gravity.CENTER_HORIZONTAL; background = rect(th.tile, stroke = medal(i + 1))
                setPadding(dp(6), dp(14), dp(6), dp(if (i == 0) 22 else 12)); contentDescription = "${i + 1}. $name, $value $unit" + if (profile) tr(". Has a profile") else ""
                pressable { onClick(i) }
            }
            col.add(tv("${i + 1}", if (i == 0) 26f else 20f, Fonts.display, medal(i + 1)).apply { gravity = Gravity.CENTER }, 0, WRAP_CONTENT)
            col.add(avatar(name, if (i == 0) 56 else 46), 6, dp(if (i == 0) 56 else 46), dp(if (i == 0) 56 else 46))
            col.add(tv(name, 15f, Fonts.bodyMedium).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, 8, WRAP_CONTENT)
            col.add(tv(value, 20f, Fonts.display).apply { gravity = Gravity.CENTER }, 2, WRAP_CONTENT)
            col.add(tv(unit, 10f, Fonts.label, th.muted, caps = true).apply { gravity = Gravity.CENTER }, 0, WRAP_CONTENT)
            p.add(col, 0, 0, WRAP_CONTENT, 1f).let { (it.layoutParams as LinearLayout.LayoutParams).setMargins(dp(4), 0, dp(4), 0) }
        }
        list.add(p, 4)
    }

    /** A player's public profile, in the app: who they are, their numbers, badges and best runs, and a way to add them. */
    private fun profileSheet(code: String) {
        val c = openSheet()
        c.add(body(tr("Loading the profile…"), th.muted))
        Net.profile(code) { pp ->
            if (root.findViewWithTag<View>("sheet") == null) return@profile
            c.removeAllViews()
            if (pp == null) { c.add(display(tr("No profile"), 30f)); c.add(body(tr("This player hasn't made a public profile, or switched it off."), th.muted), 8); return@profile }
            val head = row()
            head.add(avatar(pp.name, 60), 0, dp(60), dp(60))
            val t = column().apply { setPadding(dp(14), 0, 0, 0) }
            t.add(display(pp.name, 30f)); t.add(label(tr("Player LV {0} · {1} XP", pp.level, pp.xp) + if (pp.since > 0) tr(" · since ") +
                I18n.monthYear(short = true).format(java.util.Date(pp.since * 1000)) else ""), 4)
            if (pp.dev) t.add(devLine(), 6)
            head.add(t, 0, 0, WRAP_CONTENT, 1f)
            c.add(head)
            val stats = listOf(tr("Ranked runs") to pp.runs, tr("Levels won") to pp.solved, tr("Daily cubes") to pp.dailySolved, tr("Daily streak") to pp.streak,
                tr("Endless best") to pp.endlessBest, tr("World Cubes cleared") to pp.worldCubes, tr("World Cubes won") to pp.worldWins, tr("Clean runs") to pp.cleanRuns).filter { it.second > 0 }
            stats.chunked(3).forEach { line ->
                val r = row()
                line.forEachIndexed { i, (k, v) ->
                    val box = column().apply { background = rect(th.tile, 6); setPadding(dp(10), dp(10), dp(10), dp(10)) }
                    box.add(label(k)); box.add(tv("$v", 24f, Fonts.display), 4)
                    r.add(box, 0, 0, WRAP_CONTENT, 1f).let { if (i > 0) (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
                }
                repeat(3 - line.size) { r.space(0, 1f) }
                c.add(r, 10)
            }
            if (pp.best.isNotEmpty()) {
                c.add(label(tr("Best runs")), 24)
                pp.best.forEachIndexed { i, e -> boardRow(c, i + 1, trLabel(e.label), tr("{0} · {1}×{2} · {3} arrows", modeName(e.difficulty), e.size, e.size, e.arrows), "${e.score}", tr("points"), top = if (i == 0) 8 else 6) { showRunDetails(e, i + 1) } }
            }
            if (pp.badges.isNotEmpty()) {
                c.add(label(tr("Badges · {0}", pp.badges.size)), 24)
                c.add(body(pp.badges.joinToString("  ·  ") { b -> if (b == "DEV") tr("Developer") else Achievement.entries.firstOrNull { it.name == b }?.title ?: b.lowercase().replace('_', ' ') }, th.text), 8)
            }
            val mine = code == prefs.friendCode
            if (!mine && code !in prefs.friends) c.add(primary(tr("Add as a friend"), Glyph.RANKS) { addFriend(code) { closeSheet() } }, 22)
            c.add(secondary(tr("Share this profile"), glyph = Glyph.SHARE) { shareText(tr("{0} on Cubit: {1}?c={2}", pp.name, Links.PROFILE, code), tr("Share this profile")) }, if (mine || code in prefs.friends) 22 else 10)
        }
    }

    private fun renderBadges(list: LinearLayout, status: TextView) {
        val got = prefs.achievements
        status.text = tr("{0} of {1} badges. They live on this phone.", prefs.badgesGot, prefs.badges.size)
        prefs.badges.sortedBy { it.name !in got }.forEachIndexed { i, a ->
            val on = a.name in got
            val r = row().apply { minimumHeight = dp(60); alpha = if (on) 1f else 0.55f; contentDescription = "${a.title}: ${a.blurb}" + if (on) tr(", earned") else tr(", locked") }
            val plate = FrameLayout(this).apply {
                background = rect(if (on) th.accent else th.tile, 6)
                addView(IconView(this@MainActivity, Glyph.BADGE, if (on) th.onAccent else th.muted, 22), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
            }
            r.add(plate, 0, dp(44), dp(44))
            val mid = column().apply { setPadding(dp(14), 0, 0, 0) }
            mid.add(tv(a.title, 17f, Fonts.bodyMedium))
            mid.add(tv(a.blurb, 13f, Fonts.body, th.muted), 2)
            r.add(mid, 0, 0, WRAP_CONTENT, 1f)
            list.add(r, if (i == 0) 0 else 6)
        }
    }

    /** A friend: their level, then their profile or best run, and Remove. */
    private fun friendSheet(pl: GlobalPlayer, best: ScoreEntry?, onRemoved: (() -> Unit)? = null) {
        val c = openSheet()
        val head = row()
        head.add(avatar(pl.name, 48), 0, dp(48), dp(48))
        val t = column().apply { setPadding(dp(12), 0, 0, 0) }
        t.add(display(pl.name, 28f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        if (pl.level > 0) t.add(label(tr("Player LV {0} · {1} XP", pl.level, pl.xp)), 4)
        if (pl.dev || pl.code == DEV_CODE) t.add(devLine(), 6)
        head.add(t, 0, 0, WRAP_CONTENT, 1f)
        c.add(head)
        if (pl.public) c.add(primary(tr("Open profile"), Glyph.PERSON) { profileSheet(pl.code) }, 20)
        if (best != null) c.add(secondary(tr("Best run · {0} points", best.score), glyph = Glyph.REPLAY) { closeSheet(); showRunDetails(best, 1) }, if (pl.public) 10 else 20)
        if (!pl.public && best == null) c.add(body(tr("{0} has no runs on the board yet.", pl.name), th.muted), 14)
        if (onRemoved != null) c.add(secondary(tr("Remove friend"), Color.rgb(255, 107, 94)) {
            confirm(tr("Remove {0}?", pl.name), tr("You can add them again with their code."), tr("Keep"), tr("Remove")) { closeSheet(); removeFriend(pl.code); onRemoved() }
        }, 10)
    }

    /** Road to 1,000: the board's player count toward the goal, what everyone gets there, and an invite to share. */
    private fun goalCard(): View {
        val c = column().apply { background = rect(th.panel); setPadding(dp(16), dp(14), dp(16), dp(14)) }
        val n = playerCount; val goal = playerGoal
        val head = row()
        head.add(label(tr("Road to %,d").format(I18n.locale, goal), th.accent), 0, 0, WRAP_CONTENT, 1f)
        head.add(tv(if (n != null) "%,d / %,d".format(I18n.locale, n, goal) else "…", 16f, Fonts.label, th.text, caps = true, track = 0.04f), 0, WRAP_CONTENT)
        c.add(head)
        c.add(xpBar((n ?: 0).toFloat() / goal), 10, MATCH_PARENT, dp(5))
        c.add(tv(if (prefs.goalReached) tr("We made it! The {0} colourway is open for everyone.", tr(GOLD_THEME))
            else tr("At %,d players everyone unlocks the {0} colourway. Invite a friend and you both get 2 hints and a streak freeze.", tr(GOLD_THEME)).format(I18n.locale, goal),
            13.5f, Fonts.body, th.muted).apply { setLineSpacing(0f, 1.2f) }, 10)
        val code = prefs.friendCode
        if (code != null) c.add(secondary(tr("Invite a friend"), th.accent, Glyph.SHARE) {
            shareText(tr("Play Cubit with me! It's a free puzzle game, no ads. Add my friend code {0} and we both get a reward: {1}?f={2}", fmtCode(code), Links.WEB, code), tr("Invite a friend"))
        }, 12)
        return c
    }

    /**
     * Ranks: everyone else. Today's shared cubes first (with a way straight into today's cube), then your league,
     * your friends, and the all-time boards. A row that is a run opens the run; a row that is a player opens their
     * profile; a row with nothing to open doesn't react.
     */
    private fun ranksTab(): View {
        val (scroll, col) = page()
        col.add(header(tr("Ranks")))
        val status = tv("", 14f, Fonts.body, th.muted).apply { setLineSpacing(0f, 1.25f) }
        val list = column()
        val action = FrameLayout(this)
        var board: GlobalBoard? = null
        var dailyBoard: List<ScoreEntry>? = null
        var weekBoard: List<ScoreEntry>? = null
        var boardStatus = "" // the Players and Best subtitle: board size, offline note or error
        var friendRows: List<Pair<GlobalPlayer, ScoreEntry?>>? = null
        var codeError: String? = null
        lateinit var render: () -> Unit
        /** This Ranks screen is still the one on show, on sub-tab [m]: late server replies check before they redraw. */
        fun showing(m: Int) = scroll.parent != null && ranksMode == m

        fun loadFriends() {
            if (!prefs.postOnline) return
            val codes = prefs.friends + listOfNotNull(prefs.friendCode)
            if (codes.isEmpty()) { friendRows = emptyList(); return }
            Net.friends(codes) { f -> friendRows = f; if (showing(5)) render() }
        }

        /** Someone who added you: their name and level, Add back, and a cross to ignore them. */
        fun requestRow(q: FriendRequest, top: Int) {
            val r = row().apply {
                background = rect(withAlpha(th.accent, 34), stroke = th.accent)
                setPadding(dp(12), dp(10), dp(4), dp(10)); minimumHeight = dp(68)
                contentDescription = tr("{0}, player level {1}, added you as a friend", q.name, q.level)
            }
            r.add(avatar(q.name, 40), 0, dp(40), dp(40))
            val mid = column().apply { setPadding(dp(12), 0, dp(8), 0) }
            mid.add(tv(q.name, 17f, Fonts.bodyMedium).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            mid.add(tv(tr("Player LV {0} · added you", q.level), 13f, Fonts.body, th.muted), 3)
            r.add(mid, 0, 0, WRAP_CONTENT, 1f)
            r.add(secondary(tr("Add back")) { addFriend(q.code) { friendRows = null; render(); loadFriends() } }, 0, WRAP_CONTENT)
            r.add(plainIcon(Glyph.CLOSE, tr("Ignore {0}", q.name), th.muted) { ignoreRequest(q.code); render() }, 0, dp(48), dp(48))
            list.add(r, top)
        }

        /** Your friend code on a plate: tap it to copy, or share it as a link that adds you. */
        fun codeRow(code: String): View {
            val r = row().apply { background = rect(th.panel, stroke = th.hairline); setPadding(dp(14), dp(6), dp(6), dp(6)) }
            val t = column().apply {
                minimumHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
                contentDescription = tr("Your friend code {0}. Tap to copy", code.chunked(1).joinToString(" "))
                pressable {
                    (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText(tr("Cubit friend code"), fmtCode(code)))
                    toast(tr("Friend code copied"))
                }
            }
            t.add(label(tr("Your friend code · tap to copy")))
            t.add(tv(fmtCode(code), 22f, Fonts.display), 2)
            r.add(t, 0, 0, WRAP_CONTENT, 1f)
            r.add(secondary(tr("Share"), glyph = Glyph.SHARE) {
                shareText(tr("Add me on Cubit: my friend code is {0}. {1}?f={2}", fmtCode(code), Links.WEB, code), tr("Share your friend code"))
            }.apply { minimumHeight = dp(48) }, 0, WRAP_CONTENT)
            return r
        }

        /** Friends: your code to share, a box to add theirs, and everyone's level and best run side by side. */
        fun renderFriends() {
            if (!prefs.postOnline) { status.text = tr("Friends need global rankings. Turn them on to swap codes."); return }
            val mine = prefs.friendCode
            status.text = if (mine == null) codeError?.let { tr("Couldn't get your friend code ({0}). Try again later.", it) } ?: tr("Getting your friend code…") else ""
            status.visibility = if (mine == null) View.VISIBLE else View.GONE
            val reqs = friendInbox.orEmpty().filter { it.code !in prefs.friends }
            if (reqs.isNotEmpty()) {
                list.add(label(tr("Friend requests · {0}", reqs.size)), 4)
                reqs.forEachIndexed { i, q -> requestRow(q, if (i == 0) 8 else 6) }
            }
            if (mine != null) list.add(codeRow(mine), if (list.childCount == 0) 0 else 20)
            val addRow = row()
            val box = field("", tr("Friend's code, like AB12-CD34"))
            addRow.add(box, 0, 0, WRAP_CONTENT, 1f)
            addRow.add(secondary(tr("Add")) {
                val c = Links.cleanCode(box.text.toString())
                if (c == null) toast(tr("A friend code is 8 letters and digits, like AB12-CD34"))
                else if (c == mine) toast(tr("That's your own code"))
                else if (c in prefs.friends) toast(tr("Already in your friends"))
                else addFriend(c) { friendRows = null; render(); loadFriends() }
            }, 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(10) }
            list.add(addRow, 10)
            list.add(label(tr("Your friends") + if (prefs.friends.isNotEmpty()) " · ${prefs.friends.size}" else ""), Gap.SECTION)
            val rows = friendRows
            if (rows == null) { list.add(body(tr("Loading your friends…"), th.muted), 10); list.add(goalCard(), 22); return }
            if (prefs.friends.isEmpty()) { list.add(body(tr("No friends yet. Share your code, or add theirs above."), th.muted), 8); devCard(list, 12) { friendRows = null; render(); loadFriends() }; list.add(goalCard(), 22); return }
            val gone = prefs.friends - rows.map { it.first.code }.toSet()
            rows.sortedByDescending { it.first.xp }.forEachIndexed { i, (pl, best) ->
                val me = pl.code == mine
                boardRow(list, i + 1, pl.name, tr("Player LV {0} · ", pl.level) + (best?.let { tr("best {0} · {1}", it.score, trLabel(it.label)) } ?: tr("no runs yet")),
                    "${pl.xp}", "XP", me = me, profile = pl.public, top = if (i == 0) 10 else 8, dev = pl.dev,
                    onClick = if (me) ({ showTab(Tab.YOU) }) else ({ friendSheet(pl, best) { friendRows = friendRows?.filter { it.first.code != pl.code }; render() } }))
            }
            devCard(list, 12) { friendRows = null; render(); loadFriends() }
            if (gone.isNotEmpty()) list.add(body(tr("Not found: {0}. Check the code with your friend.", gone.joinToString { it.chunked(4).joinToString("-") }), th.muted), 10)
            if (friendFeed.isNotEmpty()) {
                list.add(label(tr("This week")), Gap.SECTION)
                val now = System.currentTimeMillis() / 1000
                friendFeed.take(15).forEach { f ->
                    val r = row().apply { minimumHeight = dp(48); contentDescription = "${f.name} ${feedText(f)}, ${timeAgo(f.at, now)}" }
                    r.add(avatar(f.name, 32), 0, dp(32), dp(32))
                    val t = column().apply { setPadding(dp(10), 0, 0, 0) }
                    t.add(tv("${f.name} ${feedText(f)}", 15f, Fonts.body).apply { maxLines = 2 })
                    t.add(tv(timeAgo(f.at, now), 12f, Fonts.body, th.muted), 2)
                    r.add(t, 0, 0, WRAP_CONTENT, 1f)
                    list.add(r, 6)
                }
            }
            list.add(goalCard(), 22)
        }

        var league: LeagueState? = null
        var leagueFailed = false
        fun loadLeague() {
            if (!prefs.postOnline) return
            Net.league(prefs) { l -> league = l; leagueFailed = l == null; if (showing(6)) render() }
        }

        /** This week's league: your group's table by XP earned this week, the promotion and relegation zones, and once,
         *  how last week ended. */
        fun renderLeague() {
            if (!prefs.postOnline) { status.text = tr("Leagues need global rankings. Turn them on to join one."); return }
            val l = league ?: run { status.text = if (leagueFailed) tr("Can't reach the board ({0}). Try again later.", Net.lastError) else tr("Loading your league…"); return }
            val now = System.currentTimeMillis() / 1000
            // The server names the leagues in English (Bronze to Diamond); the tables know those five.
            fun tier(i: Int) = l.tiers.getOrNull(i)?.let { I18n.text(it) }
            val name = tier(l.tier)
            status.text = if (name != null) tr("{0} league · ends in {1}", name, timeLeft(l.ends, now)) else tr("Ends in {0}", timeLeft(l.ends, now))
            if (l.lastWeek > 0 && prefs.leagueSeen < l.lastWeek) {
                val was = tr("Last week you finished #{0} of {1}.", l.lastRank, l.lastOf)
                val text = when (l.lastMove) {
                    "up" -> tr("{0} Promoted to {1}!", was, tier(l.lastTier) ?: tr("the next league"))
                    "down" -> tr("{0} Down to {1}: win it back this week.", was, tier(l.lastTier) ?: tr("the league below"))
                    else -> tr("{0} You stay in {1}.", was, tier(l.lastTier) ?: name ?: tr("your league"))
                }
                notice(list, tr("League"), text, null, {}) {}
                prefs.leagueSeen = l.lastWeek
            }
            list.add(display(name ?: tr("League"), 34f, th.accent), if (list.childCount == 0) 0 else 14)
            list.add(body(tr("Earn XP in ranked runs this week. The top {0} of your group move up a league and the bottom {1} move down. Groups hold up to 20 players.", l.move, l.move), th.muted), 6)
            if (l.players.isEmpty()) {
                list.add(body(tr("You're not in a group yet. Finish any ranked run this week to join one."), th.muted), 14)
                list.add(primary(tr("Play level {0}", prefs.level)) { startCampaign() }, 14)
                return
            }
            val n = l.players.size
            l.players.forEachIndexed { i, p ->
                if (n >= 5 && i == l.move) list.add(label(tr("↑ Promotion zone above"), th.accent), 10)
                if (n >= 10 && i == n - l.move) list.add(label(tr("↓ Relegation zone below"), Color.rgb(255, 107, 94)), 10)
                boardRow(list, i + 1, p.name, tr("Player LV {0}", p.level), "${p.xp}", "XP", me = p.me, profile = p.code.isNotEmpty(), top = 8, dev = p.dev,
                    onClick = p.code.takeIf { it.isNotEmpty() }?.let { c -> { profileSheet(c) } })
            }
        }

        /** One board: [m] is 0 players, 1 best runs, 2 today's daily cube, 3 this week's challenge. Under a [heading]
         *  it's a section of a tab and leaves the subtitle alone. */
        fun renderBoard(m: Int, heading: String? = null, limit: Int = 50) {
            val online = prefs.postOnline && board != null
            val today = utcDay()
            if (heading != null) list.add(label(heading), if (list.childCount == 0) 0 else 22)
            val runs = when (m) {
                1 -> if (online) board!!.scores else prefs.scores()
                2 -> if (prefs.postOnline) dailyBoard ?: emptyList() else prefs.scores().filter { it.label.startsWith("Daily " + dailyDate(today)) }
                3 -> if (prefs.postOnline) weekBoard ?: emptyList() else prefs.scores().filter { it.label.startsWith("Week of " + dailyDate(weekStart(utcWeek()))) }
                else -> emptyList()
            }
            // Every tab sets its own subtitle, so switching tabs never leaves another tab's line behind.
            if (heading == null) status.text = boardStatus
            val rows: List<Triple<String, String, String>> = if (m == 0) {
                if (online) board!!.players.map { Triple(it.name, tr("Player LV {0}", it.level) + if (it.cleanRuns > 0) (if (it.cleanRuns == 1) tr(" · {0} clean run", it.cleanRuns) else tr(" · {0} clean runs", it.cleanRuns)) else "", tr("{0} XP", it.xp)) }
                else listOf(Triple(prefs.name, tr("Player LV {0} · this device", playerLevel(prefs.xp).first), tr("{0} XP", prefs.xp)))
            } else {
                runs.map { Triple(it.name, "${trLabel(it.label)} · ${modeName(it.difficulty)}", "${it.score}") }
            }
            if (rows.isEmpty()) {
                list.add(body(if (m == 2) tr("Nobody has solved today's cube yet. Be first.") else if (m == 3) tr("Nobody has finished this week's challenge yet.") else tr("No runs on the board yet. Clear a level to be first."), th.muted), 8)
                return
            }
            // The top three stand on a podium on the full boards; the rest, and the Today sections, are rows.
            val unit = if (m == 0) "XP" else tr("points")
            val me = prefs.name
            val profiles = if (m == 0 && online) board!!.players.map { it.code } else runs.map { it.code }
            val devs = if (m == 0 && online) board!!.players.map { it.dev } else runs.map { it.dev }
            /** What row [i] opens: its run, or (on the players board) the player's profile; null when there's neither. */
            fun open(i: Int): (() -> Unit)? {
                val code = profiles.getOrNull(i).orEmpty()
                runs.getOrNull(i)?.let { e -> return { showRunDetails(e, i + 1) } }
                return if (code.isNotEmpty()) ({ profileSheet(code) }) else null
            }
            val start = if (heading == null && rows.size >= 3) {
                podium(list, rows.take(3).mapIndexed { i, (n, _, v) -> Triple(n, v.removeSuffix(" XP"), profiles.getOrNull(i).orEmpty().isNotEmpty()) }, unit) { open(it)?.invoke() }
                3
            } else 0
            rows.take(limit).drop(start).forEachIndexed { k, (name, sub, value) ->
                val i = k + start
                boardRow(list, i + 1, name, sub, value.removeSuffix(" XP"), unit, me = name == me, profile = m == 0 && profiles.getOrNull(i).orEmpty().isNotEmpty(),
                    top = if (k == 0) (if (heading != null) 8 else 12) else 8, dev = devs.getOrNull(i) == true, onClick = open(i))
            }
        }

        render = {
            list.removeAllViews()
            status.setOnClickListener(null); status.isClickable = false; status.visibility = View.VISIBLE
            when (ranksMode) {
                5 -> renderFriends()
                6 -> renderLeague()
                // Today: the day's and the week's shared cube, a top ten each, and the way in if yours is still open.
                2 -> {
                    status.text = tr("The same cubes for everyone") + if (prefs.postOnline) "" else tr(" · this device")
                    val today = utcDay()
                    if (prefs.dailyDone != today) card(list, Glyph.FLAME, tr("Today's cube"), tr("Play it to get on the board"), highlight = true, action = tr("Play"), top = 0) { startDaily() }
                    renderBoard(2, tr("Daily cube · {0}", dayText(today)), 10)
                    renderBoard(3, tr("Weekly challenge · week of {0}", dayText(weekStart(utcWeek()))), 10)
                }
                1 -> renderBoard(1)
                else -> renderBoard(0)
            }
        }

        fun load() {
            action.removeAllViews()
            if (!prefs.postOnline) {
                boardStatus = tr("Global rankings are off. You're seeing this device only.")
                val pitch = column()
                listOf(
                    Triple(Glyph.RANKS, tr("Daily and weekly boards"), tr("The same cube for everyone. See where your taps and time land.")),
                    Triple(Glyph.BADGE, tr("Leagues and friends"), tr("A weekly league of 20 players, and friends to race as ghosts.")),
                    Triple(Glyph.CUBE, tr("The World Cube"), tr("One giant cube every player clears together, live.")),
                ).forEachIndexed { i, (g, name, sub) ->
                    val r = row()
                    r.add(iconPlate(g), 0, dp(40), dp(40))
                    val t = column().apply { setPadding(dp(14), 0, 0, 0) }
                    t.add(title(name)); t.add(tv(sub, 14f, Fonts.body, th.muted).apply { setLineSpacing(0f, 1.2f) }, 2)
                    r.add(t, 0, 0, WRAP_CONTENT, 1f)
                    pitch.add(r, if (i == 0) 6 else 18)
                }
                pitch.add(body(tr("Only your name, level and runs go to the board. No email, no account."), th.muted).apply { textSize = 14f }, 22)
                pitch.add(primary(tr("Turn on global rankings"), Glyph.RANKS) { prefs.postOnline = true; showTab(Tab.RANKS) }, 16)
                action.addView(pitch)
                render(); return
            }
            boardStatus = tr("Loading the board…"); status.text = boardStatus
            Net.daily(utcDay()) { d -> dailyBoard = d; if (showing(2)) render() }
            Net.weekly(utcWeek()) { w -> weekBoard = w; if (showing(2)) render() }
            if (prefs.friendCode == null) Net.me(prefs) { c -> codeError = if (c == null) Net.lastError else null; if (c != null) loadFriends(); if (showing(5)) render() }
            loadFriends()
            loadLeague()
            syncFriends { loadFriends(); if (showing(5)) render() }
            Net.fetch { b ->
                if (scroll.parent == null) return@fetch
                board = b
                if (b == null && Net.noNetwork) {
                    boardStatus = tr("Cubit can't reach the internet. If you're online, the app's network access is probably off: on GrapheneOS, allow the Network permission for Cubit. Showing this device for now.")
                    action.removeAllViews()
                    val btns = column()
                    btns.add(secondary(tr("Open app permissions"), glyph = Glyph.SETTINGS) {
                        startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
                    })
                    btns.add(secondary(tr("Retry"), glyph = Glyph.REPLAY) { load() }, 8)
                    action.addView(btns)
                } else if (b == null) {
                    boardStatus = tr("Can't reach the board ({0}). Showing this device.", Net.lastError)
                    action.removeAllViews(); action.addView(secondary(tr("Retry"), glyph = Glyph.REPLAY) { load() })
                } else boardStatus = if (b.total > b.players.size) tr("Global board · top {0} of {1} players", b.players.size, b.total) else tr("Global board · {0} players", b.total)
                render()
            }
        }

        // Five tabs that fit side by side; the numbers are the modes they show (see ranksMode).
        val tabModes = intArrayOf(2, 6, 5, 0, 1)
        if (ranksMode !in tabModes) ranksMode = 2
        col.add(segmented(listOf(tr("Today"), tr("League"), tr("Friends"), tr("Players"), tr("Best")), tabModes.indexOf(ranksMode)) { ranksMode = tabModes[it]; render() }, 14)
        col.add(status, 12)
        col.add(action, 10)
        col.add(list, 12)
        load()
        return scroll
    }

    // ---------- You ----------

    /** A settings group: a heading over a panel. Returns the panel to fill. */
    private fun section(col: LinearLayout, name: String, first: Boolean = false): LinearLayout {
        col.add(label(name), if (first) 16 else 26)
        val p = column().apply { background = rect(th.panel); setPadding(dp(16), dp(6), dp(16), dp(12)) }
        col.add(p, 8)
        return p
    }

    private fun openUrl(url: String) { runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) } }

    /** You: who you are in Cubit and how far you've come, then every setting, each group on a page of its own. */
    private fun youTab(): View {
        val (scroll, col) = page()
        col.add(header(tr("You")))
        val (lvl, into, need) = playerLevel(prefs.xp)
        val me = column().apply { background = rect(th.panel, stroke = th.hairline); setPadding(dp(16), dp(16), dp(16), dp(16)) }
        val top = row()
        top.add(avatar(prefs.name, 56), 0, dp(56), dp(56))
        val t = column().apply { setPadding(dp(14), 0, dp(8), 0) }
        t.add(display(prefs.name, 28f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        t.add(label(tr("Player level {0}", lvl)), 4)
        top.add(t, 0, 0, WRAP_CONTENT, 1f)
        top.add(secondary(tr("Rename")) { renameSheet() }.apply { minimumHeight = dp(48) }, 0, WRAP_CONTENT)
        me.add(top)
        me.add(xpBar(into.toFloat() / need), 16, MATCH_PARENT, dp(4))
        me.add(label(tr("{0} / {1} XP to level {2}", into, need, lvl + 1)), 8)
        val tiles = row()
        // Short names on the tiles (three share the row); the full ones are what a screen reader says.
        listOf(Triple(tr("Streak"), tr("Daily streak"), prefs.liveStreak(utcDay())), Triple(tr("Cubes"), tr("Cubes cleared"), prefs.solved), Triple(tr("Hints"), tr("Hints"), prefs.hints)).forEachIndexed { i, (k, full, v) ->
            val box = column().apply { background = rect(th.tile, 6); setPadding(dp(12), dp(12), dp(8), dp(12)); contentDescription = "$full: $v" }
            box.add(label(k).apply { maxLines = 1 }); box.add(tv("$v", 24f, Fonts.display).apply { maxLines = 1 }, 6)
            tiles.add(box, 0, 0, WRAP_CONTENT, 1f).let { if (i > 0) (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
        }
        me.add(tiles, 16)
        col.add(me, Gap.ITEM)
        val record = board(col)
        boardLine(record, Glyph.RANKS, tr("Stats"), tr("Wins, times and your daily calendar")) { statsPage() }
        boardLine(record, Glyph.BADGE, tr("Badges"), tr("{0} of {1} earned", prefs.badgesGot, prefs.badges.size)) { badgesPage() }

        col.add(label(tr("Settings")), Gap.SECTION)
        val settings = board(col)
        boardLine(settings, Glyph.CUBE, tr("Look"), if (prefs.ownLook) tr("My look, arrows, grid") else tr("{0} colourway, arrows, grid", th.title)) { lookPage() }
        boardLine(settings, Glyph.DICE, tr("Fun"), if (prefs.allFun) tr("Story, bosses, jokes, how arrows leave") else tr("All off: plain Cubit")) { funPage() }
        boardLine(settings, Glyph.BOLT, tr("Sound and touch"), listOf(tr("Sound") to prefs.sound, tr("music") to prefs.music, tr("vibration") to prefs.haptics)
            .joinToString(" · ") { (n, on) -> if (on) tr("{0} on", n) else tr("{0} off", n) }) { soundPage() }
        boardLine(settings, Glyph.PERSON, tr("Language"), I18n.LANGS.first { it.first == I18n.lang }.second + if (prefs.language == null) tr(" · follows the phone") else "") { languagePage() }
        boardLine(settings, Glyph.BELL, tr("Daily reminder"), if (prefs.streakReminder) tr("On · ") + hourName(prefs.reminderHour) else tr("Off")) { reminderPage() }
        boardLine(settings, Glyph.SCAN, tr("Accessibility"), tr("Stripe, left-handed, high contrast")) { accessPage() }
        boardLine(settings, Glyph.SHIELD, tr("Rankings and privacy"), if (prefs.postOnline) tr("Global rankings on") + (if (prefs.publicProfile) tr(" · public profile") else "") else tr("Rankings off · all stays on this phone")) { privacyPage() }
        boardLine(settings, Glyph.REPLAY, tr("Backup and reset"), tr("Move your progress to another phone")) { backupPage() }
        boardLine(settings, Glyph.MORE, tr("About"), tr("Version {0}, what's new, links", appVersion)) { aboutPage() }
        col.add(label(tr("Cubit")), Gap.SECTION)
        val cubit = board(col)
        boardLine(cubit, Glyph.SHARE, tr("Send feedback"), tr("A bug, an idea or a question")) { feedbackPage() }
        if (BuildConfig.DONATE) boardLine(cubit, Glyph.FLAME, tr("Support Cubit"), tr("Free with no ads. A coffee helps")) { supportPage() }
        col.add(label(tr("Cubit {0} · by Tay März · MIT", appVersion)).apply { gravity = Gravity.CENTER; minHeight = dp(48); contentDescription = tr("Cubit {0} by Tay März, taymaerz.de", appVersion); pressable { openUrl("https://taymaerz.de") } }, 14)
        return scroll
    }

    /** "8 am" in English; the 24-hour clock everywhere else ("20:00"). */
    private fun hourName(h: Int) = if (I18n.lang != "en") "%d:00".format(h) else if (h < 12) tr("{0} am", h) else if (h == 12) tr("noon") else tr("{0} pm", h - 12)

    private fun renameSheet() {
        val c = openSheet()
        c.add(display(tr("Your name"), 30f))
        c.add(body(tr("Up to 16 characters. It's the name on the boards when global rankings are on."), th.muted), 8)
        val box = field(if (prefs.name == "Player") "" else prefs.name, tr("Your name")).apply { filters = arrayOf(android.text.InputFilter.LengthFilter(16)) }
        c.add(box, 14)
        c.add(primary(tr("Save")) { prefs.name = box.text.toString().trim().take(16).ifEmpty { "Player" }; closeSheet(); refresh() }, 14)
        c.add(secondary(tr("Cancel")) { closeSheet() }, 10)
    }

    private fun lookPage() = openPage(tr("Look")) { look ->
        look.add(label(tr("Colourway")), 10)
        var ways = row()
        // The first plate is the player's own look: a tap puts it on once there is one, and it is built on its own page.
        val own = prefs.lookColors?.let { Looks.theme(it) }
        fun plate(t: Theme?, on: Boolean, name: String) = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL; contentDescription = tr("{0} colourway", name) + if (on) tr(", selected") else ""
            addView(FrameLayout(this@MainActivity).apply {
                background = rect(t?.face ?: th.bg, 6).apply { setStroke(dp(3), if (on) th.accent else if (t != null) mix(t.face, t.bg, 0.5f) else th.hairline) }
                addView(IconView(this@MainActivity, Glyph.ARROW, t?.ink ?: th.muted, 24), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(50), dp(50)))
            add(tv(name, 12f, Fonts.label, if (on) th.text else th.muted, caps = true, track = 0.04f).apply { gravity = Gravity.CENTER }, 6, WRAP_CONTENT)
        }
        ways.add(plate(own, prefs.ownLook, tr("My look")).apply {
            contentDescription = tr("My look") + if (prefs.ownLook) tr(", selected") else ""
            pressable { if (own != null && !prefs.ownLook) { prefs.ownLook = true; buildShell() } else myLookPage() }
        }, 0, 0, WRAP_CONTENT, 1f)
        THEMES.forEachIndexed { i, t ->
            if ((i + 1) % 4 == 0) { look.add(ways, 12); ways = row() }
            val on = i == prefs.themeIndex && !prefs.ownLook
            val item = plate(t, on, t.title)
            val plate = item.getChildAt(0)
            val lock = THEME_UNLOCKS[i]?.takeIf { it.name !in prefs.achievements && !on }
            if (t.name == GOLD_THEME && !prefs.goalReached && !on) {
                plate.alpha = 0.35f
                item.contentDescription = tr("{0} colourway, locked. Opens for everyone when Cubit reaches {1} players.", t.title, playerGoal)
                item.pressable { toast(tr("Road to {0}: {1} opens for everyone when Cubit has {2} players. Invite a friend from Ranks → Friends!", playerGoal, t.title, playerGoal)) }
            } else if (lock != null) {
                plate.alpha = 0.35f
                item.contentDescription = tr("{0} colourway, locked. Earn the {1} badge.", t.title, lock.title)
                item.pressable { toast(tr("Earn the \"{0}\" badge to unlock {1}: {2}", lock.title, t.title, lock.blurb)) }
            } else item.pressable { prefs.ownLook = false; prefs.themeIndex = i; buildShell() }
            ways.add(item, 0, 0, WRAP_CONTENT, 1f)
        }
        repeat((4 - (THEMES.size + 1) % 4) % 4) { ways.space(0, 1f) } // keep the last row's plates the same width
        look.add(ways, 12)
        look.add(tv(tr("Faded colourways open as you earn badges."), 13f, Fonts.body, th.muted), 8)
        look.add(secondary(if (own == null) tr("Build my own look") else tr("Change my look"), glyph = Glyph.ARROW) { myLookPage() }, Gap.ITEM)

        look.add(label(tr("Corners")), Gap.SECTION)
        look.add(segmented(listOf(tr("Sharp"), tr("Standard"), tr("Round")), prefs.corners) { prefs.corners = it; Shape.k = Looks.CORNERS[it]; buildShell() }, 10)
        look.add(label(tr("Lettering")), Gap.SECTION)
        look.add(segmented(listOf("Cubit", tr("Phone"), tr("Typewriter"), tr("Serif")), prefs.lettering) { prefs.lettering = it; Fonts.use(this, it); buildShell() }, 10)

        look.add(label(tr("Arrow colour")), Gap.SECTION)
        val ar = row()
        ARROW_COLORS.forEachIndexed { i, ac ->
            val c = if (ac == 0) th.ink else ac
            val sw = FrameLayout(this).apply {
                background = rect(th.face, 6).apply { if (i == prefs.arrowColor) setStroke(dp(3), th.accent) }
                addView(IconView(this@MainActivity, Glyph.ARROW, c, 22), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
                contentDescription = (if (ac == 0) tr("Colourway default") else tr("Arrow colour {0}", i + 1)) + if (i == prefs.arrowColor) tr(", selected") else ""
                pressable { prefs.arrowColor = i; refresh() }
            }
            ar.addView(sw, LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (i > 0) marginStart = dp(6) })
        }
        look.add(ar, 10)

        val thick = flap(2, 18f).apply { setInstant("%02d".format(prefs.thickness)) }
        val tr = row(); tr.add(label(tr("Arrow weight")), 0, 0, WRAP_CONTENT, 1f); tr.add(thick, 0, WRAP_CONTENT)
        look.add(tr, 22)
        look.add(slider(1, 14, prefs.thickness) { prefs.thickness = it; thick.text = "%02d".format(it) }.apply { contentDescription = tr("Arrow weight") }, 4)
        look.add(switchRow(tr("Lines per side"), tr("Colour each face like a transit line so you always know which side you're on."), prefs.tintSides) { prefs.tintSides = it }, 4)
        look.add(switchRow(tr("Side dots"), tr("Faint dice dots on each face. Opposite sides add up to seven."), prefs.sideMarkers) { prefs.sideMarkers = it })
        look.add(switchRow(tr("Grid"), tr("A faint dot on every empty cell, so an arrow's way to the edge is easy to follow."), prefs.gridDots) { prefs.gridDots = it })
        look.add(switchRow(tr("Lighter effects"), tr("Fewer shadows, sparks and pulses, so the game runs smoother on older phones."), prefs.liteEffects) { prefs.liteEffects = it })
        look.add(switchRow(tr("Plain cubes"), tr("Just the arrows and the cube: no bombs, two-way arrows or wormholes. The World Cube stays as it is for everyone."), prefs.plainCubes) { prefs.plainCubes = it })
    }

    private val lookSlots get() = listOf(tr("Background"), tr("Cube"), tr("Arrows"), tr("Accent"), tr("Text"), tr("Panels"))

    /** The player's own colourway: every colour picked by hand, starting from the colourway that was on. */
    private fun myLookPage() {
        if (prefs.lookColors == null) { prefs.lookColors = Looks.of(th); prefs.ownLook = true } // the same colours, now theirs to change
        openPage(tr("My look")) { c ->
            val picked = prefs.lookColors ?: Looks.of(th)
            val shown = Looks.shown(picked)
            c.add(body(tr("Every colour is yours to pick. The corners and the lettering are on the Look page."), th.muted), 6)
            c.add(switchRow(tr("Wear my look"), tr("Off, the colourway you had before is back."), prefs.ownLook) { prefs.ownLook = it; buildShell() }, Gap.ITEM)
            val b = board(c, Gap.ITEM)
            lookSlots.forEachIndexed { i, name ->
                if (i > 0) b.addView(View(this).apply { setBackgroundColor(th.hairline) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { marginStart = dp(56); marginEnd = dp(16) })
                val r = row().apply { setPadding(dp(16), dp(10), dp(14), dp(10)); minimumHeight = dp(56); contentDescription = name + ". " + Looks.hex(picked[i]) }
                r.add(View(this).apply { background = rect(shown[i], 4, stroke = th.hairline) }, 0, dp(24), dp(24))
                r.add(title(name).apply { setPadding(dp(16), 0, dp(12), 0) }, 0, 0, WRAP_CONTENT, 1f)
                r.add(tv(Looks.hex(picked[i]), 14f, Fonts.bodyMedium, th.muted).apply { setPadding(0, 0, dp(10), 0) }, 0, WRAP_CONTENT)
                r.add(IconView(this, Glyph.CHEVRON, th.muted, 18), 0, WRAP_CONTENT)
                r.pressable { colourSheet(i) }
                b.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            val nudged = lookSlots.filterIndexed { i, _ -> picked[i] != shown[i] }
            if (nudged.isNotEmpty()) c.add(detail(tr("Shown a little lighter or darker than you picked, so everything stays readable: {0}.", nudged.joinToString(", ")), 4), Gap.ITEM)
            c.add(secondary(tr("Start from a colourway"), glyph = Glyph.REPLAY) { startFromSheet() }, Gap.BLOCK)

            c.add(label(tr("Pass it on")), Gap.SECTION)
            c.add(body(tr("A look is a short code: colours, corners and lettering. Anyone with Cubit can wear yours."), th.muted), 8)
            c.add(secondary(tr("Share my look"), glyph = Glyph.SHARE) {
                val code = Looks.encode(Look(picked, prefs.corners, prefs.lettering))
                shareText(tr("My Cubit look. Open the link on a phone with Cubit, or paste it under You → Look → My look:") + "\n${Links.WEB}?look=$code", tr("Share my look"))
            }, Gap.ITEM)
            val code = field("", tr("A look code or link")).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
            val line = row()
            line.add(code, 0, 0, WRAP_CONTENT, 1f)
            line.add(tv(tr("Wear it"), 15f, Fonts.label, th.text, caps = true, track = 0.05f).apply {
                gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0); minHeight = dp(52); background = rect(th.panel, stroke = th.hairline)
                pressable { Looks.decode(code.text.toString())?.let { tryLook(it) } ?: toast(tr("That isn't a look code")) }
            }, 0, WRAP_CONTENT)
            (line.getChildAt(1).layoutParams as LinearLayout.LayoutParams).marginStart = dp(8)
            c.add(line, Gap.ITEM)
        }
    }

    /** One colour of the look, picked on a square and a hue bar or typed as hex, with the look redrawn as it changes. */
    private fun colourSheet(slot: Int) {
        val picked = (prefs.lookColors ?: Looks.of(th)).copyOf()
        val c = openSheet()
        c.add(display(lookSlots[slot], 30f))
        val preview = LookPreview(this, picked, tr("Level {0}", 12), tr("Play"), tr("Free the pink arrow"))
        c.add(preview, Gap.ITEM, MATCH_PARENT, dp(108))
        val hex = field(Looks.hex(picked[slot]), "#RRGGBB").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(android.text.InputFilter.LengthFilter(7)); contentDescription = tr("Colour as hex")
        }
        val picker = ColorPicker(this, picked[slot], th.hairline) { col ->
            picked[slot] = col; preview.colors = picked
            if (!hex.hasFocus()) hex.setText(Looks.hex(col))
        }.apply { contentDescription = tr("Colour picker. The field under it takes the colour as hex.") }
        hex.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (!hex.hasFocus()) return
                Looks.parseHex(s.toString())?.let { picked[slot] = it; picker.color = it; preview.colors = picked }
            }
        })
        c.add(picker, 14)
        c.add(hex, Gap.ITEM)
        c.add(primary(tr("Use this colour"), Glyph.CHECK) { prefs.lookColors = picked; prefs.ownLook = true; buildShell() }, Gap.BLOCK)
    }

    /** The colourways the player has open, to copy one's colours as a starting point. */
    private fun startFromSheet() {
        val c = openSheet()
        c.add(display(tr("Start from"), 30f))
        c.add(body(tr("Your look takes this colourway's colours. Your own are replaced."), th.muted), 8)
        val open = THEMES.filterIndexed { i, t -> (THEME_UNLOCKS[i]?.name?.let { it in prefs.achievements } ?: true) && (t.name != GOLD_THEME || prefs.goalReached) }
        var line = row()
        open.forEachIndexed { i, t ->
            if (i % 4 == 0 && i > 0) { c.add(line, Gap.ITEM); line = row() }
            val item = column().apply { gravity = Gravity.CENTER_HORIZONTAL; contentDescription = tr("{0} colourway", t.title) }
            item.addView(FrameLayout(this).apply {
                background = rect(t.face, 6).apply { setStroke(dp(3), mix(t.face, t.bg, 0.5f)) }
                addView(IconView(this@MainActivity, Glyph.ARROW, t.ink, 24), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(50), dp(50)))
            item.add(tv(t.title, 12f, Fonts.label, th.muted, caps = true, track = 0.04f).apply { gravity = Gravity.CENTER }, 6, WRAP_CONTENT)
            item.pressable { prefs.lookColors = Looks.of(t); prefs.ownLook = true; buildShell() }
            line.add(item, 0, 0, WRAP_CONTENT, 1f)
        }
        repeat((4 - open.size % 4) % 4) { line.space(0, 1f) }
        c.add(line, if (open.size > 4) Gap.ITEM else Gap.BLOCK)
    }

    /** A look from a link or a pasted code, shown before it is put on. */
    private fun tryLook(look: Look) {
        val c = openSheet()
        c.add(display(tr("Wear this look?"), 30f))
        c.add(LookPreview(this, look.colors, tr("Level {0}", 12), tr("Play"), tr("Free the pink arrow")), Gap.ITEM, MATCH_PARENT, dp(108))
        c.add(body(if (prefs.lookColors != null) tr("It takes the place of your own look. The colourways stay as they are.") else tr("It becomes your own look. The colourways stay as they are."), th.muted), Gap.ITEM)
        c.add(primary(tr("Wear it"), Glyph.CHECK) {
            prefs.lookColors = look.colors; prefs.ownLook = true; prefs.corners = look.corners; prefs.lettering = look.font
            Shape.k = Looks.CORNERS[prefs.corners]; Fonts.use(this, prefs.lettering)
            buildShell()
        }, Gap.BLOCK)
        c.add(secondary(tr("Not now")) { closeSheet() }, Gap.ITEM)
    }

    private fun soundPage() = openPage(tr("Sound and touch")) { feel ->
        feel.add(switchRow(tr("Sound effects"), tr("Swooshes, bumps, flap boards and the fanfare when the pink arrow gets out."), prefs.sound) { prefs.sound = it; Sfx.enabled = it }, 4)
        feel.add(switchRow(tr("Music"), tr("A quiet loop under the menus and a slightly busier one while you play."), prefs.music) { prefs.music = it; Music.enabled = it })
        val volFlap = flap(3, 18f).apply { setInstant("%3d".format(prefs.musicVolume)) }
        val volRow = row(); volRow.add(label(tr("Music volume")), 0, 0, WRAP_CONTENT, 1f); volRow.add(volFlap, 0, WRAP_CONTENT)
        feel.add(volRow, 12)
        feel.add(slider(0, 100, prefs.musicVolume) { prefs.musicVolume = it; Music.level = it / 100f; volFlap.text = "%3d".format(it) }.apply { contentDescription = tr("Music volume") }, 4)
        feel.add(switchRow(tr("Vibration"), tr("Taps, slides, bumps and the win, felt as well as heard."), prefs.haptics) { prefs.haptics = it; Haptics.enabled = it })
    }

    /** Switches the daily reminder, asking Android for leave to notify when it goes on. */
    private fun setReminder(on: Boolean) {
        prefs.streakReminder = on
        if (on && android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        ReminderReceiver.schedule(this, on)
    }

    /** One of the languages Cubit speaks (I18n.LANGS), or whatever the phone is set to if Cubit speaks it. */
    private fun languagePage() = openPage(tr("Language")) { c ->
        c.add(body(tr("The names of other players, their cubes and the changelog stay as they were written."), th.muted), 6)
        val list = board(c, Gap.BLOCK)
        fun choose(code: String?) {
            if (prefs.language == code) return
            prefs.language = code
            I18n.init(this); Fun.init(this); splash = Fun.line("splash")
            TodayWidget.refresh(this); ReminderReceiver.schedule(this, prefs.streakReminder)
            recreate() // every screen is built again, in the new language
        }
        val system = I18n.pick(null, I18n.system(this))
        boardLine(list, if (prefs.language == null) Glyph.CHECK else Glyph.NONE, tr("Follow the phone"), I18n.LANGS.first { it.first == system }.second) { choose(null) }
        I18n.LANGS.forEach { (code, name) -> boardLine(list, if (prefs.language == code) Glyph.CHECK else Glyph.NONE, name) { choose(code) } }
    }

    private fun reminderPage() = openPage(tr("Daily reminder")) { c ->
        c.add(body(tr("One notification a day at the time you pick, only if today's cube isn't solved yet, with your streak if you have one. Nothing else, ever."), th.muted), 6)
        val hours = segmented(REMINDER_HOURS.map { hourName(it) }, REMINDER_HOURS.indexOf(prefs.reminderHour).coerceAtLeast(0)) { i ->
            prefs.reminderHour = REMINDER_HOURS[i]; ReminderReceiver.schedule(this, prefs.streakReminder)
        }
        val when_ = label(tr("Remind me at"))
        fun paint(on: Boolean) { hours.visibility = if (on) View.VISIBLE else View.GONE; when_.visibility = hours.visibility }
        c.add(switchRow(tr("Remind me"), (if (prefs.liveStreak(utcDay()) == 1) tr("Your streak is {0} day right now.", prefs.liveStreak(utcDay())) else tr("Your streak is {0} days right now.", prefs.liveStreak(utcDay()))), prefs.streakReminder) { on -> setReminder(on); paint(on) }, 8)
        c.add(when_, 14); c.add(hours, 8)
        paint(prefs.streakReminder)
    }

    private fun accessPage() = openPage(tr("Accessibility")) { access ->
        access.add(switchRow(tr("Mark the pink arrow"), tr("A stripe down the target, so it stands out without relying on colour."), prefs.markTarget) { prefs.markTarget = it }, 4)
        access.add(switchRow(tr("Left-handed"), tr("Mirror the in-game controls: close on the right, the camera button on the left."), prefs.leftHanded) { prefs.leftHanded = it })
        access.add(switchRow(tr("Careful taps"), tr("The first tap on an arrow only shows its way out. Tap it again to send it, so a slip of the finger never costs a life."), prefs.carefulTaps) { prefs.carefulTaps = it })
        val contrast = THEMES.indexOfFirst { it.name == "Contrast" }
        access.add(switchRow(tr("High contrast"), tr("The Contrast colourway: black and white, with line colours that stay distinct for colour-blind players."), prefs.themeIndex == contrast && !prefs.ownLook) {
            // The stripe marks the target without relying on pink, which matters most for colour-blind players.
            prefs.ownLook = false; prefs.themeIndex = if (it) contrast else 0; if (it) prefs.markTarget = true; buildShell()
        })
        access.add(body(tr("Arrow weight in Look goes up to 14 for small screens. Cubit also follows the system's font size and its Remove animations setting."), th.muted), 10)
    }

    /** What leaves this phone, all in one place, with the policy and the way to have it deleted. */
    private fun privacyPage() = openPage(tr("Rankings and privacy")) { c ->
        c.add(body(tr("Cubit works fully offline: no account, no email, no ads, no trackers. What leaves this phone is what you switch on here."), th.muted), 6)
        c.add(switchRow(tr("Global rankings"), tr("Post your name, level and runs to the shared Cubit board: daily boards, leagues, friends, community cubes and the World Cube."), prefs.postOnline) {
            prefs.postOnline = it
            if (!it && prefs.publicProfile) { prefs.publicProfile = false; Net.setProfile(prefs, false) } // no board, no public page
            handler.post { if (pages.lastOrNull()?.name == tr("Rankings and privacy")) refresh() }
        }, 8)
        c.add(switchRow(tr("Public profile"), tr("A page anyone with your link can see: name, level, badges, streak and best runs. Off takes it down."), prefs.publicProfile) { on ->
            prefs.publicProfile = on
            if (on) prefs.postOnline = true
            Net.setProfile(prefs, on) { res -> if (res == null) toast(tr("Couldn't reach the board ({0}). Try the switch again later.", Net.lastError)) }
            handler.post { if (pages.lastOrNull()?.name == tr("Rankings and privacy")) refresh() }
        })
        if (prefs.publicProfile) c.add(secondary(tr("Share my profile"), glyph = Glyph.SHARE) {
            fun share(code: String) = shareText(tr("My Cubit profile: {0}?c={1}", Links.PROFILE, code), tr("Share your profile"))
            prefs.friendCode?.let { share(it) } ?: Net.me(prefs) { code -> if (code != null) share(code) else toast(tr("Couldn't reach the board ({0})", Net.lastError)) }
        }, 6)
        c.add(switchRow(tr("Send crash reports"), tr("If Cubit crashes, send what went wrong (app and Android version, phone model, the error), with nothing that identifies you. Only while global rankings are on."), prefs.crashReports) {
            prefs.crashReports = it
        }, 4)
        c.add(switchRow(tr("Count what I switch off"), tr("About once a week, add this phone to a count of which parts of You → Fun are off, so Cubit can learn what people like. No name, no code. Only while global rankings are on."), prefs.countHabits) {
            prefs.countHabits = it
        }, 4)
        c.add(body(tr("One thing asks the network by itself: a daily check for a new version. It sends nothing about you, and You → About switches it off."), th.muted), Gap.ITEM)
        c.add(label(tr("Your data")), Gap.SECTION)
        c.add(secondary(tr("Privacy policy"), glyph = Glyph.ARROW) { openUrl("https://taynotfound.github.io/cubit/privacy.html") }, Gap.ITEM)
        c.add(secondary(tr("Delete my data from the board"), glyph = Glyph.ARROW) { openUrl("https://taynotfound.github.io/cubit/delete.html") }, Gap.ITEM)
        c.add(body(tr("Switching global rankings off stops anything new being sent. The delete page tells you how to have what's already on the board removed."), th.muted), Gap.ITEM)
    }

    private fun backupPage() = openPage(tr("Backup and reset")) { c ->
        c.add(body(tr("A backup holds your progress, settings and your place on the board. Keep it private."), th.muted), 6)
        c.add(secondary(tr("Save a backup file"), glyph = Glyph.SHARE) { saveBackupFile() }, Gap.BLOCK)
        c.add(secondary(tr("Copy a backup code"), glyph = Glyph.SHARE) {
            val code = prefs.backup()
            (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText(tr("Cubit backup"), code))
            toast(tr("Backup code copied. Keep it private: it also moves your place on the board."))
        }, 10)
        c.add(secondary(tr("Restore a backup"), glyph = Glyph.REPLAY) { restoreSheet() }, 10)
        c.add(label(tr("Start over")), Gap.SECTION)
        c.add(secondary(tr("Reset progress"), Color.rgb(255, 107, 94)) {
            confirm(tr("Reset progress?"), tr("Your level, XP, hints, badges, streak and local scores will be wiped. Settings and your global board entry stay."), tr("Cancel"), tr("Reset")) {
                closeSheet(); prefs.resetProgress(); toast(tr("Progress reset")); showTab(Tab.YOU)
            }
        }, 10)
    }

    private fun aboutPage() = openPage(tr("About")) { about ->
        val vr = row().apply { minimumHeight = dp(48) }
        vr.add(title(tr("Version")).apply { setTextColor(th.muted) }, 0, 0, WRAP_CONTENT, 1f)
        vr.add(tv(appVersion, 22f, Fonts.display), 0, WRAP_CONTENT)
        about.add(vr, 6)
        about.add(body(tr("No ads, ever. Made by one person."), th.muted), 2)
        val updateBox = column()
        about.add(updateBox, Gap.BLOCK)
        fun checkButton() {
            updateBox.removeAllViews()
            updateBox.add(secondary(tr("Check for updates"), glyph = Glyph.REPLAY) {
                updateBox.removeAllViews(); updateBox.add(body(tr("Checking {0}…", StoreUpdates.STORE), th.muted))
                StoreUpdates.latest(this) { latest ->
                    if (updateBox.parent == null) return@latest
                    updateBox.removeAllViews()
                    when {
                        latest == null -> { updateBox.add(body(tr("Couldn't reach {0}. Check your connection, or Cubit's Network permission.", StoreUpdates.STORE), th.muted)); checkAgain(updateBox) { checkButton() } }
                        StoreUpdates.newer(latest, appVersion) -> {
                            prefs.latestVersion = latest
                            updateBox.add(body(StoreUpdates.detail(latest), th.text))
                            updateBox.add(primary(StoreUpdates.button(latest), Glyph.ARROW) { StoreUpdates.open(this) }, Gap.ITEM)
                            StoreUpdates.WHATS_NEW?.let { url -> updateBox.add(secondary(tr("What's new")) { openUrl(url) }, Gap.ITEM) }
                        }
                        else -> { updateBox.add(body(tr("You're on the latest version."), th.muted)); checkAgain(updateBox) { checkButton() } }
                    }
                }
            })
        }
        checkButton()
        about.add(switchRow(tr("Check automatically"), tr("Once a day, ask {0} for a newer version and show a small card on the Play screen.", StoreUpdates.STORE), prefs.autoUpdate) { prefs.autoUpdate = it }, 4)
        about.add(label(tr("Cubit")), Gap.SECTION)
        val links = board(about)
        boardLine(links, null, tr("What's new in {0}", appVersion)) { whatsNewSheet() }
        boardLine(links, null, tr("Website")) { openUrl("https://taynotfound.github.io/cubit/") }
        boardLine(links, null, tr("Made by Tay März")) { openUrl("https://taymaerz.de") }
        if (prefs.friendCode != DEV_CODE && DEV_CODE !in prefs.friends)
            boardLine(links, null, tr("Add {0} as a friend", DEV_NAME)) { addFriend(DEV_CODE) { refresh() } }
        boardLine(links, null, tr("Source code and licences")) { openUrl("https://github.com/taynotfound/cubit") }
        boardLine(links, null, tr("Changelog")) { openUrl("https://github.com/taynotfound/cubit/blob/main/CHANGELOG.md") }
        boardLine(links, null, tr("Privacy policy")) { openUrl("https://taynotfound.github.io/cubit/privacy.html") }
        // A store listing doesn't point at another store, so the Play build leaves F-Droid out.
        if (BuildConfig.FLAVOR == "play") boardLine(links, null, tr("Rate Cubit on Google Play")) { ratePage() }
        else boardLine(links, null, tr("Cubit on F-Droid")) { openUrl("https://f-droid.org/en/packages/de.taymaerz.cubit/") }
        // The clone build says what it is, so two Cubits on one phone can be told apart from the inside too.
        if (BuildConfig.FLAVOR == "clone") about.add(detail(tr("This is the clone build ({0}). It keeps its own progress next to another Cubit on this phone; Backup and reset moves progress between the two.", BuildConfig.APPLICATION_ID), 6), Gap.ITEM)
        // Google Play doesn't allow links to outside payments (tips included), so the Play build leaves this out.
        if (BuildConfig.DONATE) boardLine(links, null, tr("Support Cubit")) { supportPage() }
    }

    // ---------- feedback and support ----------

    /** The board's news (a poll, what the Support page says) for [use]: what was fetched last at once, if anything, and
     *  again if a fresh copy differs. With global rankings off nothing is fetched. */
    private fun withNews(use: (org.json.JSONObject) -> Unit) {
        val old = prefs.news
        old?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }?.let(use)
        if (prefs.postOnline) Net.news { s ->
            if (s == null) return@news
            prefs.newsDay = utcDay()
            if (s != old) { prefs.news = s; use(org.json.JSONObject(s)) }
        }
    }

    private fun supportPage() = openPage(tr("Support Cubit")) { c ->
        c.add(body(tr("Cubit is free with no ads. If you enjoy it, you can chip in. It keeps the leaderboard server running."), th.muted), 6)
        val cost = column(); c.add(cost)
        val links = row()
        links.add(secondary("Ko-fi", glyph = Glyph.FLAME) { openUrl(KOFI) }, 0, 0, WRAP_CONTENT, 1f)
        links.add(secondary(tr("Sponsors"), glyph = Glyph.BADGE) { openUrl("https://github.com/sponsors/taynotfound") }, 0, 0, WRAP_CONTENT, 1f)
            .let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(12) }
        c.add(links, Gap.BLOCK)
        if (!prefs.koFiOff) { val stop = column(); c.add(stop, Gap.ITEM); koFiStops(stop) }
        val names = column(); c.add(names)
        withNews { n ->
            cost.removeAllViews(); names.removeAllViews()
            costLine(n)?.let { cost.add(body(it), Gap.ITEM) }
            val who = n.optJSONObject("support")?.optJSONArray("supporters")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            if (who.isNotEmpty()) {
                names.add(label(tr("Supporters")), Gap.SECTION)
                names.add(body(who.joinToString(" · ")), Gap.ITEM)
                names.add(detail(tr("They chipped in and agreed to be named. Thank you!"), 3), Gap.ITEM)
            }
        }
    }

    /** What the server costs and how many coffees that is, once the admin page has both. */
    private fun costLine(news: org.json.JSONObject?): String? {
        val s = news?.optJSONObject("support") ?: return null
        val cost = s.optString("cost"); val n = s.optInt("coffees")
        return if (cost.isEmpty() || n < 2) null else tr("The server costs {0} a month. {1} coffees cover it.", cost, n)
    }

    /** "I've chipped in" and "Don't ask again" in [box]. Both end the asks; the box then says so. */
    private fun koFiStops(box: LinearLayout) {
        fun stop(says: String) { prefs.koFiOff = true; box.removeAllViews(); box.add(body(says, th.accent)) }
        val r = plates()
        r.addView(plate(tr("I've chipped in"), false) { stop(tr("Thank you! You keep Cubit running.")) })
        r.addView(plate(tr("Don't ask again"), false) { stop(tr("OK, no more asks. It stays under You → Support Cubit.")) })
        box.add(r)
    }

    /** The message being written, kept while the page is redrawn or left. */
    private var draftKind = "idea"
    private var draftText = ""
    private var draftContact = ""

    private fun feedbackPage() = openPage(tr("Send feedback")) { c ->
        feedbackForm(c) { toast(tr("Thanks! Your message arrived.")); closePage() }
        pollBox(c)
    }

    private fun feedbackSheet() {
        val c = openSheet()
        c.add(display(tr("Send feedback"), 30f))
        feedbackForm(c) { toast(tr("Thanks! Your message arrived.")); closeSheet() }
        c.add(secondary(tr("Cancel")) { closeSheet() }, 10)
    }

    /** What it is, the message, a contact if a reply is wanted, and exactly what else goes along. */
    private fun feedbackForm(c: LinearLayout, sent: () -> Unit) {
        c.add(body(tr("It goes straight to the one person who makes Cubit."), th.muted), 6)
        val kinds = plates()
        fun build() {
            kinds.removeAllViews()
            listOf("bug" to tr("Bug"), "idea" to tr("Idea"), "other" to tr("Other")).forEach { (k, name) -> kinds.addView(plate(name, draftKind == k) { draftKind = k; build() }) }
        }
        build()
        c.add(kinds, Gap.BLOCK)
        fun EditText.keep(max: Int, set: (String) -> Unit) {
            filters = arrayOf(android.text.InputFilter.LengthFilter(max))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable) = set(s.toString())
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
            })
        }
        val text = field(draftText, tr("What happened, or what would make Cubit better?")).apply {
            isSingleLine = false
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 4; maxLines = 8; gravity = Gravity.TOP or Gravity.START; setPadding(dp(14), dp(14), dp(14), dp(14))
            keep(1000) { draftText = it }
        }
        c.add(text, Gap.ITEM)
        val contact = field(draftContact, tr("Email or Discord, only if you want a reply")).apply { inputType = InputType.TYPE_CLASS_TEXT; keep(100) { draftContact = it } }
        c.add(contact, Gap.ITEM)
        val model = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".take(60)
        c.add(detail(tr("Sent with it: Cubit {0}, Android {1}, {2} and your language. No name, friend code or progress.", appVersion, android.os.Build.VERSION.RELEASE, model), 6), Gap.ITEM)
        var busy = false
        lateinit var go: View
        go = primary(tr("Send")) {
            if (busy) return@primary
            if (draftText.isBlank()) { toast(tr("Write a few words first.")); return@primary }
            busy = true; go.alpha = 0.5f
            val what = draftText
            Net.feedback(draftKind, what, draftContact, model) { why ->
                busy = false; go.alpha = 1f
                if (why != null) longToast(tr("Couldn't send it ({0}). Your text is still here.", why))
                else {
                    if (draftText == what) { draftText = ""; draftContact = "" }
                    if (go.isAttachedToWindow) sent() else toast(tr("Thanks! Your message arrived."))
                }
            }
        }
        c.add(go, Gap.BLOCK)
    }

    /** The open poll, if there is one this player hasn't answered. Its words come from the admin page as they are. */
    private fun pollBox(c: LinearLayout) {
        val box = column(); c.add(box)
        withNews { n ->
            box.removeAllViews()
            val p = n.optJSONObject("poll") ?: return@withNews
            val id = p.optString("id"); val opts = p.optJSONArray("options") ?: return@withNews
            if (id == prefs.pollDone || !prefs.postOnline) return@withNews
            box.add(label(tr("Your vote"), th.accent), Gap.SECTION)
            box.add(body(p.optString("question")), 8)
            for (i in 0 until opts.length()) box.add(secondary(opts.optString(i)) {
                prefs.pollDone = id
                box.removeAllViews(); box.add(body(tr("Thanks, that helps!"), th.accent), Gap.SECTION)
                Net.pollVote(id, i) { why -> if (why != null) { prefs.pollDone = null; toast(tr("Couldn't reach the board ({0})", why)) } }
            }, 10)
        }
    }

    private fun ratePage() = openUrl("https://play.google.com/store/apps/details?id=${BuildConfig.APPLICATION_ID}")

    /** The one thing this result sheet asks, if anything (see [Asks]), as a small plate under the notes. [proud]: the
     *  headline when the win was something special. */
    private fun askBox(won: Boolean, level: Int?, proud: String? = null): View? {
        if (tutorial || lesson != null) return null
        val today = utcDay()
        val ask = Asks.pick(prefs.askState, AskRound(won, prefs.solved, proud != null, level, prefs.postOnline, BuildConfig.DONATE, rate = BuildConfig.FLAVOR == "play"), today, Random.nextFloat()) ?: return null
        prefs.asked(ask, today, level)
        val box = column().apply { background = rect(th.bg, stroke = th.hairline); setPadding(dp(14), dp(12), dp(14), dp(14)) }
        fun choices(vararg names: String, pick: (Int) -> Unit) = plates().also { r -> names.forEachIndexed { i, n -> r.addView(plate(n, false) { pick(i + 1) }) } }
        when (ask) {
            Ask.KOFI -> {
                box.add(label(proud ?: tr("{0} wins!", prefs.solved), th.accent))
                box.add(tv(tr("Cubit is free with no ads. If you're enjoying it, a coffee keeps the server running."), 15f, Fonts.body).apply { setLineSpacing(0f, 1.3f) }, 6)
                costLine(prefs.news?.let { runCatching { org.json.JSONObject(it) }.getOrNull() })?.let { box.add(detail(it, 3), 6) }
                box.add(secondary("Ko-fi", glyph = Glyph.FLAME) { openUrl(KOFI) }, Gap.ITEM)
                val stop = column(); box.add(stop, 8); koFiStops(stop)
            }
            Ask.RATE -> {
                box.add(label(proud ?: tr("{0} wins!", prefs.solved), th.accent))
                box.add(tv(tr("A rating on Google Play helps other people find Cubit."), 15f, Fonts.body).apply { setLineSpacing(0f, 1.3f) }, 6)
                box.add(secondary(tr("Rate Cubit on Google Play"), glyph = Glyph.BADGE) { prefs.koFiOff = true; ratePage() }, Gap.ITEM)
                box.add(secondary(tr("Don't ask again")) { prefs.koFiOff = true; box.visibility = View.GONE }, 8)
            }
            Ask.MOOD -> {
                box.add(label(tr("How's Cubit so far?"), th.accent))
                box.add(choices(tr("Love it"), tr("It's OK"), tr("Not for me")) { m ->
                    Net.mood(m)
                    box.removeAllViews()
                    box.add(label(tr("Thanks! Anything to add?"), th.accent))
                    box.add(secondary(tr("Send feedback")) { feedbackSheet() }, 10)
                    if (m == 1 && BuildConfig.FLAVOR != "play") box.add(secondary(tr("Star Cubit on GitHub"), glyph = Glyph.BADGE) { openUrl("https://github.com/taynotfound/cubit") }, 8)
                }, 10)
            }
            Ask.LEVEL -> {
                box.add(label(tr("How hard was level {0}?", level), th.accent))
                box.add(choices(tr("Too easy"), tr("Just right"), tr("Too hard")) { v ->
                    Net.levelVote(level!!, v, won)
                    box.removeAllViews(); box.add(label(tr("Thanks, that helps!"), th.accent))
                }, 10)
            }
        }
        return box
    }

    /** Restore a [Prefs.backup] (another phone, or before a reinstall) from a backup file or a pasted code, and replace
     *  everything here with it. */
    private fun restoreSheet() {
        val c = openSheet()
        c.add(display(tr("Restore a backup"), 30f))
        c.add(body(tr("Everything on this phone (progress, settings and your place on the board) is replaced by the backup."), th.muted), 8)
        c.add(primary(tr("Open a backup file"), Glyph.ARROW) { openBackupFile() }, 16)
        c.add(label(tr("Or paste a backup code")), 24)
        val box = field("", tr("Paste the code ({0}…)", BACKUP_PREFIX)).apply {
            // Not single-line: Android 14 and later cut a single-line field off at 5,000 characters, and a backup with
            // a full board of saved runs is well over 100,000. No suggestions either, so the keyboard doesn't try to
            // spell-check it.
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf()
            maxLines = 4; gravity = Gravity.TOP or Gravity.START
            setPadding(dp(14), dp(14), dp(14), dp(14))
            if (android.os.Build.VERSION.SDK_INT >= 23) { breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE; hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE }
        }
        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString()
            ?.takeIf { it.contains(BACKUP_PREFIX) }?.let { box.setText(it) }
        c.add(box, 8)
        c.add(secondary(tr("Restore from the code")) { restoreFrom(box.text.toString(), fromFile = false) }, 12)
        c.add(secondary(tr("Cancel")) { closeSheet() }, 10)
    }

    /** Restores [text] (a pasted code or a backup file's contents), or says what's wrong with it. */
    private fun restoreFrom(text: String, fromFile: Boolean) {
        when (prefs.restore(text)) {
            Restored.DONE -> { toast(tr("Restored")); closeSheet(); recreate() }
            Restored.CUT_SHORT -> longToast(
                if (fromFile) tr("That backup file stops part-way. Save a new one on the old phone.")
                else tr("That code stops part-way: only {0} characters of it came through. Copy all of it again, or use a backup file.", "%,d".format(text.trim().length)))
            Restored.UNREADABLE -> longToast(
                if (fromFile) tr("That file isn't a Cubit backup. Use a file made with Save a backup file.")
                else tr("That code doesn't read. Copy it again, all of it, or use a backup file."))
        }
    }

    /** Saves [Prefs.backup] to a file the player picks (Downloads, a cloud drive, …), for moving to a new phone. A file
     *  carries a backup of any size, where a long code can trip up the clipboard or a mail app. */
    private fun saveBackupFile() {
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val pick = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("text/plain").putExtra(android.content.Intent.EXTRA_TITLE, tr("Cubit backup {0}.txt", day))
        runCatching { startActivityForResult(pick, REQ_SAVE_BACKUP) }.onFailure { toast(tr("No file app to save to here. Copy a backup code instead.")) }
    }

    private fun openBackupFile() {
        val pick = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(android.content.Intent.EXTRA_MIME_TYPES, arrayOf("text/*", "application/octet-stream"))
        runCatching { startActivityForResult(pick, REQ_OPEN_BACKUP) }.onFailure { toast(tr("No file app to open from here. Paste the code instead.")) }
    }

    @Deprecated("Activity's own result API; Cubit has no AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        // Off the main thread: a file on a cloud drive may have to download first.
        when (requestCode) {
            REQ_SAVE_BACKUP -> {
                val code = prefs.backup()
                Thread {
                    // "wt" truncates; a few providers only take "w", which is as good for the new, empty file.
                    val ok = runCatching { (runCatching { contentResolver.openOutputStream(uri, "wt") }.getOrNull() ?: contentResolver.openOutputStream(uri, "w"))!!
                        .use { it.write(code.toByteArray()) } }.isSuccess
                    runOnUiThread { if (ok) toast(tr("Backup saved. Keep it private: it also moves your place on the board.")) else longToast(tr("Couldn't save the backup there. Try another place.")) }
                }.start()
            }
            REQ_OPEN_BACKUP -> Thread {
                val text = runCatching { contentResolver.openInputStream(uri)!!.use { readCapped(it, MAX_BACKUP_BYTES) } }.getOrNull()
                runOnUiThread { if (text == null) longToast(tr("Couldn't open that file.")) else restoreFrom(text, fromFile = true) }
            }.start()
        }
    }

    /** At most [max] bytes of [input] as text: a backup is a few hundred kilobytes, so anything far bigger isn't one. */
    private fun readCapped(input: java.io.InputStream, max: Int): String {
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16 * 1024)
        while (out.size() < max) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n) }
        return out.toString("UTF-8")
    }

    /** Once after each update: this version's notes from the bundled changelog. */
    private fun maybeWhatsNew() {
        if (prefs.seenVersion == appVersion) return
        if (!prefs.onboarded || gameLayer != null || worldLayer != null) return
        // A friend link is waiting for its answer: the notes come up on the next start instead of closing the question.
        if (root.findViewWithTag<View>("friendLink") != null) return
        // The same for a page of the story, when the Play shortcut opened Cubit.
        if (root.findViewWithTag<View>("ahead") != null) return
        val since = prefs.seenVersion
        prefs.seenVersion = appVersion
        whatsNewSheet(since)
    }

    /** "What's new" at a glance: the changelog's headlines, some with a little cube, each unfolding its details on a tap.
     *  A quiet word about Ko-fi at the end. */
    /** [since]: the version last seen, to show everything newer (from About: just this version's notes). */
    private fun whatsNewSheet(since: String? = appVersion) {
        val md = runCatching { assets.open("CHANGELOG.md").bufferedReader().use { it.readText() } }.getOrNull() ?: return
        val sections = (if (since == appVersion) listOf(appVersion to whatsNew(md, appVersion)) else whatsNewSince(md, appVersion, since))
            .map { (v, notes) -> v to if (BuildConfig.DONATE) notes else withoutKoFi(notes) }.filter { it.second.isNotEmpty() }
        if (sections.isEmpty()) return
        val lines = sections.flatMap { it.second }
        val heads = lines.mapNotNull { l -> changeHeadline(l)?.let { l to it } }.take(6)
        val rest = lines - heads.map { it.first }.toSet()
        val c = openSheet()
        c.add(label(tr("Cubit {0}", appVersion), th.accent))
        c.add(display(tr("What's new"), 34f), 6)
        var cubes = 0
        heads.forEach { (_, h) -> newsRow(c, h.title, h.detail, h.cube?.takeIf { cubes < 3 }?.let { newsCube(it) }?.also { cubes++ }) }
        if (rest.isNotEmpty()) newsRow(c, if (heads.isEmpty()) tr("Small fixes") else tr("Everything else"), rest.joinToString("\n\n") { withoutTags(it) }, null, open = heads.isEmpty())
        pollBox(c)
        c.add(primary(tr("Got it")) { closeSheet() }, 22)
        // The nudge: one line and a small button, at the very end, after everything new.
        if (!BuildConfig.DONATE || prefs.koFiOff) return
        c.add(body(tr("Cubit is made by one person and stays free, with no ads. If it brightens your day, a coffee keeps the board running."), th.muted), 22)
        c.add(secondary("Ko-fi", glyph = Glyph.FLAME) { openUrl(KOFI) }, 10)
    }

    /** One thing that's new: a cube if it has one, its headline, and the details once tapped. */
    private fun newsRow(c: LinearLayout, title: String, detail: String, cube: View?, open: Boolean = false) {
        val r = row().apply { minimumHeight = dp(48); gravity = Gravity.CENTER_VERTICAL }
        if (cube != null) r.add(cube, 0, dp(84), dp(84))
        r.add(tv(title, 18f, Fonts.bodyMedium), 0, 0, WRAP_CONTENT, 1f).let { if (cube != null) (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(12) }
        c.add(r, if (cube != null) 8 else 4)
        if (detail.isEmpty()) return
        val more = body("", th.muted).apply { text = boldMarks(detail); visibility = if (open) View.VISIBLE else View.GONE }
        c.add(more, 2)
        val arrow = IconView(this, Glyph.CHEVRON, th.muted, 18).apply { rotation = if (open) 270f else 90f }
        r.add(arrow, 0, WRAP_CONTENT)
        r.pressable { val show = more.visibility != View.VISIBLE; more.visibility = if (show) View.VISIBLE else View.GONE; arrow.rotation = if (show) 270f else 90f }
        cube?.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_UP) r.performClick(); true } // the cube takes touches itself
    }

    /** A little turning cube for [newsRow], drawn live in the player's own colours: a [Lesson]'s or a [Form]'s. */
    private fun newsCube(key: String): View? {
        val l = Lesson.entries.firstOrNull { it.name == key }
        val s = l?.spec ?: Form.of(key)?.spec(0) ?: return null
        val gv = GameView(this).apply { applyStyle(this); transparent = true; markTarget = false; inputEnabled = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        bg.execute { val p = PuzzleCache.get(s).let { l?.build(it) ?: it }; handler.post { gv.load(p); gv.inputEnabled = false; gv.autoSpin = true } }
        return gv
    }

    /** **Bold** in changelog lines, as real bold. */
    private fun boldMarks(s: String): CharSequence {
        val out = android.text.SpannableStringBuilder()
        s.split("**").forEachIndexed { i, part ->
            val at = out.length; out.append(part)
            if (i % 2 == 1) out.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at, out.length, 0)
        }
        return out
    }

    private fun checkAgain(box: LinearLayout, again: () -> Unit) { box.add(secondary(tr("Check again"), glyph = Glyph.REPLAY) { again() }, 10) }

    private val appVersion by lazy { runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?" }

    // ---------- first launch ----------

    /**
     * Once, right after the tutorial: a name, and the one real question (rankings). Mode, sound and the rest have
     * sensible defaults and live under You, so a newcomer has played a cube before being asked anything. [then] runs
     * when it's answered.
     */
    private fun showSetup(then: () -> Unit = {}) {
        if (root.findViewWithTag<View>("welcome") != null) return
        val scrim = FrameLayout(this).apply { tag = "welcome"; setBackgroundColor(withAlpha(Color.BLACK, 170)); isClickable = true }
        val sheet = column().apply { background = rect(th.panel, 10); setPadding(dp(22), dp(24), dp(22), dp(22)) }
        val sign = flap(7, 30f)
        sheet.add(sign, 0, WRAP_CONTENT)
        sheet.add(display(tr("What should we call you?"), 30f), 18)
        val name = field(if (prefs.name == "Player") "" else prefs.name, tr("Your name")).apply { filters = arrayOf(android.text.InputFilter.LengthFilter(16)) }
        sheet.add(name, 12)
        sheet.add(title(tr("Join the global rankings?")), 24)
        sheet.add(body(tr("Daily boards, a weekly league, friends and the World Cube. Your name, level and runs go to the shared Cubit board. No account, no email, and you can switch it off any time under You."), th.muted), 8)
        fun finish(online: Boolean) {
            name.text.toString().trim().take(16).takeIf { it.isNotEmpty() }?.let { prefs.name = it }
            prefs.postOnline = online; prefs.onboarded = true; prefs.seenVersion = appVersion // new players don't need "What's new"
            (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(name.windowToken, 0)
            scrim.animate().alpha(0f).setDuration(180).withEndAction { root.removeView(scrim); then() }.start()
        }
        sheet.add(primary(tr("Join rankings"), Glyph.RANKS) { finish(true) }, 18)
        sheet.add(secondary(tr("Play offline")) { finish(false) }, 10)
        // Before joining, so a player with a backup doesn't first make a second account on the board just to get past this.
        sheet.add(body(tr("Played on another phone? Bring your progress and your place on the board."), th.muted), 24)
        sheet.add(secondary(tr("Restore a backup"), glyph = Glyph.REPLAY) { restoreSheet() }, 10)
        sheet.add(tv(tr("Privacy policy"), 13f, Fonts.label, th.muted, caps = true, track = 0.06f).apply {
            gravity = Gravity.CENTER; minHeight = dp(48); pressable { openUrl("https://taynotfound.github.io/cubit/privacy.html") }
        }, 2)
        scrim.addView(ScrollView(this).apply { addView(sheet) },
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(side(), 0, side(), dp(12)) })
        root.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (motionEnabled()) { sheet.translationY = dp(60).toFloat(); sheet.alpha = 0f; sheet.animate().translationY(0f).alpha(1f).setDuration(320).setInterpolator(DecelerateInterpolator(2.5f)).start() }
        sign.setInstant("       ")
        handler.postDelayed({ sign.text = tr("WELCOME") }, 250)
    }

    /** A mode as a board or a saved run names it ("Easy"), in the player's language. */
    private fun modeName(difficulty: String) = if (difficulty == Difficulty.CLEAN.label) tr("Clean mode") else tr(difficulty)

    /** A tapped leaderboard run, laid out like the result sheet. */
    private fun showRunDetails(e: ScoreEntry, rank: Int) {
        root.findViewWithTag<View>("details")?.let { root.removeView(it) }
        val scrim = FrameLayout(this).apply { tag = "details"; setBackgroundColor(withAlpha(Color.BLACK, 150)); isClickable = true }
        val c = column().apply { background = rect(th.panel, 10); setPadding(dp(22), dp(24), dp(22), dp(22)); isClickable = true } // taps on the sheet itself don't close it
        val head = row()
        head.add(display(e.name, 32f), 0, 0, WRAP_CONTENT, 1f)
        head.add(FlapView(this, 3, 22f, if (rank <= 3) th.accent else th.tile, if (rank <= 3) th.onAccent else th.text, true).apply { haptics = false; setInstant("#%d".format(rank.coerceAtMost(99))) }, 0, WRAP_CONTENT)
        c.add(head)
        val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(e.time))
        c.add(label(listOfNotNull(trLabel(e.label), modeName(e.difficulty), e.playerLevel.takeIf { it > 0 }?.let { tr("Player LV {0}", it) }).joinToString("  ·  ")), 8)
        c.add(body(date, th.muted), 4)
        val secs = (e.ms / 1000).toInt()
        val rows = buildList {
            add(tr("Score") to (6 to "%d".format(e.score.coerceAtMost(999999))))
            if (e.ms > 0) add(tr("Time") to (5 to "%02d:%02d".format(secs / 60 % 100, secs % 60)))
            if (e.size > 0) add(tr("Cube") to (5 to "%02d×%02d".format(e.size, e.size)))
            if (e.arrows > 0) add(tr("Arrows cleared") to (3 to "%d".format(e.arrows.coerceAtMost(999))))
            if (e.ms > 0) add(tr("Mistakes") to (2 to if (e.mistakes == 0) "0" else "%d".format(e.mistakes.coerceAtMost(99))))
        }
        val flaps = rows.map { (name, v) ->
            val f = flap(v.first, 24f, right = true).apply { setInstant("") }
            val r = row().apply { minimumHeight = dp(48) }
            r.add(title(name).apply { setTextColor(th.muted) }, 0, 0, WRAP_CONTENT, 1f); r.add(f, 0, WRAP_CONTENT)
            c.add(r, 6)
            f to v.second
        }
        if (e.ms > 0) {
            // Runs from before 1.12 could use powerups; they still say so.
            if (e.powerups.isNotEmpty()) { c.add(title(tr("Powerups")).apply { setTextColor(th.muted) }, 12); c.add(body(e.powerups.joinToString(" · ") { tr(it) }), 4) }
            if (e.mistakes == 0) c.add(label(tr("Perfect run"), th.accent), 10)
        } else c.add(body(tr("This run was saved before Cubit kept run details."), th.muted), 12)
        val who = "${e.name} · ${trLabel(e.label)}"
        when {
            e.spec != null && e.moves.isNotEmpty() -> c.add(primary(tr("Watch replay"), Glyph.REPLAY) { showReplay(e.spec, e.moves, who, e.label.endsWith("full clear")) }, 18)
            e.run.isNotEmpty() -> c.add(primary(tr("Watch replay"), Glyph.REPLAY) {
                Net.replay(e.run) { r -> if (r == null) toast(tr("No replay for this run. Runs keep their taps from this version on.")) else showReplay(r.first, r.second, who, r.third) }
            }, 18)
        }
        if (e.code.isNotEmpty()) c.add(secondary(tr("{0}'s profile", e.name), glyph = Glyph.RANKS) { root.removeView(scrim); profileSheet(e.code) }, 10)
        c.add(secondary(tr("Close")) { root.removeView(scrim) }, 10)
        scrim.setOnClickListener { root.removeView(scrim) }
        scrim.addView(ScrollView(this).apply { addView(c) }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(side(), 0, side(), dp(12)) })
        root.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (motionEnabled()) { c.translationY = dp(80).toFloat(); c.animate().translationY(0f).setDuration(320).setInterpolator(DecelerateInterpolator(2.5f)).start() }
        flaps.forEachIndexed { i, (f, txt) -> handler.postDelayed({ f.text = txt }, 200L + i * 160L) }
    }

    private val replayToken = Any()

    /** Plays a run's recorded taps back on its own cube. Long pauses are cut to 1.5 s so replays stay watchable. */
    private fun showReplay(s: LevelSpec, mv: List<LongArray>, title: String, full: Boolean = false) {
        if (!PuzzleCache.has(s)) { whenBuilt(s) { showReplay(s, mv, title, full) }; return } // someone else's big cube: build it off the main thread
        closeReplay()
        val layer = FrameLayout(this).apply { tag = "replay"; setBackgroundColor(th.bg); isClickable = true }
        val gv = GameView(this).apply {
            applyStyle(this); load(PuzzleCache.get(s).forPlay()); inputEnabled = false; pinkLast = full; chromeY = dp(144).toFloat()
            listener = object : GameView.Listener {
                override fun onArrowRemoved(left: Int, total: Int) = Sfx.slide()
                override fun onMistake() = Sfx.bump()
                override fun onTargetFreed() = Sfx.win()
                override fun onTap(arrow: Int) {}
            }
        }
        layer.addView(gv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val bar = row().apply { setBackgroundColor(th.panel); setPadding(dp(10), dp(10), dp(10), dp(10)) }
        bar.add(iconButton(Glyph.CLOSE, tr("Close replay")) { closeReplay() }, 0, dp(48), dp(48))
        val tb = column().apply { setPadding(dp(14), 0, dp(8), 0) }
        tb.add(label(tr("Replay"))); tb.add(tv(title, 17f, Fonts.bodyMedium), 4)
        bar.add(tb, 0, 0, WRAP_CONTENT, 1f)
        bar.add(iconButton(Glyph.SHARE, tr("Share as a clip")) { shareClip(s, mv, full, title, tr("A solve in Cubit · {0}\n{1}", title, Links.WEB)) }, 0, dp(48), dp(48))
        bar.add(iconButton(Glyph.REPLAY, tr("Watch again")) { showReplay(s, mv, title, full) }, 0, dp(48), dp(48)).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
        layer.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        // Transport: play/pause, speed, and a scrub bar over the taps. Seeking rebuilds the cube up to that tap.
        var at = 0; var paused = false; var speed = 1
        val controls = column().apply { setBackgroundColor(th.panel); setPadding(dp(16), dp(8), dp(16), dp(16)) }
        val scrub = SeekBar(this).apply {
            max = mv.size; minimumHeight = dp(48); contentDescription = tr("Replay position")
            progressTintList = ColorStateList.valueOf(th.accent); thumbTintList = ColorStateList.valueOf(th.accent)
            progressBackgroundTintList = ColorStateList.valueOf(th.hairline)
        }
        lateinit var step: Runnable
        fun schedule(delay: Long) { handler.removeCallbacksAndMessages(replayToken); if (!paused && at < mv.size) handler.postAtTime(step, replayToken, SystemClock.uptimeMillis() + delay / speed) }
        val pauseBtn = secondary(tr("Pause")) {}
        fun paintPause() { (pauseBtn.getChildAt(pauseBtn.childCount - 1) as? TextView)?.text = if (paused || at >= mv.size) tr("PLAY") else tr("PAUSE") }
        step = Runnable {
            val a = mv[at][0].toInt()
            when {
                a >= 0 -> gv.playTap(a)
                a == UNDO_TAP -> gv.undoLast()
                a == Powerup.SCAN.code -> gv.scan()
                a <= TWIST_TAP && a > TWIST_TAP - 6 -> gv.twist(TWIST_TAP - a) // Twist runs: the face turns as it did
            }
            at++; scrub.progress = at
            if (at < mv.size) schedule((mv[at][1] - mv[at - 1][1]).coerceIn(0L, 1500L)) else paintPause() // long pauses cut to 1.5 s
        }
        pauseBtn.setOnClickListener {
            Sfx.click()
            if (at >= mv.size) { showReplay(s, mv, title, full); return@setOnClickListener } // finished: play from the top
            paused = !paused; paintPause(); schedule(300)
        }
        val speedBtn = secondary("1×") {}
        speedBtn.setOnClickListener { Sfx.click(); speed = if (speed == 1) 2 else 1; (speedBtn.getChildAt(speedBtn.childCount - 1) as? TextView)?.text = "$speed×"; schedule(300) }
        scrub.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                handler.removeCallbacksAndMessages(replayToken)
                gv.load(PuzzleCache.get(s).forPlay()); gv.inputEnabled = false; gv.applyInstant(mv.take(p)); gv.settle()
                at = p; paintPause()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) { schedule(400) }
        })
        controls.add(scrub)
        val btns = row()
        btns.add(pauseBtn, 0, 0, WRAP_CONTENT, 1f)
        btns.add(speedBtn, 0, dp(96)).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(10) }
        controls.add(btns, 4)
        layer.addView(controls, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        root.addView(layer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (mv.isNotEmpty()) schedule(900 + mv[0][1].coerceIn(0L, 1500L))
    }

    private fun closeReplay() {
        handler.removeCallbacksAndMessages(replayToken)
        root.findViewWithTag<View>("replay")?.let { root.removeView(it) }
    }

    /** A 4:5 card with the cube as it was left and the run's numbers, handed to the system share sheet. */
    private fun shareCard(line: String, score: Int, secs: Int, cleared: Int, perfect: Boolean, taps: Int, mistakes: Int) {
        // Draw the level as it started, not the emptied cube left after the win.
        val gv = GameView(this).apply { applyStyle(this); glass = diff == Difficulty.CLEAN; markTarget = prefs.markTarget; load(PuzzleCache.get(spec)); inputEnabled = false; settle() }
        gv.measure(View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY))
        gv.layout(0, 0, 900, 900)
        val w = 1080; val h = 1350
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawColor(th.bg)
        if (gv.width > 0 && gv.height > 0) {
            val snap = android.graphics.Bitmap.createBitmap(gv.width, gv.height, android.graphics.Bitmap.Config.ARGB_8888)
            gv.draw(android.graphics.Canvas(snap))
            val side = minOf(gv.width, gv.height)
            val sx = (gv.width - side) / 2; val sy = (gv.height - side) / 2
            c.drawBitmap(snap, android.graphics.Rect(sx, sy, sx + side, sy + side), android.graphics.Rect(90, 250, 990, 1150), null)
        }
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        fun text(s: String, x: Float, y: Float, size: Float, color: Int, face: Typeface, align: android.graphics.Paint.Align = android.graphics.Paint.Align.LEFT) {
            p.textSize = size; p.color = color; p.typeface = face; p.textAlign = align; p.letterSpacing = 0.02f; c.drawText(s.caps(), x, y, p)
        }
        p.color = th.accent; c.drawRect(90f, 90f, 130f, 130f, p)
        text(tr("Cubit"), 150f, 130f, 64f, th.text, Fonts.display)
        text(line, 90f, 210f, 40f, th.muted, Fonts.label)
        text("%d".format(score), 90f, 1265f, 120f, th.accent, Fonts.display)
        text(tr("points"), 90f, 1305f, 32f, th.muted, Fonts.label)
        text(tr("%02d:%02d · %d arrows").format(secs / 60 % 100, secs % 60, cleared), 990f, 1225f, 44f, th.text, Fonts.label, android.graphics.Paint.Align.RIGHT)
        text(if (perfect) tr("Perfect run") else prefs.name, 990f, 1285f, 40f, if (perfect) PINK else th.muted, Fonts.label, android.graphics.Paint.Align.RIGHT)
        // The friend code turns a shared picture into an invite: anyone who sees it can add you.
        prefs.friendCode?.let { text(tr("Add me · {0}", fmtCode(it)), 990f, 130f, 34f, th.muted, Fonts.label, android.graphics.Paint.Align.RIGHT) }
        val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
        java.io.File(dir, "cubit-run.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val uri = android.net.Uri.parse("content://${ShareProvider.AUTHORITY}/cubit-run.png")
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "image/png"; putExtra(android.content.Intent.EXTRA_STREAM, uri)
            // A link anyone can open: in the app on Android, or straight in the browser (play.html) anywhere else.
            val link = dailyDay?.let { "${Links.WEB}?daily=$it" } ?: weekNo?.let { "${Links.WEB}?week=$it" }
                ?: if (spec.form.isNotEmpty()) Links.WEB else "${Links.WEB}?c=${Links.challengePayload(Challenge(spec, roundFull, diff, prefs.name, moves))}"
            val head = dailyDay?.let { tr("Cubit daily #{0}", it - FIRST_DAILY + 1) } ?: weekNo?.let { tr("Cubit weekly #{0}", it - utcWeek(FIRST_DAILY) + 1) }
                ?: tr("Cubit · {0}", line)
            putExtra(android.content.Intent.EXTRA_TEXT, withFriendCode(resultText(head, roundFull, taps, par, diff.lives, livesLeft, mistakes, secs, score,
                if (dailyDay != null) prefs.dailyStreak else 0, link), prefs.friendCode?.let { fmtCode(it) }))
            clipData = android.content.ClipData.newRawUri(tr("Cubit run"), uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(android.content.Intent.createChooser(send, tr("Share your run")))
    }

    /** A clip is being drawn: one at a time. */
    private var clipBusy = false

    /**
     * Shares a solve as a short looping clip (a GIF): the arrows leave in the order they were tapped, at an even beat
     * (ClipPlan), seen through the player's camera. [cams] is where the camera was at each tap, as the round just
     * played recorded it; without it (a replay from a board, a saved run) the camera does what a player has to do
     * and turns to each arrow that isn't in view. Drawn off screen on a clock of its own, on a thread of its own,
     * with the colours picked from every eighth frame first (Gif.palette).
     */
    private fun shareClip(s: LevelSpec, mv: List<LongArray>, full: Boolean, line: String, text: String, cams: List<FloatArray>? = null) {
        if (clipBusy || mv.isEmpty()) return
        if (!PuzzleCache.has(s)) { whenBuilt(s) { shareClip(s, mv, full, line, text, cams) }; return }
        clipBusy = true
        toast(tr("Making the clip…"))
        val size = 400; val foot = 56; val w = size; val h = size + foot
        var t = 0L
        fun cube() = GameView(this).apply {
            applyStyle(this); clock = { t }; transparent = true; markTarget = prefs.markTarget
            load(PuzzleCache.get(s).forPlay()); inputEnabled = false; pinkLast = full; settle()
            measure(View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)); layout(0, 0, size, size)
        }
        val views = listOf(cube(), cube()) // one to find the colours, one to draw the clip
        val bg = th.bg; val panel = th.panel; val accent = th.accent; val ink = th.text; val muted = th.muted
        val frames = ClipPlan.frames(mv.size)
        Thread {
            val file = runCatching {
                val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(bmp)
                val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                /** Plays the clip on [gv], handing every frame that [wanted] to [each]. */
                fun run(gv: GameView, wanted: (Int) -> Boolean, each: (IntArray, Int) -> Unit) {
                    var done = 0
                    val px = IntArray(w * h)
                    // The camera glides from where it was at the last tap ([from], at frame [since]) to where the
                    // next tap needs it ([to]), and is there on the frame that tap is played.
                    var from = gv.pose(); var since = -1
                    fun aim(): FloatArray {
                        val a = mv[done][0].toInt()
                        return cams?.get(done) ?: if (a < 0 || gv.demoSees(a)) from else gv.lookPose(a)
                    }
                    var to = aim()
                    for (f in 0 until frames) {
                        t = 1000L + f * ClipPlan.FRAME_MS
                        val upTo = ClipPlan.tapsBy(f, mv.size)
                        if (done < mv.size) {
                            var due = f; while (ClipPlan.tapsBy(due, mv.size) <= done) due++
                            val k = if (due <= since) 1f else ((f - since).toFloat() / (due - since)).coerceIn(0f, 1f)
                            gv.setPose(from, to, k * k * (3f - 2f * k))
                        } else gv.spinBy(0.03f) // solved: a slow turn to show the cube off
                        while (done < upTo) {
                            val a = mv[done++][0].toInt()
                            when {
                                a >= 0 -> gv.playTap(a)
                                a == UNDO_TAP -> gv.undoLast()
                                a <= TWIST_TAP && a > TWIST_TAP - 6 -> gv.twist(TWIST_TAP - a, show = false)
                            }
                            from = gv.pose(); since = f
                            if (done < mv.size) to = aim()
                        }
                        if (!wanted(f)) continue
                        c.drawColor(bg); gv.draw(c)
                        p.color = panel; c.drawRect(0f, size.toFloat(), w.toFloat(), h.toFloat(), p)
                        p.color = accent; c.drawRect(16f, size + 20f, 32f, size + 36f, p)
                        p.letterSpacing = 0.02f
                        p.color = ink; p.typeface = Fonts.display; p.textSize = 24f; p.textAlign = android.graphics.Paint.Align.LEFT; c.drawText("CUBIT", 42f, size + 37f, p)
                        p.color = muted; p.typeface = Fonts.label; p.textSize = 15f; p.textAlign = android.graphics.Paint.Align.RIGHT
                        c.drawText(android.text.TextUtils.ellipsize(line.caps(), android.text.TextPaint(p), 250f, android.text.TextUtils.TruncateAt.END).toString(), w - 16f, size + 34f, p)
                        bmp.getPixels(px, 0, w, 0, 0, w, h)
                        each(px, f)
                    }
                }
                val samples = ArrayList<IntArray>()
                run(views[0], { it % 8 == 0 || it == frames - 1 }) { px, _ -> samples.add(px.copyOf()) }
                val out = java.io.File(java.io.File(cacheDir, "share").apply { mkdirs() }, "cubit-solve.gif")
                out.outputStream().buffered().use { o ->
                    val gif = Gif(o, w, h, Gif.palette(samples), ClipPlan.FRAME_MS)
                    samples.clear()
                    // The last frame stays a moment before the loop starts over.
                    run(views[1], { true }) { px, f -> gif.frame(px, if (f == frames - 1) 1500 else ClipPlan.FRAME_MS) }
                    gif.finish()
                }
                out
            }.getOrNull()
            handler.post {
                clipBusy = false
                if (isFinishing || isDestroyed) return@post
                if (file == null) { toast(tr("Couldn't make the clip")); return@post }
                val uri = android.net.Uri.parse("content://${ShareProvider.AUTHORITY}/${file.name}")
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "image/gif"; putExtra(android.content.Intent.EXTRA_STREAM, uri); putExtra(android.content.Intent.EXTRA_TEXT, text)
                    clipData = android.content.ClipData.newRawUri(tr("Cubit solve"), uri)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(android.content.Intent.createChooser(send, tr("Share the clip")))
            }
        }.apply { priority = Thread.MIN_PRIORITY }.start()
    }

    // ---------- game ----------

    private fun applyStyle(g: GameView) {
        g.theme = th; g.tintSides = prefs.tintSides; g.sideMarkers = prefs.sideMarkers
        g.arrowColor = prefs.arrowColor; g.thickness = prefs.thickness; g.gridDots = prefs.gridDots; g.lite = prefs.liteEffects; g.carefulTaps = prefs.carefulTaps
        g.exitStyle = prefs.exitStyle; g.moustache = season() == Season.APRIL
    }

    /** Leaves endless and the archive behind: every way into a round but those two starts here. */
    private fun plainRound() { replayLevel = null; endless = -1; archiveDay = null; endlessDay = null; endlessId = null; adventRun = null; seriesRun = null; speed = null; lesson = null; lessonAhead = false; communityRun = null }

    /** The community cube being played, and whether it's its maker's playtest. Played exactly as published (Plain
     *  cubes doesn't strip its special arrows), so the board knows which cube it was. */
    private var communityRun: Pair<String, Boolean>? = null

    private fun startCommunity(s: LevelSpec, title: String, playtest: Boolean) {
        plainRound(); communityRun = title to playtest
        freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = null
        startRound(s, (if (playtest) "Playtest · " else "Community · ") + title)
    }

    /** Plays an advent door; the first time, its cube is picked from the candidates off the main thread. */
    private var unwrapping = false

    private fun startAdvent(year: Int, door: Int) {
        val k = prefs.adventPick(year, door)
        if (k < 0) {
            if (unwrapping) return // a second tap while the door is still being picked
            unwrapping = true
            val at = screenNo
            toast(tr("Unwrapping door {0}…", door))
            bg.execute {
                val best = (0 until Advent.CANDIDATES).maxBy { Advent.depthScore(generate(Advent.candidate(year, door, it))) }
                // Not over a level that was started in the meantime.
                handler.post { unwrapping = false; prefs.setAdventPick(year, door, best); if (screenNo == at && gameLayer == null) startAdvent(year, door) }
            }
            return
        }
        plainRound(); freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = null
        adventRun = year to door
        startRound(Advent.candidate(year, door, k), "Advent door $door")
    }

    /** 24 doors in a 4-wide grid: done, open (today's is lit) and still shut. */
    private fun adventPage() {
        val (year, open) = Advent.season(utcDay()) ?: return
        openPage(tr("Advent calendar")) { c ->
            val done = prefs.adventDoors(year)
            c.add(body(tr("One cube a day from 1 to 24 December, picked by Cubit from 8 it built for each door: the one with the pink arrow buried deepest. Missed doors stay open until 6 January. Open all 24 for a badge and the Holly colourway."), th.muted), 6)
            c.add(label(tr("{0} of {1} done", done.size, Advent.DOORS)), Gap.BLOCK)
            var line: LinearLayout? = null
            for (d in 1..Advent.DOORS) {
                if ((d - 1) % 4 == 0) { line = row(); c.add(line, 8) }
                val isDone = d in done; val isOpen = d <= open
                val cell = column().apply {
                    gravity = Gravity.CENTER; minimumHeight = dp(64)
                    background = rect(if (isDone) th.accent else th.tile, stroke = if (d == open && !isDone) th.accent else if (isOpen) th.hairline else 0)
                    alpha = if (isOpen) 1f else 0.4f
                    contentDescription = tr("Door {0}, ", d) + if (isDone) tr("done") else if (isOpen) tr("open") else tr("opens on {0} December", d)
                }
                cell.add(tv("$d", 24f, Fonts.display, if (isDone) th.onAccent else th.text).apply { gravity = Gravity.CENTER }, 0, WRAP_CONTENT)
                cell.add(tv(if (isDone) tr("DONE") else if (isOpen) tr("OPEN") else tr("{0} DEC", d), 10f, Fonts.label, if (isDone) th.onAccent else th.muted, caps = true, track = 0.08f).apply { gravity = Gravity.CENTER }, 2, WRAP_CONTENT)
                if (isOpen) cell.pressable { startAdvent(year, d) }
                line!!.add(cell, 0, 0, WRAP_CONTENT, 1f).let { if ((d - 1) % 4 > 0) (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
            }
        }
    }

    /** This month's ten cubes in two rows of five: done, open (the newest is lit) and still to come. */
    private fun seriesPage() {
        val m = Series.on(utcDay()) ?: return
        openPage(tr("{0} series", m.title)) { c ->
            val done = prefs.seriesDone(m.id)
            c.add(body(tr("{0}. {1} Ten cubes, a new one every three days, the same for everyone. Finish all ten this month for the {2} stamp, two hints and a streak freeze.", m.kind.title, m.kind.about, m.title), th.muted), 6)
            c.add(label(tr("{0} of {1} done", done.size, Series.CUBES)), Gap.BLOCK)
            var line: LinearLayout? = null
            for (i in 1..Series.CUBES) {
                if ((i - 1) % 5 == 0) { line = row(); c.add(line, if (i == 1) Gap.ITEM else 8) }
                val isDone = i in done; val isOpen = i <= m.open
                val spec = Series.spec(m.id, m.kind, i)
                val cell = column().apply {
                    gravity = Gravity.CENTER; minimumHeight = dp(72)
                    background = rect(if (isDone) th.accent else th.tile, stroke = if (i == m.open && !isDone) th.accent else if (isOpen) th.hairline else 0)
                    alpha = if (isOpen) 1f else 0.4f
                    contentDescription = tr("Cube {0}, {1} by {2}, ", i, spec.n, spec.n) + if (isDone) tr("done") else if (isOpen) tr("open") else tr("opens on {0} {1}", Series.opensOn(i), m.title)
                }
                cell.add(tv("$i", 24f, Fonts.display, if (isDone) th.onAccent else th.text).apply { gravity = Gravity.CENTER }, 0, WRAP_CONTENT)
                cell.add(tv(if (isDone) tr("Done") else if (isOpen) "${spec.n}×${spec.n}" else I18n.date("${Series.opensOn(i)} ${m.name.take(3)}"), 10f, Fonts.label, if (isDone) th.onAccent else th.muted, caps = true, track = 0.08f).apply { gravity = Gravity.CENTER }, 2, WRAP_CONTENT)
                if (isOpen) cell.pressable { startSeries(m, i) }
                line!!.add(cell, 0, 0, WRAP_CONTENT, 1f).let { if ((i - 1) % 5 > 0) (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
            }
            val stamps = prefs.seriesStamps.size
            c.add(label(tr("Stamps")), Gap.SECTION)
            c.add(body(if (stamps == 0) tr("No stamps yet. A finished month earns one, and the first earns the Full set badge.")
                else (if (stamps == 1) tr("{0} month finished so far.", stamps) else tr("{0} months finished so far.", stamps)), th.muted), 8)
        }
    }

    private fun endlessLabel(k: Int) = (if (endlessDay != null) "Daily endless " else "Endless ") + (k + 1)

    /** A new endless run. Ranked ones get their seed (and id) from the server, which then counts the cubes; offline
     *  ones pick their own. A daily one has the day's seed either way, so it's the same cubes for everyone. */
    private fun startEndless(daily: Boolean = false) {
        freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = null; archiveDay = null
        endless = 0; carryLives = -1; carryBonus = 0; endlessId = null; communityRun = null; adventRun = null; seriesRun = null; speed = null; lesson = null
        endlessDay = if (daily) utcDay() else null
        endlessSeed = if (daily) dailyEndlessSeed(utcDay()) else Random.nextLong()
        if (!prefs.postOnline) { startRound(endlessSpec(endlessSeed, 0), endlessLabel(0)); return }
        toast(tr("Starting your endless run…"))
        // Start once the server answers, unless the player has since started or left a level. This also runs from the
        // "Endless over" sheet, where the lost level is still on screen, so it can't wait for the game layer to be gone.
        val at = screenNo
        Net.endlessStart(prefs, daily) { r ->
            if (screenNo != at || endless != 0) return@endlessStart
            if (r != null) { endlessId = r.first; endlessSeed = r.second } // the server's seed, so it can check every cube
            startRound(endlessSpec(endlessSeed, 0), endlessLabel(0))
        }
    }

    /** Between endless cubes: pick one thing to take into the next. Over the cube just cleared, or as a sheet of its
     *  own when a run saved between cubes is picked up again. */
    private fun endlessShop() {
        val o = hud?.sheet
        val c = if (o == null) openSheet() else column().apply { background = rect(th.panel, 10); setPadding(dp(22), dp(24), dp(22), dp(22)) }
        c.add(display(tr("Pick one for cube {0}", endless + 1), 30f))
        c.add(body(tr("It lasts for the next cube only, except the hint, which you keep."), th.muted), 8)
        fun next() { closeSheet(); replaceSaved = true; startRound(endlessSpec(endlessSeed, endless), endlessLabel(endless)) } // the saved run is this one
        if (diff.lives > 0) c.add(primary(tr("+1 life ({0} in all)", livesLeft + 1), Glyph.LIFE) { carryLives = livesLeft + 1; next() }, 18)
        if (diff.secPerArrow > 0) c.add(secondary(tr("+15 seconds on the clock"), glyph = Glyph.FREEZE) { carryLives = livesLeft; carryBonus = 15; next() }, 10)
        c.add(secondary(tr("+1 hint (you have {0})", prefs.hints), glyph = Glyph.HINT) { carryLives = livesLeft; prefs.hints = prefs.hints + 1; next() }, 10)
        if (o == null) return
        o.removeAllViews()
        o.addView(ScrollView(this).apply { addView(c) }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(side(), 0, side(), dp(12)) })
        o.visibility = View.VISIBLE
    }
    private fun startArchive(d: Int) {
        // plainRound() also forgets the last endless run's id: with it still set, this cube was sent to the board as
        // that run's next cube and never verified.
        plainRound(); freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = null; archiveDay = d
        startRound(dailySpec(d), "Daily ${dailyDate(d)}")
    }

    private fun startCampaign() {
        val l = if (demoOn) null else Lesson.due(prefs.level, prefs.lessonsMet, prefs.plainCubes, prefs.difficulty == Difficulty.HYDRA)
        if (l == null) { beforeLevel { playCampaign() }; return }
        val c = openSheet().apply { tag = "ahead" }
        c.add(label(tr("New arrows"), th.accent))
        c.add(display(l.title, 32f), 6)
        c.add(body(l.about), 12)
        c.add(body(tr("A short practice cube first, then level {0}. No lives, no time limit.", prefs.level), th.muted), 12)
        c.add(primary(tr("Play the practice cube")) { closeSheet(); startLesson(l); lessonAhead = true }, 22)
    }
    /** The lesson being played stands before a campaign level, which follows it. */
    private var lessonAhead = false
    private fun playCampaign() { plainRound(); freeRoam = false; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = null; startRound(specForLevel(prefs.level), "Level ${prefs.level}") }
    private fun startFree(s: LevelSpec, label: String = "Free ${s.n}×${s.n}") { plainRound(); freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = null; startRound(s, label) }
    private fun startDaily() { plainRound(); val d = utcDay(); freeRoam = false; dailyDay = d; weekNo = null; packRun = null; tutorial = false; challenge = null; startRound(dailySpec(d), "Daily " + dailyDate(d)) }
    private fun startWeekly() { plainRound(); val w = utcWeek(); freeRoam = false; dailyDay = null; weekNo = w; packRun = null; tutorial = false; challenge = null; startRound(weekSpec(w), "Week of " + dailyDate(weekStart(w))) }
    private fun startPack(p: Pack, i: Int) { plainRound(); freeRoam = true; dailyDay = null; weekNo = null; packRun = p to i; tutorial = false; challenge = null; startRound(p.levels[i], "${p.name} ${i + 1}/${p.levels.size}") }

    /** A tiny 3×3 cube with a coach line that reacts to what you do. Zen rules, nothing ranked or saved. */
    private fun startLesson(l: Lesson) { plainRound(); freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = true; lesson = l; challenge = null; startRound(l.spec, "Lesson · ${l.titleEn}") }
    private fun startSeries(m: Series.Month, i: Int) {
        plainRound(); freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = null
        seriesRun = m.id to i
        startRound(Series.spec(m.id, m.kind, i), "${m.name} series $i")
    }
    /** Speedrun: today's three cubes, the same for everyone, or three random ones. */
    private fun speedrunPage() = openPage(tr("Speedrun")) { c ->
        c.add(body(tr("Three {0}×{0} cubes in a row, one clock. Free the pink arrow on each. No hints, no lives: every bump adds {1} seconds. Leaving Cubit ends the run.", Speedrun.SIZE, Speedrun.BUMP_MS / 1000), th.muted), 6)
        c.add(body(tr("Share a finished run and a friend gets the same three cubes, with your times to beat."), th.muted), 8)
        val day = utcDay()
        val today = prefs.speedBestFor(day); val own = prefs.speedBestFor(null)
        c.add(label(tr("Today's three · the same for everyone")), Gap.SECTION)
        c.add(primary(if (today > 0) tr("Today's three again") else tr("Run today's three"), Glyph.FREEZE) { startSpeedrun(daily = true) }, Gap.ITEM)
        if (today > 0) c.add(body(tr("Your best today: {0}.", Speedrun.time(today)), th.muted), 8)
        c.add(label(tr("Today's fastest")), Gap.BLOCK)
        val list = column(); c.add(list, 4)
        fun say(text: String) { list.removeAllViews(); list.add(body(text, th.muted), 8) }
        if (!prefs.postOnline) say(tr("With global rankings on (You → Rankings and privacy), today's board shows up here."))
        else {
            say(tr("Loading today's board…"))
            Net.speedruns(day) { rows ->
                if (list.parent == null) return@speedruns
                if (rows == null) { say(tr("Can't reach the board ({0}).", Net.lastError)); return@speedruns }
                if (rows.isEmpty()) { say(tr("Nobody has run today's three yet. Be first.")); return@speedruns }
                list.removeAllViews()
                rows.take(10).forEachIndexed { i, e ->
                    val bumps = when (e.bumps) { 0 -> tr("Not a single bump"); 1 -> tr("{0} bump · +{1} s", 1, Speedrun.BUMP_MS / 1000); else -> tr("{0} bumps · +{1} s", e.bumps, e.bumps * Speedrun.BUMP_MS / 1000) }
                    boardRow(list, i + 1, e.name, tr("Player LV {0}", e.level) + " · " + bumps, Speedrun.time(e.ms), tr("Time"), me = e.name == prefs.name,
                        profile = e.code.isNotEmpty(), onClick = e.code.takeIf { it.isNotEmpty() }?.let { code -> { profileSheet(code) } })
                }
            }
        }
        c.add(label(tr("Three random cubes")), Gap.SECTION)
        c.add(secondary(tr("New speedrun"), glyph = Glyph.DICE) { startSpeedrun(daily = false) }, Gap.ITEM)
        if (own > 0) c.add(body(tr("Your best: {0}.", Speedrun.time(own)), th.muted), 8)
    }

    /** [rival]: race a friend's shared run on its cubes. If those are today's three, it counts as today's run too. */
    private fun startSpeedrun(daily: Boolean = false, rival: SpeedrunLink? = null) {
        plainRound(); freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = null
        val day = if (rival != null) rival.day?.takeIf { it == utcDay() } else if (daily) utcDay() else null
        val run = Speedrun(day, rival?.seed ?: day?.let { Speedrun.dailySeed(it) } ?: Random.nextLong(), rival)
        speed = run
        startRound(run.specs[0], "Speedrun")
        // The other two are built while the first is played, so one cube follows the other without a wait.
        bg.execute { run.specs.drop(1).forEach { PuzzleCache.get(it) } }
    }

    /** A cube of the speedrun is done: on to the next, or the result after the last. */
    private fun speedCube(run: Speedrun) {
        val g = game ?: return
        // The clock as the winning tap had it: what the server goes by as well.
        run.finishCube(moves.lastOrNull()?.let { it[1] + run.bumps * Speedrun.BUMP_MS } ?: elapsedMillis())
        run.taps += ArrayList(moves)
        val cleared = g.total - g.remaining
        prefs.totalArrows = prefs.totalArrows + cleared; prefs.solved = prefs.solved + 1
        val goals = countGoals(true, cleared, mistakes == 0)
        val xp = ((cleared * 3 + Speedrun.SIZE * 6) * 0.6f).toInt() + goals.size * Goals.XP
        run.goals += goals; run.xp += xp
        val before = playerLevel(prefs.xp).first
        prefs.xp = prefs.xp + xp
        prefs.hints = prefs.hints + (playerLevel(prefs.xp).first - before)
        if (!run.done) { closeSheet(); startRound(run.specs[run.cube], "Speedrun"); return }

        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // A friend's cubes can be raced again and again, so their times stay out of the best for random ones.
        val counts = run.rival == null || run.day != null
        val old = prefs.speedBestFor(run.day)
        val best = counts && prefs.addSpeedrun(run.day, run.totalMs)
        val badge = Achievement.SPEEDRUN.takeIf { it.name !in prefs.achievements }
        if (badge != null) { prefs.achievements = prefs.achievements + badge.name; handler.postDelayed({ Sfx.hint(); Haptics.double() }, 1400) }
        fun time(ms: Long) = flap(7, 26f, right = true) to Speedrun.time(ms)
        val notes = listOfNotNull(
            run.behind(Speedrun.CUBES - 1, run.totalMs)?.let { d ->
                val who = run.rival!!.name
                if (d < 0) tr("You beat {0} · {1} s faster", who, Speedrun.gap(-d)) else if (d > 0) tr("{0} stays ahead · by {1} s", who, Speedrun.gap(d)) else tr("A tie with {0} · to the tenth", who)
            },
            if (!counts) null else if (old == 0L) tr("Your first time · now beat it") else if (best) tr("New best · {0} s faster", Speedrun.gap(old - run.totalMs)) else tr("{0} s off your best · {1}", Speedrun.gap(run.totalMs - old), Speedrun.time(old)),
            when (run.bumps) { 0 -> tr("Not a single bump"); 1 -> tr("{0} bump · +{1} s", 1, Speedrun.BUMP_MS / 1000); else -> tr("{0} bumps · +{1} s", run.bumps, run.bumps * Speedrun.BUMP_MS / 1000) },
            badge?.let { tr("Badge earned · {0}", it.title) },
            goalNote(run.goals),
            if (run.day != null && prefs.postOnline && run.id == null) tr("Not on today's board · it couldn't be reached when the run began") else null,
        )
        val daily = run.day != null
        val id = run.id?.takeIf { prefs.postOnline }
        val rankFlap = flap(4, 26f, right = true)
        showSheet(tr("Speedrun done"), listOf(tr("Total time") to time(run.totalMs)) + run.splits.mapIndexed { i, ms -> tr("Cube {0}", i + 1) to time(ms) } +
                listOfNotNull(run.rival?.let { it.name to time(it.splits.sum()) }, (tr("Today's rank") to (rankFlap to "----")).takeIf { id != null }), notes,
            if (run.rival != null) tr("Try again") else if (daily) tr("Today's three again") else tr("New speedrun"), onShare = { shareSpeedrun(run) }, below = label(tr("+{0} XP", run.xp), th.accent),
            more = listOfNotNull(
                SheetAction(tr("Today's fastest"), Glyph.RANKS) { leaveGame(); speedrunPage() }.takeIf { id != null },
                SheetAction(tr("Three random cubes"), Glyph.DICE) { startSpeedrun(daily = false) }.takeIf { daily })) { startSpeedrun(daily, run.rival) }
        if (id != null) Net.finishSpeedrun(prefs, id, run.taps) { res ->
            // After the sheet's own clatter, as the last row to settle.
            handler.postDelayed({ rankFlap.text = if (res?.status == "review") tr("HELD") else if (res != null && res.rank > 0) "#%d".format(res.rank.coerceAtMost(999)) else "----" }, 1400)
        }
    }

    /** The three cubes and the times on them, as a link a friend can race. */
    private fun shareSpeedrun(run: Speedrun) = shareText(withFriendCode(
        tr("I ran three Cubit cubes in {0}. Same cubes, one clock: can you beat me?", Speedrun.time(run.totalMs)) +
            "\n${Links.WEB}?s=" + Links.speedrunPayload(SpeedrunLink(run.day, run.seed, run.splits, prefs.name)), prefs.friendCode?.let { fmtCode(it) }), tr("Share your run"))

    /** Leaving the app ends a speedrun: with the clock stopped, its cube could be studied for as long as you like. */
    private fun stopSpeedrun() {
        val run = speed ?: return
        if (run.over || run.done || winPending && run.cube == Speedrun.CUBES - 1) return // its last cube is already won
        run.over = true; winPending = false
        pauseClock(); running = false; handler.removeCallbacks(tick); game?.inputEnabled = false
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        closeSheet()
        showSheet(tr("Speedrun over"), emptyList(), listOf(tr("Leaving Cubit ends the run, so nobody can study a cube with the clock stopped.")),
            if (run.rival != null) tr("Try again") else if (run.day != null) tr("Today's three again") else tr("New speedrun")) { startSpeedrun(run.day != null, run.rival) }
    }

    private fun startLevelAgain(level: Int) { plainRound(); freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = null; replayLevel = level; startRound(specForLevel(level), "Level $level") }
    private fun startTutorial() { plainRound(); freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = true; challenge = null; startRound(LevelSpec(3, 3, 4242), "How to play") }

    private fun coachSay(text: String) {
        val c = coach ?: return
        if (c.text == text) return
        c.text = text
        if (motionEnabled()) { c.alpha = 0f; c.translationY = -dp(8).toFloat(); c.animate().alpha(1f).translationY(0f).setDuration(220).start() }
    }

    /** How many of [moves] the last [saveRun] wrote; the clock's tick saves again as soon as there are more. */
    private var savedMoves = -1

    /** There's something to pick up again: an arrow gone, or an endless run past its first cube (the run itself is
     *  worth keeping before the next cube's first arrow). A level left untouched isn't kept. */
    private fun worthSaving() = running && !tutorial && speed == null && (endless > 0 || game?.let { it.remaining < it.total } == true)

    /** Writes the level in progress so it survives leaving, app switches, updates, a flat battery and the app being killed. */
    private fun saveRun() {
        if (!running) return // won or lost already: nothing left to pick up
        val g = game ?: return
        val o = org.json.JSONObject()
            .put("n", spec.n).put("maxLen", spec.maxLen).put("seed", spec.seed).put("special", spec.special).put("locks", spec.locks).put("form", spec.form).put("endless", endless).put("eseed", endlessSeed).put("eday", endlessDay ?: -1).put("eid", endlessId ?: "").put("archive", archiveDay ?: -1)
            .put("label", baseLabel).put("free", freeRoam).put("again", replayLevel ?: -1).put("daily", dailyDay ?: -1).put("week", weekNo ?: -1).put("diff", diff.ordinal).put("full", roundFull)
            .put("elapsed", elapsedMillis()).put("mistakes", mistakes).put("lives", livesLeft).put("limit", timeLimit)
            .put("shield", shield).put("hinted", hinted).put("used", org.json.JSONArray(usedPowerups.map { it.name })).put("run", runId ?: "")
            .put("left", g.remaining).put("level", prefs.level)
            .apply { packRun?.let { (pk, i) -> put("pack", pk.name).put("packIdx", i) }; adventRun?.let { (y, d) -> put("advent", y * 100 + d) }; seriesRun?.let { (id, i) -> put("series", id * 100L + i) }; challenge?.let { put("challenge", Links.challengePayload(it)) } }
            .put("moves", org.json.JSONArray().apply { moves.forEach { put(org.json.JSONArray().put(it[0]).put(it[1])) } })
        prefs.savedRun = o.toString()
        savedMoves = moves.size
    }

    private fun resumeRun(o: org.json.JSONObject) {
        speed = null; freeRoam = o.optBoolean("free"); replayLevel = o.optInt("again", -1).takeIf { it > 0 }; dailyDay = o.optInt("daily", -1).takeIf { it >= 0 }; weekNo = o.optInt("week", -1).takeIf { it >= 0 }; tutorial = false
        challenge = o.optString("challenge").takeIf { it.isNotEmpty() }?.let { Links.parseChallenge(java.net.URLDecoder.decode(it, "UTF-8")) }
        packRun = prefs.allPacks().firstOrNull { it.name == o.optString("pack") }?.let { pk -> o.optInt("packIdx", -1).takeIf { it in pk.levels.indices }?.let { pk to it } }
        endless = o.optInt("endless", -1); endlessSeed = o.optLong("eseed"); endlessDay = o.optInt("eday", -1).takeIf { it >= 0 }; endlessId = o.optString("eid").ifEmpty { null }; archiveDay = o.optInt("archive", -1).takeIf { it >= 0 }
        adventRun = o.optInt("advent", 0).takeIf { it > 0 }?.let { it / 100 to it % 100 }
        seriesRun = o.optLong("series", 0).takeIf { it > 0 }?.let { (it / 100).toInt() to (it % 100).toInt() }
        communityRun = o.optString("label").let { l ->
            if (l.startsWith("Playtest · ")) l.removePrefix("Playtest · ") to true else if (l.startsWith("Community · ")) l.removePrefix("Community · ") to false else null
        }
        if (o.optBoolean("shop")) {
            // Saved between endless cubes: the pick for the next one comes first, as it would have.
            diff = Difficulty.entries.getOrNull(o.optInt("diff")) ?: prefs.difficulty; roundFull = o.optBoolean("full"); livesLeft = o.optInt("lives")
            endlessShop(); return
        }
        // Levels saved before 1.7.4 have no "locks": their special arrows included locked ones, and the board's copy of a
        // ranked run still has them, so they resume with them.
        val special = o.optBoolean("special")
        startRound(LevelSpec(o.getInt("n"), o.getInt("maxLen"), o.getLong("seed"), special = special, locks = o.optBoolean("locks", special), form = o.optString("form")), o.optString("label"), o)
    }
    /** [dailyDate] as a screen shows it, in the player's language. The label of a round keeps the English one. */
    private fun dayText(day: Int) = I18n.date(dailyDate(day))
    private fun dailyDate(day: Int) = java.text.SimpleDateFormat("d MMM", java.util.Locale.ENGLISH).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(day * 86_400_000L))

    /** The X: leaving mid-level throws the cube away, so ask once there's progress to lose. */
    /** The pink arrow is out and the result sheet is on its way ([onTargetFreed]): leaving now must not lose the win. */
    private var winPending = false

    private fun askLeave() {
        // X or Back while the cube is still celebrating: the win counts, so show it now.
        if (winPending && (speed == null || speed?.cube == Speedrun.CUBES - 1)) { winPending = false; win(); return }
        if (speed?.let { !it.done && !it.over } == true) {
            val c = openSheet()
            c.add(display(tr("End the speedrun?"), 30f))
            c.add(body(tr("It can't be saved, and the clock is still running."), th.muted), 8)
            c.add(primary(tr("Keep playing")) { closeSheet() }, 20)
            c.add(secondary(tr("End the run"), Color.rgb(255, 107, 94)) { closeSheet(); leaveGame() }, 10)
            return
        }
        if (!worthSaving()) { leaveGame(); return } // an endless run asks from its second cube's first second: the run is the progress
        val c = openSheet()
        c.add(display(tr("Leave this level?"), 30f))
        c.add(body(tr("Save it and pick up where you left off from the Play screen."), th.muted), 8)
        c.add(primary(tr("Keep playing")) { closeSheet() }, 20)
        c.add(secondary(tr("Save and leave"), glyph = Glyph.ARROW) { closeSheet(); saveRun(); leaveGame() }, 10)
        c.add(secondary(tr("Quit level"), Color.rgb(255, 107, 94)) { closeSheet(); prefs.savedRun = null; leaveGame() }, 10)
    }

    private fun leaveGame() {
        if (tutorial) prefs.tutorialDone = true // seen it; Explore → How to play brings it back
        stopRound()
        if (speed != null) { speed = null; winPending = false } // or its next cube would still start
        screenNo++
        gameLayer?.let { root.removeView(it) }; gameLayer = null
        shell.visibility = View.VISIBLE
        systemBars(th.bg, th.bg, th.isLight)
        Music.menu()
        refresh()
        // Left the tutorial before Cubit knew a name: ask now, then follow the link that opened the app, if any.
        if (!prefs.onboarded) showSetup { handleLink(intent) }
    }

    private fun startRound(base: LevelSpec, label: String, resume: org.json.JSONObject? = null) {
        // An endless run keeps its mode and goal from cube to cube, also once it's picked up again from the Play screen.
        val run = speed
        if (run?.over == true) return // ended while its next cube was being built
        val mode = if (tutorial || run != null) Difficulty.ZEN else resume?.let { Difficulty.entries.getOrNull(it.optInt("diff")) } ?: challenge?.mode ?: diff.takeIf { endless > 0 } ?: prefs.difficulty
        // Nightmare plays the same level on a lap cube and Hydra with two-headed arrows; every other mode on the normal one, whatever spec came in.
        // Plain cubes drops the special arrows and wormholes from new rounds; a saved level resumes as it was saved.
        // A friend's challenge is played on the cube they played, special arrows and all.
        val s = base.copy(lap = mode == Difficulty.NIGHTMARE, hydra = mode == Difficulty.HYDRA, special = base.special && (resume != null || communityRun != null || challenge != null || !prefs.plainCubes))
        // A level is saved and this isn't it: starting would throw the saved one away, so ask first.
        if (resume == null && !tutorial && run == null && !demoOn && gameLayer == null && !replaceSaved && prefs.savedRun != null) {
            val saved = runCatching { org.json.JSONObject(prefs.savedRun!!) }.getOrNull()
            if (saved != null) {
                val c = openSheet()
                c.add(display(tr("Replace your saved level?"), 30f))
                c.add(body(tr("{0} is saved. Starting {1} throws it away.", saved.optString("label").takeIf { it.isNotEmpty() }?.let { trLabel(it) } ?: tr("A level"), trLabel(label)), th.muted), 8)
                c.add(primary(tr("Continue saved level")) { closeSheet(); resumeRun(saved) }, 20)
                c.add(secondary(tr("Start {0}", trLabel(label)), Color.rgb(255, 107, 94)) { closeSheet(); replaceSaved = true; startRound(base, label) }, 10)
                return
            }
        }
        if (!PuzzleCache.has(s)) { whenBuilt(s) { startRound(s, label, resume) }; return }
        replaceSaved = false
        stopRound()
        winPending = false
        screenNo++
        gameLayer?.let { root.removeView(it) }
        shell.visibility = View.GONE
        if (resume == null && !tutorial && run == null) prefs.savedRun = null // a new level replaces any saved one
        diff = mode
        roundFull = if (tutorial || run != null) false else resume?.optBoolean("full") ?: challenge?.full ?: roundFull.takeIf { endless > 0 } ?: prefs.fullClear
        spec = s; baseLabel = label; roundLabel = if (roundFull) "$label · full clear" else label
        // Twist turns arrowheads, so it plays on its own copy and never on the cube the cache shares.
        val puzzle = PuzzleCache.get(s).let { if (mode == Difficulty.TWIST) it.forPlay() else it }.let { lesson?.build(it) ?: it }
        val layer = FrameLayout(this)
        gameLayer = layer
        val gv = GameView(this).apply { applyStyle(this); listener = this@MainActivity; load(puzzle); pinkLast = roundFull; markTarget = prefs.markTarget; chromeY = dp(144).toFloat() }
        game = gv
        val campaignLevel = if (!freeRoam && dailyDay == null && weekNo == null && endless < 0 && !tutorial) prefs.level else replayLevel
        boss = bossOf(campaignLevel, mode).also { gv.boss = it }
        if (prefs.funMoods && !tutorial) gv.moods = Fun.lines("sulk")
        bumpsBy.clear()
        layer.addView(gv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val ui = column()
        // Top: departure-board strip. The flaps keep their normal physical size at large font scales,
        // so the level, clock and buttons still fit together; the labels above them scale normally.
        val strip = row().apply { setBackgroundColor(th.panel); setPadding(dp(10), dp(10), dp(10), dp(10)) }
        strip.add(iconButton(Glyph.CLOSE, tr("Leave level")) { askLeave() }, 0, dp(48), dp(48))
        val compactHud = resources.configuration.screenWidthDp < 350 && resources.configuration.fontScale > 1.5f
        val sized = freeRoam || dailyDay != null || weekNo != null // the HUD shows the cube's size, not a campaign level
        val levelFlap = flap(if (sized) 5 else 4, hudFlapSp(24f))
        val lvlBox = column().apply { setPadding(dp(14), 0, 0, 0) }
        lvlBox.add(hudLabel(if (run != null) tr("Speedrun") else if (endless >= 0) tr("Endless") else if (lesson != null) tr("Lesson") else if (tutorial) tr("How to play") else if (challenge != null) tr("Challenge") else if (adventRun != null) tr("Advent") else if (seriesRun != null) tr("Series") else if (dailyDay != null) tr("Daily") else if (weekNo != null) tr("Weekly") else if (s.form.isNotEmpty()) tr("Shape") else if (freeRoam) tr("Free roam") else if (boss != null) tr("Boss") else tr("Level"), compactHud)); lvlBox.add(levelFlap, 4, WRAP_CONTENT)
        strip.add(lvlBox, 0, WRAP_CONTENT)
        strip.space(0, 1f)
        val timerFlap = flap(5, hudFlapSp(24f), right = true).apply { haptics = false; sound = false; maxFlips = 1 }
        val tBox = column().apply { gravity = Gravity.END; setPadding(dp(6), 0, dp(12), 0) }
        tBox.add(hudLabel(if (diff.secPerArrow > 0) tr("Time left") else tr("Time"), compactHud), 0, WRAP_CONTENT); tBox.add(timerFlap, 4, WRAP_CONTENT)
        strip.add(tBox, 0, WRAP_CONTENT)
        // The hint sits by the clock, one tap away: it lights an arrow that can leave. The badge is how many you hold.
        val hintBtn = iconButton(Glyph.HINT, tr("Use a hint")) { useHint() }
        (hintBtn.getChildAt(0) as IconView).color = th.accent
        val hintCount = tv("${prefs.hints}", 11f, Fonts.bodyMedium, th.onAccent).apply {
            gravity = Gravity.CENTER; background = rect(th.accent, 9); minWidth = dp(18); setPadding(dp(4), 0, dp(4), 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        hintBtn.addView(hintCount, FrameLayout.LayoutParams(WRAP_CONTENT, dp(18), Gravity.END or Gravity.TOP).apply { topMargin = dp(2); marginEnd = dp(2) })
        if (diff != Difficulty.NIGHTMARE && run == null) strip.add(hintBtn, 0, dp(48), dp(48)) // Nightmare and speedruns: no help
        ui.add(strip)

        val lampsRow = row().apply { setPadding(dp(16), dp(12), dp(16), 0) }
        val lamps = if (diff.lives > 0) LampsView(this, PINK, th.hairline).apply { total = diff.lives; on = diff.lives; contentDescription = tr("Lives") } else null
        if (lamps != null) lampsRow.add(lamps, 0, WRAP_CONTENT) else lampsRow.add(label(if (run?.rival != null) tr("Cube {0}", "${run.cube + 1}/${Speedrun.CUBES}") else if (run != null) tr("Cube {0} of {1} · a bump costs {2} s", run.cube + 1, Speedrun.CUBES, Speedrun.BUMP_MS / 1000) else tr("Zen · no lives")), 0, WRAP_CONTENT)
        // The friend's clock at the end of this cube: the time to beat.
        run?.rivalMs(run.cube)?.let { lampsRow.space(0, 1f); lampsRow.add(label("${run.rival!!.name} · ${Speedrun.time(it)}", th.accent), 0, WRAP_CONTENT) }
        ui.add(lampsRow)
        usedPowerups.clear(); shield = false; hinted = false

        ui.space(0, 1f)

        val bottom = row().apply { setPadding(dp(16), dp(10), dp(12), dp(16)) }
        val goal = row().apply { setPadding(0, 0, dp(10), 0) }
        goal.add(View(this).apply { background = rect(PINK, 2) }, 0, dp(12), dp(12))
        goal.add(tv(if (roundFull) tr("Clear all · pink last") else tr("Free the pink arrow"), 17f, Fonts.label, caps = true, track = 0.03f).apply { setPadding(dp(10), 0, 0, 0) }, 0, WRAP_CONTENT)
        bottom.add(goal, 0, 0, WRAP_CONTENT, 1f)
        val clearedFlap = flap(3, hudFlapSp(20f), right = true)
        val cBox = column().apply { gravity = Gravity.END; setPadding(0, 0, dp(12), 0) }
        cBox.add(hudLabel(tr("Left"), compactHud), 0, WRAP_CONTENT); cBox.add(clearedFlap, 4, WRAP_CONTENT)
        bottom.add(cBox, 0, WRAP_CONTENT)
        if (diff.lives == 0 && run == null) {
            // Zen: take back the last arrow. (Clean has no buttons, so there it's a two-finger tap, which works here too.)
            val back = iconButton(Glyph.UNDO, tr("Take back the last move")) { undoTap() }
            (back.getChildAt(0) as IconView).color = th.accent
            bottom.add(back, 0, dp(48), dp(48)).let { (it.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8) }
        }
        if (diff == Difficulty.TWIST) {
            // Arm a twist: the next tap on the cube twists that face instead of tapping an arrow.
            lateinit var tb: FrameLayout
            tb = iconButton(Glyph.CUBE, tr("Twist a face: then tap the face to turn its arrowheads")) {
                gv.twistArmed = !gv.twistArmed
                tb.background = if (gv.twistArmed) rect(withAlpha(th.accent, 70), stroke = th.accent) else rect(th.panel, stroke = th.hairline)
                if (gv.twistArmed) toast(tr("Tap a face to twist its arrowheads"))
            }
            (tb.getChildAt(0) as IconView).color = th.accent
            twistButton = tb
            bottom.add(tb, 0, dp(48), dp(48)).let { (it.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8) }
        } else twistButton = null
        // Few arrows left: the button turns the cube to them instead of just resetting the view.
        bottom.add(iconButton(Glyph.RECENTER, tr("Reset camera, or find the last arrows")) { game?.let { if (it.remaining <= 6 && diff != Difficulty.NIGHTMARE) it.findNext() else it.resetView() } }, 0, dp(48), dp(48))
        ui.add(bottom)
        if (tutorial) {
            val c = tv("", 17f, Fonts.bodyMedium).apply {
                background = rect(th.panel, stroke = th.accent); setPadding(dp(16), dp(12), dp(16), dp(12)); setLineSpacing(0f, 1.25f)
            }
            coach = c
            ui.addView(c, 2, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(16), dp(12), dp(16), 0) })
            coachSay(lesson?.coach ?: tr("Arrows slide forward along their path. Tap one whose way to the edge is clear."))
        } else coach = null
        if (prefs.leftHanded) listOf(strip, lampsRow, bottom).forEach { it.layoutDirection = View.LAYOUT_DIRECTION_RTL }
        if (diff == Difficulty.CLEAN) {
            // Clean mode: a see-through cube and a quiet X. The HUD views still exist and track the round off screen.
            ui.removeAllViews()
            gv.glass = true
            systemBars(th.bg, th.bg, th.isLight)
            val bar = row().apply { setPadding(dp(10), dp(10), dp(10), 0) }
            val x = FrameLayout(this).apply {
                addView(IconView(this@MainActivity, Glyph.CLOSE, th.muted), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
                contentDescription = tr("Leave level")
                pressable { askLeave() }
            }
            bar.add(x, 0, dp(48), dp(48))
            ui.add(bar)
        } else systemBars(th.panel, th.bg, th.isLight)
        layer.addView(ui, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val sheet = FrameLayout(this).apply { visibility = View.GONE; setBackgroundColor(withAlpha(Color.BLACK, 150)); isClickable = true }
        layer.addView(sheet, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(layer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        hud = Hud(levelFlap, timerFlap, lamps, clearedFlap, hintCount, sheet)
        levelFlap.setInstant("     ")
        handler.postDelayed({ levelFlap.text = if (sized) (Form.of(s.form)?.let { "%02d×%02d".format(it.longest, it.shortest) } ?: "%02d×%02d".format(s.n, s.n)) else "%04d".format(prefs.level % 10000) }, 200)
        clearedFlap.setInstant("   ")
        livesLeft = if (carryLives > 0) carryLives else diff.lives; mistakes = 0; carryLives = -1
        val bonus = carryBonus; carryBonus = 0; maxBlast = 0; maxChain = 0; combo = 0; bestCombo = 0
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // no dimming mid-level
        lamps?.total = maxOf(diff.lives, livesLeft)
        moves.clear(); poses.clear(); runId = null
        val serial = ++roundSerial
        val eid = endlessId
        if (prefs.postOnline && !tutorial && run == null && resume == null && s.form.isEmpty() && (endless < 0 || eid != null))
            Net.startRun(prefs, s, if (freeRoam || weekNo != null) null else prefs.level, dailyDay, diff.label, roundFull, weekNo,
                eid?.let { EndlessCube(it, if (diff.lives > 0) livesLeft else 0, bonus, endless) }) { id -> if (serial == roundSerial) { runId = id; if (worthSaving()) saveRun() } }
        if (run?.day != null && run.cube == 0 && prefs.postOnline) Net.startSpeedrun(prefs, run.day) { run.id = it }
        timeLimit = diff.timeLimitSec(puzzle.paths.size) + (if (diff.secPerArrow > 0) bonus else 0)
        par = if (roundFull) puzzle.paths.size else mustClear(puzzle) + 1
        parBombs = puzzle.bombs.any { it }
        // Ghost race on the daily and weekly cubes: race the leader's recorded run, by the same game clock.
        ghost = emptyList(); ghostAt = 0; ghostDoneMs = -1; ghostLabel = null
        val ch = challenge
        // Your own best run on this exact cube and goal (kept with local scores), raced when nothing else is.
        val pastDay = archiveDay // a past daily from the archive races that day's leader too
        val mine = if (ch != null || tutorial || run != null || dailyDay != null || weekNo != null || pastDay != null || diff == Difficulty.TWIST) null
            else prefs.scores().filter { it.spec == s && it.moves.isNotEmpty() && it.label.endsWith("full clear") == roundFull }.maxByOrNull { it.score }
        ownGhost = mine != null
        // No ghosts in Twist: a ghost on the same cube would see arrowheads you've turned.
        if (diff != Difficulty.TWIST && (ch != null || mine != null || (prefs.postOnline && !roundFull && (dailyDay != null || weekNo != null || pastDay != null)))) {
            val g = row().apply { visibility = View.GONE }
            val gl = label("", th.muted)
            g.add(gl, 0, WRAP_CONTENT)
            lampsRow.space(0, 1f); lampsRow.add(g, 0, WRAP_CONTENT)
            ghostLabel = gl
            val board: (List<ScoreEntry>?) -> Unit = { b ->
                // Race someone on the same cube: Nightmare and Hydra runs are on cubes of their own, every other mode on the normal one.
                val lead = b?.firstOrNull { it.run.isNotEmpty() && it.name != prefs.name && (it.difficulty == Difficulty.NIGHTMARE.label) == s.lap && (it.difficulty == Difficulty.HYDRA.label) == s.hydra }
                if (lead != null && serial == roundSerial) Net.replay(lead.run) { r ->
                    if (r == null || serial != roundSerial || r.first != s) return@replay
                    ghost = r.second; ghostName = lead.name; gv.ghostOn = true; g.visibility = View.VISIBLE; updateHud()
                }
            }
            // A shared challenge brings its own ghost; the daily and weekly ones race the board's leader.
            if (ch != null) { ghost = ch.moves; ghostName = ch.name; gv.ghostOn = true; g.visibility = View.VISIBLE }
            else if (mine != null) { ghost = mine.moves; ghostName = tr("Your best"); gv.ghostOn = true; g.visibility = View.VISIBLE }
            else if (weekNo != null) Net.weekly(weekNo!!, board) else Net.daily(dailyDay ?: pastDay!!, board)
        }
        if (resume != null) {
            // Back where we left off: replay the taps silently and restore the counters.
            val mv = resume.optJSONArray("moves") ?: org.json.JSONArray()
            for (i in 0 until mv.length()) mv.getJSONArray(i).let { moves.add(longArrayOf(it.getLong(0), it.getLong(1))) }
            gv.applyInstant(moves)
            mistakes = resume.optInt("mistakes"); livesLeft = resume.optInt("lives", diff.lives)
            timeLimit = resume.optInt("limit", timeLimit); shield = resume.optBoolean("shield"); hinted = resume.optBoolean("hinted")
            lamps?.let { it.total = maxOf(it.total, livesLeft) } // an endless run can carry more lives than the mode starts with
            runId = resume.optString("run").ifEmpty { null }
            val used = resume.optJSONArray("used") ?: org.json.JSONArray()
            for (i in 0 until used.length()) Powerup.entries.firstOrNull { it.name == used.getString(i) }?.let { pu ->
                usedPowerups.add(pu)
                if (pu == Powerup.LIFE) lamps?.let { it.total = it.total + 1 }
            }
        }
        elapsedMs = resume?.optLong("elapsed") ?: run?.totalMs ?: 0L; resumedAt = SystemClock.uptimeMillis(); running = true; lastCountdown = 0
        savedMoves = -1; if (worthSaving()) saveRun() // a picked-up level stays saved, and an endless run is kept from its next cube's first second
        updateHud()
        Sfx.start(); Music.game()
        handler.post(tick)
        if (demoOn) handler.postDelayed(demoStep, 1600) // the demo starts tapping once the cube has spun in
        if (!demoOn && lesson == null && !prefs.hydraSeen && Lesson.HYDRA.name !in prefs.lessonsMet && puzzle.hydra.any { it }) {
            prefs.hydraSeen = true
            newArrowsSheet(tr("Hydra arrows"), tr("An arrow with a stripe down its middle has two heads, and both want to leave. It only goes when both ways out are clear.\n\nHold it to see them both: green is clear, red is blocked."))
        } else if (!demoOn && lesson == null && diff != Difficulty.HYDRA && !prefs.arrowsSeen && !prefs.lessonsMet.containsAll(listOf(Lesson.BOMBS, Lesson.TWO_WAY, Lesson.WORMHOLES).map { it.name }) && (puzzle.bombs.any { it } || puzzle.twoWay.any { it } || puzzle.warp.any { it >= 0 })) {
            prefs.arrowsSeen = true
            newArrowsSheet(tr("New arrows"), tr("An orange core is a bomb: it takes the arrows touching it along.\n\nTwo heads means it can leave either way.\n\nA coloured ring is a wormhole: an arrow that reaches it dives straight through the cube and comes out of the same-coloured ring on the opposite side, still heading the way it was going.\n\nHold an arrow to see its whole way out, through the cube too. Hold a ring to see where it leads.\n\nExplore → How to play has a short lesson for each."))
        }
    }

    /** Teaches the special arrows in a sheet (a toast is cut to two lines and gone in seconds); the clock waits until it closes. */
    private fun newArrowsSheet(title: String, text: String) {
        pauseClock(); handler.removeCallbacks(tick); tipOpen = true
        val c = openSheet()
        c.add(display(title, 30f))
        c.add(body(text, th.muted), 8)
        c.add(primary(tr("Got it")) { closeSheet() }, 20)
        // Any way out (button, tap outside, back) detaches the sheet, so restart the clock there.
        (c.parent.parent as View).addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { tipOpen = false; if (running) { resumedAt = SystemClock.uptimeMillis(); handler.removeCallbacks(tick); handler.post(tick) } }
        })
    }

    /** The second the countdown last ticked, so each one sounds once. */
    private var lastCountdown = 0
    /** The new-arrows sheet is open: the clock waits, even across leaving the app and coming back. */
    private var tipOpen = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            advanceGhost()
            updateHud()
            // Each move is on disk within a quarter of a second: a flat battery or a forced update costs a tap at most.
            if (moves.size != savedMoves && worthSaving()) saveRun()
            // The last ten seconds count down: a soft flap and a tick you can feel, once a second.
            val left = timeLimit - elapsedSec().toInt()
            if (timeLimit > 0 && left in 1..10 && left != lastCountdown) { lastCountdown = left; Sfx.flap(0.22f); Haptics.tick() }
            if (timeLimit > 0 && elapsedSec() >= timeLimit) lose(tr("Time's up")) else handler.postDelayed(this, 250)
        }
    }

    private fun advanceGhost() {
        val g = game ?: return
        val now = elapsedMillis()
        while (ghostAt < ghost.size && ghost[ghostAt][1] <= now) {
            val m = ghost[ghostAt++]
            if (g.ghostTap(m[0].toInt()) && ghostDoneMs < 0) ghostDoneMs = m[1]
        }
        ghostLabel?.text = when {
            ghost.isEmpty() -> ""
            ghostDoneMs >= 0 -> tr("{0} freed it at %d:%02d", ghostName).format(ghostDoneMs / 60000, ghostDoneMs / 1000 % 60)
            else -> if (ownGhost) tr("Ghost: your best") else tr("Ghost: {0}", ghostName)
        }
    }

    private fun elapsedMillis() = elapsedMs + (if (running && !tipOpen) SystemClock.uptimeMillis() - resumedAt else 0)
    private fun elapsedSec() = elapsedMillis() / 1000f
    private fun pauseClock() { if (running) { if (!tipOpen) elapsedMs += SystemClock.uptimeMillis() - resumedAt; resumedAt = SystemClock.uptimeMillis() } }
    private fun stopRound() {
        pauseClock(); running = false; handler.removeCallbacks(tick); handler.removeCallbacks(demoStep); game = null; hud = null
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun updateHud() {
        val h = hud ?: return; val g = game ?: return
        val t = elapsedSec().toInt()
        val shown = if (timeLimit > 0) (timeLimit - t).coerceAtLeast(0) else t
        val txt = "%02d:%02d".format((shown / 60).coerceAtMost(99), shown % 60)
        if (h.timer.text != txt) h.timer.text = txt
        h.timer.inkColor = if (timeLimit > 0 && timeLimit - t <= 10) Color.rgb(255, 107, 94) else th.text
        h.lamps?.on = livesLeft.coerceAtLeast(0)
        val cleared = "%03d".format(g.remaining.coerceAtMost(999)) // arrows still on the cube
        if (h.cleared.text != cleared) h.cleared.text = cleared
        h.hints.text = "${prefs.hints}"
        (h.hints.parent as? View)?.contentDescription = tr("Use a hint. You have {0}", prefs.hints)
    }

    private fun useHint() {
        val g = game ?: return
        if (!running || diff == Difficulty.NIGHTMARE || speed != null) return
        // The last hint is still lit and still good: point at it again rather than charge for the same arrow.
        if (g.hintShowing) { g.showHintAgain(); Sfx.hint(); return }
        if (prefs.hints <= 0) { toast(tr("No hints left. You earn them by levelling up, with perfect runs and on daily cubes.")); return }
        if (g.showHint()) { prefs.hints = prefs.hints - 1; hinted = true; Sfx.hint() }
        updateHud()
    }

    override fun onArrowRemoved(left: Int, total: Int) {
        Sfx.slide(); Haptics.click(); updateHud()
        val now = SystemClock.uptimeMillis()
        combo = if (now - lastClearAt < 2500) combo + 1 else 1
        Sfx.combo(combo)
        lastClearAt = now; bestCombo = maxOf(bestCombo, combo)
        if (combo >= 3 && diff != Difficulty.CLEAN && !tutorial && running) showCombo(combo)
        if (tutorial) coachSay(lesson?.afterFirst ?: if (total - left >= 3) tr("Now find the pink arrow. Clear its way out and tap it to win.") else tr("That's it. Keep clearing. Drag to turn the cube, pinch to zoom."))
    }

    /** "×5" floating up over the cube; every fifth one is bigger and gets a tick you can feel. */
    private fun showCombo(n: Int) {
        val big = n % 5 == 0
        floatUp("×$n", if (big) 64f else 44f, if (big) PINK else th.accent, tr("Combo {0}", n))
        if (big) Haptics.double()
    }

    /** A word over the cube that rises and fades. */
    private fun floatUp(text: String, sp: Float, color: Int, spoken: String) {
        val layer = gameLayer ?: return
        val t = display(text, sp, color).apply {
            tag = "float"; gravity = Gravity.CENTER; contentDescription = spoken; setShadowLayer(dp(6).toFloat(), 0f, dp(2).toFloat(), withAlpha(Color.BLACK, 140))
        }
        layer.addView(t, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = (layer.height * 0.22f).toInt() })
        if (!motionEnabled()) { handler.postDelayed({ layer.removeView(t) }, 700); return }
        t.scaleX = 0.6f; t.scaleY = 0.6f
        t.animate().scaleX(1f).scaleY(1f).translationY(-dp(40).toFloat()).setDuration(260).setInterpolator(DecelerateInterpolator(2f)).withEndAction {
            t.animate().alpha(0f).translationY(-dp(70).toFloat()).setDuration(420).withEndAction { layer.removeView(t) }.start()
        }.start()
    }

    override fun onTap(arrow: Int) { if (running) { game?.let { poses[moves.size] = it.pose() }; moves.add(longArrayOf(arrow.toLong(), elapsedMillis() - (speed?.bumps ?: 0) * Speedrun.BUMP_MS)) } }

    override fun onTwoFingerTap() { if (diff.lives == 0) undoTap() }

    /** Twist mode: recorded like a tap (the server replays it), then the face turns. */
    override fun onTwist(f: Int) {
        if (!running) return
        game?.let { poses[moves.size] = it.pose() }
        moves.add(longArrayOf((TWIST_TAP - f).toLong(), elapsedMillis()))
        game?.twist(f)
        twistButton?.background = rect(th.panel, stroke = th.hairline)
        Sfx.toggle(); Haptics.double()
    }

    // A heavy thud you can feel and hear, with the chime on top rather than the bump sound: a blast is good news.
    override fun onBomb(count: Int, bombs: Int) {
        Sfx.boom(); Sfx.hint(); Haptics.bump()
        maxBlast = maxOf(maxBlast, count); maxChain = maxOf(maxChain, bombs)
        if (bombs > 1) toast(tr("Chain reaction · {0} bombs, {1} arrows", bombs, count))
    }

    /** The pink arrow's way just came clear: a rising "now!" and a double tick, on top of its faster glow. */
    override fun onTargetReady() { Sfx.ready(); Haptics.double() }

    /** Zen and Clean: put the last removed arrow back. Recorded so ranked replays match. */
    private fun undoTap() {
        val g = game ?: return
        if (!running || diff.lives > 0 || speed != null) return
        if (g.undoLast() < 0) { toast(tr("Nothing to take back")); return }
        game?.let { poses[moves.size] = it.pose() }
        moves.add(longArrayOf(UNDO_TAP.toLong(), elapsedMillis()))
        Sfx.toggle(); Haptics.tick(); updateHud()
    }

    override fun onTargetFreed() {
        if (!running) return
        if (demoOn) android.util.Log.i("CubitDemo", "win") // promo audio is laid on from these
        pauseClock(); running = false
        game?.inputEnabled = false
        Sfx.win(); Haptics.win()
        game?.celebrate()
        if (season() == Season.NEW_YEAR && motionEnabled()) game?.fireworks()
        val serial = roundSerial
        winPending = true
        // Between a speedrun's cubes there's only time to read the clock, which waits.
        val next = speed?.let { it.cube < Speedrun.CUBES - 1 } == true
        if (next) speed!!.let { s ->
            val ms = elapsedMillis(); val d = s.behind(s.cube, ms)
            val t = Speedrun.time(ms) + (d?.let { (if (it < 0) "  −" else "  +") + Speedrun.gap(kotlin.math.abs(it)) } ?: "")
            gameLayer?.let { l -> generateSequence { l.findViewWithTag<View>("float") }.forEach { l.removeView(it) } } // the combo would lie over it
            floatUp(t, 44f, if (d != null && d > 0) Color.rgb(255, 107, 94) else th.accent, t)
        }
        handler.postDelayed({ if (serial == roundSerial && winPending) { winPending = false; win() } }, if (next) 1000 else 1700) // let the pink arrow fly and the cube turn before the sheet
    }

    /** Bumps this round, by arrow. */
    private val bumpsBy = HashMap<Long, Int>()

    override fun onMistake() {
        if (!running) return
        Sfx.bump(); Haptics.bump()
        if (tutorial) coachSay(if (lesson != null) tr("That one's blocked. Hold an arrow to see its way out before you tap: green is clear, red is blocked.")
            else tr("That one's blocked: something sits in its path, so it bounces back. Hold an arrow to see its way out before you tap: green is clear, red is blocked."))
        moves.lastOrNull()?.let { bumpsBy.merge(it[0], 1, Int::plus) }
        if (shield) { shield = false; return } // a level saved before 1.12 with its shield still up
        mistakes++
        combo = 0
        speed?.let {
            it.bumps++; elapsedMs += Speedrun.BUMP_MS; updateHud()
            "+${Speedrun.BUMP_MS / 1000}".let { t -> floatUp(t, 44f, Color.rgb(255, 107, 94), t) }
        }
        if (diff.lives > 0) {
            livesLeft--
            updateHud()
            hud?.lamps?.apply { scaleX = 1.4f; scaleY = 1.4f; animate().scaleX(1f).scaleY(1f).setDuration(260).start() }
            if (livesLeft <= 0) lose(tr("Out of lives"))
        }
    }

    private fun win() {
        val g = game ?: return
        speed?.let { speedCube(it); return }
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // the result sheet may sit there a while
        lesson?.let { l ->
            // A lesson's first win earns a hint: a small thank-you for learning a rule before it costs a life.
            val first = l.name !in prefs.lessonsDone
            if (first) { prefs.lessonsDone = prefs.lessonsDone + l.name; prefs.hints = prefs.hints + 1 }
            val next = if (lessonAhead) null else l.next
            showSheet(tr("Lesson done"), emptyList(), listOfNotNull(l.learnt, if (first) tr("Hint earned · you hold {0}", prefs.hints) else null),
                if (next != null) tr("Next: {0}", next.title) else tr("Play level {0}", prefs.level)) { if (next != null) startLesson(next) else startCampaign() }
            return
        }
        if (tutorial) {
            prefs.tutorialDone = true
            showSheet(tr("You've got it"), emptyList(), listOf(
                tr("Free the pink arrow to win. Bumps cost lives, and the timer depends on the mode."),
                tr("Stuck? The lamp button by the clock is a hint: it lights an arrow that can leave."),
                tr("Not sure an arrow can leave? Hold it to see its way out. Explore → How to play lists every gesture."),
            ), tr("Play level {0}", prefs.level)) {
                // Cubit's first question comes now, after the first cube: a name, and whether to join the boards.
                if (!prefs.onboarded) showSetup { if (intent?.data?.scheme == "cubit") { leaveGame(); handleLink(intent) } else startCampaign() } else startCampaign()
            }
            return
        }
        prefs.savedRun = null
        if (prefs.postOnline && prefs.publicProfile) handler.postDelayed({ Net.setProfile(prefs, true) }, 3000) // after this run's badges and streak land
        if (endless >= 0) {
            endless++
            val d = endlessDay
            if (d == null) { if (endless > prefs.endlessBest) prefs.endlessBest = endless }
            else if (prefs.dailyEndlessDay != d || endless > prefs.dailyEndlessBest) { prefs.dailyEndlessDay = d; prefs.dailyEndlessBest = endless }
            // The run stays saved while this sheet and the pick are up: leaving here, an update or a flat battery doesn't
            // end it, and picking it up again opens the pick for the next cube.
            prefs.savedRun = org.json.JSONObject().put("shop", true).put("free", true).put("endless", endless).put("eseed", endlessSeed)
                .put("eday", d ?: -1).put("eid", endlessId ?: "").put("diff", diff.ordinal).put("full", roundFull).put("lives", livesLeft)
                .put("label", endlessLabel(endless)).toString()
        }
        archiveDay?.let { prefs.archiveDays = prefs.archiveDays + it }
        val cleared = g.total - g.remaining
        val perfect = mistakes == 0
        val secsLeft = if (timeLimit > 0) (timeLimit - elapsedSec()).toInt().coerceAtLeast(0) else 0
        val mult = diff.xpMult * (if (freeRoam) 0.6f else 1f)
        val xpGain = ((cleared * 3 + spec.n * 6) * mult * (if (perfect) 1.25f else 1f)).toInt()
        val score = ((cleared * 10 + spec.n * 25) * diff.xpMult + secsLeft * 5 + (if (perfect) 150 else 0)).toInt()

        val goalsDone = countGoals(true, cleared, perfect)
        val goalXp = goalsDone.size * Goals.XP
        val before = playerLevel(prefs.xp).first
        prefs.xp = prefs.xp + xpGain + goalXp
        val after = playerLevel(prefs.xp).first
        if (after > before) prefs.hints = prefs.hints + (after - before)
        // Hints are earned by playing well: a perfect run on a mode with lives, and each day's first daily solve
        // (replaying an already solved daily cube would otherwise farm unlimited hints).
        val firstDaily = dailyDay != null && prefs.dailyDone != dailyDay
        val bonusHints = (if (perfect && diff.lives > 0) 1 else 0) + (if (firstDaily) 1 else 0)
        prefs.hints = prefs.hints + bonusHints
        prefs.solved = prefs.solved + 1
        var freezesUsed = 0
        dailyDay?.let { d ->
            val missed = d - 1 - prefs.dailyDone // whole days skipped since the last daily solve
            when {
                prefs.dailyDone == d -> {}
                missed == 0 -> prefs.dailyStreak = prefs.dailyStreak + 1
                missed in 1..prefs.streakFreezes -> { freezesUsed = missed; prefs.streakFreezes = prefs.streakFreezes - missed; prefs.dailyStreak = prefs.dailyStreak + 1 }
                else -> prefs.dailyStreak = 1
            }
            prefs.dailyDone = d
            (getSystemService(NOTIFICATION_SERVICE) as? android.app.NotificationManager)?.cancel(1) // the reminder, if it's still up
            prefs.dailyDays = prefs.dailyDays + d
            prefs.bestStreak = prefs.bestStreak
        }
        val dailyBest = dailyDay != null && score > prefs.dailyBest
        if (dailyBest) { prefs.dailyBest = score; prefs.dailyBestDay = dailyDay!! }
        // A campaign win is a step up the cube sizes: a new size, or a star at full size, has something waiting.
        val campaign = dailyDay == null && weekNo == null && !freeRoam
        val arrived = if (campaign) Climb.arrival(prefs.level) else null
        val arrivalFreeze = arrived?.big == true && prefs.streakFreezes < MAX_FREEZES
        if (arrived != null) { prefs.hints = prefs.hints + arrived.hints; if (arrivalFreeze) prefs.addFreezes(1, utcDay()) }
        val medalLevel = if (campaign) prefs.level else replayLevel
        if (campaign) prefs.level = prefs.level + 1
        // The first finish of each week's challenge earns a streak freeze.
        val freezeEarned = weekNo != null && prefs.weeklyDone != weekNo && prefs.streakFreezes < MAX_FREEZES
        if (freezeEarned) prefs.addFreezes(1, utcDay())
        weekNo?.let { prefs.weeklyDone = it }
        prefs.recordRun(diff, true, mistakes, elapsedSec().toInt())
        val bossBeaten = campaign && boss != null
        if (bossBeaten) prefs.hints = prefs.hints + Boss.HINTS
        if (spec.form.isNotEmpty()) prefs.setFormDone(spec.form, prefs.formDone(spec.form) + 1)
        packRun?.let { (pk, i) -> if (prefs.packSolved(pk) <= i) prefs.setPackSolved(pk, i + 1) }
        val adventNew = adventRun?.let { (y, d) -> (d !in prefs.adventDoors(y)).also { prefs.addAdventDoor(y, d) } } ?: false
        // A monthly series cube: the tenth one earns the month's stamp, two hints and a streak freeze.
        var seriesStamp = false
        val seriesNew = seriesRun?.let { (id, i) -> (i !in prefs.seriesDone(id)).also { if (it) seriesStamp = prefs.addSeriesCube(id, i) } } ?: false
        if (seriesStamp) { prefs.hints = prefs.hints + 2; prefs.streakFreezes = prefs.streakFreezes + 1 }
        val taps = moves.count { it[0] >= 0 || it[0] <= TWIST_TAP } // twists count against par too
        val atPar = taps <= par
        if (atPar) prefs.parWins = prefs.parWins + 1
        // A campaign level keeps the best medal it was won with; playing it again from the Levels page can raise it.
        val medal = medalLevel?.let { lv ->
            prefs.medals = Medals.raise(prefs.medals, lv, Medals.of(perfect, atPar, hinted))
            Medals.shown(prefs.medals, lv, prefs.level)
        }
        prefs.totalArrows = prefs.totalArrows + cleared
        prefs.noPowerupStreak = if (usedPowerups.isEmpty() && !hinted) prefs.noPowerupStreak + 1 else 0
        if (diff == Difficulty.CLEAN) prefs.cleanSolved = prefs.cleanSolved + 1
        val ms = elapsedMillis()
        val facts = RunFacts(diff, perfect, cleared, ms, if (spec.form.isEmpty()) spec.n else 0, dailyDay != null, usedPowerups.isNotEmpty() || hinted, atPar, weekNo != null, maxBlast, maxChain, maxOf(endless, 0),
            bumpsBy.values.maxOrNull() ?: 0, taps, par, if (timeLimit > 0) secsLeft else -1, boss != null)
        val got = prefs.achievements
        val unlocked = prefs.badges.filter { it.name !in got && it.check(prefs, facts) }
        prefs.achievements = got + unlocked.map { it.name }
        if (spec.form.isEmpty()) prefs.addScore(ScoreEntry(prefs.name, score, roundLabel, diff.label, System.currentTimeMillis(),
            cleared, ms, mistakes, spec.n, Powerup.entries.filter { it in usedPowerups }.map { it.label }, after,
            spec = spec, moves = ArrayList(moves)))

        val t = elapsedSec().toInt()
        val rankFlap = flap(4, 26f, right = true)
        // Three numbers, and the rank when there's a board to be ranked on. XP has its own bar under the title.
        val rows = listOfNotNull(
            tr("Score") to (flap(6, 26f, right = true) to "%d".format(score.coerceAtMost(999999))),
            tr("Time") to (flap(5, 26f, right = true) to "%02d:%02d".format(t / 60 % 100, t % 60)),
            tr("Taps / par") to (flap(7, 26f, right = true) to "%d/%d".format(taps.coerceAtMost(999), par.coerceAtMost(999))),
            (tr("Global rank") to (rankFlap to "----")).takeIf { prefs.postOnline && runId != null },
        )
        val (lvNow, into, need) = playerLevel(prefs.xp)
        val xpBox = column().apply { contentDescription = tr("Plus {0} XP. Player level {1}, {2} XP to the next level", xpGain, lvNow, need - into) }
        val xpHead = row()
        xpHead.add(label(tr("+{0} XP", xpGain + goalXp) + if (perfect) tr(" · perfect run") else "", th.accent), 0, 0, WRAP_CONTENT, 1f)
        xpHead.add(label(if (after > before) tr("Level up · LV {0}", lvNow) else tr("LV {0} · {1} XP to go", lvNow, need - into)), 0, WRAP_CONTENT)
        xpBox.add(xpHead); xpBox.add(xpBar(into.toFloat() / need), 8, MATCH_PARENT, dp(4))
        // What happened, most important first. The sheet shows the first four, so it never turns into a wall of text.
        val notes = buildList {
            if (bossBeaten) add(tr("Boss beaten · +{0} hints", Boss.HINTS))
            when (medal) {
                Medals.GOLD -> add(tr("Gold medal"))
                Medals.SILVER -> add(if (par == 1) tr("Silver medal · gold takes {0} tap and no hint", par) else tr("Silver medal · gold takes {0} taps and no hint", par))
                Medals.BRONZE -> add(tr("Bronze medal · silver takes a win without a bump"))
            }
            goalNote(goalsDone)?.let { add(it) }
            unlocked.forEach { a ->
                // The name is enough here; what it took is on the Badges page.
                add(tr("Badge earned · {0}", a.title) + (THEME_UNLOCKS.entries.firstOrNull { it.value == a }?.let { tr(" · unlocks the {0} colourway", THEMES[it.key].title) } ?: ""))
            }
            if (firstDaily) add((if (prefs.dailyStreak == 1) tr("Daily streak · {0} day", prefs.dailyStreak) else tr("Daily streak · {0} days", prefs.dailyStreak)) +
                (if (freezesUsed > 0) (if (freezesUsed == 1) tr(" · a streak freeze covered {0} missed day", freezesUsed) else tr(" · a streak freeze covered {0} missed days", freezesUsed)) else "") + tr(" · next cube in {0}", untilNextDay()))
            if (after > before) add(tr("Level up · you're now LV {0} · +{1} hint", after, after - before))
            if (freezeEarned) add(tr("Streak freeze earned · it covers one missed daily cube (you hold {0})", prefs.streakFreezes))
            if (endless > 0) add((if (endlessDay != null) tr("Daily endless") else tr("Endless")) + (if (endless == 1) tr(" · {0} cube cleared · your best is {1}", endless, if (endlessDay != null) prefs.dailyEndlessBest else prefs.endlessBest) else tr(" · {0} cubes cleared · your best is {1}", endless, if (endlessDay != null) prefs.dailyEndlessBest else prefs.endlessBest)) +
                if (diff.lives > 0) (if (livesLeft == 1) tr(" · {0} life carry over", livesLeft) else tr(" · {0} lives carry over", livesLeft)) else "")
            communityRun?.let { (title, test) ->
                add(when {
                    !prefs.postOnline -> tr("Community cubes count with global rankings on")
                    test -> tr("Playtest done · {0} goes live once the board checks your run", title) + if (diff == Difficulty.NIGHTMARE) tr(" (not on Nightmare: play it on another mode)") else ""
                    else -> tr("Say how hard {0} was in Community cubes", title)
                })
            }
            adventRun?.let { (y, _) -> if (adventNew) add(tr("Advent · {0} of {1} doors done", prefs.adventDoors(y).size, Advent.DOORS)) }
            val sr = seriesRun
            if (sr != null && seriesStamp) add(tr("Series finished · the {0} stamp, 2 hints and a streak freeze", tr(Series.MONTHS[sr.first % 100 - 1])))
            else if (sr != null && seriesNew) add(tr("Series · {0} of {1} cubes done", prefs.seriesDone(sr.first).size, Series.CUBES))
            if (archiveDay != null) add(tr("Marked solved in Past dailies"))
            if (dailyBest) add(tr("Your best daily score yet"))
            if (ghost.isNotEmpty()) add(when {
                ownGhost -> if (ghostDoneMs in 1 until ms) tr("Your best run was faster") else tr("Faster than your best run")
                ghostDoneMs in 1 until ms -> tr("{0} was faster this time", ghostName)
                else -> tr("You beat {0}'s run", ghostName)
            })
            if (!perfect) add((if (mistakes == 1) tr("{0} mistake · a run without one earns 25% more XP", mistakes) else tr("{0} mistakes · a run without one earns 25% more XP", mistakes)))
            if (bonusHints > 0) add(if (firstDaily && perfect && diff.lives > 0) tr("+{0} hint for a perfect daily", bonusHints) else if (firstDaily) tr("+{0} hint for the daily cube", bonusHints) else tr("+{0} hint for a perfect run", bonusHints))
            // Par counts the arrows in the pink one's way, so a bomb that takes one of them along can beat it.
            if (taps < par) add(tr("Under par by {0} · a bomb cleared the way", par - taps))
            else if (atPar) add(if (parBombs) tr("On par · a well-placed bomb can beat it") else tr("On par · nobody can do it in fewer taps"))
            if (bestCombo >= 5) add(tr("Best combo ×{0}", bestCombo))
            if (campaign && arrived == null) Climb.next(prefs.level).let { m -> (m.level - prefs.level + 1).let { add(if (it == 1) tr("One more win for {0}", m.name) else tr("{0} levels to {1}", it, m.name)) } }
        }.take(4)
        if (unlocked.isNotEmpty() || arrived != null) handler.postDelayed({ Sfx.hint(); Haptics.double() }, 1400)
        // The cube just grew (or a star landed): say so on its own sign, with what it handed over.
        val arrivalSign = arrived?.let { m ->
            column().apply {
                background = rect(th.bg, stroke = th.accent); setPadding(dp(14), dp(10), dp(14), dp(12))
                val got = (if (m.hints == 1) tr("+{0} hint", m.hints) else tr("+{0} hints", m.hints)) + if (arrivalFreeze) tr(" and a streak freeze") else ""
                contentDescription = (if (m.star > 0) tr("{0} earned", m.name) else tr("The cube grows to {0}", m.name)) + ". $got"
                add(label(if (m.star > 0) tr("Star earned") else if (m.size == Climb.maxSize) tr("Full size") else tr("The cube grows"), th.accent))
                add(display(m.name, 26f), 2)
                add(tv((if (m.star > 0) tr("{0} more levels at {1}×{2}", Climb.STAR_LEG, m.size, m.size) else tr("From the next level")) + " · $got", 14f, Fonts.body, th.muted), 2)
            }
        }
        val shareLine = "${trLabel(roundLabel)} · ${modeName(diff.label)}"
        val pk = packRun
        val nextText = when {
            endless > 0 -> tr("Next cube")
            adventRun != null -> tr("Advent calendar")
            seriesRun != null -> tr("{0} series", tr(Series.MONTHS[seriesRun!!.first % 100 - 1]))
            communityRun != null -> if (communityRun!!.second) tr("Your cubes") else tr("Community cubes")
            pk != null -> if (pk.second + 1 < pk.first.levels.size) tr("Next in {0}", pk.first.title) else tr("Play level {0}", prefs.level)
            replayLevel != null -> tr("Levels")
            spec.form.isNotEmpty() -> tr("Another one")
            freeRoam -> tr("Another cube")
            dailyDay != null || weekNo != null -> tr("Play level {0}", prefs.level)
            else -> tr("Next level")
        }
        // Beyond the next level: today's cube while it's still open, the reminder (offered once, after a first daily),
        // and keeping a cube you liked.
        val more = buildList {
            // Short of gold: the same level again, straight from here.
            if (medalLevel != null && medal != null && medal < Medals.GOLD)
                add(SheetAction(if (medal == Medals.BRONZE) tr("Again for silver") else tr("Again for gold"), Glyph.REPLAY) { startLevelAgain(medalLevel) })
            // Easy got you through the first two sizes: time to hear about the clock. Offered once.
            if (arrived != null && arrived.level >= 6 && !prefs.stepUpAsked && (diff == Difficulty.EASY || diff == Difficulty.ZEN) && prefs.difficulty == diff) {
                prefs.stepUpAsked = true
                add(SheetAction(tr("Step up to Normal · ×{0} XP", Difficulty.NORMAL.xpMult), Glyph.SETTINGS) {
                    prefs.difficulty = Difficulty.NORMAL; toast(tr("Normal from the next level: 3 lives and a relaxed timer. Mode on the Play screen changes it back."))
                })
            }
            if (endless < 0 && dailyDay == null && prefs.dailyDone != utcDay())
                add(SheetAction(prefs.liveStreak(utcDay()).let { if (it > 0) tr("Today's cube · {0}-day streak", it) else tr("Play today's cube") }, Glyph.FLAME) { startDaily() })
            if (firstDaily && !prefs.streakReminder && !prefs.reminderAsked) {
                prefs.reminderAsked = true
                add(SheetAction(tr("Remind me tomorrow"), Glyph.BELL) {
                    setReminder(true); toast(tr("One reminder a day at {0}, only if the cube isn't solved. You → Daily reminder changes it.", hourName(prefs.reminderHour)))
                })
            }
            // The solve as a looping clip: the cube turning while the arrows leave in the order they were tapped.
            if (moves.isNotEmpty() && diff != Difficulty.CLEAN) {
                val taken = moves.map { it.copyOf() }; val cube = spec; val goal = roundFull
                // The camera as it was at every tap, if the whole round was played in one go.
                val cams = taken.indices.map { poses[it] ?: return@map null }.takeIf { all -> all.none { it == null } }?.filterNotNull()
                add(SheetAction(tr("Share as a clip"), Glyph.REPLAY, keep = true) { shareClip(cube, taken, goal, shareLine, tr("My solve in Cubit · {0}\n{1}", shareLine, Links.WEB), cams) })
            }
            if (freeRoam && endless < 0 && packRun?.first?.name != MY_PACK && spec.form.isEmpty())
                add(SheetAction(tr("Save cube to {0}", tr(MY_PACK)), Glyph.BADGE) { prefs.myPack = spec.copy(lap = false, hydra = false).let { s -> prefs.myPack.filter { it != s } + s }; toast(tr("Saved to {0} in Explore → Puzzle packs", tr(MY_PACK))) })
        }
        showSheet(if (endless > 0) tr("Cube {0} cleared", endless) else if (roundFull) tr("Cube cleared") else tr("Pink arrow freed"), rows, notes, nextText,
            onShare = { shareCard(shareLine, score, t, cleared, perfect, taps, mistakes) }, below = xpBox, sign = arrivalSign, more = more, news = "win",
            ask = askBox(true, medalLevel, if (seriesStamp) tr("Series finished!") else arrived?.takeIf { it.star > 0 }?.let { "${it.name}!" })) {
            when {
                endless > 0 -> endlessShop()
                adventRun != null -> { leaveGame(); adventPage() }
                seriesRun != null -> { leaveGame(); seriesPage() }
                communityRun != null -> { val test = communityRun!!.second; leaveGame(); communityPage(if (test) 2 else 0) }
                pk != null && pk.second + 1 < pk.first.levels.size -> startPack(pk.first, pk.second + 1)
                // Usually started from the Levels page, which leaveGame has just redrawn where it was scrolled to.
                replayLevel != null -> { leaveGame(); if (pages.lastOrNull()?.name != tr("Levels")) levelsPage() }
                spec.form.isNotEmpty() -> Form.of(spec.form)?.let { startForm(it) }
                pk == null && freeRoam -> startFree(LevelSpec(spec.n, spec.maxLen, Random.nextLong()))
                else -> startCampaign()
            }
        }
        val run = runId
        if (prefs.postOnline && run != null) Net.finishRun(prefs, run, ArrayList(moves)) { res ->
            // Land after the sheet's own clatter so the rank is the last row to settle.
            handler.postDelayed({
                rankFlap.text = when {
                    res == null -> "----"
                    res.status == "review" -> tr("HELD") // looked automated; an admin has to approve it
                    res.rank > 0 -> "#%d".format(res.rank.coerceAtMost(999))
                    else -> "----"
                }
            }, 1200)
        }
    }

    private fun lose(reason: String) {
        pauseClock(); running = false
        closeSheet() // time can run out behind "Leave this level?": that prompt no longer applies
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // the result sheet may sit there a while
        Sfx.lose(); Haptics.lose()
        game?.inputEnabled = false
        updateHud()
        val g = game
        val rows = listOf(tr("Cleared") to (flap(3, 26f, right = true) to "%d".format(g?.let { it.total - it.remaining } ?: 0)))
        // A lost round still counts toward today's goals: its arrows, its best combo.
        val goalsDone = countGoals(false, g?.let { it.total - it.remaining } ?: 0, false)
        if (goalsDone.isNotEmpty()) { val lv = playerLevel(prefs.xp).first; prefs.xp = prefs.xp + goalsDone.size * Goals.XP; prefs.hints = prefs.hints + (playerLevel(prefs.xp).first - lv) }
        val goalLine = listOfNotNull(goalNote(goalsDone))
        prefs.savedRun = null
        if (!tutorial) prefs.recordRun(diff, false, mistakes, elapsedSec().toInt())
        if (endless >= 0) {
            val n = endless
            val top = if (endlessDay != null) prefs.dailyEndlessBest else prefs.endlessBest
            val best = n > 0 && n >= top
            showSheet(tr("Endless over"), listOf(tr("Cubes") to (flap(maxOf(3, n.toString().length), 26f, right = true) to n.toString())),
                listOf(tr("{0} on cube {1}.", reason, n + 1), if (best) tr("Your best endless run yet") else (if (top == 1) tr("Your best: {0} cube", top) else tr("Your best: {0} cubes", top))) + goalLine,
                if (endlessDay != null) tr("Try today's again") else tr("New endless run")) { startEndless(daily = endlessDay != null) }
            return
        }
        // A friend's challenge keeps its mode; everywhere else an easier one is a tap away, and Try again plays on it.
        showSheet(reason, rows, listOf((if (roundFull) tr("The cube isn't clear yet.") else tr("The pink arrow is still stuck.")) + tr(" An easier mode gives more lives and time.")) + goalLine, tr("Try again"),
            news = if (reason == tr("Time's up")) "late" else "lose",
            ask = askBox(false, replayLevel ?: prefs.level.takeIf { roundKind() == RoundKind.CAMPAIGN }),
            more = if (challenge == null) listOf(SheetAction(tr("Change mode"), Glyph.SETTINGS, keep = true) { modeSheet() }) else emptyList()) { startRound(spec, baseLabel) }
    }

    /** Where this round is being played, as far as the day's goals care. */
    private fun roundKind() = when {
        endless >= 0 -> RoundKind.ENDLESS
        archiveDay != null -> RoundKind.ARCHIVE
        dailyDay != null -> RoundKind.DAILY
        weekNo != null -> RoundKind.WEEKLY
        packRun != null -> RoundKind.PACK
        challenge != null || adventRun != null || seriesRun != null || speed != null || communityRun != null -> RoundKind.OTHER
        freeRoam -> RoundKind.CUSTOM
        else -> RoundKind.CAMPAIGN
    }

    /** Counts a finished round toward today's goals and returns the ones it completed. The third also earns a hint. */
    private fun countGoals(won: Boolean, cleared: Int, perfect: Boolean): List<Goal> {
        if (tutorial) return emptyList()
        val day = utcDay(); val goals = Goals.forDay(day); val had = prefs.goalProgress(day)
        val now = Goals.advance(goals, had, RoundFacts(won, cleared, perfect, bestCombo, hinted || usedPowerups.isNotEmpty(), roundKind()))
        prefs.setGoalProgress(day, now)
        val fresh = goals.filterIndexed { i, g -> had[i] < g.target && now[i] >= g.target }
        if (fresh.isNotEmpty() && Goals.done(goals, now) == goals.size) { prefs.hints = prefs.hints + Goals.HINTS; prefs.goalDays = prefs.goalDays + 1 }
        return fresh
    }

    /** One line for the result sheet about the goals this round completed, or null. */
    private fun goalNote(done: List<Goal>): String? {
        if (done.isEmpty()) return null
        val day = utcDay(); val all = Goals.forDay(day).let { Goals.done(it, prefs.goalProgress(day)) == it.size }
        return (if (done.size == 1) tr("Goal done · ") else tr("Goals done · ")) + done.joinToString(" · ") { it.text } + tr(" · +{0} XP", done.size * Goals.XP) +
            if (all) tr(" · all three today: +{0} hint", Goals.HINTS) else ""
    }

    /** A button under a result sheet's main ones. It dims once tapped, unless it's worth tapping twice ([keep]). */
    private class SheetAction(val text: String, val glyph: Glyph, val keep: Boolean = false, val act: () -> Unit)

    /**
     * The result sheet over the cube: a title, [below] it (the XP bar on a win), the numbers as split-flaps, a few
     * [notes], then the buttons. The yellow one is always the way on; Menu always leaves; [more] are optional extras.
     */
    private fun showSheet(title: String, rows: List<Pair<String, Pair<FlapView, String>>>, notes: List<String>, primaryText: String, onShare: (() -> Unit)? = null,
                          below: View? = null, sign: View? = null, more: List<SheetAction> = emptyList(), ask: View? = null, news: String? = null, onPrimary: () -> Unit) {
        val o = hud?.sheet ?: return
        o.removeAllViews()
        val c = column().apply { background = rect(th.panel, 10); setPadding(dp(24), dp(24), dp(24), dp(24)) }
        c.add(display(title, 34f))
        // The stationmaster has something to say ("win", "lose" and "late" in assets/fun).
        if (news != null && prefs.funNews) Fun.line(news)?.let { c.add(tv(it, 15.5f, Fonts.body, th.accent).apply { setLineSpacing(0f, 1.25f) }, 8) }
        below?.let { c.add(it, 16) }
        sign?.let { c.add(it, 16) }
        rows.forEachIndexed { i, (name, fv) ->
            val r = row().apply { minimumHeight = dp(48) }
            r.add(title(name).apply { setTextColor(th.muted) }, 0, 0, WRAP_CONTENT, 1f)
            r.add(fv.first, 0, WRAP_CONTENT)
            c.add(r, if (i == 0) 16 else 6)
        }
        // Each note is "What · the detail": what happened stands out, so the list scans as separate things.
        notes.forEachIndexed { i, n ->
            val cut = n.indexOf(" · ")
            val text = android.text.SpannableString(n).apply { if (cut > 0) setSpan(android.text.style.ForegroundColorSpan(th.text), 0, cut, 0) }
            c.add(tv("", 15f, Fonts.body, th.muted).apply { this.text = text; setLineSpacing(0f, 1.3f); breakStrategy = android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY }, if (i == 0) 20 else 10)
        }
        ask?.let { c.add(it, 16) }
        c.add(primary(primaryText) { onPrimary() }, 24)
        val btns = row()
        btns.add(secondary(tr("Menu")) { leaveGame() }, 0, 0, WRAP_CONTENT, 1f)
        if (onShare != null) btns.add(secondary(tr("Share"), glyph = Glyph.SHARE) { onShare() }, 0, 0, WRAP_CONTENT, 1f).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(12) }
        c.add(btns, Gap.ITEM)
        more.forEach { a -> lateinit var b: View; b = secondary(a.text, glyph = a.glyph) { a.act(); if (!a.keep) { b.alpha = 0.4f; b.isEnabled = false } }; c.add(b, Gap.ITEM)}
        o.addView(ScrollView(this).apply { addView(c) }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(side(), 0, side(), dp(12)) })
        o.visibility = View.VISIBLE
        rows.forEach { it.second.first.setInstant("") }
        if (motionEnabled()) {
            o.alpha = 0f; o.animate().alpha(1f).setDuration(180).start()
            c.translationY = dp(80).toFloat(); c.animate().translationY(0f).setDuration(360).setInterpolator(DecelerateInterpolator(2.5f)).start()
        }
        // Each board row clatters in after the previous one.
        rows.forEachIndexed { i, (_, fv) -> handler.postDelayed({ fv.first.text = fv.second }, 300L + i * 220L) }
    }
}

/** Where the invitation to the Google Play test comes from; spam filters like to catch it. */
private const val TESTER_MAIL = "tay@taymaerz.de"
private const val KOFI = "https://ko-fi.com/taygotkofi"
/** startActivityForResult codes for the backup file pickers. */
private const val REQ_SAVE_BACKUP = 41
private const val REQ_OPEN_BACKUP = 42
/** A backup is a few hundred kilobytes at most; a file far bigger than this isn't one. */
private const val MAX_BACKUP_BYTES = 16 * 1024 * 1024
