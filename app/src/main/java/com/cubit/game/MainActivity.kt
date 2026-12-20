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

    private enum class Tab(val label: String, val glyph: Glyph) {
        PLAY("Play", Glyph.CUBE), MODES("Modes", Glyph.MORE), SOCIAL("Social", Glyph.RANKS), SETTINGS("Settings", Glyph.SETTINGS)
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
    // Powerups: one charge each per round.
    private val usedPowerups = HashSet<Powerup>()
    private val powerupBtns = HashMap<Powerup, View>()
    private var shield = false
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
        super.onCreate(savedInstanceState)
        CrashReports.install(this)
        Fonts.load(this)
        prefs = Prefs(this)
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
        if (savedInstanceState == null) showIntro { if (!prefs.onboarded) showSetup() else { if (!fromRecents) handleLink(intent); maybeWhatsNew() } } else if (!prefs.onboarded) showSetup()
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
            c.add(display("Join the World Cube?", 30f))
            c.add(body("It's played on the Cubit board, so this turns on global rankings: your name and level go on the board too.", th.muted), 8)
            c.add(primary("Turn on and join", Glyph.CUBE) { closeSheet(); prefs.postOnline = true; openWorld() }, 20)
            c.add(secondary("Not now") { closeSheet() }, 10)
            return
        }
        val serial = ++worldSerial
        toast("Fetching the World Cube…")
        // A level started while this was loading keeps the screen.
        Net.world(null, 0) { st -> if (serial == worldSerial && gameLayer == null) { if (st == null) toast("Couldn't reach the World Cube (${Net.lastError})") else showWorld(st) } }
    }

    private fun closeWorld() {
        worldSerial++
        worldLayer?.let { root.removeView(it) }; worldLayer = null
        shell.visibility = View.VISIBLE; systemBars(th.bg, th.bg, th.isLight); Music.menu(); showTab(tab)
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
        strip.add(iconButton(Glyph.CLOSE, "Leave the World Cube") { closeWorld() }, 0, dp(48), dp(48))
        val compactWorld = resources.configuration.screenWidthDp < 350 && resources.configuration.fontScale > 1.5f
        val tBox = column().apply { setPadding(dp(14), 0, 0, 0) }
        tBox.add(hudLabel("World Cube", compactWorld)); tBox.add(flap(5, hudFlapSp(24f)).apply { setInstant("#%04d".format(id % 10000)) }, 4, WRAP_CONTENT)
        strip.add(tBox, 0, WRAP_CONTENT); strip.space(0, 1f)
        val leftFlap = flap(5, hudFlapSp(24f), right = true).apply { haptics = false; sound = false; setInstant("%5d".format(first.left)) }
        val lBox = column().apply { gravity = Gravity.END; setPadding(0, 0, dp(6), 0) }
        lBox.add(hudLabel("Arrows left", compactWorld), 0, WRAP_CONTENT); lBox.add(leftFlap, 4, WRAP_CONTENT)
        strip.add(lBox, 0, WRAP_CONTENT)
        ui.add(strip)
        val who = tv("", 14f, Fonts.body, th.muted).apply { setPadding(dp(16), dp(10), dp(16), 0) }
        ui.add(who)
        ui.space(0, 1f)
        val foot = row().apply { setPadding(dp(16), dp(10), dp(12), dp(16)) }
        foot.add(tv("Every arrow you clear is gone for everyone. Free the pink one to win the cube.", 14f, Fonts.body, th.muted), 0, 0, WRAP_CONTENT, 1f)
        foot.add(iconButton(Glyph.RECENTER, "Reset camera, or find the last arrows") { if (gv.remaining <= 6) gv.findNext() else gv.resetView() }, 0, dp(48), dp(48))
        ui.add(foot)
        layer.addView(ui, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(layer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        systemBars(th.panel, th.bg, th.isLight); Music.game()
        fun describe(st: WorldState) {
            who.text = (if (st.players == 0) "Nobody has cleared an arrow on this cube yet. Be first." else "${st.players} player${if (st.players == 1) "" else "s"} on this cube") +
                (st.top.takeIf { it.isNotEmpty() }?.joinToString(", ", " · most: ") { (n, k) -> "$n $k" } ?: "") +
                (st.lastWinner?.let { " · #${st.lastId} was freed by $it" } ?: "")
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
                        toast("You freed World Cube #$id! Your name is on it for good.")
                        handler.postDelayed({ if (serial == worldSerial) openWorld() }, 3000) // then the next one
                    } else if (res.optString("why") == "new cube") { toast("Someone just freed that one. Here's the new World Cube."); openWorld() }
                }
            }
        }
        // Live: what everyone else clears flies off your screen too.
        val poll = object : Runnable {
            override fun run() {
                if (serial != worldSerial) return
                Net.world(id, v) { st ->
                    if (serial != worldSerial) return@world
                    if (st != null && st.id != id) { toast("World Cube #$id was freed${st.lastWinner?.let { " by $it" } ?: ""}. On to #${st.id}."); showWorld(st); return@world }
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
     * with scene "level:12", "free:<n>:<maxLen>:<seed>", "endless" or "home", and optional --es mode NORMAL|CLEAN|…,
     * --ez full true, --ei taps <before pink>, --ef pace <tap speed>. The app plays itself with a slow camera drift and
     * a ring on each tap. Rankings are switched off so demo runs never reach the board. Release builds ignore it.
     */
    private fun startDemo(i: android.content.Intent?): Boolean {
        val scene = i?.getStringExtra("demo") ?: return false
        if (!BuildConfig.DEBUG) return false
        i.removeExtra("demo")
        prefs.onboarded = true; prefs.tutorialDone = true; prefs.postOnline = false; prefs.bombSeen = true; prefs.seenVersion = appVersion; prefs.cloudAsked = true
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

    /** cubit://daily/<day>, week/<week>, challenge/<run>, pack/<pack> and friend/<code>, from shared links and the streak reminder. */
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
            "challenge" -> Links.parseChallenge(arg)?.let { startChallenge(it) } ?: toast("That challenge link is broken")
            "pack" -> {
                val pk = Links.parsePack(arg) ?: run { toast("That pack link is broken"); return }
                when {
                    prefs.allPacks().any { it.name == pk.name && it.levels == pk.levels } -> {}
                    prefs.allPacks().any { it.name == pk.name } -> { toast("You already have a pack called ${pk.name}"); return }
                    else -> prefs.sharedPacks = prefs.sharedPacks + arg
                }
                toast("${pk.name} is in Modes → Puzzle packs"); showTab(Tab.MODES); packsSheet()
            }
            "friend" -> Links.cleanCode(arg)?.let { addFriend(it) { ranksMode = 5; showTab(Tab.SOCIAL) } }
            "name" -> arg.trim().take(32).takeIf { it.isNotEmpty() }?.let { startFree(nameSpec(it), "Cube of $it") }
            "world" -> openWorld()
            "club" -> cleanClubCode(arg)?.let { code ->
                if (!prefs.postOnline) { toast("Clubs need global rankings: turn them on in Settings"); return }
                confirm("Join club $code?", "Your XP this week counts for the club. You can leave any time.", "Not now", "Join") {
                    closeSheet(); Net.joinClub(prefs, code) { why -> if (why != null) toast(why) else { toast("You're in!"); ranksMode = 6; showTab(Tab.SOCIAL) } }
                }
            }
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
        if (code == prefs.friendCode) { toast("That's your own code"); return }
        if (!prefs.postOnline) { prefs.friends = prefs.friends + code; toast("Friend added. Turn on global rankings to see their runs."); then(); return }
        Net.addFriend(prefs, code) { r ->
            when {
                r == null -> { prefs.friends = prefs.friends + code; toast("Friend added. They'll get your request once Cubit reaches the board.") }
                r.error != null -> { toast(if (r.error.startsWith("no player")) "No player has the code ${fmtCode(code)}. Check it with your friend." else r.error.replaceFirstChar { it.uppercase() }); return@addFriend }
                else -> {
                    prefs.friends = prefs.friends + code; prefs.friendsToDrop = prefs.friendsToDrop - code
                    friendInbox = friendInbox?.filter { it.code != code }
                    maybeInvitedBy(code)
                    toast(if (r.mutual) "You and ${r.name} are friends now" else "Added ${r.name} · they'll get a request to add you back")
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
            friendNotes = r.inbox; friendFeed = r.feed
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
            if (n >= goal && !prefs.goalReached) { prefs.goalReached = true; toast("Cubit reached $goal players! The $GOLD_THEME colourway is yours: Settings → Look") }
        } }
    }

    /** Notes from friends (quick messages and challenges) and what they did this week, from the last [syncFriends]. */
    private var friendNotes: List<FriendNote> = emptyList()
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
            toast("Invite reward: +${2 * n} hints and ${if (n == 1) "a streak freeze" else "$n streak freezes"}. Thanks for bringing a friend!")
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
        shareText("A Cubit puzzle pack for you: ${pk.name}, ${pk.levels.size} cubes. ${Links.WEB}?pack=${Links.packPayload(pk.name, pk.levels)}", "Share ${pk.name}")

    /**
     * The opening: a small cube spins in, CUBIT clatters onto the flap board, the line fades up, then it all fades
     * into the home screen. About two seconds; a tap skips it, and "Remove animations" skips it entirely.
     */
    private fun showIntro(then: () -> Unit) {
        if (!motionEnabled()) { then(); return }
        val layer = FrameLayout(this).apply { tag = "intro"; setBackgroundColor(th.bg); isClickable = true }
        val col = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        val cube = GameView(this).apply {
            applyStyle(this); markTarget = prefs.markTarget
            load(PuzzleCache.get(LevelSpec(4, 3, 2026))); inputEnabled = false; autoSpin = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        col.add(cube, 0, dp(280), dp(280))
        val sign = FlapView(this, 5, 46f, th.tile, th.text, false).apply { haptics = prefs.haptics; setInstant("     "); contentDescription = "Cubit" }
        col.add(sign, 18, WRAP_CONTENT)
        val line = label("Free the pink arrow", th.muted).apply { alpha = 0f }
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
        col.add(label("Building a ${s.n}×${s.n} cube"), 16, WRAP_CONTENT)
        layer.addView(col, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        val show = Runnable {
            root.addView(layer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            layer.animate().alpha(1f).setDuration(160).start()
            sign.text = "LOADING"
        }
        handler.postDelayed(show, 150)
        bg.execute {
            PuzzleCache.get(s)
            handler.post {
                handler.removeCallbacks(show)
                if (layer.parent != null) layer.animate().alpha(0f).setDuration(200).withEndAction { root.removeView(layer) }.start()
                go()
            }
        }
    }

    // The tick stops while we're in the background, or it would count that time and could end the level.
    override fun onPause() { super.onPause(); pauseClock(); handler.removeCallbacks(tick); Music.foreground = false; Music.pause(); TodayWidget.refresh(this); if (worthSaving()) saveRun() }
    override fun onResume() { super.onResume(); if (running && !tipOpen) { resumedAt = SystemClock.uptimeMillis(); handler.post(tick) }; Music.foreground = true; Music.resume() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = handleBack()

    /** Back, from the key or the gesture. Apps targeting Android 16 don't get onBackPressed, so the callback in onCreate calls this too. */
    private fun handleBack() {
        when {
            root.findViewWithTag<View>("intro") != null || root.findViewWithTag<View>("loading") != null -> {}
            root.findViewWithTag<View>("welcome") != null -> {} // setup has to be finished once
            root.findViewWithTag<View>("replay") != null -> closeReplay()
            root.findViewWithTag<View>("details") != null -> root.removeView(root.findViewWithTag("details"))
            root.findViewWithTag<View>("sheet") != null -> closeSheet()
            worldLayer != null -> closeWorld()
            gameLayer != null -> askLeave()
            tab != Tab.PLAY -> showTab(Tab.PLAY)
            android.os.Build.VERSION.SDK_INT >= 33 -> if (isTaskRoot) moveTaskToBack(true) else finish()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ---------- kit ----------

    private fun dp(v: Number) = (v.toFloat() * resources.displayMetrics.density).toInt()

    private fun tv(s: String, sp: Float, face: Typeface, color: Int = th.text, caps: Boolean = false, track: Float = 0f) = TextView(this).apply {
        text = if (caps) s.uppercase() else s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); typeface = face; setTextColor(color); letterSpacing = track
        includeFontPadding = false
    }
    private fun display(s: String, sp: Float = 40f, color: Int = th.text) = tv(s, sp, Fonts.display, color, caps = true, track = 0.01f)

    /** Keep a single-line label inside its plate at large font scales (auto-size is API 26+). */
    private fun TextView.fitWidth(maxSp: Float): TextView {
        val max = maxSp.toInt()
        // Android rejects a min == max range; five tabs at 2× font scale deliberately reach that point.
        if (android.os.Build.VERSION.SDK_INT >= 26 && max > 8)
            setAutoSizeTextTypeUniformWithConfiguration(8, max, 1, TypedValue.COMPLEX_UNIT_SP)
        else
            setTextSize(TypedValue.COMPLEX_UNIT_SP, (maxSp / resources.configuration.fontScale).coerceAtLeast(8f))
        return this
    }
    private fun headline(s: String) = tv(s, 30f, Fonts.display, caps = true)
    private fun title(s: String) = tv(s, 19f, Fonts.label, caps = true, track = 0.03f)
    private fun body(s: String, color: Int = th.text) = tv(s, 16f, Fonts.body, color).apply { setLineSpacing(0f, 1.3f) }
    private fun label(s: String, color: Int = th.muted) = tv(s, 13f, Fonts.label, color, caps = true, track = 0.08f)
    /** HUD labels shrink on a narrow screen at large font scale, where the split-flaps need the width. */
    private fun hudLabel(s: String, compact: Boolean) = tv(s, if (compact) 9f else 13f, Fonts.label, th.muted, caps = true, track = 0.08f)

    private fun rect(color: Int, radius: Int = 6, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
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
        val items = options.map { tv(it, maxSp, Fonts.label, caps = true, track = 0.04f).apply {
            gravity = Gravity.CENTER; minHeight = dp(48); maxLines = 1; fitWidth(maxSp)
        } }
        fun paint(sel: Int) = items.forEachIndexed { i, t ->
            t.background = if (i == sel) rect(th.accent) else null
            t.setTextColor(if (i == sel) th.onAccent else th.muted)
            t.contentDescription = options[i] + if (i == sel) ", selected" else ""
        }
        items.forEachIndexed { i, t ->
            t.setOnClickListener { Sfx.click(); Haptics.tick(); paint(i); onSelect(i) }
            if (scrolls) { t.setPadding(dp(14), 0, dp(14), 0); r.addView(t, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)) }
            else r.addView(t, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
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
        val r = row().apply { minimumHeight = dp(60); setPadding(0, dp(10), 0, dp(10)) }
        val texts = column()
        texts.add(tv(title, 16.5f, Fonts.bodyMedium))
        if (sub.isNotEmpty()) texts.add(tv(sub, 13.5f, Fonts.body, th.muted).apply { setLineSpacing(0f, 1.2f) }, 2)
        r.add(texts, 0, 0, WRAP_CONTENT, 1f)
        r.add(sw, 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(12) }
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
        showTab(tab, y)
        if (friendInbox == null) syncFriends()
    }

    private lateinit var navBar: LinearLayout

    /** The bottom bar: every tab one tap away, with a count on Social when friend requests wait. */
    private fun renderNav() {
        if (!::navBar.isInitialized) return
        navBar.removeAllViews()
        val asks = friendInbox.orEmpty().count { it.code !in prefs.friends } + friendNotes.size
        Tab.entries.forEach { t ->
            val on = t == tab
            val color = if (on) th.accent else th.muted
            val badge = if (t == Tab.SOCIAL && asks > 0) asks else 0
            val item = FrameLayout(this).apply {
                contentDescription = t.label + (if (badge > 0) ", $badge new from friends" else "") + if (on) ", selected" else ""
                minimumHeight = dp(48)
                pressable { if (tab != t) { Sfx.click(); showTab(t) } }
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

    /** Redrawing the same tab (a setting that rebuilds the page) keeps its scroll place; a new tab starts at the top. */
    private fun showTab(t: Tab, y: Int = if (t == tab) scrollOf(content) else 0) {
        tab = t
        content.removeAllViews()
        val page = when (t) { Tab.PLAY -> playTab(); Tab.MODES -> modesTab(); Tab.SOCIAL -> ranksTab(); Tab.SETTINGS -> settingsTab() }
        renderNav()
        content.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (y > 0) {
            // Scroll after layout but before the first draw: a post could run before layout (clamped to 0) or after a frame at the top.
            page.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean { page.viewTreeObserver.removeOnPreDrawListener(this); page.scrollTo(0, y); return false }
            })
            return
        }
        if (motionEnabled()) { page.alpha = 0f; page.translationY = dp(10).toFloat(); page.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(DecelerateInterpolator(2f)).start() }
    }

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
    private fun header(name: String): View = tv(name, 34f, Fonts.display, caps = true).apply { minHeight = dp(44); gravity = Gravity.CENTER_VERTICAL }

    private fun playTab(): View {
        val (scroll, col) = page()

        // Top: the wordmark, and you (level and XP) on a plate that opens your profile.
        val top = row()
        top.add(IconView(this, Glyph.CUBE, th.accent, 26), 0, WRAP_CONTENT)
        top.add(display("Cubit", 30f).apply { setPadding(dp(8), 0, 0, 0) }, 0, 0, WRAP_CONTENT, 1f)
        val (lvl, into, need) = playerLevel(prefs.xp)
        val me = row().apply {
            background = rect(th.panel, stroke = th.hairline); setPadding(dp(5), dp(5), dp(14), dp(5)); minimumHeight = dp(48)
            contentDescription = "${prefs.name}, level $lvl. Your profile and stats"; pressable { profileSheet() }
        }
        me.add(avatar(prefs.name, 34), 0, dp(34), dp(34))
        val meText = column().apply { setPadding(dp(8), 0, 0, 0) }
        meText.add(tv("LV $lvl", 14f, Fonts.label, th.text, caps = true, track = 0.06f))
        meText.add(xpBar(into.toFloat() / need), 4, dp(60), dp(3))
        me.add(meText, 0, WRAP_CONTENT)
        top.add(me, 0, WRAP_CONTENT)
        col.add(top, 4)

        // The cube is the screen: open the app, see the next level, tap Play.
        val saved = prefs.savedRun?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
        val level = prefs.level
        val demo = GameView(this).apply { applyStyle(this); markTarget = prefs.markTarget; contentDescription = "Preview of level $level"; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        val cubeH = (resources.displayMetrics.heightPixels * 0.40f).toInt().coerceIn(dp(220), dp(420))
        col.add(demo, 6, MATCH_PARENT, cubeH)
        if (saved != null) col.add(label("Saved level").apply { gravity = Gravity.CENTER }, 2)
        // The split-flap sign is Cubit's signature; the next level clatters into place like a departure board.
        val sign = flap(9, fitFlapSp(9, 30f)).apply {
            setInstant("         ")
            contentDescription = if (saved != null) "Saved level" else "Level $level"
        }
        col.add(row().apply { gravity = Gravity.CENTER_HORIZONTAL; addView(sign) }, 2)
        if (saved != null && saved.optString("label").isNotEmpty())
            col.add(tv(saved.optString("label"), 18f, Fonts.label, th.text, caps = true, track = 0.03f).apply {
                gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            }, 4)
        handler.postDelayed({ sign.text = if (saved != null) "SAVED RUN" else "LEVEL %03d".format(level % 1000) }, 200)
        val rules = tv("", 14f, Fonts.body, th.muted).apply { gravity = Gravity.CENTER }
        col.add(rules, 6)
        col.add(primary(if (saved != null) "Continue" else "Play") {
            if (saved != null) resumeRun(saved) else if (prefs.tutorialDone) startCampaign() else startTutorial()
        }.apply { minimumHeight = dp(64) }, 18)
        var puzzle: Puzzle? = null
        fun describe() {
            if (saved != null) { rules.text = if (saved.optBoolean("shop")) saved.optInt("endless").let { "$it cube${if (it == 1) "" else "s"} cleared" } else "${saved.optInt("left")} arrows left"; return }
            val pz = puzzle ?: run { rules.text = "Building the cube…"; return }
            val d = prefs.difficulty; val n = pz.cube.n
            val t = d.timeLimitSec(pz.paths.size)
            rules.text = listOfNotNull("$n×$n", "${pz.paths.size} arrows", "par ${if (prefs.fullClear) pz.paths.size else mustClear(pz) + 1}",
                if (d == Difficulty.CLEAN) null else if (d.lives == 0) "no lives" else "${d.lives} ${if (d.lives == 1) "life" else "lives"}",
                if (t > 0) "%d:%02d".format(t / 60, t % 60) else null).joinToString("  ·  ")
        }
        describe()
        // Big cubes take a moment to build: do it off the main thread, then hand the cube to the preview.
        bg.execute {
            val pz = PuzzleCache.get(specForLevel(level).let { it.copy(lap = prefs.difficulty == Difficulty.NIGHTMARE, special = it.special && !prefs.plainCubes) })
            handler.post { puzzle = pz; demo.load(pz); demo.inputEnabled = false; demo.autoSpin = true; demo.glass = prefs.difficulty == Difficulty.CLEAN; describe() }
        }
        if (saved != null) col.add(tv("Discard saved level", 13f, Fonts.label, th.muted, caps = true, track = 0.06f).apply {
            gravity = Gravity.CENTER; minHeight = dp(48)
            pressable { confirm("Discard saved level?", "Its progress is lost.", "Keep it", "Discard") { closeSheet(); prefs.savedRun = null; showTab(Tab.PLAY) } }
        }, 4)

        // How you play, one tap away: the mode, and Clean on its own.
        val chips = plates()
        val clean = prefs.difficulty == Difficulty.CLEAN
        chips.addView(plate("Mode · ${prefs.lastMode.label}", false, "Mode: ${prefs.lastMode.label}. Lives and timer") { modeSheet() }.apply { alpha = if (clean) 0.5f else 1f })
        chips.addView(plate("Clean", clean, "Clean mode: just the cube, no lives, no timer") {
            Sfx.click(); Haptics.tick()
            prefs.difficulty = if (clean) prefs.lastMode else Difficulty.CLEAN
            showTab(Tab.PLAY)
        })
        if (prefs.fullClear) chips.addView(plate("Full clear", true, "Full clear is on. Change it in Modes") { showTab(Tab.MODES) })
        col.add(row().apply { gravity = Gravity.CENTER_HORIZONTAL; addView(chips, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)) }, 12)

        // Today's shared cubes sit right on the home screen, so nobody has to dig for them.
        val day = utcDay(); val week = utcWeek(); val streak = prefs.liveStreak(day)
        col.add(label("Today"), 24)
        val dailyDone = prefs.dailyDone == day
        card(col, Glyph.FLAME, "Daily cube #${day - FIRST_DAILY + 1}", when {
            dailyDone -> "Done · $streak-day streak · next in ${untilNextDay()}"
            streak > 0 -> "Keep your $streak-day streak"
            else -> "Same 12×12 cube for everyone"
        }, highlight = !dailyDone, action = if (dailyDone) "Again" else "Play", top = 8) { startDaily() }
        WrappedYear.season(day)?.let { y ->
            card(col, Glyph.BADGE, "Your $y in Cubit", if (prefs.wrappedSeen == y) "Your year in numbers" else "Your year is ready!", highlight = prefs.wrappedSeen != y, action = "Open") { wrappedSheet(y) }
        }
        Advent.season(day)?.let { (year, open) ->
            val done = prefs.adventDoors(year)
            card(col, Glyph.BADGE, "Advent calendar", Advent.status(open, done), highlight = open !in done, action = "Open") { adventSheet() }
        }
        val weekDone = prefs.weeklyDone == week
        card(col, Glyph.RANKS, "Weekly challenge", if (weekDone) "Done · resets Monday" else "16×16 · earns a streak freeze",
            action = if (weekDone) "Again" else "Play") { startWeekly() }
        homeNotices(col)
        return scroll
    }

    /** How long until the next daily cube (midnight UTC), as "5h 12m" or "12m". */
    private fun untilNextDay(): String {
        val mins = ((86_400_000L - System.currentTimeMillis() % 86_400_000L) / 60_000L).toInt().coerceAtLeast(1)
        return if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins}m"
    }

    /** Every way to play beyond the next level: how you play on top, then the modes, each saying where you stand. */
    private fun modesTab(): View {
        val (scroll, col) = page()
        col.add(header("Modes"))
        col.add(label("How you play · applies everywhere"), 14)
        val chips = plates()
        Difficulty.entries.forEach { d ->
            chips.addView(plate(d.label, d == prefs.difficulty, "${d.label}: ${d.blurb}") { prefs.difficulty = d; Sfx.click(); Haptics.tick(); showTab(Tab.MODES) })
        }
        col.add(chips, 10)
        val d = prefs.difficulty
        col.add(tv("${d.blurb} · ×%.1f XP".format(d.xpMult), 13.5f, Fonts.body, th.muted), 10)
        val fc = column().apply { background = rect(th.panel); setPadding(dp(16), 0, dp(16), 0) }
        fc.add(switchRow("Full clear", "Clear every arrow; the pink one leaves last.", prefs.fullClear) { prefs.fullClear = it })
        col.add(fc, 12)

        val day = utcDay()
        col.add(label("Together"), 26)
        card(col, Glyph.CUBE, "World Cube", "One giant cube everyone clears, live", highlight = true, top = 8) { openWorld() }
        val todayBest = if (prefs.dailyEndlessDay == day) prefs.dailyEndlessBest else 0
        card(col, Glyph.BOLT, "Today's endless", "The same run of cubes for everyone" + if (todayBest > 0) " · best $todayBest" else "") { startEndless(daily = true) }
        card(col, Glyph.RANKS, "Community cubes", "Cubes players made · play and like them") { communitySheet() }

        col.add(label("Your way"), 26)
        val packs = prefs.allPacks(); val packsDone = packs.count { prefs.packSolved(it) >= it.levels.size }
        val missed = (maxOf(FIRST_DAILY, day - 30) until day).count { it !in prefs.dailyDays && it !in prefs.archiveDays }
        tileGrid(col, listOf(
            Triple(Glyph.BOLT, "Endless" to ("Cube after cube" + if (prefs.endlessBest > 0) " · best ${prefs.endlessBest}" else "")) { startEndless() },
            Triple(Glyph.BADGE, "Puzzle packs" to ("${packs.size} packs" + if (packsDone > 0) " · $packsDone done" else "")) { packsSheet() },
            Triple(Glyph.REPLAY, "Past dailies" to (if (missed > 0) "$missed missed this month" else "All caught up")) { archiveSheet(0) },
            Triple(Glyph.CUBE, "Cube maker" to "Build one, share it") { makerSheet() },
            Triple(Glyph.SHARE, "Name cube" to "Any name makes a cube") { nameSheet() },
            Triple(Glyph.ROAM, "Free roam" to "Any size, or replay a level") { freeRoamSheet() },
        ), top = 8)
        card(col, Glyph.HINT, "How to play", "The tutorial, again", top = 10) { startTutorial() }
        card(col, Glyph.RECENTER, "Controls", "Every tap, hold and swipe on one page") { controlsSheet() }
        return scroll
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
        val r = row().apply { background = rect(th.panel, stroke = th.hairline); setPadding(dp(16), dp(10), dp(8), dp(10)) }
        val t = column()
        t.add(label(head, th.accent)); t.add(tv(text, 15f, Fonts.body), 4)
        r.add(t, 0, 0, WRAP_CONTENT, 1f)
        if (action != null) r.add(tv(action, 16f, Fonts.label, th.accent, caps = true, track = 0.05f).apply {
            setPadding(dp(10), dp(12), dp(6), dp(12)); contentDescription = action; pressable(onAction)
        }, 0, WRAP_CONTENT)
        val x = plainIcon(Glyph.CLOSE, "Dismiss", th.muted) { onClose(); r.visibility = View.GONE }
        r.add(x, 0, dp(48), dp(48))
        col.add(r, 10)
    }

    /** At most one quiet card on the home screen: a new version, or how yesterday's daily cube went. */
    private fun homeNotices(col: LinearLayout) {
        val today = utcDay()
        val latest = prefs.latestVersion
        if (BuildConfig.UPDATE_CHECK && latest != null && Net.newer(latest, appVersion) && latest != prefs.dismissedVersion) {
            notice(col, "Update", "Cubit $latest is out.", "Get it", {
                runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/taynotfound/cubit/releases/latest/download/Cubit.apk"))) }
            }) { prefs.dismissedVersion = latest }
            return
        }
        if (BuildConfig.UPDATE_CHECK && prefs.autoUpdate && prefs.updateCheckedDay != today) Net.latestVersion { v ->
            if (v != null) { prefs.latestVersion = v; prefs.updateCheckedDay = today }
            if (v != null && Net.newer(v, appVersion) && tab == Tab.PLAY && gameLayer == null) showTab(Tab.PLAY)
        }
        // GitHub build only, once, after a few wins: Google Play needs testers before Cubit can be listed there.
        // Never in the F-Droid build (no nudging towards a proprietary store) or the Play build itself.
        if (BuildConfig.TESTER_ASK && !prefs.testerAsked && prefs.solved >= 5) {
            notice(col, "Testers wanted", "Cubit needs testers to get onto Google Play: 15 people who keep it installed for 14 days. Got a minute? The link to join comes by email from $TESTER_MAIL.", "Help out", {
                prefs.testerAsked = true; prefs.testerMailNoted = true
                runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://taynotfound.github.io/cubit/#testers"))) }
            }) { prefs.testerAsked = true; prefs.testerMailNoted = true }
            return
        }
        // Once, for everyone who saw that ask before it said where the invitation comes from: many signed up and never
        // joined, because the email with the link sat in their spam folder.
        if (BuildConfig.TESTER_ASK && prefs.testerAsked && !prefs.testerMailNoted) {
            notice(col, "Signed up to test?", "The link to join the Google Play test comes by email from $TESTER_MAIL. Not in your inbox? Look in spam. You only count as a tester once you've joined through that link.", "How", {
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
                val text = if (me >= 0) "You finished #${me + 1} of ${board.size} on yesterday's cube." else "${board.size} players solved yesterday's cube."
                notice(holder, "Yesterday", "$text Today's is waiting.", "Play", { prefs.summarySeen = today; startDaily() }) { prefs.summarySeen = today }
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
                notice(holder, "Friends", "${q.name} added you as a friend." + if (more > 0) " $more more waiting in Social." else "", "Add back",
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
        val c = column().apply { setPadding(dp(22), dp(24), dp(22), dp(22)); isClickable = true }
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
        c.add(primary(safe) { closeSheet() }, 20)
        c.add(secondary(risky, Color.rgb(255, 107, 94)) { onRisky() }, 10)
    }

    private fun closeSheet() { root.findViewWithTag<View>("sheet")?.let { root.removeView(it) } }

    private fun modeSheet() {
        val c = openSheet()
        c.add(display("Mode", 32f))
        c.add(body("What a win takes, and how many lives and how much time you get. Clean has its own switch on the Play screen.", th.muted), 8)
        c.add(switchRow("Full clear", "Clear every arrow, not just the way out. The pink one has to leave last.", prefs.fullClear) {
            prefs.fullClear = it; handler.postDelayed({ if (tab == Tab.PLAY && gameLayer == null) showTab(Tab.PLAY) }, 200)
        }, 6)
        Difficulty.entries.filter { it != Difficulty.CLEAN }.forEach { d ->
            val on = d == prefs.difficulty
            val r = column().apply {
                background = rect(if (on) withAlpha(th.accent, 40) else th.tile, stroke = if (on) th.accent else th.hairline)
                setPadding(dp(16), dp(12), dp(16), dp(12)); contentDescription = "${d.label}: ${d.blurb}"
                pressable { prefs.difficulty = d; closeSheet(); showTab(Tab.PLAY) } // picking a mode also leaves Clean
            }
            val head = row()
            head.add(title(d.label), 0, 0, WRAP_CONTENT, 1f)
            head.add(label("×%.1f XP".format(d.xpMult), if (on) th.accent else th.muted), 0, WRAP_CONTENT)
            r.add(head); r.add(tv(d.blurb, 14f, Fonts.body, th.muted), 4)
            c.add(r, 10)
        }
    }

    /** A row card: an icon on its own plate, title and status, and an optional [action] button on the right.
     *  [highlight] marks what's waiting for you. */
    private fun card(c: LinearLayout, glyph: Glyph, name: String, status: String, highlight: Boolean = false, action: String? = null, top: Int = 10, onClick: () -> Unit) {
        val r = row().apply {
            background = rect(th.panel, stroke = if (highlight) th.accent else th.hairline)
            setPadding(dp(14), dp(12), dp(12), dp(12)); minimumHeight = dp(72); contentDescription = "$name. $status"
        }
        r.add(iconPlate(glyph, highlight), 0, dp(40), dp(40))
        val t = column().apply { setPadding(dp(14), 0, dp(10), 0) }
        t.add(title(name).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        t.add(tv(status, 13.5f, Fonts.body, th.muted).apply { maxLines = 2; setLineSpacing(0f, 1.15f) }, 2)
        r.add(t, 0, 0, WRAP_CONTENT, 1f)
        if (action != null) r.add(tv(action, 15f, Fonts.label, if (highlight) th.onAccent else th.text, caps = true, track = 0.05f).apply {
            gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); minHeight = dp(48)
            background = if (highlight) rect(th.accent) else rect(th.bg, stroke = th.hairline)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, 0, WRAP_CONTENT)
        else r.add(IconView(this, Glyph.ARROW, th.muted, 18), 0, WRAP_CONTENT)
        r.pressable(onClick)
        c.add(r, top)
    }

    /** A glyph on a small enamel plate: accent when [lit]. */
    private fun iconPlate(glyph: Glyph, lit: Boolean = false, size: Int = 22) = FrameLayout(this).apply {
        background = rect(if (lit) th.accent else th.bg)
        addView(IconView(this@MainActivity, glyph, if (lit) th.onAccent else th.accent, size), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Square-ish tiles two to a row: plate, title, one line of status. */
    private fun tileGrid(c: LinearLayout, tiles: List<Triple<Glyph, Pair<String, String>, () -> Unit>>, top: Int = 10) {
        tiles.chunked(2).forEachIndexed { i, pair ->
            val line = row().apply { gravity = Gravity.TOP }
            pair.forEachIndexed { j, (glyph, text, onClick) ->
                val t = column().apply {
                    background = rect(th.panel, stroke = th.hairline); setPadding(dp(14), dp(14), dp(14), dp(14))
                    minimumHeight = dp(116); contentDescription = "${text.first}. ${text.second}"
                }
                t.add(iconPlate(glyph, size = 20), 0, dp(36), dp(36))
                t.add(tv(text.first, 16.5f, Fonts.label, th.text, caps = true, track = 0.03f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, 12)
                t.add(tv(text.second, 13f, Fonts.body, th.muted).apply { maxLines = 2; setLineSpacing(0f, 1.15f) }, 2)
                t.pressable(onClick)
                line.add(t, 0, 0, MATCH_PARENT, 1f).let { if (j > 0) (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(10) }
            }
            if (pair.size == 1) line.space(0, 1f).also { (line.getChildAt(1).layoutParams as LinearLayout.LayoutParams).marginStart = dp(10) }
            c.add(line, if (i == 0) top else 10)
        }
    }

    /** An enamel plate for picking one of a few things; [on] fills it with the accent. */
    private fun plate(text: String, on: Boolean, desc: String = text, onClick: () -> Unit) = tv(text, 15f, Fonts.label, if (on) th.onAccent else th.text, caps = true, track = 0.04f).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(16), 0, dp(16), 0)
        background = if (on) rect(th.accent) else rect(th.panel, stroke = th.hairline)
        contentDescription = desc + if (on) ", selected" else ""
        pressable(onClick)
    }

    private fun plates(): FlowLayout = FlowLayout(this, dp(8), dp(8))

    /** A sheet opened from Modes: a way back, then the title. */
    private fun subSheet(name: String): LinearLayout {
        val c = openSheet()
        val head = row()
        head.add(plainIcon(Glyph.ARROW, "Back to Modes") { closeSheet() }.apply { rotation = 180f }, 0, dp(48), dp(48))
        head.add(display(name, 30f).apply { setPadding(dp(6), 0, 0, 0) }, 0, 0, WRAP_CONTENT, 1f)
        c.add(head)
        return c
    }

    /** Every gesture the cube knows. Most are found by accident otherwise, the hold above all. */
    private fun controlsSheet() {
        val c = subSheet("Controls")
        listOf(
            "Tap an arrow" to "It slides off the cube if its way out is clear. If not, it bumps, and what stopped it glows red.",
            "Hold an arrow" to "Shows its way out without tapping it: green when it's clear, red when something is in the way. It shows through the cube, and it stays while you turn the cube, until your next tap.",
            "Hold a wormhole" to "Shows the ring it leads to, straight through the cube. An arrow comes out of that ring still heading the way it went in.",
            "Drag" to "Turns the cube. Let go mid-swipe and it coasts.",
            "Pinch" to "Zooms in and out. Two fingers together move the cube around.",
            "Double-tap beside the cube" to "Flips it round, so you see the three sides that were hidden.",
            "Two-finger tap" to "In Zen and Clean: takes back your last move.",
            "The target button" to "Resets the camera. With six arrows or fewer left, it turns the cube to them instead.",
        ).forEachIndexed { i, (what, how) ->
            c.add(title(what), if (i == 0) 14 else 18)
            c.add(body(how, th.muted), 4)
        }
        c.add(body("Settings → Look has a Grid: a dot on every empty cell, to follow an arrow's way to the edge.", th.muted), 22)
        c.add(primary("Got it") { closeSheet() }, 20)
    }

    private fun packsSheet() {
        val c = subSheet("Puzzle packs")
        c.add(body("Ten picked cubes each, easiest first, with the pink arrow buried deep.", th.muted), 6)
        prefs.allPacks().forEach { pk ->
            val done = prefs.packSolved(pk).coerceAtMost(pk.levels.size)
            val r = row().apply { background = rect(th.tile, stroke = th.hairline); setPadding(dp(14), dp(10), dp(4), dp(10)); contentDescription = "${pk.name}, $done of ${pk.levels.size} done" }
            val t = column(); t.add(title(pk.name)); t.add(tv(pk.blurb, 14f, Fonts.body, th.muted), 4)
            r.add(t, 0, 0, WRAP_CONTENT, 1f)
            r.add(tv(if (done >= pk.levels.size) "DONE" else "$done/${pk.levels.size}", 20f, Fonts.display, if (done >= pk.levels.size) th.accent else th.text).apply { setPadding(dp(10), 0, dp(6), 0) }, 0, WRAP_CONTENT)
            if (pk !in PACKS) {
                r.add(plainIcon(Glyph.SHARE, "Share ${pk.name} as a link", th.muted) { sharePack(pk) }, 0, dp(48), dp(48))
                r.add(plainIcon(Glyph.CLOSE, "Remove ${pk.name}", th.muted) {
                    confirm("Remove ${pk.name}?", "Its cubes and progress go. You can open its link again to get it back.", "Keep it", "Remove") {
                        if (pk.name == MY_PACK) prefs.myPack = emptyList() else prefs.sharedPacks = prefs.sharedPacks.filter { Links.parsePack(it)?.name != pk.name }
                        prefs.setPackSolved(pk, 0); closeSheet(); packsSheet()
                    }
                }, 0, dp(48), dp(48))
            } else r.space(dp(10))
            r.pressable { closeSheet(); startPack(pk, if (done >= pk.levels.size) 0 else done) }
            c.add(r, 8)
        }
        if (prefs.myPack.isEmpty()) c.add(body("Save any cube you've won into My pack from the win sheet, then share the pack as a link.", th.muted), 8)

    }

    private fun freeRoamSheet() {
        val c = subSheet("Free roam")
        c.add(body("Any cube you like. Doesn't move your level and earns 60% XP.", th.muted), 6)
        val sizeFlap = flap(5, 22f).apply { setInstant("%02d×%02d".format(prefs.freeSize, prefs.freeSize)) }
        val lenFlap = flap(2, 22f).apply { setInstant("%02d".format(prefs.freeLen)) }
        val r1 = row(); r1.add(label("Cube size"), 0, 0, WRAP_CONTENT, 1f); r1.add(sizeFlap, 0, WRAP_CONTENT); c.add(r1, 12)
        c.add(slider(2, 18, prefs.freeSize) { prefs.freeSize = it; sizeFlap.text = "%02d×%02d".format(it, it) }, 4)
        val r2 = row(); r2.add(label("Max arrow length"), 0, 0, WRAP_CONTENT, 1f); r2.add(lenFlap, 0, WRAP_CONTENT); c.add(r2, 10)
        c.add(slider(2, 20, prefs.freeLen) { prefs.freeLen = it; lenFlap.text = "%02d".format(it) }, 4)
        c.add(secondary("Random cube", glyph = Glyph.DICE) { closeSheet(); startFree(LevelSpec(prefs.freeSize, prefs.freeLen, Random.nextLong())) }, 10)

        c.add(title("Replay a level"), 26)
        c.add(body("Any level you've reached, again, as free roam.", th.muted), 6)
        val r = row()
        val num = field("", "Level 1 to ${prefs.level}", number = true)
        r.add(num, 0, 0, WRAP_CONTENT, 1f)
        r.add(secondary("Play", glyph = Glyph.REPLAY) {
            val l = num.text.toString().toIntOrNull()
            if (l == null || l !in 1..prefs.level) toast("Pick a level from 1 to ${prefs.level}") else { closeSheet(); startFree(specForLevel(l), "Level $l") }
        }, 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(10) }
        c.add(r, 8)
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

    private fun wrappedSheet(year: Int) {
        prefs.wrappedSeen = year
        val w = buildWrapped(year)
        val c = openSheet()
        c.add(label("Cubit Wrapped", th.accent))
        c.add(display("Your $year", 36f), 4)
        if (w.players > 0) c.add(body("You were one of %,d players on the board. Thank you for playing!".format(java.util.Locale.ENGLISH, w.players), th.muted), 6)
        WrappedYear.lines(w).forEachIndexed { i, (k, v) ->
            val r = row().apply { minimumHeight = dp(52) }
            r.add(label(k), 0, 0, WRAP_CONTENT, 1f)
            r.add(tv(v, 26f, Fonts.display, if (i < 2) th.accent else th.text), 0, WRAP_CONTENT)
            c.add(r, if (i == 0) 14 else 0)
        }
        c.add(primary("Share my year", Glyph.SHARE) { shareWrapped(w) }, 16)
    }

    /** The recap as a 4:5 picture with the friend code, for the share sheet. */
    private fun shareWrapped(w: Wrapped) {
        val bmp = android.graphics.Bitmap.createBitmap(1080, 1350, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawColor(th.bg)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        fun text(s: String, x: Float, y: Float, size: Float, color: Int, face: Typeface, align: android.graphics.Paint.Align = android.graphics.Paint.Align.LEFT) {
            p.textSize = size; p.color = color; p.typeface = face; p.textAlign = align; p.letterSpacing = 0.02f; c.drawText(s.uppercase(), x, y, p)
        }
        p.color = th.accent; c.drawRect(90f, 90f, 130f, 130f, p)
        text("Cubit", 150f, 130f, 64f, th.text, Fonts.display)
        text("My ${w.year}", 90f, 290f, 150f, th.accent, Fonts.display)
        text("Cubit Wrapped", 90f, 350f, 40f, th.muted, Fonts.label)
        val lines = WrappedYear.lines(w).take(8)
        lines.forEachIndexed { i, (k, v) ->
            val x = if (i % 2 == 0) 90f else 570f; val y = 520f + (i / 2) * 190f
            text(v, x, y, 76f, if (i < 2) th.accent else th.text, Fonts.display)
            text(k, x, y + 48f, 32f, th.muted, Fonts.label)
        }
        text(prefs.name, 90f, 1285f, 40f, th.muted, Fonts.label)
        prefs.friendCode?.let { text("Add me · ${fmtCode(it)}", 990f, 1285f, 40f, th.muted, Fonts.label, android.graphics.Paint.Align.RIGHT) }
        val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
        java.io.File(dir, "cubit-wrapped.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val uri = android.net.Uri.parse("content://${ShareProvider.AUTHORITY}/cubit-wrapped.png")
        val link = prefs.friendCode?.let { "${Links.WEB}?f=$it" } ?: "https://taynotfound.github.io/cubit/"
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "image/png"; putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_TEXT, WrappedYear.shareText(w, link))
            clipData = android.content.ClipData.newRawUri("Cubit Wrapped", uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(android.content.Intent.createChooser(send, "Share your year"))
    }

    /** The cube being made, kept while the sheet closes for a test play. */
    private var makerSpec: LevelSpec? = null
    private var makerTitle = ""

    /**
     * The cube maker: pick a size, an arrow length and whether special arrows are in, then reroll until the cube
     * looks right. Play it, share it as a link, or publish it to Community cubes for everyone.
     */
    private fun makerSheet() {
        val c = subSheet("Cube maker")
        c.add(body("Pick the rules, reroll until you like it, then publish it for everyone or send it to a friend.", th.muted), 6)
        var spec = makerSpec ?: LevelSpec(9, 7, Random.nextLong(), special = false)
        val preview = GameView(this).apply { applyStyle(this); transparent = true; markTarget = true; inputEnabled = false; contentDescription = "Preview of your cube" }
        c.add(preview, 12, MATCH_PARENT, dp(240))
        val facts = tv("", 14f, Fonts.body, th.muted).apply { gravity = Gravity.CENTER }
        c.add(facts, 8)
        var serial = 0
        fun rebuild() {
            makerSpec = spec
            val mine = ++serial
            facts.text = "Building…"
            val s = spec
            bg.execute {
                val pz = PuzzleCache.get(s)
                handler.post {
                    if (mine != serial) return@post
                    preview.load(pz); preview.inputEnabled = false; preview.autoSpin = true
                    facts.text = "${s.n}×${s.n}  ·  ${pz.paths.size} arrows  ·  par ${mustClear(pz) + 1}" + if (s.special) "  ·  special arrows" else ""
                }
            }
        }
        val sizeFlap = flap(5, 22f).apply { setInstant("%02d×%02d".format(spec.n, spec.n)) }
        val lenFlap = flap(2, 22f).apply { setInstant("%02d".format(spec.maxLen)) }
        val r1 = row(); r1.add(label("Cube size"), 0, 0, WRAP_CONTENT, 1f); r1.add(sizeFlap, 0, WRAP_CONTENT); c.add(r1, 12)
        c.add(slider(MAKER_SIZES.first, MAKER_SIZES.last, spec.n) { spec = spec.copy(n = it); sizeFlap.text = "%02d×%02d".format(it, it); rebuild() }, 4)
        val r2 = row(); r2.add(label("Max arrow length"), 0, 0, WRAP_CONTENT, 1f); r2.add(lenFlap, 0, WRAP_CONTENT); c.add(r2, 10)
        c.add(slider(MAKER_LENGTHS.first, MAKER_LENGTHS.last, spec.maxLen) { spec = spec.copy(maxLen = it); lenFlap.text = "%02d".format(it); rebuild() }, 4)
        c.add(switchRow("Special arrows", "Bombs, two-way arrows and wormholes.", spec.special) { spec = spec.copy(special = it); rebuild() }, 6)
        c.add(secondary("Reroll", glyph = Glyph.DICE) { spec = spec.copy(seed = Random.nextLong()); rebuild() }, 10)
        val titleBox = field(makerTitle, "Give it a title").apply { filters = arrayOf(android.text.InputFilter.LengthFilter(16)) }
        c.add(titleBox, 16)
        fun named(): String? = titleBox.text.toString().trim().also { makerTitle = it }.takeIf { it.length >= 2 }
        c.add(primary("Play it", Glyph.ARROW) { closeSheet(); startFree(spec, named() ?: "Your cube") }, 14)
        c.add(secondary("Publish to Community cubes", glyph = Glyph.RANKS) {
            val t = named() ?: run { toast("Give it a title first (2 letters or more)"); return@secondary }
            if (!prefs.postOnline) { toast("Publishing needs global rankings: turn them on in Settings"); return@secondary }
            Net.publishCube(prefs, t, spec) { why ->
                if (why != null) toast(why) else {
                    toast("Now playtest $t: clear it once and it goes live")
                    val s = spec; makerSpec = null; makerTitle = ""; closeSheet(); startCommunity(s, t, playtest = true)
                }
            }
        }, 8)
        c.add(tv("Before a cube goes live, you clear it once yourself: your playtest. Your time shows on its card.", 13f, Fonts.body, th.muted), 6)
        c.add(secondary("Send as a link", glyph = Glyph.SHARE) {
            val t = named() ?: "A cube for you"
            shareText("I made a Cubit cube: $t. Can you clear it?\n${Links.WEB}?pack=${Links.packPayload(t, listOf(spec))}", "Share your cube")
        }, 8)
        rebuild()
    }

    /** Community cubes: [view] 0 top, 1 new, 2 your own. Tap one to play it; like it, or report a bad title. */
    private fun communitySheet(view: Int = 0, page: Int = 0) {
        val c = subSheet("Community cubes")
        c.add(body("Cubes players made in the cube maker, each one cleared by its maker first. Clear one, then say how hard it was.", th.muted), 6)
        c.add(segmented(listOf("Top", "New", "Mine"), view) { communitySheet(it) }, 12)
        val status = tv("Loading…", 14f, Fonts.body, th.muted)
        c.add(status, 12)
        val list = column(); c.add(list, 4)
        c.add(secondary("Make a cube", glyph = Glyph.CUBE) { closeSheet(); makerSheet() }, 16)
        if (!prefs.postOnline && view == 2) { status.text = "Your cubes live on the board: turn on global rankings to publish."; return }
        Net.cubes(prefs, if (view == 1) "new" else "top", page, view == 2) { pg ->
            if (pg == null) { status.text = "Can't reach the board (${Net.lastError}). Try again later."; return@cubes }
            status.text = when {
                pg.total == 0 && view == 2 -> "You haven't published a cube yet."
                pg.total == 0 -> "No cubes yet. Make the first one!"
                else -> "${pg.total} cube${if (pg.total == 1) "" else "s"}" + if (pg.total > pg.size) " · page ${page + 1} of ${(pg.total + pg.size - 1) / pg.size}" else ""
            }
            pg.cubes.forEach { cube -> cubeCard(list, cube) { communitySheet(view, page) } }
            val nav = row()
            if (page > 0) nav.add(secondary("Previous", glyph = Glyph.ARROW) { communitySheet(view, page - 1) }, 0, 0, WRAP_CONTENT, 1f)
            if ((page + 1) * pg.size < pg.total) nav.add(secondary("More", glyph = Glyph.ARROW) { communitySheet(view, page + 1) }, 0, 0, WRAP_CONTENT, 1f)
                .let { if (page > 0) (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
            if (nav.childCount > 0) list.add(nav, 12)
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
            contentDescription = "${cube.title} by ${cube.author}, ${cube.spec.n} by ${cube.spec.n}, ${cube.likes} likes" + (if (cube.won) ", cleared" else "") + if (testing) ", needs your playtest" else ""
        }
        val t = column()
        val head = row().apply { gravity = Gravity.CENTER_VERTICAL }
        head.add(title(cube.title).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, 0, 0, WRAP_CONTENT, 1f)
        if (cube.featured) head.add(tv("★ Pick", 11f, Fonts.label, th.onAccent, caps = true, track = 0.06f).apply {
            background = rect(th.accent, 3); setPadding(dp(6), dp(2), dp(6), dp(2))
        }, 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(6) }
        t.add(head)
        val by = row().apply { gravity = Gravity.CENTER_VERTICAL }
        by.add(tv("by ${cube.author}", 13f, Fonts.bodyMedium, th.muted).apply { maxLines = 1 }, 0, WRAP_CONTENT)
        if (cube.dev) by.add(devTag(), 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(6) }
        t.add(by, 3)
        val f = feel(cube.rating)
        t.add(tv(listOfNotNull("${cube.spec.n}×${cube.spec.n}", "${cube.arrows} arrows", "par ${cube.par}",
            cube.authorMs.takeIf { it > 0 }?.let { "maker %d:%02d".format(it / 60000, it / 1000 % 60) },
            f.takeIf { it.isNotEmpty() }?.let { "feels $it (${cube.votes})" },
            cube.wins.takeIf { it > 0 }?.let { "$it cleared" }, "✓ you".takeIf { cube.won }).joinToString(" · "), 13f, Fonts.body, th.muted).apply { maxLines = 2 }, 3)
        if (cube.mine) when (cube.state) {
            "testing" -> "Needs your playtest · tap to play it. It goes live once you clear it"
            "review" -> "Playtested · waiting for a moderator before it goes live"
            "hidden" -> "Hidden after reports · a moderator will look"
            else -> null
        }?.let { t.add(tv(it, 13f, Fonts.bodyMedium, if (cube.state == "testing") th.accent else th.muted).apply { maxLines = 2 }, 5) }
        r.add(t, 0, 0, WRAP_CONTENT, 1f)
        var liked = cube.liked; var likes = cube.likes
        val heart = tv("", 15f, Fonts.label, th.text, caps = true).apply { gravity = Gravity.CENTER; setPadding(dp(8), 0, dp(8), 0) }
        fun paint() { heart.text = (if (liked) "♥ " else "♡ ") + likes; heart.setTextColor(if (liked) PINK else th.muted) }
        paint()
        if (!cube.mine) {
            heart.contentDescription = if (liked) "Unlike" else "Like"
            heart.pressable {
                if (!prefs.postOnline) { toast("Likes need global rankings"); return@pressable }
                liked = !liked; likes += if (liked) 1 else -1; paint()
                Net.likeCube(prefs, cube.id, liked) { why -> if (why != null) { liked = !liked; likes += if (liked) 1 else -1; paint(); toast(why) } }
            }
        }
        if (cube.state.isEmpty()) r.add(heart, 0, WRAP_CONTENT, dp(48))
        r.add(plainIcon(if (cube.mine) Glyph.CLOSE else Glyph.MORE, if (cube.mine) "Remove ${cube.title}" else "Report ${cube.title}", th.muted) {
            if (cube.mine) confirm("Remove ${cube.title}?", "It leaves Community cubes for everyone.", "Keep it", "Remove") {
                closeSheet(); Net.removeCube(prefs, cube.id) { why -> if (why != null) toast(why); reload() }
            } else confirm("Report ${cube.title}?", "If its title is rude or hurtful, it's hidden after a few reports until a moderator looks.", "Cancel", "Report") {
                closeSheet(); Net.reportCube(prefs, cube.id) { why -> toast(why ?: "Thanks, reported") }; reload()
            }
        }, 0, dp(48), dp(48))
        r.pressable { closeSheet(); startCommunity(cube.spec, cube.title, playtest = testing) }
        box.add(r)
        // Cleared it: how hard was it? One tap, change it any time.
        if (cube.won && !cube.mine) {
            box.add(label("How hard was it?"), 10)
            val opts = plates()
            var mineVote = cube.myRating
            val views = mutableListOf<View>()
            fun build() {
                opts.removeAllViews(); views.clear()
                listOf("Easy", "Just right", "Hard").forEachIndexed { i, name ->
                    opts.addView(plate(name, mineVote == i + 1, "$name, rate ${cube.title}") {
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

    private fun nameSheet() {
        val c = subSheet("Name cube")
        c.add(body("Any name makes a cube: the same one for everyone who types it. Try yours, then dare a friend to beat you on it.", th.muted), 6)
        val nameBox = field("", "A name, like ${prefs.name}")
        c.add(nameBox, 14)
        fun typed() = nameBox.text.toString().trim().take(32).ifEmpty { null }
        c.add(primary("Play it", Glyph.DICE) { typed()?.let { closeSheet(); startFree(nameSpec(it), "Cube of $it") } ?: toast("Type a name first") }, 14)
        c.add(secondary("Share it", glyph = Glyph.SHARE) {
            typed()?.let { shareText("Can you clear the Cubit cube made from \"$it\"? ${Links.WEB}?n=${java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20")}", "Share this name cube") } ?: toast("Type a name first")
        }, 10)
    }

    private fun profileSheet() {
        val c = openSheet()
        val (lvl, into, need) = playerLevel(prefs.xp)
        c.add(display(prefs.name, 32f))
        c.add(label("Player level $lvl · $into / $need XP to the next"), 6)
        c.add(xpBar(into.toFloat() / need), 10, MATCH_PARENT, dp(4))
        val stats = listOf(
            "Cubes cleared" to "${prefs.solved}", "Arrows cleared" to "${prefs.totalArrows}",
            "Campaign level" to "${prefs.level}", "Daily streak" to "${prefs.liveStreak(utcDay())}", "Best streak" to "${prefs.bestStreak}",
            "Hints in hand" to "${prefs.hints}", "Badges" to "${prefs.achievements.size} / ${Achievement.entries.size}",
        )
        stats.forEach { (k, v) ->
            val r = row().apply { minimumHeight = dp(44) }
            r.add(title(k).apply { setTextColor(th.muted) }, 0, 0, WRAP_CONTENT, 1f)
            r.add(tv(v, 22f, Fonts.display), 0, WRAP_CONTENT)
            c.add(r, 4)
        }
        c.add(secondary("Stats", glyph = Glyph.RANKS) { statsSheet() }, 16)
        c.add(secondary("See badges", glyph = Glyph.BADGE) { badgesSheet() }, 8)
        c.add(secondary("Edit name and settings", glyph = Glyph.SETTINGS) { closeSheet(); showTab(Tab.SETTINGS) }, 8)
    }


    /**
     * Every daily cube since the first one, a month at a time. Past ones play with free-roam rules (60% XP, no streak)
     * and get a ring once solved; days solved on the day are filled in, as in Stats.
     */
    private fun archiveSheet(monthsBack: Int) {
        val c = openSheet()
        val today = utcDay()
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = today * 86_400_000L; add(java.util.Calendar.MONTH, -monthsBack); set(java.util.Calendar.DAY_OF_MONTH, 1)
        }
        val first = (cal.timeInMillis / 86_400_000L).toInt()
        val days = cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
        val head = row()
        head.add(display(java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale.ENGLISH).apply { timeZone = cal.timeZone }.format(cal.time), 30f), 0, 0, WRAP_CONTENT, 1f)
        if (first > FIRST_DAILY) head.add(plainIcon(Glyph.ARROW, "Earlier month") { closeSheet(); archiveSheet(monthsBack + 1) }.apply { rotation = 180f }, 0, dp(48), dp(48))
        if (monthsBack > 0) head.add(plainIcon(Glyph.ARROW, "Later month") { closeSheet(); archiveSheet(monthsBack - 1) }, 0, dp(48), dp(48))
        c.add(head)
        c.add(body("Tap a day to play its cube. Past ones don't touch your streak.", th.muted), 6)
        val solved = prefs.dailyDays; val late = prefs.archiveDays
        val names = row()
        listOf("M", "T", "W", "T", "F", "S", "S").forEach { names.add(label(it).apply { gravity = Gravity.CENTER }, 0, 0, WRAP_CONTENT, 1f) }
        c.add(names, 14)
        val lead = (first + 3) % 7 // day 0 was a Thursday; Monday is column 0
        var r = row()
        repeat(lead) { r.space(0, 1f) }
        for (d in first until first + days) {
            val open = d in FIRST_DAILY..today
            val cell = tv("${d - first + 1}", 16f, Fonts.bodyMedium, if (d in solved) th.bg else if (open) th.text else th.muted).apply {
                gravity = Gravity.CENTER
                background = when { d in solved -> rect(th.accent, 3); d in late -> rect(th.tile, 3, stroke = th.accent); open -> rect(th.tile, 3, stroke = if (d == today) th.text else 0); else -> null }
                contentDescription = "${dailyDate(d)}: " + when { d in solved -> "solved on the day"; d in late -> "solved later"; open -> "not solved, tap to play"; else -> "not available" }
                if (open) pressable { closeSheet(); if (d == today) startDaily() else startArchive(d) }
            }
            r.addView(cell, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            if ((lead + d - first + 1) % 7 == 0) { c.add(r); r = row() }
        }
        if (r.childCount > 0) { repeat(7 - r.childCount) { r.space(0, 1f) }; c.add(r) }
        val inMonth = (first until first + days).count { it in solved || it in late }
        val missed = (maxOf(first, FIRST_DAILY)..minOf(first + days - 1, today - 1)).count { it !in solved && it !in late }
        c.add(body("$inMonth solved this month" + (if (missed > 0) " · $missed missed, still open" else "") + " · filled: on the day · ring: later", th.muted), 10)
    }

    /** Wins, losses and times per mode, and a five-week calendar of daily solves. All from this phone. */
    private fun statsSheet() {
        val c = openSheet()
        c.add(display("Stats", 32f))
        c.add(label("Daily cube · last five weeks"), 18)
        val today = utcDay(); val solved = prefs.dailyDays
        val head = row()
        listOf("M", "T", "W", "T", "F", "S", "S").forEach { head.add(label(it).apply { gravity = Gravity.CENTER }, 0, 0, WRAP_CONTENT, 1f) }
        c.add(head, 8)
        for (w in utcWeek(today) - 4..utcWeek(today)) {
            val r = row()
            for (d in weekStart(w) until weekStart(w) + 7) {
                val on = d in solved
                val cell = View(this).apply {
                    background = when { d > today -> null; on -> rect(th.accent, 3); else -> rect(th.tile, 3, stroke = if (d == today) th.accent else 0) }
                    contentDescription = "${dailyDate(d)}: ${if (on) "solved" else if (d > today) "not yet" else "not solved"}"
                }
                r.addView(cell, LinearLayout.LayoutParams(0, dp(28), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            c.add(r)
        }
        val streak = prefs.liveStreak(today)
        c.add(body("${solved.size} daily cube${if (solved.size == 1) "" else "s"} solved · $streak-day streak (best ${prefs.bestStreak}) · ${prefs.streakFreezes} streak freeze${if (prefs.streakFreezes == 1) "" else "s"}" +
            if (prefs.dailyBest > 0) " · best ${prefs.dailyBest} on ${dailyDate(prefs.dailyBestDay)}" else "", th.muted), 8)
        c.add(label("By mode"), 22)
        val played = Difficulty.entries.map { it to prefs.stats(it) }.filter { (_, s) -> s[0] + s[1] > 0 }
        if (played.isEmpty()) c.add(body("Finish a level and your record shows up here.", th.muted), 8)
        played.forEach { (d, s) ->
            val r = row().apply { minimumHeight = dp(56) }
            val t = column()
            t.add(title(d.label))
            val avg = if (s[0] > 0) s[3] / s[0] else 0
            t.add(tv(listOfNotNull("${s[0]} won · ${s[1]} lost",
                s[4].takeIf { it > 0 }?.let { "best %d:%02d".format(it / 60, it % 60) }, if (s[0] > 0) "avg %d:%02d".format(avg / 60, avg % 60) else null,
                if (s[0] > 0) "%.1f bumps a win".format(s[2].toFloat() / s[0]) else null).joinToString(" · "), 14f, Fonts.body, th.muted), 2)
            r.add(t, 0, 0, WRAP_CONTENT, 1f)
            r.add(tv(if (s[0] + s[1] > 0) "${100 * s[0] / (s[0] + s[1])}%" else "", 22f, Fonts.display), 0, WRAP_CONTENT)
            c.add(r, 4)
        }
    }

    // ---------- Rankings ----------

    private var ranksMode = 5 // 0 players, 1 best runs (and endless), 2 today (daily, weekly, today's endless), 5 friends, 6 league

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
            contentDescription = "$rank. $name${if (me) ", you" else ""}, $value $unit. $sub" + if (profile) ". Has a profile" else ""
        }
        r.add(tv("$rank", 20f, Fonts.display, medal(rank)).apply { gravity = Gravity.CENTER }, 0, dp(34), WRAP_CONTENT)
        r.add(avatar(name, 40), 0, dp(40), dp(40)).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(4) }
        val mid = column().apply { setPadding(dp(12), 0, dp(8), 0) }
        val nameRow = row()
        nameRow.add(tv(if (me) "$name (you)" else name, 17f, Fonts.bodyMedium).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, 0, 0, WRAP_CONTENT, 1f)
        if (dev) nameRow.add(devTag(), 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(6) }
        if (profile) nameRow.add(tv("Profile", 11f, Fonts.label, th.accent, caps = true, track = 0.06f).apply {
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
    private fun devTag() = tv("Dev", 11f, Fonts.label, Color.WHITE, caps = true, track = 0.08f).apply {
        background = rect(PINK, 3); setPadding(dp(6), dp(2), dp(6), dp(2)); contentDescription = "Cubit's developer"
    }

    /** A line under a name in a sheet: the DEV tag and who that is. */
    private fun devLine(): View = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        add(devTag(), 0, WRAP_CONTENT)
        add(tv("Made Cubit", 13f, Fonts.body, th.muted).apply { setPadding(dp(8), 0, 0, 0) }, 0, WRAP_CONTENT)
    }

    /** "Add the developer": Tay's friend code, one tap to add. Hidden once you're friends (or you are Tay). */
    private fun devCard(c: LinearLayout, top: Int, then: () -> Unit) {
        if (prefs.friendCode == DEV_CODE || DEV_CODE in prefs.friends) return
        card(c, Glyph.BADGE, "Add the developer", "$DEV_NAME made Cubit and would love to be your friend · ${fmtCode(DEV_CODE)}", action = "Add", top = top) {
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
                setPadding(dp(6), dp(14), dp(6), dp(if (i == 0) 22 else 12)); contentDescription = "${i + 1}. $name, $value $unit" + if (profile) ". Has a profile" else ""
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
        c.add(body("Loading the profile…", th.muted))
        Net.profile(code) { pp ->
            if (root.findViewWithTag<View>("sheet") == null) return@profile
            c.removeAllViews()
            if (pp == null) { c.add(display("No profile", 30f)); c.add(body("This player hasn't made a public profile, or switched it off.", th.muted), 8); return@profile }
            val head = row()
            head.add(avatar(pp.name, 60), 0, dp(60), dp(60))
            val t = column().apply { setPadding(dp(14), 0, 0, 0) }
            t.add(display(pp.name, 30f)); t.add(label("Player LV ${pp.level} · ${pp.xp} XP" + if (pp.since > 0) " · since " +
                java.text.SimpleDateFormat("MMM yyyy", java.util.Locale.ENGLISH).format(java.util.Date(pp.since * 1000)) else ""), 4)
            if (pp.dev) t.add(devLine(), 6)
            head.add(t, 0, 0, WRAP_CONTENT, 1f)
            c.add(head)
            val stats = listOf("Ranked runs" to pp.runs, "Levels won" to pp.solved, "Daily cubes" to pp.dailySolved, "Daily streak" to pp.streak,
                "Endless best" to pp.endlessBest, "World Cubes cleared" to pp.worldCubes, "World Cubes won" to pp.worldWins, "Clean runs" to pp.cleanRuns).filter { it.second > 0 }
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
                c.add(label("Best runs"), 20)
                pp.best.forEachIndexed { i, e -> boardRow(c, i + 1, e.label, "${modeName(e.difficulty)} · ${e.size}×${e.size} · ${e.arrows} arrows", "${e.score}", "points", top = if (i == 0) 8 else 6) { showRunDetails(e, i + 1) } }
            }
            if (pp.badges.isNotEmpty()) {
                c.add(label("Badges · ${pp.badges.size}"), 20)
                c.add(body(pp.badges.joinToString("  ·  ") { b -> if (b == "DEV") "Developer" else Achievement.entries.firstOrNull { it.name == b }?.title ?: b.lowercase().replace('_', ' ') }, th.text), 8)
            }
            val mine = code == prefs.friendCode
            if (!mine && code !in prefs.friends) c.add(primary("Add as a friend", Glyph.RANKS) { addFriend(code) { closeSheet() } }, 22)
            c.add(secondary("Share this profile", glyph = Glyph.SHARE) { shareText("${pp.name} on Cubit: ${Links.PROFILE}?c=$code", "Share this profile") }, if (mine || code in prefs.friends) 22 else 10)
        }
    }

    private fun renderBadges(list: LinearLayout, status: TextView) {
        val got = prefs.achievements
        status.text = "${got.size} of ${Achievement.entries.size} badges. They live on this phone."
        Achievement.entries.sortedBy { it.name !in got }.forEachIndexed { i, a ->
            val on = a.name in got
            val r = row().apply { minimumHeight = dp(60); alpha = if (on) 1f else 0.55f; contentDescription = "${a.title}: ${a.blurb}" + if (on) ", earned" else ", locked" }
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

    /** Social's top card: you, your level and streak, a way into stats and badges, and your friend code to share. */
    private fun meCard(): View {
        val (lvl, _, _) = playerLevel(prefs.xp)
        val c = column().apply { background = rect(th.face); setPadding(dp(14), dp(14), dp(14), dp(14)) }
        val top = row()
        top.add(avatar(prefs.name, 48), 0, dp(48), dp(48))
        val t = column().apply { setPadding(dp(12), 0, dp(8), 0) }
        t.add(tv(prefs.name, 19f, Fonts.bodyMedium, th.ink).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        val streak = prefs.liveStreak(utcDay())
        t.add(tv("LV $lvl · ${prefs.xp} XP" + if (streak > 0) " · $streak-day streak" else "", 14f, Fonts.body, withAlpha(th.ink, 210)), 2)
        top.add(t, 0, 0, WRAP_CONTENT, 1f)
        top.add(secondary("Stats") { profileSheet() }.apply { background = rect(th.bg) }, 0, WRAP_CONTENT)
        c.add(top)
        if (prefs.postOnline) {
            val bio = prefs.bio
            c.add(tv(bio.ifEmpty { "Add a bio" }, 15f, Fonts.body, if (bio.isEmpty()) withAlpha(th.ink, 180) else th.ink).apply {
                setPadding(0, dp(10), 0, dp(4)); minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
                contentDescription = if (bio.isEmpty()) "Add a bio" else "Your bio: $bio. Tap to edit"
                pressable { bioSheet() }
            }, 4)
        }
        val code = prefs.friendCode
        if (prefs.postOnline && code != null) {
            val r = row().apply { background = rect(withAlpha(Color.BLACK, 50)); setPadding(dp(12), dp(4), dp(4), dp(4)) }
            r.add(label("Friend code", withAlpha(th.ink, 210)), 0, WRAP_CONTENT)
            r.add(tv(fmtCode(code), 20f, Fonts.display, th.ink).apply {
                setPadding(dp(10), 0, 0, 0); minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
                contentDescription = "Your friend code ${code.chunked(1).joinToString(" ")}. Tap to copy"
                pressable {
                    (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Cubit friend code", fmtCode(code)))
                    toast("Friend code copied")
                }
            }, 0, 0, WRAP_CONTENT, 1f)
            r.add(secondary("Share", th.onAccent, Glyph.SHARE) {
                shareText("Add me on Cubit: my friend code is ${fmtCode(code)}. ${Links.WEB}?f=$code", "Share your friend code")
            }.apply { background = rect(th.accent); minimumHeight = dp(48) }, 0, WRAP_CONTENT)
            c.add(r, 12)
        }
        return c
    }

    /** Write or change your bio: one short line, filtered and reportable. */
    private fun bioSheet() {
        val c = openSheet()
        c.add(display("Your bio", 30f))
        c.add(body("One line about you, shown on your profile and to your friends. Up to 140 characters, with no links, handles or phone numbers. " +
            "Anyone can report a bio, and moderators remove ones that break the rules.", th.muted), 8)
        val box = field(prefs.bio, "Daily cube addict, going for LV 30").apply {
            setSingleLine(false); maxLines = 4; minHeight = dp(96); gravity = Gravity.TOP; setPadding(dp(14), dp(12), dp(14), dp(12))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            filters = arrayOf(android.text.InputFilter.LengthFilter(140))
        }
        c.add(box, 14)
        fun save(text: String) = Net.setBio(prefs, text) { why ->
            if (why != null) { toast(why.replaceFirstChar { it.uppercase() }); return@setBio }
            closeSheet(); toast(if (text.isBlank()) "Bio removed" else "Bio saved"); if ((tab == Tab.SOCIAL || tab == Tab.SETTINGS) && gameLayer == null) showTab(tab)
        }
        c.add(primary("Save") { save(box.text.toString()) }, 14)
        if (prefs.bio.isNotEmpty()) c.add(secondary("Remove my bio") { save("") }, 10)
    }

    /** Name a new club; the board checks the name like a player name. */
    private fun clubCreateSheet(done: () -> Unit) {
        val c = openSheet()
        c.add(title("Start a club"))
        c.add(body("Pick a name everyone can see: 2 to 16 letters or digits. Nothing rude, or it gets removed.", th.muted), 8)
        val box = field("", "Club name").apply { filters = arrayOf(android.text.InputFilter.LengthFilter(16)) }
        c.add(box, 12)
        c.add(primary("Start it") {
            val name = box.text.toString().trim()
            if (name.length < 2) { toast("A club name needs at least 2 letters"); return@primary }
            Net.createClub(prefs, name) { why -> if (why != null) toast(why) else { closeSheet(); toast("$name is open. Share the code to bring people in."); done() } }
        }, 14)
    }

    /** Badges as a sheet (from Stats): what you've earned, and what's left. */
    private fun badgesSheet() {
        val c = openSheet()
        c.add(display("Badges", 32f))
        val st = tv("", 14f, Fonts.body, th.muted)
        c.add(st, 6)
        val l = column()
        c.add(l, 12)
        renderBadges(l, st)
    }

    /** The last run you won that can go to a friend as a challenge: its cube and taps, small enough to send. */
    private fun challengeRun(): Pair<ScoreEntry, String>? {
        val e = prefs.scores().filter { it.spec != null && it.moves.isNotEmpty() }.maxByOrNull { it.time } ?: return null
        val mode = Difficulty.entries.firstOrNull { it.label == e.difficulty } ?: prefs.difficulty
        val payload = Links.challengePayload(Challenge(e.spec!!, e.label.endsWith("full clear"), mode, prefs.name, e.moves))
        return if (payload.length <= 8000) e to payload else null
    }

    /**
     * A friend: their level and bio (with Report), the quick messages to send them, your last win as a challenge, their
     * profile or best run, and Remove. Messages and challenges only reach friends who added you back.
     */
    private fun friendSheet(pl: GlobalPlayer, best: ScoreEntry?, onRemoved: (() -> Unit)? = null) {
        val c = openSheet()
        val head = row()
        head.add(avatar(pl.name, 48), 0, dp(48), dp(48))
        val t = column().apply { setPadding(dp(12), 0, 0, 0) }
        t.add(display(pl.name, 28f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        if (pl.level > 0) t.add(label("Player LV ${pl.level} · ${pl.xp} XP"), 4)
        if (pl.dev || pl.code == DEV_CODE) t.add(devLine(), 6)
        head.add(t, 0, 0, WRAP_CONTENT, 1f)
        c.add(head)
        if (pl.bio.isNotEmpty()) {
            c.add(body(pl.bio), 12)
            c.add(tv("Report bio", 14f, Fonts.label, th.muted, caps = true, track = 0.05f).apply {
                minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL; contentDescription = "Report ${pl.name}'s bio"
                pressable {
                    confirm("Report ${pl.name}'s bio?", "A moderator will look at it. After a few reports it's hidden until they do.", "Cancel", "Report") {
                        closeSheet(); Net.report(prefs, pl.code) { why -> toast(why ?: "Reported. Thanks for keeping Cubit friendly.") }
                    }
                }
            }, 2)
        }
        c.add(label("Send a message"), 16)
        QUICK_MESSAGES.chunked(3).forEachIndexed { r, line ->
            val rw = row()
            line.forEachIndexed { j, m ->
                val idx = r * 3 + j
                rw.add(secondary(m) { Net.sendNote(prefs, pl.code, idx, null) { why -> toast(why?.replaceFirstChar { it.uppercase() } ?: "Sent to ${pl.name}: $m") } }, 0, 0, WRAP_CONTENT, 1f)
                    .let { if (j > 0) (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
            }
            repeat(3 - line.size) { rw.space(0, 1f) }
            c.add(rw, 8)
        }
        val ch = challengeRun()
        if (ch != null) c.add(primary("Challenge: ${ch.first.label}", Glyph.BOLT) {
            Net.sendNote(prefs, pl.code, null, ch.second) { why -> toast(why?.replaceFirstChar { it.uppercase() } ?: "Challenge sent: ${pl.name} races your ghost on ${ch.first.label}") }
        }, 18)
        else c.add(body("Win a level to send it to ${pl.name} as a challenge.", th.muted), 16)
        if (pl.public) c.add(secondary("Open profile", glyph = Glyph.RANKS) { profileSheet(pl.code) }, 10)
        else if (best != null) c.add(secondary("Best run · ${best.score} points", glyph = Glyph.REPLAY) { closeSheet(); showRunDetails(best, 1) }, 10)
        if (onRemoved != null) c.add(secondary("Remove friend", Color.rgb(255, 107, 94)) {
            confirm("Remove ${pl.name}?", "You can add them again with their code.", "Keep", "Remove") { closeSheet(); removeFriend(pl.code); onRemoved() }
        }, 10)
    }

    /** Road to 1,000: the board's player count toward the goal, what everyone gets there, and an invite to share. */
    private fun goalCard(): View {
        val c = column().apply { background = rect(th.panel); setPadding(dp(16), dp(14), dp(16), dp(14)) }
        val n = playerCount; val goal = playerGoal
        val head = row()
        head.add(label("Road to %,d".format(java.util.Locale.ENGLISH, goal), th.accent), 0, 0, WRAP_CONTENT, 1f)
        head.add(tv(if (n != null) "%,d / %,d".format(java.util.Locale.ENGLISH, n, goal) else "…", 16f, Fonts.label, th.text, caps = true, track = 0.04f), 0, WRAP_CONTENT)
        c.add(head)
        c.add(xpBar((n ?: 0).toFloat() / goal), 10, MATCH_PARENT, dp(5))
        c.add(tv(if (prefs.goalReached) "We made it! The $GOLD_THEME colourway is open for everyone."
            else "At %,d players everyone unlocks the $GOLD_THEME colourway. Invite a friend and you both get 2 hints and a streak freeze.".format(java.util.Locale.ENGLISH, goal),
            13.5f, Fonts.body, th.muted).apply { setLineSpacing(0f, 1.2f) }, 10)
        val code = prefs.friendCode
        if (code != null) c.add(secondary("Invite a friend", th.accent, Glyph.SHARE) {
            shareText("Play Cubit with me! It's a free puzzle game, no ads. Add my friend code ${fmtCode(code)} and we both get a reward: ${Links.WEB}?f=$code", "Invite a friend")
        }, 12)
        return c
    }

    private fun ranksTab(): View {
        val (scroll, col) = page()
        col.add(header("Social"))
        col.add(meCard(), 12)
        val status = tv("", 14f, Fonts.body, th.muted).apply { setLineSpacing(0f, 1.25f) }
        val list = column()
        val action = FrameLayout(this)
        var board: GlobalBoard? = null
        var dailyBoard: List<ScoreEntry>? = null
        var weekBoard: List<ScoreEntry>? = null
        var endlessAll: List<EndlessEntry>? = null
        var endlessToday: List<EndlessEntry>? = null
        var boardStatus = "" // the Players and Best subtitle: board size, offline note or error
        var friendRows: List<Pair<GlobalPlayer, ScoreEntry?>>? = null
        var codeError: String? = null
        lateinit var render: () -> Unit

        fun loadFriends() {
            if (!prefs.postOnline) return
            val codes = prefs.friends + listOfNotNull(prefs.friendCode)
            if (codes.isEmpty()) { friendRows = emptyList(); return }
            Net.friends(codes) { f -> friendRows = f; if (tab == Tab.SOCIAL && ranksMode == 5) render() }
        }

        /** Someone who added you: their name and level, Add back, and a cross to ignore them. */
        fun requestRow(q: FriendRequest, top: Int) {
            val r = row().apply {
                background = rect(withAlpha(th.accent, 34), stroke = th.accent)
                setPadding(dp(12), dp(10), dp(4), dp(10)); minimumHeight = dp(68)
                contentDescription = "${q.name}, player level ${q.level}, added you as a friend"
            }
            r.add(avatar(q.name, 40), 0, dp(40), dp(40))
            val mid = column().apply { setPadding(dp(12), 0, dp(8), 0) }
            mid.add(tv(q.name, 17f, Fonts.bodyMedium).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            mid.add(tv("Player LV ${q.level} · added you", 13f, Fonts.body, th.muted), 3)
            r.add(mid, 0, 0, WRAP_CONTENT, 1f)
            r.add(secondary("Add back") { addFriend(q.code) { friendRows = null; render(); loadFriends() } }, 0, WRAP_CONTENT)
            r.add(plainIcon(Glyph.CLOSE, "Ignore ${q.name}", th.muted) { ignoreRequest(q.code); render() }, 0, dp(48), dp(48))
            list.add(r, top)
        }

        /** A friend's note: a quick message (Reply) or a challenge (Play races their ghost); the cross clears it. */
        fun noteRow(n: FriendNote, now: Long, top: Int) {
            val ch = n.challenge?.let { Links.parseChallenge(runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)) }
            val what = if (n.challenge != null) "challenged you" + (ch?.let { " · ${it.spec.n}×${it.spec.n} cube" } ?: "") else "“${QUICK_MESSAGES.getOrElse(n.msg) { "👋" }}”"
            val r = row().apply {
                background = rect(th.tile, stroke = if (n.challenge != null) th.accent else th.hairline)
                setPadding(dp(12), dp(10), dp(4), dp(10)); minimumHeight = dp(64); contentDescription = "${n.name} $what, ${timeAgo(n.at, now)}"
            }
            r.add(avatar(n.name, 40), 0, dp(40), dp(40))
            val mid = column().apply { setPadding(dp(12), 0, dp(8), 0) }
            mid.add(tv("${n.name} $what", 16f, Fonts.bodyMedium).apply { maxLines = 2 })
            mid.add(tv(timeAgo(n.at, now), 12f, Fonts.body, th.muted), 2)
            r.add(mid, 0, 0, WRAP_CONTENT, 1f)
            fun clear() { friendNotes = friendNotes.filter { it.id != n.id }; Net.dropNote(prefs, n.id); renderNav() }
            if (n.challenge != null) {
                if (ch != null) r.add(secondary("Play") { clear(); startChallenge(ch) }, 0, WRAP_CONTENT)
            } else r.add(secondary("Reply") { friendSheet(GlobalPlayer(n.name, 0, 0, 0, n.from), null) }, 0, WRAP_CONTENT)
            r.add(plainIcon(Glyph.CLOSE, "Clear", th.muted) { clear(); render() }, 0, dp(48), dp(48))
            list.add(r, top)
        }

        /** Friends: your code to share, a box to add theirs, and everyone's level and best run side by side. */
        fun renderFriends() {
            if (!prefs.postOnline) { status.text = "Friends need global rankings. Turn them on to swap codes."; return }
            val mine = prefs.friendCode
            status.text = if (mine == null) codeError?.let { "Couldn't get your friend code ($it). Try again later." } ?: "Getting your friend code…" else ""
            status.visibility = if (mine == null) View.VISIBLE else View.GONE // your code is on your card above
            val addRow = row()
            val box = field("", "Friend's code, like AB12-CD34")
            addRow.add(box, 0, 0, WRAP_CONTENT, 1f)
            addRow.add(secondary("Add") {
                val c = Links.cleanCode(box.text.toString())
                if (c == null) toast("A friend code is 8 letters and digits, like AB12-CD34")
                else if (c == mine) toast("That's your own code")
                else if (c in prefs.friends) toast("Already in your friends")
                else addFriend(c) { friendRows = null; render(); loadFriends() }
            }, 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(10) }
            val reqs = friendInbox.orEmpty().filter { it.code !in prefs.friends }
            if (reqs.isNotEmpty()) {
                list.add(label("Friend requests · ${reqs.size}"), 4)
                reqs.forEachIndexed { i, q -> requestRow(q, if (i == 0) 8 else 6) }
            }
            if (friendNotes.isNotEmpty()) {
                list.add(label("From friends · ${friendNotes.size}"), 20)
                val now = System.currentTimeMillis() / 1000
                friendNotes.forEachIndexed { i, n -> noteRow(n, now, if (i == 0) 8 else 6) }
            }
            list.add(label("Your friends" + if (prefs.friends.isNotEmpty()) " · ${prefs.friends.size}" else ""), if (list.childCount == 0) 4 else 22)
            list.add(addRow, 8)
            val rows = friendRows
            if (rows == null) { list.add(body("Loading your friends…", th.muted), 14); list.add(goalCard(), 22); return }
            if (prefs.friends.isEmpty()) { list.add(body("No friends yet. Share your code, or add theirs above.", th.muted), 12); devCard(list, 12) { friendRows = null; render(); loadFriends() }; list.add(goalCard(), 22); return }
            val gone = prefs.friends - rows.map { it.first.code }.toSet()
            rows.sortedByDescending { it.first.xp }.forEachIndexed { i, (pl, best) ->
                val me = pl.code == mine
                // A friend opens their sheet: message, challenge, profile or best run, remove. You open your own stats.
                boardRow(list, i + 1, pl.name, (if (pl.bio.isNotEmpty()) pl.bio else "Player LV ${pl.level} · " + (best?.let { "best ${it.score} · ${it.label}" } ?: "no runs yet")),
                    "${pl.xp}", "XP", me = me, profile = pl.public, top = if (i == 0) 10 else 8, dev = pl.dev,
                    onClick = if (me) ({ profileSheet() }) else ({ friendSheet(pl, best) { friendRows = friendRows?.filter { it.first.code != pl.code }; render() } }))
            }
            devCard(list, 12) { friendRows = null; render(); loadFriends() }
            if (gone.isNotEmpty()) list.add(body("Not found: ${gone.joinToString { it.chunked(4).joinToString("-") }}. Check the code with your friend.", th.muted), 10)
            list.add(goalCard(), 22)
            if (friendFeed.isNotEmpty()) {
                list.add(label("This week"), 22)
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
        }

        var league: LeagueState? = null
        var leagueFailed = false
        var clubs: ClubState? = null
        fun loadLeague() {
            if (!prefs.postOnline) return
            Net.league(prefs) { l -> league = l; leagueFailed = l == null; if (tab == Tab.SOCIAL && ranksMode == 6) render() }
            Net.club(prefs) { c -> if (c != null) clubs = c; if (tab == Tab.SOCIAL && ranksMode == 6) render() }
        }

        /** Clubs, under the league: yours with its members' XP this week, or a way to start or join one; then the top clubs. */
        fun renderClub() {
            val cs = clubs ?: return
            list.add(label("Club"), 24)
            val mine = cs.club
            if (mine == null) {
                list.add(body("A club is a team of up to ${cs.max} players. Everyone's XP this week adds up, and clubs are ranked every week.", th.muted), 6)
                val box = row()
                val codeBox = field("", "Club code").apply { filters = arrayOf(android.text.InputFilter.AllCaps(), android.text.InputFilter.LengthFilter(6)) }
                box.add(codeBox, 0, 0, WRAP_CONTENT, 1f)
                box.add(secondary("Join") {
                    val code = cleanClubCode(codeBox.text.toString()) ?: run { toast("Club codes have 6 letters and digits"); return@secondary }
                    Net.joinClub(prefs, code) { why -> if (why != null) toast(why) else { toast("You're in!"); loadLeague() } }
                }, 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
                list.add(box, 10)
                list.add(secondary("Start a club", glyph = Glyph.RANKS) { clubCreateSheet { loadLeague() } }, 8)
            } else {
                val head = row()
                val t = column()
                t.add(display(mine.name, 28f, th.accent))
                t.add(label("#${mine.rank} of ${cs.of} clubs · ${mine.xp} XP this week · ${mine.members.size}/${cs.max}"), 4)
                head.add(t, 0, 0, WRAP_CONTENT, 1f)
                head.add(plainIcon(Glyph.SHARE, "Invite to your club") {
                    shareText("Join my Cubit club ${mine.name}! Code ${mine.code}\n${Links.WEB}?club=${mine.code}", "Invite to your club")
                }, 0, dp(48), dp(48))
                list.add(head, 6)
                mine.members.forEachIndexed { i, m ->
                    boardRow(list, i + 1, m.name, (if (m.owner) "Owner · " else "") + "Player LV ${m.level}", "${m.xp}", "XP", me = m.me, top = 8, dev = m.dev,
                        onClick = if (m.me) null else { {
                            if (mine.owner) confirm("Remove ${m.name}?", "They leave ${mine.name}. They can join again with the code.", "Keep", "Remove") {
                                closeSheet(); Net.kickFromClub(prefs, m.code) { why -> if (why != null) toast(why); loadLeague() }
                            } else if (m.code in prefs.friends) toast("${m.name} is already your friend") else addFriend(m.code)
                        } })
                }
                list.add(secondary("Leave club", Color.rgb(255, 107, 94)) {
                    confirm("Leave ${mine.name}?", if (mine.members.size == 1) "You're the last one in it, so the club closes." else "Your XP stops counting for it.", "Stay", "Leave") {
                        closeSheet(); Net.leaveClub(prefs) { why -> if (why != null) toast(why); loadLeague() }
                    }
                }, 12)
            }
            if (cs.top.isNotEmpty()) {
                list.add(label("Top clubs this week"), 20)
                cs.top.forEachIndexed { i, c -> boardRow(list, i + 1, c.name, "${c.members} member${if (c.members == 1) "" else "s"}", "${c.xp}", "XP", me = c.code == mine?.code, top = 8) }
            }
        }

        /** This week's league: your group's table by XP earned this week, the promotion and relegation zones, and once,
         *  how last week ended. */
        fun renderLeague() {
            if (!prefs.postOnline) { status.text = "Leagues need global rankings. Turn them on to join one."; return }
            val l = league ?: run { status.text = if (leagueFailed) "Can't reach the board (${Net.lastError}). Try again later." else "Loading your league…"; return }
            val now = System.currentTimeMillis() / 1000
            val name = l.tiers.getOrElse(l.tier) { "League" }
            status.text = "$name league · ends in ${timeLeft(l.ends, now)}"
            if (l.lastWeek > 0 && prefs.leagueSeen < l.lastWeek) {
                val was = "Last week you finished #${l.lastRank} of ${l.lastOf}."
                val text = when (l.lastMove) {
                    "up" -> "$was Promoted to ${l.tiers.getOrElse(l.lastTier) { "the next league" }}!"
                    "down" -> "$was Down to ${l.tiers.getOrElse(l.lastTier) { "the league below" }}: win it back this week."
                    else -> "$was You stay in ${l.tiers.getOrElse(l.lastTier) { name }}."
                }
                notice(list, "League", text, null, {}) {}
                prefs.leagueSeen = l.lastWeek
            }
            list.add(display(name, 34f, th.accent), if (list.childCount == 0) 0 else 14)
            list.add(body("Earn XP in ranked runs this week. The top ${l.move} of your group move up a league and the bottom ${l.move} move down. Groups hold up to 20 players.", th.muted), 6)
            if (l.players.isEmpty()) { list.add(body("You're not in a group yet. Finish any ranked run this week to join one.", th.muted), 14); renderClub(); return }
            val n = l.players.size
            l.players.forEachIndexed { i, p ->
                if (n >= 5 && i == l.move) list.add(label("↑ Promotion zone above", th.accent), 10)
                if (n >= 10 && i == n - l.move) list.add(label("↓ Relegation zone below", Color.rgb(255, 107, 94)), 10)
                boardRow(list, i + 1, p.name, "Player LV ${p.level}", "${p.xp}", "XP", me = p.me, profile = p.code.isNotEmpty(), top = 8, dev = p.dev,
                    onClick = p.code.takeIf { it.isNotEmpty() }?.let { c -> { profileSheet(c) } })
            }
            renderClub()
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
                if (online) board!!.players.map { Triple(it.name, "Player LV ${it.level}" + if (it.cleanRuns > 0) " · ${it.cleanRuns} clean run${if (it.cleanRuns == 1) "" else "s"}" else "", "${it.xp} XP") }
                else listOf(Triple(prefs.name, "Player LV ${playerLevel(prefs.xp).first} · this device", "${prefs.xp} XP"))
            } else {
                runs.map { Triple(it.name, "${it.label} · ${modeName(it.difficulty)}", "${it.score}") }
            }
            if (rows.isEmpty()) {
                list.add(body(if (m == 2) "Nobody has solved today's cube yet. Be first: Play → Daily cube." else if (m == 3) "Nobody has finished this week's challenge yet. Play → Weekly challenge." else "No runs on the board yet. Clear a level to be first.", th.muted), 8)
                return
            }
            // The top three stand on a podium on the full boards; the rest, and the Today sections, are rows.
            val unit = if (m == 0) "XP" else "points"
            val me = prefs.name
            val profiles = if (m == 0 && online) board!!.players.map { it.code } else runs.map { it.code }
            val devs = if (m == 0 && online) board!!.players.map { it.dev } else runs.map { it.dev }
            fun open(i: Int) {
                val code = profiles.getOrNull(i).orEmpty()
                runs.getOrNull(i)?.let { showRunDetails(it, i + 1) } ?: if (code.isNotEmpty()) profileSheet(code) else Unit
            }
            val start = if (heading == null && rows.size >= 3) {
                podium(list, rows.take(3).mapIndexed { i, (n, _, v) -> Triple(n, v.removeSuffix(" XP"), profiles.getOrNull(i).orEmpty().isNotEmpty()) }, unit) { open(it) }
                3
            } else 0
            rows.take(limit).drop(start).forEachIndexed { k, (name, sub, value) ->
                val i = k + start
                boardRow(list, i + 1, name, sub, value.removeSuffix(" XP"), unit, me = name == me, profile = profiles.getOrNull(i).orEmpty().isNotEmpty(),
                    top = if (k == 0) (if (heading != null) 8 else 12) else 8, dev = devs.getOrNull(i) == true) { open(i) }
            }
        }

        /** An endless board as a section of a tab: today's shared run of cubes, or everyone's best endless runs. */
        fun endlessSection(title: String, rows: List<EndlessEntry>?, empty: String, limit: Int) {
            list.add(label(title), if (list.childCount == 0) 0 else 22)
            if (!prefs.postOnline) { list.add(body("Endless boards need global rankings. Your best here: ${prefs.endlessBest}.", th.muted), 8); return }
            if (rows == null) { list.add(body("Loading…", th.muted), 8); return }
            if (rows.isEmpty()) { list.add(body(empty, th.muted), 8); return }
            rows.take(limit).forEachIndexed { i, e ->
                boardRow(list, i + 1, e.name, "Player LV ${e.level}", "${e.cubes}", if (e.cubes == 1) "cube" else "cubes", me = e.name == prefs.name,
                    profile = e.code.isNotEmpty(), onClick = e.code.takeIf { it.isNotEmpty() }?.let { c -> { profileSheet(c) } })
            }
        }

        render = {
            list.removeAllViews()
            status.setOnClickListener(null); status.isClickable = false; status.visibility = View.VISIBLE
            when (ranksMode) {
                5 -> renderFriends()
                6 -> renderLeague()
                // Today: every shared board of the day, a top ten each.
                2 -> {
                    status.text = "Today's shared cubes, the same for everyone" + if (prefs.postOnline) "" else " · this device"
                    val today = utcDay()
                    renderBoard(2, "Daily cube · ${dailyDate(today)}", 10)
                    renderBoard(3, "Weekly challenge · week of ${dailyDate(weekStart(utcWeek()))}", 10)
                    endlessSection("Today's endless", endlessToday, "Nobody has played today's endless run yet. Modes → Today's endless.", 10)
                }
                1 -> { renderBoard(1); endlessSection("Best endless runs", endlessAll, "No endless runs yet. Modes → Endless.", 20) }
                else -> renderBoard(0)
            }
        }

        fun load() {
            action.removeAllViews()
            if (!prefs.postOnline) {
                boardStatus = "Global rankings are off. You're seeing this device only."
                val pitch = column()
                listOf(
                    Triple(Glyph.BADGE, "Friends", "Swap codes and race each other's best runs as ghosts."),
                    Triple(Glyph.RANKS, "Daily and weekly boards", "The same cube for everyone. See where your taps and time land."),
                    Triple(Glyph.CUBE, "The World Cube", "One giant cube every player clears together, live."),
                ).forEachIndexed { i, (g, name, sub) ->
                    val r = row()
                    r.add(iconPlate(g), 0, dp(40), dp(40))
                    val t = column().apply { setPadding(dp(14), 0, 0, 0) }
                    t.add(title(name)); t.add(tv(sub, 14f, Fonts.body, th.muted).apply { setLineSpacing(0f, 1.2f) }, 2)
                    r.add(t, 0, 0, WRAP_CONTENT, 1f)
                    pitch.add(r, if (i == 0) 6 else 18)
                }
                pitch.add(body("Only your name, level and runs go to the board. No email, no account.", th.muted).apply { textSize = 14f }, 22)
                pitch.add(secondary("Turn on global rankings", glyph = Glyph.RANKS) { prefs.postOnline = true; showTab(Tab.SOCIAL) }, 16)
                action.addView(pitch)
                render(); return
            }
            boardStatus = "Loading the board…"; status.text = boardStatus
            Net.daily(utcDay()) { d -> dailyBoard = d; if (tab == Tab.SOCIAL && ranksMode == 2) render() }
            Net.weekly(utcWeek()) { w -> weekBoard = w; if (tab == Tab.SOCIAL && ranksMode == 2) render() }
            Net.endless(null) { e -> endlessAll = e ?: emptyList(); if (tab == Tab.SOCIAL && ranksMode == 1) render() }
            Net.endless(utcDay()) { e -> endlessToday = e ?: emptyList(); if (tab == Tab.SOCIAL && ranksMode == 2) render() }
            if (prefs.friendCode == null) Net.me(prefs) { c -> codeError = if (c == null) Net.lastError else null; if (c != null) loadFriends(); if (tab == Tab.SOCIAL && ranksMode == 5) render() }
            loadFriends()
            loadLeague()
            syncFriends { loadFriends(); if (tab == Tab.SOCIAL && ranksMode == 5) render() }
            Net.fetch { b ->
                if (tab != Tab.SOCIAL) return@fetch
                board = b
                if (b == null && Net.noNetwork) {
                    boardStatus = "Cubit can't reach the internet. If you're online, the app's network access is probably off: on GrapheneOS, allow the Network permission for Cubit. Showing this device for now."
                    action.removeAllViews()
                    val btns = column()
                    btns.add(secondary("Open app permissions", glyph = Glyph.SETTINGS) {
                        startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
                    })
                    btns.add(secondary("Retry", glyph = Glyph.REPLAY) { load() }, 8)
                    action.addView(btns)
                } else if (b == null) {
                    boardStatus = "Can't reach the board (${Net.lastError}). Showing this device."
                    action.removeAllViews(); action.addView(secondary("Retry", glyph = Glyph.REPLAY) { load() })
                } else boardStatus = if (b.total > b.players.size) "Global board · top ${b.players.size} of ${b.total} players" else "Global board · ${b.total} players"
                render()
            }
        }

        // Five tabs that fit side by side; the numbers are the modes they show (see ranksMode).
        val tabModes = intArrayOf(5, 6, 2, 0, 1)
        if (ranksMode !in tabModes) ranksMode = 5 // Badges moved to Stats in 1.8; older tabs land on Friends
        col.add(segmented(listOf("Friends", "Weekly", "Today", "Players", "Best"), tabModes.indexOf(ranksMode)) { ranksMode = tabModes[it]; render() }, 16)
        col.add(status, 12)
        col.add(action, 10)
        col.add(list, 12)
        load()
        return scroll
    }

    // ---------- Settings ----------


    /** A settings group: a panel whose heading folds it open and shut. Returns the body to fill. */
    private fun section(col: LinearLayout, name: String, @Suppress("UNUSED_PARAMETER") glyph: Glyph, first: Boolean = false): LinearLayout {
        col.add(label(name), if (first) 16 else 26)
        val p = column().apply { background = rect(th.panel); setPadding(dp(16), dp(6), dp(16), dp(12)) }
        col.add(p, 8)
        return p
    }

    private fun settingsTab(): View {
        val (scroll, col) = page()
        col.add(header("Settings"))

        val profile = section(col, "Profile", Glyph.RANKS, first = true)
        val name = field(prefs.name, "Your name")
        name.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { prefs.name = s.toString().trim().take(16).ifEmpty { "Player" } }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        profile.add(name, 10)
        // The bio lives on the board, so it needs rankings on; tapping opens the editor.
        val bioRow = row().apply {
            minimumHeight = dp(60); setPadding(0, dp(10), 0, dp(10))
            contentDescription = if (prefs.bio.isEmpty()) "Bio: none. Add one" else "Bio: ${prefs.bio}. Edit"
            pressable { if (prefs.postOnline) bioSheet() else toast("A bio needs global rankings: turn them on below") }
        }
        val bioText = column()
        bioText.add(tv("Bio", 16.5f, Fonts.bodyMedium))
        bioText.add(tv(prefs.bio.ifEmpty { "One line about you, for your friends" }, 13.5f, Fonts.body, th.muted).apply { maxLines = 2 }, 2)
        bioRow.add(bioText, 0, 0, WRAP_CONTENT, 1f)
        bioRow.add(tv(if (prefs.bio.isEmpty()) "Add" else "Edit", 15f, Fonts.label, th.accent, caps = true, track = 0.06f).apply { setPadding(dp(12), 0, 0, 0) }, 0, WRAP_CONTENT)
        profile.add(bioRow, 4)
        profile.add(switchRow("Global rankings", "Post your name, level and scores to the shared Cubit board. Off keeps everything on this phone.", prefs.postOnline) {
            prefs.postOnline = it
            if (!it && prefs.publicProfile) { prefs.publicProfile = false; Net.setProfile(prefs, false); showTab(Tab.SETTINGS) } // no board, no public page
        }, 4)
        profile.add(switchRow("Send crash reports", "If Cubit crashes, send what went wrong (app and Android version, phone model, the error) to Cubit's server, with nothing that identifies you. Only while global rankings are on.", prefs.crashReports) {
            prefs.crashReports = it
        }, 4)
        profile.add(switchRow("Public profile", "A page anyone with your link can see: name, level, badges, streak and best runs. Off takes it down.", prefs.publicProfile) { on ->
            prefs.publicProfile = on
            if (on) prefs.postOnline = true
            Net.setProfile(prefs, on) { res -> if (res == null) toast("Couldn't reach the board (${Net.lastError}). Try the switch again later.") }
            showTab(Tab.SETTINGS)
        }, 4)
        if (prefs.publicProfile) profile.add(secondary("Share my profile", glyph = Glyph.SHARE) {
            fun share(code: String) = shareText("My Cubit profile: ${Links.PROFILE}?c=$code", "Share your profile")
            prefs.friendCode?.let { share(it) } ?: Net.me(prefs) { c -> if (c != null) share(c) else toast("Couldn't reach the board (${Net.lastError})") }
        }, 10)

        val look = section(col, "Look", Glyph.CUBE)
        look.add(label("Colourway"), 14)
        var ways = row()
        THEMES.forEachIndexed { i, t ->
            if (i % 4 == 0 && i > 0) { look.add(ways, 12); ways = row() }
            val item = column().apply { gravity = Gravity.CENTER_HORIZONTAL; contentDescription = "${t.name} colourway" }
            val plate = FrameLayout(this).apply {
                background = rect(t.face, 6).apply { setStroke(dp(3), if (i == prefs.themeIndex) th.accent else mix(t.face, t.bg, 0.5f)) }
                addView(IconView(this@MainActivity, Glyph.ARROW, t.ink, 24), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
            }
            item.addView(plate, LinearLayout.LayoutParams(dp(50), dp(50)))
            item.add(tv(t.name, 12f, Fonts.label, if (i == prefs.themeIndex) th.text else th.muted, caps = true, track = 0.04f).apply { gravity = Gravity.CENTER }, 6, WRAP_CONTENT)
            val lock = THEME_UNLOCKS[i]?.takeIf { it.name !in prefs.achievements && i != prefs.themeIndex }
            if (t.name == GOLD_THEME && !prefs.goalReached && i != prefs.themeIndex) {
                plate.alpha = 0.35f
                item.contentDescription = "${t.name} colourway, locked. Opens for everyone when Cubit reaches $playerGoal players."
                item.pressable { toast("Road to $playerGoal: ${t.name} opens for everyone when Cubit has $playerGoal players. Invite a friend from Social!") }
            } else if (lock != null) {
                plate.alpha = 0.35f
                item.contentDescription = "${t.name} colourway, locked. Earn the ${lock.title} badge."
                item.pressable { toast("Earn the \"${lock.title}\" badge to unlock ${t.name}: ${lock.blurb}") }
            } else item.pressable { prefs.themeIndex = i; buildShell() }
            ways.add(item, 0, 0, WRAP_CONTENT, 1f)
        }
        repeat((4 - THEMES.size % 4) % 4) { ways.space(0, 1f) } // keep the last row's plates the same width
        look.add(ways, 12)
        look.add(tv("Faded colourways open as you earn badges.", 13f, Fonts.body, th.muted), 8)

        look.add(label("Arrow colour"), 22)
        val ar = row()
        ARROW_COLORS.forEachIndexed { i, ac ->
            val c = if (ac == 0) th.ink else ac
            val sw = FrameLayout(this).apply {
                background = rect(th.face, 6).apply { if (i == prefs.arrowColor) setStroke(dp(3), th.accent) }
                addView(IconView(this@MainActivity, Glyph.ARROW, c, 22), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
                contentDescription = if (ac == 0) "Colourway default" else "Arrow colour ${i + 1}"
                pressable { prefs.arrowColor = i; showTab(Tab.SETTINGS) }
            }
            ar.addView(sw, LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (i > 0) marginStart = dp(6) })
        }
        look.add(ar, 10)

        val thick = flap(2, 18f).apply { setInstant("%02d".format(prefs.thickness)) }
        val tr = row(); tr.add(label("Arrow weight"), 0, 0, WRAP_CONTENT, 1f); tr.add(thick, 0, WRAP_CONTENT)
        look.add(tr, 22)
        look.add(slider(1, 14, prefs.thickness) { prefs.thickness = it; thick.text = "%02d".format(it) }, 4)
        look.add(switchRow("Lines per side", "Colour each face like a transit line so you always know which side you're on.", prefs.tintSides) { prefs.tintSides = it }, 4)
        look.add(switchRow("Side dots", "Faint dice dots on each face. Opposite sides add up to seven.", prefs.sideMarkers) { prefs.sideMarkers = it })
        look.add(switchRow("Grid", "A faint dot on every empty cell, so an arrow's way to the edge is easy to follow.", prefs.gridDots) { prefs.gridDots = it })
        look.add(switchRow("Lighter effects", "Fewer shadows, sparks and pulses, so the game runs smoother on older phones.", prefs.liteEffects) { prefs.liteEffects = it })
        look.add(switchRow("Plain cubes", "Just the arrows and the cube: no bombs, two-way arrows or wormholes. The World Cube stays as it is for everyone.", prefs.plainCubes) { prefs.plainCubes = it })

        val access = section(col, "Accessibility", Glyph.SCAN)
        access.add(switchRow("Mark the pink arrow", "A stripe down the target, so it stands out without relying on colour.", prefs.markTarget) { prefs.markTarget = it }, 4)
        access.add(switchRow("Left-handed", "Mirror the in-game controls: close and powerups on the right, the camera button on the left.", prefs.leftHanded) { prefs.leftHanded = it })
        val contrast = THEMES.indexOfFirst { it.name == "Contrast" }
        access.add(switchRow("High contrast", "The Contrast colourway: black and white, with line colours that stay distinct for colour-blind players.", prefs.themeIndex == contrast) {
            // The stripe marks the target without relying on pink, which matters most for colour-blind players.
            prefs.themeIndex = if (it) contrast else 0; if (it) prefs.markTarget = true; buildShell()
        })
        access.add(body("Arrow weight in Look goes up to 14 for small screens. Cubit also follows the system's Remove animations setting.", th.muted), 6)

        val feel = section(col, "Sound and touch", Glyph.HINT)
        feel.add(switchRow("Sound effects", "Swooshes, bumps, flap boards and the fanfare when the pink arrow gets out.", prefs.sound) { prefs.sound = it; Sfx.enabled = it }, 4)
        feel.add(switchRow("Music", "A quiet loop under the menus and a slightly busier one while you play.", prefs.music) { prefs.music = it; Music.enabled = it })
        val volFlap = flap(3, 18f).apply { setInstant("%3d".format(prefs.musicVolume)) }
        val volRow = row(); volRow.add(label("Music volume"), 0, 0, WRAP_CONTENT, 1f); volRow.add(volFlap, 0, WRAP_CONTENT)
        feel.add(volRow, 12)
        feel.add(slider(0, 100, prefs.musicVolume) { prefs.musicVolume = it; Music.level = it / 100f; volFlap.text = "%3d".format(it) }.apply { contentDescription = "Music volume" }, 4)
        val hours = segmented(REMINDER_HOURS.map { if (it < 12) "$it am" else if (it == 12) "noon" else "${it - 12} pm" },
            REMINDER_HOURS.indexOf(prefs.reminderHour).coerceAtLeast(0)) { i -> prefs.reminderHour = REMINDER_HOURS[i]; ReminderReceiver.schedule(this, prefs.streakReminder) }
        hours.visibility = if (prefs.streakReminder) View.VISIBLE else View.GONE
        feel.add(switchRow("Daily reminder", "One notification at the time you pick if today's cube isn't solved yet, with your streak if you have one. Nothing else.", prefs.streakReminder) { on ->
            prefs.streakReminder = on
            hours.visibility = if (on) View.VISIBLE else View.GONE
            if (on && android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
            ReminderReceiver.schedule(this, on)
        })
        feel.add(hours, 8)
        feel.add(switchRow("Vibration", "Taps, slides, bumps, powerups and the win, felt as well as heard.", prefs.haptics) { prefs.haptics = it; Haptics.enabled = it })

        val play = section(col, "Powerups", Glyph.SHIELD)
        play.add(body("One of each per level. Each only shows up where it helps: no Freeze without a timer.", th.muted).apply { setPadding(0, 0, 0, dp(6)) }, 8)
        powerupSwitches(play)

        val progress = section(col, "Progress", Glyph.REPLAY)
        progress.add(body("No ads, ever. Rankings only talk to the Cubit board when you turn them on.", th.muted), 8)
        progress.add(secondary("Run setup again", glyph = Glyph.SETTINGS) { showSetup() }, 14)
        progress.add(secondary("Save a backup file", glyph = Glyph.SHARE) { saveBackupFile() }, 10)
        progress.add(secondary("Copy a backup code", glyph = Glyph.SHARE) {
            val code = prefs.backup()
            (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Cubit backup", code))
            toast("Backup code copied. Keep it private: it also moves your place on the board.")
        }, 10)
        progress.add(secondary("Restore a backup", glyph = Glyph.REPLAY) { restoreSheet() }, 10)
        progress.add(secondary("Reset progress", Color.rgb(255, 107, 94)) {
            confirm("Reset progress?", "Your level, XP, hints, badges, streak and local scores will be wiped. Settings and your global board entry stay.", "Cancel", "Reset") {
                closeSheet(); prefs.resetProgress(); toast("Progress reset"); showTab(Tab.SETTINGS)
            }
        }, 10)

        val about = section(col, "About", Glyph.MORE)
        val vr = row().apply { minimumHeight = dp(48) }
        vr.add(title("Version").apply { setTextColor(th.muted) }, 0, 0, WRAP_CONTENT, 1f)
        vr.add(tv(appVersion, 22f, Fonts.display), 0, WRAP_CONTENT)
        about.add(vr, 8)
        val updateBox = column()
        about.add(updateBox, 6)
        fun open(url: String) = runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
        fun checkButton() {
            updateBox.removeAllViews()
            updateBox.add(secondary("Check for updates", glyph = Glyph.REPLAY) {
                updateBox.removeAllViews(); updateBox.add(body("Checking GitHub…", th.muted))
                Net.latestVersion { latest ->
                    if (tab != Tab.SETTINGS) return@latestVersion
                    updateBox.removeAllViews()
                    when {
                        latest == null -> { updateBox.add(body("Couldn't reach GitHub. Check your connection, or Cubit's Network permission.", th.muted)); checkAgain(updateBox) { checkButton() } }
                        Net.newer(latest, appVersion) -> {
                            updateBox.add(body("Version $latest is out. It installs over this one and keeps your progress.", th.text))
                            updateBox.add(primary("Download $latest", Glyph.ARROW) { open("https://github.com/taynotfound/cubit/releases/latest/download/Cubit.apk") }, 10)
                            updateBox.add(secondary("What's new") { open("https://github.com/taynotfound/cubit/releases/latest") }, 8)
                        }
                        else -> { updateBox.add(body("You're on the latest version.", th.muted)); checkAgain(updateBox) { checkButton() } }
                    }
                }
            })
        }
        if (BuildConfig.UPDATE_CHECK) {
            checkButton()
            about.add(switchRow("Check automatically", "Once a day, ask GitHub for a newer version and show a small card on the Play screen.", prefs.autoUpdate) { prefs.autoUpdate = it }, 4)
        } else updateBox.add(body("Updates come through the app store you installed Cubit from.", th.muted))
        about.add(secondary("Website", glyph = Glyph.ARROW) { open("https://taynotfound.github.io/cubit/") }, 10)
        about.add(secondary("Cubit on F-Droid", glyph = Glyph.ARROW) { open("https://f-droid.org/en/packages/de.taymaerz.cubit/") }, 8)
        about.add(secondary("Made by Tay März", glyph = Glyph.ARROW) { open("https://taymaerz.de") }, 8)
        if (prefs.friendCode != DEV_CODE && DEV_CODE !in prefs.friends)
            about.add(secondary("Add $DEV_NAME as a friend · ${fmtCode(DEV_CODE)}", glyph = Glyph.BADGE) { addFriend(DEV_CODE) }, 8)
        about.add(secondary("Source code and licences", glyph = Glyph.ARROW) { open("https://github.com/taynotfound/cubit") }, 8)
        about.add(secondary("What's new in $appVersion", glyph = Glyph.BADGE) { whatsNewSheet() }, 8)
        about.add(secondary("Changelog", glyph = Glyph.ARROW) { open("https://github.com/taynotfound/cubit/blob/main/CHANGELOG.md") }, 8)
        about.add(secondary("Privacy policy", glyph = Glyph.ARROW) { open("https://taynotfound.github.io/cubit/privacy.html") }, 8)
        // Google Play doesn't allow links to outside payments (tips included), so the Play build leaves this out.
        if (BuildConfig.DONATE) {
            about.add(label("Support Cubit"), 22)
            about.add(body("Cubit is free with no ads. If you enjoy it, you can chip in. It keeps the leaderboard server running.", th.muted), 6)
            val support = row()
            support.add(secondary("Ko-fi", glyph = Glyph.FLAME) { open("https://ko-fi.com/taygotkofi") }, 0, 0, WRAP_CONTENT, 1f)
            support.add(secondary("Sponsors", glyph = Glyph.BADGE) { open("https://github.com/sponsors/taynotfound") }, 0, 0, WRAP_CONTENT, 1f)
                .let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(10) }
            about.add(support, 10)
        }

        // Always visible, even with every section folded.
        col.add(label("Cubit $appVersion · by Tay März · MIT").apply { gravity = Gravity.CENTER; contentDescription = "Cubit $appVersion by Tay März, taymaerz.de"; pressable { open("https://taymaerz.de") } }, 22)
        return scroll
    }

    /** Restore a [Prefs.backup] (another phone, or before a reinstall) from a backup file or a pasted code, and replace
     *  everything here with it. */
    private fun restoreSheet() {
        val c = openSheet()
        c.add(display("Restore a backup", 30f))
        c.add(body("Everything on this phone (progress, settings and your place on the board) is replaced by the backup.", th.muted), 8)
        c.add(primary("Open a backup file", Glyph.ARROW) { openBackupFile() }, 16)
        c.add(label("Or paste a backup code"), 22)
        val box = field("", "Paste the code ($BACKUP_PREFIX…)").apply {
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
        c.add(secondary("Restore from the code") { restoreFrom(box.text.toString(), fromFile = false) }, 12)
        c.add(secondary("Cancel") { closeSheet() }, 10)
    }

    /** Restores [text] (a pasted code or a backup file's contents), or says what's wrong with it. */
    private fun restoreFrom(text: String, fromFile: Boolean) {
        when (prefs.restore(text)) {
            Restored.DONE -> { toast("Restored"); closeSheet(); recreate() }
            Restored.CUT_SHORT -> longToast(
                if (fromFile) "That backup file stops part-way. Save a new one on the old phone."
                else "That code stops part-way: only ${"%,d".format(text.trim().length)} characters of it came through. Copy all of it again, or use a backup file.")
            Restored.UNREADABLE -> longToast(
                if (fromFile) "That file isn't a Cubit backup. Use a file made with Save a backup file."
                else "That code doesn't read. Copy it again, all of it, or use a backup file.")
        }
    }

    /** Saves [Prefs.backup] to a file the player picks (Downloads, a cloud drive, …), for moving to a new phone. A file
     *  carries a backup of any size, where a long code can trip up the clipboard or a mail app. */
    private fun saveBackupFile() {
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val pick = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("text/plain").putExtra(android.content.Intent.EXTRA_TITLE, "Cubit backup $day.txt")
        runCatching { startActivityForResult(pick, REQ_SAVE_BACKUP) }.onFailure { toast("No file app to save to here. Copy a backup code instead.") }
    }

    private fun openBackupFile() {
        val pick = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(android.content.Intent.EXTRA_MIME_TYPES, arrayOf("text/*", "application/octet-stream"))
        runCatching { startActivityForResult(pick, REQ_OPEN_BACKUP) }.onFailure { toast("No file app to open from here. Paste the code instead.") }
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
                    runOnUiThread { if (ok) toast("Backup saved. Keep it private: it also moves your place on the board.") else longToast("Couldn't save the backup there. Try another place.") }
                }.start()
            }
            REQ_OPEN_BACKUP -> Thread {
                val text = runCatching { contentResolver.openInputStream(uri)!!.use { readCapped(it, MAX_BACKUP_BYTES) } }.getOrNull()
                runOnUiThread { if (text == null) longToast("Couldn't open that file.") else restoreFrom(text, fromFile = true) }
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
        if (prefs.seenVersion == appVersion) { maybeCloudInvite(); return }
        if (!prefs.onboarded || gameLayer != null || worldLayer != null) return
        val since = prefs.seenVersion
        prefs.seenVersion = appVersion
        whatsNewSheet(since)
    }

    /** "What's new": the version's changelog lines with their bold headlines, and a quiet word about Ko-fi at the end. */
    /** [since]: the version last seen, to show everything newer (from Settings: just this version's notes). */
    private fun whatsNewSheet(since: String? = appVersion) {
        val md = runCatching { assets.open("CHANGELOG.md").bufferedReader().use { it.readText() } }.getOrNull() ?: return
        val sections = if (since == appVersion) listOf(appVersion to whatsNew(md, appVersion)).filter { it.second.isNotEmpty() } else whatsNewSince(md, appVersion, since)
        if (sections.isEmpty()) return
        val c = openSheet()
        c.add(label("Cubit $appVersion", th.accent))
        c.add(display("What's new", 34f), 6)
        sections.forEach { (v, notes) ->
            if (sections.size > 1) c.add(label("In $v"), 18)
            notes.forEach { line ->
                val r = row().apply { gravity = Gravity.TOP }
                r.add(View(this).apply { background = rect(th.accent, 2) }, 0, dp(8), dp(8)).let { (it.layoutParams as LinearLayout.LayoutParams).topMargin = dp(9) }
                r.add(body("").apply { text = boldMarks(line); setPadding(dp(12), 0, 0, 0) }, 0, 0, WRAP_CONTENT, 1f)
                c.add(r, 12)
            }
        }
        c.add(primary("Play") { closeSheet(); maybeCloudInvite() }, 22)
        // The nudge: one line and a small button, at the very end, after everything new.
        if (!BuildConfig.DONATE) return
        c.add(body("Cubit is made by one person and stays free, with no ads. If it brightens your day, a coffee keeps the board running.", th.muted), 22)
        c.add(secondary("Ko-fi", glyph = Glyph.FLAME) { runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://ko-fi.com/taygotkofi"))) } }, 10)
    }

    /**
     * Once, for players from before 1.7: the online features are opt-in, so ask. Players with rankings off get the
     * whole offer (with an optional public profile); those already on the board just the profile. "Not now" is final.
     */
    private fun maybeCloudInvite() {
        if (!prefs.onboarded || prefs.cloudAsked || gameLayer != null || worldLayer != null) return
        prefs.cloudAsked = true
        if (prefs.postOnline && prefs.publicProfile) return
        val c = openSheet()
        c.add(label("New in $appVersion", th.accent))
        if (!prefs.postOnline) {
            c.add(display("Play with everyone?", 32f), 6)
            c.add(body("Cubit can do more online. All of it is optional:", th.muted), 8)
            listOf("The World Cube: one giant cube every player clears together, live",
                "Daily, weekly and endless boards, each run checked by the server",
                "Friends, challenge links and ghosts of the best runs to race",
                "A public profile you can share, if you want one").forEach { line ->
                val r = row().apply { gravity = Gravity.TOP }
                r.add(View(this).apply { background = rect(th.accent, 2) }, 0, dp(8), dp(8)).let { (it.layoutParams as LinearLayout.LayoutParams).topMargin = dp(9) }
                r.add(body(line).apply { setPadding(dp(12), 0, 0, 0) }, 0, 0, WRAP_CONTENT, 1f)
                c.add(r, 10)
            }
            var alsoProfile = false
            c.add(switchRow("Also make a public profile", "A page with your level, badges and best runs. Off unless you switch it on.", false) { alsoProfile = it }, 12)
            c.add(primary("Turn on", Glyph.RANKS) {
                prefs.postOnline = true
                if (alsoProfile) { prefs.publicProfile = true; Net.setProfile(prefs, true) }
                closeSheet(); toast("You're on the board. Settings → Profile switches it off any time."); showTab(tab)
            }, 18)
        } else {
            c.add(display("Make a public profile?", 32f), 6)
            c.add(body("A page with your level, badges, streak and best runs that you can share, and that other players can open from the board.", th.muted), 8)
            c.add(primary("Make my profile public", Glyph.RANKS) { prefs.publicProfile = true; Net.setProfile(prefs, true); closeSheet(); toast("Your profile is public. Settings → Profile to share it or switch it off.") }, 18)
        }
        c.add(secondary("Not now") { closeSheet() }, 10)
        c.add(body("No account, no email, no password: it hangs off a random code on this phone. Switch any of it off in Settings.", th.muted), 12)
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

    private fun checkAgain(box: LinearLayout, again: () -> Unit) { box.add(secondary("Check again", glyph = Glyph.REPLAY) { again() }, 10) }

    private val appVersion by lazy { runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?" }

    // ---------- first launch ----------

    private fun powerupSwitches(col: LinearLayout) = Powerup.entries.forEach { pu ->
        col.add(switchRow(pu.label, pu.blurb, prefs.powerupOn(pu)) { prefs.setPowerup(pu, it) })
    }

    /** First launch: one short sheet (name, mode, rankings), then straight into play. Sound, feel and powerups have
     *  sensible defaults and live in Settings, so a newcomer touches the cube within a few taps. */
    private fun showSetup() {
        val scrim = FrameLayout(this).apply { tag = "welcome"; setBackgroundColor(withAlpha(Color.BLACK, 170)); isClickable = true }
        val sheet = column().apply { background = rect(th.panel, 10); setPadding(dp(22), dp(24), dp(22), dp(22)) }
        val head = row()
        val sign = flap(7, 30f)
        head.add(sign, 0, WRAP_CONTENT); head.space(0, 1f)
        val stepLbl = label("")
        head.add(stepLbl, 0, WRAP_CONTENT)
        sheet.add(head)
        val pageCol = column()
        sheet.add(pageCol, 18)
        val name = field(if (prefs.name == "Player") "" else prefs.name, "Your name")
        val steps = 3

        fun finish(online: Boolean) {
            prefs.postOnline = online; prefs.onboarded = true; prefs.seenVersion = appVersion // new players don't need "What's new"
            prefs.cloudAsked = true // setup just asked about rankings
            scrim.animate().alpha(0f).setDuration(180).withEndAction {
                root.removeView(scrim); showTab(tab)
                // A shared link that opened the app waited for setup; otherwise a newcomer goes straight into how to play.
                if (intent?.data?.scheme == "cubit") handleLink(intent) else if (!prefs.tutorialDone) startTutorial()
            }.start()
        }
        fun show(i: Int) {
            pageCol.removeAllViews()
            stepLbl.text = "${i + 1} / $steps"
            val next = { primary("Next") { show(i + 1) } }
            when (i) {
                0 -> {
                    sign.text = "WELCOME"
                    pageCol.add(display("Free the pink arrow", 32f))
                    pageCol.add(body("Tap an arrow and it slides off the cube along its path, if nothing is in the way. Clear a way out for the pink one.", th.muted), 10)
                    pageCol.add(title("What should we call you?"), 22)
                    pageCol.add(name, 10)
                    pageCol.add(primary("Next") {
                        name.text.toString().trim().take(16).takeIf { it.isNotEmpty() }?.let { prefs.name = it }
                        show(1)
                    }, 20)
                }
                1 -> {
                    sign.text = "MODE"
                    pageCol.add(display("How do you want to play?", 30f))
                    val blurb = tv(prefs.difficulty.blurb, 14f, Fonts.body, th.muted)
                    // Nightmare isn't offered to newcomers: it's in Mode on the Play tab once they know the game.
                    val modes = Difficulty.entries.filter { it != Difficulty.NIGHTMARE && it != Difficulty.TWIST }
                    pageCol.add(segmented(modes.map { it.label }, modes.indexOf(prefs.difficulty).coerceAtLeast(0)) {
                        prefs.difficulty = modes[it]; blurb.text = prefs.difficulty.blurb
                    }, 16)
                    pageCol.add(blurb, 8)
                    pageCol.add(body("Clean shows nothing but the cube. Your clean runs are marked on the board. Change mode any time on the Play tab.", th.muted), 14)
                    pageCol.add(next(), 20)
                }
                else -> {
                    sign.text = "RANKS"
                    pageCol.add(display("Join the global rankings?", 30f))
                    pageCol.add(body("Your name, level and scores go to the shared Cubit board. Nothing else leaves your phone. You can switch this off any time in Settings.", th.muted), 10)
                    pageCol.add(primary("Join rankings", Glyph.RANKS) { finish(true) }, 20)
                    pageCol.add(secondary("Play offline") { finish(false) }, 10)
                }
            }
            if (motionEnabled()) { pageCol.alpha = 0f; pageCol.translationX = dp(16).toFloat(); pageCol.animate().alpha(1f).translationX(0f).setDuration(220).setInterpolator(DecelerateInterpolator(2f)).start() }
        }

        scrim.addView(ScrollView(this).apply { addView(sheet) },
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(side(), 0, side(), dp(12)) })
        root.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (motionEnabled()) { sheet.translationY = dp(60).toFloat(); sheet.alpha = 0f; sheet.animate().translationY(0f).alpha(1f).setDuration(320).setInterpolator(DecelerateInterpolator(2.5f)).start() }
        sign.setInstant("       ")
        show(0)
    }

    private fun modeName(difficulty: String) = if (difficulty == Difficulty.CLEAN.label) "Clean mode" else difficulty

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
        c.add(label(listOfNotNull(e.label, modeName(e.difficulty), e.playerLevel.takeIf { it > 0 }?.let { "Player LV $it" }).joinToString("  ·  ")), 8)
        c.add(body(date, th.muted), 4)
        val secs = (e.ms / 1000).toInt()
        val rows = buildList {
            add("Score" to (6 to "%d".format(e.score.coerceAtMost(999999))))
            if (e.ms > 0) add("Time" to (5 to "%02d:%02d".format(secs / 60 % 100, secs % 60)))
            if (e.size > 0) add("Cube" to (5 to "%02d×%02d".format(e.size, e.size)))
            if (e.arrows > 0) add("Arrows cleared" to (3 to "%d".format(e.arrows.coerceAtMost(999))))
            if (e.ms > 0) add("Mistakes" to (2 to if (e.mistakes == 0) "0" else "%d".format(e.mistakes.coerceAtMost(99))))
        }
        val flaps = rows.map { (name, v) ->
            val f = flap(v.first, 24f, right = true).apply { setInstant("") }
            val r = row().apply { minimumHeight = dp(48) }
            r.add(title(name).apply { setTextColor(th.muted) }, 0, 0, WRAP_CONTENT, 1f); r.add(f, 0, WRAP_CONTENT)
            c.add(r, 6)
            f to v.second
        }
        if (e.ms > 0) {
            c.add(title("Powerups").apply { setTextColor(th.muted) }, 12)
            c.add(body(if (e.powerups.isEmpty()) "None. Pure skill." else e.powerups.joinToString(" · ")), 4)
            if (e.mistakes == 0) c.add(label("Perfect run", th.accent), 10)
        } else c.add(body("This run was saved before Cubit kept run details.", th.muted), 12)
        val who = "${e.name} · ${e.label}"
        when {
            e.spec != null && e.moves.isNotEmpty() -> c.add(primary("Watch replay", Glyph.REPLAY) { showReplay(e.spec, e.moves, who, e.label.endsWith("full clear")) }, 18)
            e.run.isNotEmpty() -> c.add(primary("Watch replay", Glyph.REPLAY) {
                Net.replay(e.run) { r -> if (r == null) toast("No replay for this run. Runs keep their taps from this version on.") else showReplay(r.first, r.second, who, r.third) }
            }, 18)
        }
        if (e.code.isNotEmpty()) c.add(secondary("${e.name}'s profile", glyph = Glyph.RANKS) { root.removeView(scrim); profileSheet(e.code) }, 10)
        c.add(secondary("Close") { root.removeView(scrim) }, 10)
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
        bar.add(iconButton(Glyph.CLOSE, "Close replay") { closeReplay() }, 0, dp(48), dp(48))
        val tb = column().apply { setPadding(dp(14), 0, dp(8), 0) }
        tb.add(label("Replay")); tb.add(tv(title, 17f, Fonts.bodyMedium), 4)
        bar.add(tb, 0, 0, WRAP_CONTENT, 1f)
        bar.add(iconButton(Glyph.REPLAY, "Watch again") { showReplay(s, mv, title, full) }, 0, dp(48), dp(48))
        layer.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        // Transport: play/pause, speed, and a scrub bar over the taps. Seeking rebuilds the cube up to that tap.
        var at = 0; var paused = false; var speed = 1
        val controls = column().apply { setBackgroundColor(th.panel); setPadding(dp(16), dp(8), dp(16), dp(16)) }
        val scrub = SeekBar(this).apply {
            max = mv.size; minimumHeight = dp(48); contentDescription = "Replay position"
            progressTintList = ColorStateList.valueOf(th.accent); thumbTintList = ColorStateList.valueOf(th.accent)
            progressBackgroundTintList = ColorStateList.valueOf(th.hairline)
        }
        lateinit var step: Runnable
        fun schedule(delay: Long) { handler.removeCallbacksAndMessages(replayToken); if (!paused && at < mv.size) handler.postAtTime(step, replayToken, SystemClock.uptimeMillis() + delay / speed) }
        val pauseBtn = secondary("Pause") {}
        fun paintPause() { (pauseBtn.getChildAt(pauseBtn.childCount - 1) as? TextView)?.text = if (paused || at >= mv.size) "PLAY" else "PAUSE" }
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
            p.textSize = size; p.color = color; p.typeface = face; p.textAlign = align; p.letterSpacing = 0.02f; c.drawText(s.uppercase(), x, y, p)
        }
        p.color = th.accent; c.drawRect(90f, 90f, 130f, 130f, p)
        text("Cubit", 150f, 130f, 64f, th.text, Fonts.display)
        text(line, 90f, 210f, 40f, th.muted, Fonts.label)
        text("%d".format(score), 90f, 1265f, 120f, th.accent, Fonts.display)
        text("points", 90f, 1305f, 32f, th.muted, Fonts.label)
        text("%02d:%02d · %d arrows".format(secs / 60 % 100, secs % 60, cleared), 990f, 1225f, 44f, th.text, Fonts.label, android.graphics.Paint.Align.RIGHT)
        text(if (perfect) "Perfect run" else prefs.name, 990f, 1285f, 40f, if (perfect) PINK else th.muted, Fonts.label, android.graphics.Paint.Align.RIGHT)
        // The friend code turns a shared picture into an invite: anyone who sees it can add you.
        prefs.friendCode?.let { text("Add me · ${fmtCode(it)}", 990f, 130f, 34f, th.muted, Fonts.label, android.graphics.Paint.Align.RIGHT) }
        val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
        java.io.File(dir, "cubit-run.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val uri = android.net.Uri.parse("content://${ShareProvider.AUTHORITY}/cubit-run.png")
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "image/png"; putExtra(android.content.Intent.EXTRA_STREAM, uri)
            // A link anyone can open: in the app on Android, or straight in the browser (play.html) anywhere else.
            val link = dailyDay?.let { "${Links.WEB}?daily=$it" } ?: weekNo?.let { "${Links.WEB}?week=$it" }
                ?: "${Links.WEB}?c=${Links.challengePayload(Challenge(spec, roundFull, diff, prefs.name, moves))}"
            val head = dailyDay?.let { "Cubit daily #${it - FIRST_DAILY + 1}" } ?: weekNo?.let { "Cubit weekly #${it - utcWeek(FIRST_DAILY) + 1}" }
                ?: "Cubit · $line"
            putExtra(android.content.Intent.EXTRA_TEXT, withFriendCode(resultText(head, roundFull, taps, par, diff.lives, livesLeft, mistakes, secs, score,
                if (dailyDay != null) prefs.dailyStreak else 0, link), prefs.friendCode?.let { fmtCode(it) }))
            clipData = android.content.ClipData.newRawUri("Cubit run", uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(android.content.Intent.createChooser(send, "Share your run"))
    }

    // ---------- game ----------

    private fun applyStyle(g: GameView) {
        g.theme = th; g.tintSides = prefs.tintSides; g.sideMarkers = prefs.sideMarkers
        g.arrowColor = prefs.arrowColor; g.thickness = prefs.thickness; g.gridDots = prefs.gridDots; g.lite = prefs.liteEffects
    }

    /** Leaves endless and the archive behind: every way into a round but those two starts here. */
    private fun plainRound() { endless = -1; archiveDay = null; endlessDay = null; endlessId = null; adventRun = null; communityRun = null }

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
            toast("Unwrapping door $door…")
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
    private fun adventSheet() {
        val (year, open) = Advent.season(utcDay()) ?: return
        val done = prefs.adventDoors(year)
        val c = subSheet("Advent")
        c.add(body("One cube a day from 1 to 24 December, picked by Cubit from 8 it built for each door: the one with the pink arrow buried deepest. Missed doors stay open until 6 January. Open all 24 for a badge and the Holly colourway.", th.muted), 6)
        c.add(label("${done.size} of ${Advent.DOORS} done"), 14)
        var line: LinearLayout? = null
        for (d in 1..Advent.DOORS) {
            if ((d - 1) % 4 == 0) { line = row(); c.add(line, 8) }
            val isDone = d in done; val isOpen = d <= open
            val cell = column().apply {
                gravity = Gravity.CENTER; minimumHeight = dp(64)
                background = rect(if (isDone) th.accent else th.tile, stroke = if (d == open && !isDone) th.accent else if (isOpen) th.hairline else 0)
                alpha = if (isOpen) 1f else 0.4f
                contentDescription = "Door $d, " + if (isDone) "done" else if (isOpen) "open" else "opens on $d December"
            }
            cell.add(tv("$d", 24f, Fonts.display, if (isDone) th.onAccent else th.text).apply { gravity = Gravity.CENTER }, 0, WRAP_CONTENT)
            cell.add(tv(if (isDone) "DONE" else if (isOpen) "OPEN" else "${d} DEC", 10f, Fonts.label, if (isDone) th.onAccent else th.muted, caps = true, track = 0.08f).apply { gravity = Gravity.CENTER }, 2, WRAP_CONTENT)
            if (isOpen) cell.pressable { closeSheet(); startAdvent(year, d) }
            line!!.add(cell, 0, 0, WRAP_CONTENT, 1f).let { if ((d - 1) % 4 > 0) (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
        }
    }

    private fun endlessLabel(k: Int) = (if (endlessDay != null) "Daily endless " else "Endless ") + (k + 1)

    /** A new endless run. Ranked ones get their seed (and id) from the server, which then counts the cubes; offline
     *  ones pick their own. A daily one has the day's seed either way, so it's the same cubes for everyone. */
    private fun startEndless(daily: Boolean = false) {
        freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = null; archiveDay = null
        endless = 0; carryLives = -1; carryBonus = 0; endlessId = null; communityRun = null; adventRun = null
        endlessDay = if (daily) utcDay() else null
        endlessSeed = if (daily) dailyEndlessSeed(utcDay()) else Random.nextLong()
        if (!prefs.postOnline) { startRound(endlessSpec(endlessSeed, 0), endlessLabel(0)); return }
        toast("Starting your endless run…")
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
        c.add(display("Pick one for cube ${endless + 1}", 30f))
        c.add(body("It lasts for the next cube only, except the hint, which you keep.", th.muted), 8)
        fun next() { closeSheet(); startRound(endlessSpec(endlessSeed, endless), endlessLabel(endless)) }
        if (diff.lives > 0) c.add(primary("+1 life (${livesLeft + 1} in all)", Glyph.LIFE) { carryLives = livesLeft + 1; next() }, 18)
        if (diff.secPerArrow > 0) c.add(secondary("+15 seconds on the clock", glyph = Glyph.FREEZE) { carryLives = livesLeft; carryBonus = 15; next() }, 10)
        c.add(secondary("+1 hint (you have ${prefs.hints})", glyph = Glyph.HINT) { carryLives = livesLeft; prefs.hints = prefs.hints + 1; next() }, 10)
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

    private fun startCampaign() { plainRound(); freeRoam = false; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = null; startRound(specForLevel(prefs.level), "Level ${prefs.level}") }
    private fun startFree(s: LevelSpec, label: String = "Free ${s.n}×${s.n}") { plainRound(); freeRoam = true; dailyDay = null; weekNo = null; packRun = null; tutorial = false; challenge = null; startRound(s, label) }
    private fun startDaily() { plainRound(); val d = utcDay(); freeRoam = false; dailyDay = d; weekNo = null; packRun = null; tutorial = false; challenge = null; startRound(dailySpec(d), "Daily " + dailyDate(d)) }
    private fun startWeekly() { plainRound(); val w = utcWeek(); freeRoam = false; dailyDay = null; weekNo = w; packRun = null; tutorial = false; challenge = null; startRound(weekSpec(w), "Week of " + dailyDate(weekStart(w))) }
    private fun startPack(p: Pack, i: Int) { plainRound(); freeRoam = true; dailyDay = null; weekNo = null; packRun = p to i; tutorial = false; challenge = null; startRound(p.levels[i], "${p.name} ${i + 1}/${p.levels.size}") }

    /** A tiny 3×3 cube with a coach line that reacts to what you do. Zen rules, nothing ranked or saved. */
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
    private fun worthSaving() = running && !tutorial && (endless > 0 || game?.let { it.remaining < it.total } == true)

    /** Writes the level in progress so it survives leaving, app switches, updates, a flat battery and the app being killed. */
    private fun saveRun() {
        if (!running) return // won or lost already: nothing left to pick up
        val g = game ?: return
        val o = org.json.JSONObject()
            .put("n", spec.n).put("maxLen", spec.maxLen).put("seed", spec.seed).put("special", spec.special).put("locks", spec.locks).put("endless", endless).put("eseed", endlessSeed).put("eday", endlessDay ?: -1).put("eid", endlessId ?: "").put("archive", archiveDay ?: -1)
            .put("label", baseLabel).put("free", freeRoam).put("daily", dailyDay ?: -1).put("week", weekNo ?: -1).put("diff", diff.ordinal).put("full", roundFull)
            .put("elapsed", elapsedMillis()).put("mistakes", mistakes).put("lives", livesLeft).put("limit", timeLimit)
            .put("shield", shield).put("used", org.json.JSONArray(usedPowerups.map { it.name })).put("run", runId ?: "")
            .put("left", g.remaining).put("level", prefs.level)
            .apply { packRun?.let { (pk, i) -> put("pack", pk.name).put("packIdx", i) }; adventRun?.let { (y, d) -> put("advent", y * 100 + d) }; challenge?.let { put("challenge", Links.challengePayload(it)) } }
            .put("moves", org.json.JSONArray().apply { moves.forEach { put(org.json.JSONArray().put(it[0]).put(it[1])) } })
        prefs.savedRun = o.toString()
        savedMoves = moves.size
    }

    private fun resumeRun(o: org.json.JSONObject) {
        freeRoam = o.optBoolean("free"); dailyDay = o.optInt("daily", -1).takeIf { it >= 0 }; weekNo = o.optInt("week", -1).takeIf { it >= 0 }; tutorial = false
        challenge = o.optString("challenge").takeIf { it.isNotEmpty() }?.let { Links.parseChallenge(java.net.URLDecoder.decode(it, "UTF-8")) }
        packRun = prefs.allPacks().firstOrNull { it.name == o.optString("pack") }?.let { pk -> o.optInt("packIdx", -1).takeIf { it in pk.levels.indices }?.let { pk to it } }
        endless = o.optInt("endless", -1); endlessSeed = o.optLong("eseed"); endlessDay = o.optInt("eday", -1).takeIf { it >= 0 }; endlessId = o.optString("eid").ifEmpty { null }; archiveDay = o.optInt("archive", -1).takeIf { it >= 0 }
        adventRun = o.optInt("advent", 0).takeIf { it > 0 }?.let { it / 100 to it % 100 }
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
        startRound(LevelSpec(o.getInt("n"), o.getInt("maxLen"), o.getLong("seed"), special = special, locks = o.optBoolean("locks", special)), o.optString("label"), o)
    }
    private fun dailyDate(day: Int) = java.text.SimpleDateFormat("d MMM", java.util.Locale.ENGLISH).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(day * 86_400_000L))

    /** The X: leaving mid-level throws the cube away, so ask once there's progress to lose. */
    /** The pink arrow is out and the result sheet is on its way ([onTargetFreed]): leaving now must not lose the win. */
    private var winPending = false

    private fun askLeave() {
        // X or Back while the cube is still celebrating: the win counts, so show it now.
        if (winPending) { winPending = false; win(); return }
        if (!worthSaving()) { leaveGame(); return } // an endless run asks from its second cube's first second: the run is the progress
        val c = openSheet()
        c.add(display("Leave this level?", 30f))
        c.add(body("Save it and pick up where you left off from the Play screen.", th.muted), 8)
        c.add(primary("Keep playing") { closeSheet() }, 20)
        c.add(secondary("Save and leave", glyph = Glyph.ARROW) { closeSheet(); saveRun(); leaveGame() }, 10)
        c.add(secondary("Quit level", Color.rgb(255, 107, 94)) { closeSheet(); prefs.savedRun = null; leaveGame() }, 10)
    }

    private fun leaveGame() {
        if (tutorial) prefs.tutorialDone = true // seen it; "How to play" in Modes brings it back
        stopRound()
        screenNo++
        gameLayer?.let { root.removeView(it) }; gameLayer = null
        shell.visibility = View.VISIBLE
        systemBars(th.bg, th.bg, th.isLight)
        Music.menu()
        showTab(tab)
    }

    private fun startRound(base: LevelSpec, label: String, resume: org.json.JSONObject? = null) {
        // An endless run keeps its mode and goal from cube to cube, also once it's picked up again from the Play screen.
        val mode = if (tutorial) Difficulty.ZEN else resume?.let { Difficulty.entries.getOrNull(it.optInt("diff")) } ?: challenge?.mode ?: diff.takeIf { endless > 0 } ?: prefs.difficulty
        // Nightmare plays the same level on a lap cube; every other mode on the normal one, whatever spec came in.
        // Plain cubes drops the special arrows and wormholes from new rounds; a saved level resumes as it was saved.
        // A friend's challenge is played on the cube they played, special arrows and all.
        val s = base.copy(lap = mode == Difficulty.NIGHTMARE, special = base.special && (resume != null || communityRun != null || challenge != null || !prefs.plainCubes))
        if (!PuzzleCache.has(s)) { whenBuilt(s) { startRound(s, label, resume) }; return }
        stopRound()
        winPending = false
        screenNo++
        gameLayer?.let { root.removeView(it) }
        shell.visibility = View.GONE
        if (resume == null && !tutorial) prefs.savedRun = null // a new level replaces any saved one
        diff = mode
        roundFull = if (tutorial) false else resume?.optBoolean("full") ?: challenge?.full ?: roundFull.takeIf { endless > 0 } ?: prefs.fullClear
        spec = s; baseLabel = label; roundLabel = if (roundFull) "$label · full clear" else label
        // Twist turns arrowheads, so it plays on its own copy and never on the cube the cache shares.
        val puzzle = PuzzleCache.get(s).let { if (mode == Difficulty.TWIST) it.forPlay() else it }
        val layer = FrameLayout(this)
        gameLayer = layer
        val gv = GameView(this).apply { applyStyle(this); listener = this@MainActivity; load(puzzle); pinkLast = roundFull; markTarget = prefs.markTarget; chromeY = dp(144).toFloat() }
        game = gv
        layer.addView(gv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val ui = column()
        // Top: departure-board strip. The flaps keep their normal physical size at large font scales,
        // so the level, clock and buttons still fit together; the labels above them scale normally.
        val strip = row().apply { setBackgroundColor(th.panel); setPadding(dp(10), dp(10), dp(10), dp(10)) }
        strip.add(iconButton(Glyph.CLOSE, "Leave level") { askLeave() }, 0, dp(48), dp(48))
        val compactHud = resources.configuration.screenWidthDp < 350 && resources.configuration.fontScale > 1.5f
        val sized = freeRoam || dailyDay != null || weekNo != null // the HUD shows the cube's size, not a campaign level
        val levelFlap = flap(if (sized) 5 else 4, hudFlapSp(24f))
        val lvlBox = column().apply { setPadding(dp(14), 0, 0, 0) }
        lvlBox.add(hudLabel(if (endless >= 0) "Endless" else if (tutorial) "How to play" else if (challenge != null) "Challenge" else if (adventRun != null) "Advent" else if (dailyDay != null) "Daily" else if (weekNo != null) "Weekly" else if (freeRoam) "Free roam" else "Level", compactHud)); lvlBox.add(levelFlap, 4, WRAP_CONTENT)
        strip.add(lvlBox, 0, WRAP_CONTENT)
        strip.space(0, 1f)
        val timerFlap = flap(5, hudFlapSp(24f), right = true).apply { haptics = false; sound = false; maxFlips = 1 }
        val tBox = column().apply { gravity = Gravity.END; setPadding(dp(6), 0, dp(12), 0) }
        tBox.add(hudLabel(if (diff.secPerArrow > 0) "Time left" else "Time", compactHud), 0, WRAP_CONTENT); tBox.add(timerFlap, 4, WRAP_CONTENT)
        strip.add(tBox, 0, WRAP_CONTENT)
        // Hint and powerups live in a tray behind one button, so the cube gets the screen.
        val tray = row().apply { setPadding(dp(16), dp(10), dp(16), 0); visibility = View.GONE }
        val boost = iconButton(Glyph.BOLT, "Hints and powerups") {
            tray.visibility = if (tray.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        (boost.getChildAt(0) as IconView).color = th.accent
        strip.add(boost, 0, dp(48), dp(48))
        ui.add(strip)

        val lampsRow = row().apply { setPadding(dp(16), dp(12), dp(16), 0) }
        val lamps = if (diff.lives > 0) LampsView(this, PINK, th.hairline).apply { total = diff.lives; on = diff.lives; contentDescription = "Lives" } else null
        if (lamps != null) lampsRow.add(lamps, 0, WRAP_CONTENT) else lampsRow.add(label("Zen · no lives"), 0, WRAP_CONTENT)
        ui.add(lampsRow)
        // Powerups get their own row: five plates next to the lamps don't fit a narrow phone.
        if (diff.lives == 0) {
            // Zen and Clean: take back the last arrow (Clean has no buttons, so it's a two-finger tap there).
            val back = iconButton(Glyph.REPLAY, "Take back the last move") { undoTap() }
            (back.getChildAt(0) as IconView).color = th.accent
            tray.add(back, 0, dp(48), dp(48)).let { (it.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8) }
        }
        val hintBtn = row().apply {
            background = rect(th.panel, stroke = th.hairline); gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(12), 0)
            addView(IconView(this@MainActivity, Glyph.HINT, th.accent))
            contentDescription = "Use a hint"
            pressable { useHint(); tray.visibility = View.GONE }
        }
        val hintCount = tv("${prefs.hints}", 20f, Fonts.display).apply { setPadding(dp(6), 0, 0, 0) }
        hintBtn.addView(hintCount)
        if (diff != Difficulty.NIGHTMARE) tray.add(hintBtn, 0, WRAP_CONTENT, dp(48)) // Nightmare: no hints, no powerups
        powerupBtns.clear(); usedPowerups.clear(); shield = false
        Powerup.entries.filter { prefs.powerupOn(it) && it.appliesTo(diff) }.forEach { pu ->
            val b = iconButton(pu.glyph, "Use ${pu.label}: ${pu.blurb}") { usePowerup(pu); tray.visibility = View.GONE }
            (b.getChildAt(0) as IconView).color = th.accent
            tray.add(b, 0, dp(48), dp(48)).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
            powerupBtns[pu] = b
        }
        ui.add(tray)
        if (tray.childCount == 0) boost.visibility = View.GONE

        ui.space(0, 1f)

        val bottom = row().apply { setPadding(dp(16), dp(10), dp(12), dp(16)) }
        val goal = row().apply { setPadding(0, 0, dp(10), 0) }
        goal.add(View(this).apply { background = rect(PINK, 2) }, 0, dp(12), dp(12))
        goal.add(tv(if (roundFull) "Clear all · pink last" else "Free the pink arrow", 17f, Fonts.label, caps = true, track = 0.03f).apply { setPadding(dp(10), 0, 0, 0) }, 0, WRAP_CONTENT)
        bottom.add(goal, 0, 0, WRAP_CONTENT, 1f)
        val clearedFlap = flap(3, hudFlapSp(20f), right = true)
        val cBox = column().apply { gravity = Gravity.END; setPadding(0, 0, dp(12), 0) }
        cBox.add(hudLabel("Left", compactHud), 0, WRAP_CONTENT); cBox.add(clearedFlap, 4, WRAP_CONTENT)
        bottom.add(cBox, 0, WRAP_CONTENT)
        if (diff == Difficulty.TWIST) {
            // Arm a twist: the next tap on the cube twists that face instead of tapping an arrow.
            lateinit var tb: FrameLayout
            tb = iconButton(Glyph.CUBE, "Twist a face: then tap the face to turn its arrowheads") {
                gv.twistArmed = !gv.twistArmed
                tb.background = if (gv.twistArmed) rect(withAlpha(th.accent, 70), stroke = th.accent) else rect(th.panel, stroke = th.hairline)
                if (gv.twistArmed) toast("Tap a face to twist its arrowheads")
            }
            (tb.getChildAt(0) as IconView).color = th.accent
            twistButton = tb
            bottom.add(tb, 0, dp(48), dp(48)).let { (it.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8) }
        } else twistButton = null
        // Few arrows left: the button turns the cube to them instead of just resetting the view.
        bottom.add(iconButton(Glyph.RECENTER, "Reset camera, or find the last arrows") { game?.let { if (it.remaining <= 6 && diff != Difficulty.NIGHTMARE) it.findNext() else it.resetView() } }, 0, dp(48), dp(48))
        ui.add(bottom)
        if (tutorial) {
            val c = tv("", 17f, Fonts.bodyMedium).apply {
                background = rect(th.panel, stroke = th.accent); setPadding(dp(16), dp(12), dp(16), dp(12)); setLineSpacing(0f, 1.25f)
            }
            coach = c
            ui.addView(c, 2, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(16), dp(12), dp(16), 0) })
            coachSay("Arrows slide forward along their path. Tap one whose way to the edge is clear.")
        } else coach = null
        if (prefs.leftHanded) listOf(strip, lampsRow, tray, bottom).forEach { it.layoutDirection = View.LAYOUT_DIRECTION_RTL }
        if (diff == Difficulty.CLEAN) {
            // Clean mode: a see-through cube and a quiet X. The HUD views still exist and track the round off screen.
            ui.removeAllViews()
            gv.glass = true
            systemBars(th.bg, th.bg, th.isLight)
            val bar = row().apply { setPadding(dp(10), dp(10), dp(10), 0) }
            val x = FrameLayout(this).apply {
                addView(IconView(this@MainActivity, Glyph.CLOSE, th.muted), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
                contentDescription = "Leave level"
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
        handler.postDelayed({ levelFlap.text = if (sized) "%02d×%02d".format(s.n, s.n) else "%04d".format(prefs.level % 10000) }, 200)
        clearedFlap.setInstant("   ")
        livesLeft = if (carryLives > 0) carryLives else diff.lives; mistakes = 0; carryLives = -1
        val bonus = carryBonus; carryBonus = 0; maxBlast = 0; maxChain = 0; combo = 0; bestCombo = 0
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // no dimming mid-level
        lamps?.total = maxOf(diff.lives, livesLeft)
        moves.clear(); runId = null
        val serial = ++roundSerial
        val eid = endlessId
        if (prefs.postOnline && !tutorial && resume == null && (endless < 0 || eid != null))
            Net.startRun(prefs, s, if (freeRoam || weekNo != null) null else prefs.level, dailyDay, diff.label, roundFull, weekNo,
                eid?.let { EndlessCube(it, if (diff.lives > 0) livesLeft else 0, bonus) }) { id -> if (serial == roundSerial) { runId = id; if (worthSaving()) saveRun() } }
        timeLimit = diff.timeLimitSec(puzzle.paths.size) + (if (diff.secPerArrow > 0) bonus else 0)
        par = if (roundFull) puzzle.paths.size else mustClear(puzzle) + 1
        parBombs = puzzle.bombs.any { it }
        // Ghost race on the daily and weekly cubes: race the leader's recorded run, by the same game clock.
        ghost = emptyList(); ghostAt = 0; ghostDoneMs = -1; ghostLabel = null
        val ch = challenge
        // Your own best run on this exact cube and goal (kept with local scores), raced when nothing else is.
        val pastDay = archiveDay // a past daily from the archive races that day's leader too
        val mine = if (ch != null || tutorial || dailyDay != null || weekNo != null || pastDay != null || diff == Difficulty.TWIST) null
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
                // Race someone on the same cube: Nightmare runs are on the lap cube, every other mode on the normal one.
                val lead = b?.firstOrNull { it.run.isNotEmpty() && it.name != prefs.name && (it.difficulty == Difficulty.NIGHTMARE.label) == s.lap }
                if (lead != null && serial == roundSerial) Net.replay(lead.run) { r ->
                    if (r == null || serial != roundSerial || r.first != s) return@replay
                    ghost = r.second; ghostName = lead.name; gv.ghostOn = true; g.visibility = View.VISIBLE; updateHud()
                }
            }
            // A shared challenge brings its own ghost; the daily and weekly ones race the board's leader.
            if (ch != null) { ghost = ch.moves; ghostName = ch.name; gv.ghostOn = true; g.visibility = View.VISIBLE }
            else if (mine != null) { ghost = mine.moves; ghostName = "Your best"; gv.ghostOn = true; g.visibility = View.VISIBLE }
            else if (weekNo != null) Net.weekly(weekNo!!, board) else Net.daily(dailyDay ?: pastDay!!, board)
        }
        if (resume != null) {
            // Back where we left off: replay the taps silently and restore the counters.
            val mv = resume.optJSONArray("moves") ?: org.json.JSONArray()
            for (i in 0 until mv.length()) mv.getJSONArray(i).let { moves.add(longArrayOf(it.getLong(0), it.getLong(1))) }
            gv.applyInstant(moves)
            mistakes = resume.optInt("mistakes"); livesLeft = resume.optInt("lives", diff.lives)
            timeLimit = resume.optInt("limit", timeLimit); shield = resume.optBoolean("shield")
            lamps?.let { it.total = maxOf(it.total, livesLeft) } // an endless run can carry more lives than the mode starts with
            runId = resume.optString("run").ifEmpty { null }
            val used = resume.optJSONArray("used") ?: org.json.JSONArray()
            for (i in 0 until used.length()) Powerup.entries.firstOrNull { it.name == used.getString(i) }?.let { pu ->
                usedPowerups.add(pu)
                if (pu == Powerup.LIFE) lamps?.let { it.total = it.total + 1 }
                powerupBtns[pu]?.apply { if (pu == Powerup.SHIELD && shield) background = rect(withAlpha(th.accent, 60), stroke = th.accent) else { alpha = 0.3f; isEnabled = false } }
            }
        }
        elapsedMs = resume?.optLong("elapsed") ?: 0L; resumedAt = SystemClock.uptimeMillis(); running = true; lastCountdown = 0
        savedMoves = -1; if (worthSaving()) saveRun() // a picked-up level stays saved, and an endless run is kept from its next cube's first second
        updateHud()
        Sfx.start(); Music.game()
        handler.post(tick)
        if (demoOn) handler.postDelayed(demoStep, 1600) // the demo starts tapping once the cube has spun in
        if (!demoOn && !prefs.bombSeen && (puzzle.bombs.any { it } || puzzle.twoWay.any { it } || puzzle.warp.any { it >= 0 })) {
            prefs.bombSeen = true
            newArrowsSheet()
        }
    }

    /** Teaches the special arrows in a sheet (a toast is cut to two lines and gone in seconds); the clock waits until it closes. */
    private fun newArrowsSheet() {
        pauseClock(); handler.removeCallbacks(tick); tipOpen = true
        val c = openSheet()
        c.add(display("New arrows", 30f))
        c.add(body("An orange core is a bomb: it takes the arrows touching it along.\n\nTwo heads means it can leave either way.\n\nA coloured ring is a wormhole: an arrow that reaches it dives straight through the cube and comes out of the same-coloured ring on the opposite side, still heading the way it was going.\n\nHold an arrow to see its whole way out, through the cube too. Hold a ring to see where it leads.", th.muted), 8)
        c.add(primary("Got it") { closeSheet() }, 20)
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
            if (timeLimit > 0 && elapsedSec() >= timeLimit) lose("Time's up") else handler.postDelayed(this, 250)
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
            ghostDoneMs >= 0 -> "$ghostName freed it at %d:%02d".format(ghostDoneMs / 60000, ghostDoneMs / 1000 % 60)
            else -> if (ownGhost) "Ghost: your best" else "Ghost: $ghostName"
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
    }

    private fun useHint() {
        val g = game ?: return
        if (!running || diff == Difficulty.NIGHTMARE) return
        // The last hint is still lit and still good: point at it again rather than charge for the same arrow.
        if (g.hintShowing) { g.showHintAgain(); Sfx.hint(); return }
        if (prefs.hints <= 0) { toast("No hints left. You earn them by levelling up, with perfect runs and on daily cubes."); return }
        if (g.showHint()) { prefs.hints = prefs.hints - 1; Sfx.hint() }
        updateHud()
    }

    private fun usePowerup(pu: Powerup) {
        if (!running || pu in usedPowerups) return
        if (pu == Powerup.UNDO && mistakes == 0) { toast("Nothing to undo yet. Save it for after a bump."); return }
        usedPowerups.add(pu)
        when (pu) {
            Powerup.SCAN -> game?.scan()
            Powerup.SHIELD -> shield = true
            Powerup.FREEZE -> timeLimit += 15
            Powerup.LIFE -> { livesLeft++; hud?.lamps?.let { it.total = it.total + 1 } }
            Powerup.UNDO -> { mistakes--; if (diff.lives > 0) livesLeft++ }
        }
        if (pu.code < 0) moves.add(longArrayOf(pu.code.toLong(), elapsedMillis())) // the server replays these too
        powerupBtns[pu]?.apply {
            if (pu == Powerup.SHIELD) background = rect(withAlpha(th.accent, 60), stroke = th.accent) // armed until it absorbs a bump
            else { alpha = 0.3f; isEnabled = false }
        }
        Haptics.double(); Sfx.hint()
        updateHud()
    }

    override fun onArrowRemoved(left: Int, total: Int) {
        Sfx.slide(); Haptics.click(); updateHud()
        val now = SystemClock.uptimeMillis()
        combo = if (now - lastClearAt < 2500) combo + 1 else 1
        Sfx.combo(combo)
        lastClearAt = now; bestCombo = maxOf(bestCombo, combo)
        if (combo >= 3 && diff != Difficulty.CLEAN && !tutorial && running) showCombo(combo)
        if (tutorial) coachSay(if (total - left >= 3) "Now find the pink arrow. Clear its way out and tap it to win." else "That's it. Keep clearing. Drag to turn the cube, pinch to zoom.")
    }

    /** "×5" floating up over the cube; every fifth one is bigger and gets a tick you can feel. */
    private fun showCombo(n: Int) {
        val layer = gameLayer ?: return
        val big = n % 5 == 0
        val t = display("×$n", if (big) 64f else 44f, if (big) PINK else th.accent).apply {
            gravity = Gravity.CENTER; contentDescription = "Combo $n"; setShadowLayer(dp(6).toFloat(), 0f, dp(2).toFloat(), withAlpha(Color.BLACK, 140))
        }
        layer.addView(t, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = (layer.height * 0.22f).toInt() })
        if (big) Haptics.double()
        if (!motionEnabled()) { handler.postDelayed({ layer.removeView(t) }, 700); return }
        t.scaleX = 0.6f; t.scaleY = 0.6f
        t.animate().scaleX(1f).scaleY(1f).translationY(-dp(40).toFloat()).setDuration(260).setInterpolator(DecelerateInterpolator(2f)).withEndAction {
            t.animate().alpha(0f).translationY(-dp(70).toFloat()).setDuration(420).withEndAction { layer.removeView(t) }.start()
        }.start()
    }

    override fun onTap(arrow: Int) { if (running) moves.add(longArrayOf(arrow.toLong(), elapsedMillis())) }

    override fun onTwoFingerTap() { if (diff.lives == 0) undoTap() }

    /** Twist mode: recorded like a tap (the server replays it), then the face turns. */
    override fun onTwist(f: Int) {
        if (!running) return
        moves.add(longArrayOf((TWIST_TAP - f).toLong(), elapsedMillis()))
        game?.twist(f)
        twistButton?.background = rect(th.panel, stroke = th.hairline)
        Sfx.toggle(); Haptics.double()
    }

    // A heavy thud you can feel and hear, with the chime on top rather than the bump sound: a blast is good news.
    override fun onBomb(count: Int, bombs: Int) {
        Sfx.boom(); Sfx.hint(); Haptics.bump()
        maxBlast = maxOf(maxBlast, count); maxChain = maxOf(maxChain, bombs)
        if (bombs > 1) toast("Chain reaction · $bombs bombs, $count arrows")
    }

    /** The pink arrow's way just came clear: a rising "now!" and a double tick, on top of its faster glow. */
    override fun onTargetReady() { Sfx.ready(); Haptics.double() }

    /** Zen and Clean: put the last removed arrow back. Recorded so ranked replays match. */
    private fun undoTap() {
        val g = game ?: return
        if (!running || diff.lives > 0) return
        if (g.undoLast() < 0) { toast("Nothing to take back"); return }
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
        val serial = roundSerial
        winPending = true
        handler.postDelayed({ if (serial == roundSerial && winPending) { winPending = false; win() } }, 1700) // let the pink arrow fly and the cube turn before the sheet
    }

    override fun onMistake() {
        if (!running) return
        Sfx.bump(); Haptics.bump()
        if (tutorial) coachSay("That one's blocked: something sits in its path, so it bounces back. Hold an arrow to see its way out before you tap: green is clear, red is blocked.")
        if (shield) {
            shield = false
            powerupBtns[Powerup.SHIELD]?.apply { background = rect(th.panel, stroke = th.hairline); alpha = 0.3f; isEnabled = false }
            return
        }
        mistakes++
        combo = 0
        if (diff.lives > 0) {
            livesLeft--
            updateHud()
            hud?.lamps?.apply { scaleX = 1.4f; scaleY = 1.4f; animate().scaleX(1f).scaleY(1f).setDuration(260).start() }
            if (livesLeft <= 0) lose("Out of lives")
        }
    }

    private fun win() {
        val g = game ?: return
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // the result sheet may sit there a while
        if (tutorial) {
            prefs.tutorialDone = true
            showSheet("You've got it", emptyList(), listOf(
                "Free the pink arrow to win. Bumps cost lives, and the timer depends on the mode.",
                "The ⚡ button has hints and powerups. When only a few arrows are left, the target button turns the cube to them.",
                "Not sure an arrow can leave? Hold it to see its way out. Modes → Controls lists every gesture.",
            ), "Play level ${prefs.level}") { startCampaign() }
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

        val before = playerLevel(prefs.xp).first
        prefs.xp = prefs.xp + xpGain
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
        if (dailyDay == null && weekNo == null && !freeRoam) prefs.level = prefs.level + 1
        // The first finish of each week's challenge earns a streak freeze.
        val freezeEarned = weekNo != null && prefs.weeklyDone != weekNo && prefs.streakFreezes < MAX_FREEZES
        if (freezeEarned) prefs.addFreezes(1, utcDay())
        weekNo?.let { prefs.weeklyDone = it }
        prefs.recordRun(diff, true, mistakes, elapsedSec().toInt())
        packRun?.let { (pk, i) -> if (prefs.packSolved(pk) <= i) prefs.setPackSolved(pk, i + 1) }
        val adventNew = adventRun?.let { (y, d) -> (d !in prefs.adventDoors(y)).also { prefs.addAdventDoor(y, d) } } ?: false
        val taps = moves.count { it[0] >= 0 || it[0] <= TWIST_TAP } // twists count against par too
        val atPar = taps <= par
        if (atPar) prefs.parWins = prefs.parWins + 1
        prefs.totalArrows = prefs.totalArrows + cleared
        prefs.noPowerupStreak = if (usedPowerups.isEmpty()) prefs.noPowerupStreak + 1 else 0
        if (diff == Difficulty.CLEAN) prefs.cleanSolved = prefs.cleanSolved + 1
        val ms = elapsedMillis()
        val facts = RunFacts(diff, perfect, cleared, ms, spec.n, dailyDay != null, usedPowerups.isNotEmpty(), atPar, weekNo != null, maxBlast, maxChain, maxOf(endless, 0))
        val got = prefs.achievements
        val unlocked = Achievement.entries.filter { it.name !in got && it.check(prefs, facts) }
        prefs.achievements = got + unlocked.map { it.name }
        prefs.addScore(ScoreEntry(prefs.name, score, roundLabel, diff.label, System.currentTimeMillis(),
            cleared, ms, mistakes, spec.n, Powerup.entries.filter { it in usedPowerups }.map { it.label }, after,
            spec = spec, moves = ArrayList(moves)))

        val t = elapsedSec().toInt()
        val rankFlap = flap(4, 26f, right = true)
        val rows = listOf(
            "Score" to (flap(6, 26f, right = true) to "%d".format(score.coerceAtMost(999999))),
            "XP" to (flap(4, 26f, right = true) to "+%d".format(xpGain.coerceAtMost(999))),
            "Time" to (flap(5, 26f, right = true) to "%02d:%02d".format(t / 60 % 100, t % 60)),
            "Taps / par" to (flap(7, 26f, right = true) to "%d/%d".format(taps.coerceAtMost(999), par.coerceAtMost(999))),
            "Global rank" to (rankFlap to if (prefs.postOnline) "----" else "OFF"),
        )
        val extra = buildList {
            add(if (perfect) "Perfect run · +25% XP" else "$mistakes mistake${if (mistakes == 1) "" else "s"}")
            if (after > before) add("Level up · you're now LV $after · +${after - before} hint")
            if (bonusHints > 0) add("+$bonusHints hint for ${if (firstDaily && perfect && diff.lives > 0) "a perfect daily" else if (firstDaily) "the daily cube" else "a perfect run"}")
            if (endless > 0) add((if (endlessDay != null) "Daily endless" else "Endless") + " · $endless cube${if (endless == 1) "" else "s"} cleared · your best is ${if (endlessDay != null) prefs.dailyEndlessBest else prefs.endlessBest}" +
                if (diff.lives > 0) " · $livesLeft ${if (livesLeft == 1) "life" else "lives"} carry over" else "")
            if (archiveDay != null) add("Marked solved in the daily archive")
            communityRun?.let { (title, test) ->
                add(when {
                    !prefs.postOnline -> "Community cubes count with global rankings on"
                    test -> "Playtest done · $title goes live once the board checks your run" + if (diff == Difficulty.NIGHTMARE) " (not on Nightmare: play it on another mode)" else ""
                    else -> "Say how hard $title was in Community cubes"
                })
            }
            adventRun?.let { (y, _) -> if (adventNew) add("Advent · ${prefs.adventDoors(y).size} of ${Advent.DOORS} doors done") }
            // Par counts the arrows in the pink one's way, so a bomb that takes one of them along can beat it.
            if (taps < par) add("Under par by ${par - taps} · a bomb cleared the way")
            else if (atPar) add(if (parBombs) "On par · a well-placed bomb can beat it" else "On par · nobody can do it in fewer taps")
            if (bestCombo >= 5) add("Best combo ×$bestCombo")
            if (dailyBest) add("Your best daily score yet")
            if (freezesUsed > 0) add("A streak freeze covered $freezesUsed missed day${if (freezesUsed == 1) "" else "s"} · ${prefs.dailyStreak}-day streak")
            if (freezeEarned) add("Streak freeze earned · it covers one missed daily cube (you hold ${prefs.streakFreezes})")
            unlocked.forEach { a ->
                add("Badge earned · ${a.title}: ${a.blurb}")
                THEME_UNLOCKS.entries.firstOrNull { it.value == a }?.let { add("Unlocked the ${THEMES[it.key].name} colourway in Settings") }
            }
            if (ghost.isNotEmpty()) add(when {
                ownGhost -> if (ghostDoneMs in 1 until ms) "Your best run was faster" else "Faster than your best run"
                ghostDoneMs in 1 until ms -> "$ghostName was faster this time"
                else -> "You beat $ghostName's run"
            })
        }
        if (unlocked.isNotEmpty()) handler.postDelayed({ Sfx.hint(); Haptics.double() }, 1400)
        val shareLine = "${roundLabel} · ${modeName(diff.label)}"
        val pk = packRun
        val nextText = when {
            endless > 0 -> "Next cube"
            adventRun != null -> "Advent calendar"
            communityRun != null -> if (communityRun!!.second) "Your cubes" else "Community cubes"
            pk != null -> if (pk.second + 1 < pk.first.levels.size) "Next in ${pk.first.name}" else "Play level ${prefs.level}"
            freeRoam -> "Another cube"
            dailyDay != null || weekNo != null -> "Play level ${prefs.level}"
            else -> "Next level"
        }
        showSheet(if (endless > 0) "Cube $endless cleared" else if (roundFull) "Cube cleared" else "Pink arrow freed", rows, extra, nextText,
            onShare = { shareCard(shareLine, score, t, cleared, perfect, taps, mistakes) },
            // Once, on the 20th win: a single line about Ko-fi. Never again after that.
            nudge = if (BuildConfig.DONATE && prefs.solved >= 20 && !prefs.koFiNudged && !tutorial) {
                prefs.koFiNudged = true
                "20 levels won! Cubit is free and ad-free; if you're enjoying it, a coffee on Ko-fi helps →" to { runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://ko-fi.com/taygotkofi"))) }; Unit }
            } else null,
            extra = ("Save cube to $MY_PACK" to { prefs.myPack = prefs.myPack.filter { it != spec.copy(lap = false) } + spec.copy(lap = false); toast("Saved to $MY_PACK in Modes → Puzzle packs") })
                .takeIf { dailyDay == null && weekNo == null && packRun?.first?.name != MY_PACK }) {
            when {
                endless > 0 -> endlessShop()
                adventRun != null -> { leaveGame(); adventSheet() }
                communityRun != null -> { val test = communityRun!!.second; leaveGame(); communitySheet(if (test) 2 else 0) }
                pk != null && pk.second + 1 < pk.first.levels.size -> startPack(pk.first, pk.second + 1)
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
                    res.status == "review" -> "HELD" // looked automated; an admin has to approve it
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
        val rows = listOf("Cleared" to (flap(3, 26f, right = true) to "%d".format(g?.let { it.total - it.remaining } ?: 0)))
        prefs.savedRun = null
        if (!tutorial) prefs.recordRun(diff, false, mistakes, elapsedSec().toInt())
        if (endless >= 0) {
            val n = endless
            val top = if (endlessDay != null) prefs.dailyEndlessBest else prefs.endlessBest
            val best = n > 0 && n >= top
            showSheet("Endless over", listOf("Cubes" to (flap(3, 26f, right = true) to "%d".format(n.coerceAtMost(999)))),
                listOf("$reason on cube ${n + 1}.", if (best) "Your best endless run yet" else "Your best: $top cube${if (top == 1) "" else "s"}"),
                if (endlessDay != null) "Try today's again" else "New endless run") { startEndless(daily = endlessDay != null) }
            return
        }
        showSheet(reason, rows, listOf((if (roundFull) "The cube isn't clear yet." else "The pink arrow is still stuck.") + " Easier modes give more lives and time."), "Try again") { startRound(spec, baseLabel) }
    }

    private fun showSheet(title: String, rows: List<Pair<String, Pair<FlapView, String>>>, notes: List<String>, primaryText: String, onShare: (() -> Unit)? = null,
                          extra: Pair<String, () -> Unit>? = null, nudge: Pair<String, () -> Unit>? = null, onPrimary: () -> Unit) {
        val o = hud?.sheet ?: return
        o.removeAllViews()
        val c = column().apply { background = rect(th.panel, 10); setPadding(dp(22), dp(24), dp(22), dp(22)) }
        c.add(display(title, 34f))
        rows.forEach { (name, fv) ->
            val r = row().apply { minimumHeight = dp(52) }
            r.add(title(name).apply { setTextColor(th.muted) }, 0, 0, WRAP_CONTENT, 1f)
            r.add(fv.first, 0, WRAP_CONTENT)
            c.add(r, 10)
        }
        notes.forEach { c.add(body(it, th.muted), 10) }
        nudge?.let { (text, act) -> c.add(tv(text, 15f, Fonts.bodyMedium, th.accent).apply { setLineSpacing(0f, 1.25f); contentDescription = text; pressable(act) }, 12) }
        c.add(primary(primaryText) { onPrimary() }, 20)
        val btns = row()
        btns.add(secondary("Back to menu") { leaveGame() }, 0, 0, WRAP_CONTENT, 1f)
        if (onShare != null) btns.add(secondary("Share", glyph = Glyph.SHARE) { onShare() }, 0, WRAP_CONTENT).let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = dp(10) }
        c.add(btns, 10)
        extra?.let { (text, act) -> lateinit var b: View; b = secondary(text, glyph = Glyph.BADGE) { act(); b.alpha = 0.4f; b.isEnabled = false }; c.add(b, 10) }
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
/** startActivityForResult codes for the backup file pickers. */
private const val REQ_SAVE_BACKUP = 41
private const val REQ_OPEN_BACKUP = 42
/** A backup is a few hundred kilobytes at most; a file far bigger than this isn't one. */
private const val MAX_BACKUP_BYTES = 16 * 1024 * 1024
