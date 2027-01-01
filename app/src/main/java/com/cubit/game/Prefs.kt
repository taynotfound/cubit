package com.cubit.game

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

/** lives = 0 means unlimited; secPerArrow = 0 means no timer. */
enum class Difficulty(val label: String, val lives: Int, val secPerArrow: Float, val xpMult: Float, private val blurbEn: String) {
    ZEN("Zen", 0, 0f, 0.5f, "No lives · no timer"),
    EASY("Easy", 5, 0f, 1f, "5 lives · no timer"),
    NORMAL("Normal", 3, 4f, 1.3f, "3 lives · relaxed timer"),
    HARD("Hard", 3, 2f, 1.7f, "3 lives · tight timer"),
    EXPERT("Expert", 1, 1.2f, 2.4f, "1 life · brutal timer"),
    /** Only the cube and a close button on screen. Ranked runs are tagged Clean on the board. */
    CLEAN("Clean", 0, 0f, 0.5f, "Just the cube · no lives · no timer"),
    /** The hardest mode: arrows lap the whole cube before leaving (a lap cube), one life, no hints or powerups.
     *  Last in the list so saved difficulty ordinals stay put. Mirrors "Nightmare" in server/verify.go. */
    NIGHTMARE("Nightmare", 1, 2.5f, 3.5f, "Arrows lap the whole cube before leaving · 1 life · no help"),
    /** Twist a face to turn every arrowhead on it a quarter turn. Twists are free but count against par. Mirrors
     *  "Twist" in server/verify.go; after Nightmare so saved ordinals stay put. */
    TWIST("Twist", 3, 4f, 1.5f, "Twist a face to turn its arrowheads · 3 lives · relaxed timer"),
    /** Some arrows have two heads and only leave when both ways out are clear ([hydrasFor]). Mirrors "Hydra" in
     *  server/verify.go. */
    HYDRA("Hydra", 3, 4f, 1.5f, "Striped arrows have two heads and need both ways out clear · 3 lives · relaxed timer");

    /** [label] is the mode's name as data: the boards and saved runs know it by that. [title] is what a screen shows. */
    val title get() = tr(label)
    val blurb get() = tr(blurbEn)
    fun timeLimitSec(arrows: Int) = if (secPerArrow == 0f) 0 else (10 + arrows * secPerArrow).toInt()
}

/** Powerups were removed in 1.12 (15 of 632 recent players had ever used one). The enum stays because [code] is what
 *  older ranked runs and saved levels recorded, and replays and old score entries still name them. */
enum class Powerup(val label: String, val glyph: Glyph, val code: Int, val blurb: String) {
    SCAN("Scan", Glyph.SCAN, -4, "Lights up every arrow that can leave right now, for three seconds."),
    SHIELD("Shield", Glyph.SHIELD, -1, "Your next bump doesn't cost a life."),
    FREEZE("Freeze", Glyph.FREEZE, -2, "Adds 15 seconds to the clock."),
    LIFE("Spare life", Glyph.LIFE, -3, "One extra life for this level."),
    UNDO("Undo", Glyph.UNDO, -5, "Takes back your last bump: the mistake comes off your record and its life comes back.");
}

/** What a finished, won run looked like, for achievement checks. */
class RunFacts(val diff: Difficulty, val perfect: Boolean, val cleared: Int, val ms: Long, val n: Int, val daily: Boolean, val usedPowerups: Boolean,
               val atPar: Boolean = false, val weekly: Boolean = false,
               /** Most arrows one tap cleared through bombs, and most bombs in one chain. [endless]: cubes so far this endless run. */
               val maxBlast: Int = 0, val maxChain: Int = 0, val endless: Int = 0,
               /** Most bumps of one and the same arrow, taps and par, seconds left on the clock (-1: no clock), and a boss cube. */
               val sameBumps: Int = 0, val taps: Int = 0, val par: Int = 0, val secsLeft: Int = -1, val boss: Boolean = false)

/** Colourways past the first six are earned: each one opens with a badge. */
val THEME_UNLOCKS = mapOf(6 to Achievement.TEN, 7 to Achievement.PERFECT, 8 to Achievement.ARROWS_100, 9 to Achievement.DAILY, 10 to Achievement.PURIST, 11 to Achievement.PERFECT_EXPERT,
    14 to Achievement.ADVENT, 15 to Achievement.GOLDS, 16 to Achievement.SERIES)

/** A named set of hand-picked cubes (seeds chosen offline for how deep the pink arrow sits). */
class Pack(val name: String, private val blurbEn: String, val levels: List<LevelSpec>) {
    /** [name] is the pack as data (progress is kept under it, links carry it); [title] is what a screen shows. A
     *  player's own pack name isn't in any table and stays as typed. */
    val title get() = tr(name)
    val blurb get() = tr(blurbEn)
}

private fun pack(name: String, blurb: String, n: Int, maxLen: Int, vararg seeds: Long) = Pack(name, blurb, seeds.map { LevelSpec(n, maxLen, it) })

/** Seeds from a search over a few hundred cubes each, keeping the ten deepest, easiest first. */
val PACKS = listOf(
    pack("Pocket", "Tiny 5×5 cubes with the pink arrow at the very bottom.", 5, 4,
        1000292, 1000527, 1000210, 1000538, 1000509, 1000086, 1000554, 1000349, 1000172, 1000245),
    pack("Needlework", "Short, stubby arrows packed tight on 9×9 faces.", 9, 3,
        2000115, 2000171, 2000300, 2000128, 2000118, 2000154, 2000157, 2000095, 2000027, 2000302),
    pack("Long lines", "Few arrows, all of them long and winding round the cube.", 9, 20,
        3000299, 3000399, 3000103, 3000302, 3000196, 3000377, 3000189, 3000387, 3000289, 3000025),
    pack("Monster", "18×18 faces. The last one has 63 arrows in the pink one's way.", 18, 10,
        4000021, 4000107, 4000058, 4000070, 4000085, 4000049, 4000048, 4000002, 4000077, 4000008),
)

/** Badges, checked after every win. [check] sees the prefs after this run's stats were added. */
enum class Achievement(private val titleEn: String, private val blurbEn: String, val check: (Prefs, RunFacts) -> Boolean) {
    FIRST("First train out", "Win your first level.", { p, _ -> p.solved >= 1 }),
    TEN("Regular", "Win 10 levels.", { p, _ -> p.solved >= 10 }),
    HUNDRED("Season ticket", "Win 100 levels.", { p, _ -> p.solved >= 100 }),
    PERFECT("Spotless", "Win without a single bump.", { _, r -> r.perfect }),
    PERFECT_EXPERT("Signal master", "A perfect run on Expert.", { _, r -> r.perfect && r.diff == Difficulty.EXPERT }),
    NIGHTMARE("Night shift", "Win a level on Nightmare.", { _, r -> r.diff == Difficulty.NIGHTMARE }),
    ARROWS_100("Rush hour", "Clear 100 arrows in total.", { p, _ -> p.totalArrows >= 100 }),
    ARROWS_1000("Terminus", "Clear 1,000 arrows in total.", { p, _ -> p.totalArrows >= 1000 }),
    SPEED("Express", "Win with 20 or more arrows cleared in under 30 seconds.", { _, r -> r.cleared >= 20 && r.ms < 30_000 }),
    PURIST("Purist", "Win 10 levels in a row without a hint.", { p, _ -> p.noPowerupStreak >= 10 }),
    CLEAN_10("Quiet carriage", "Win 10 runs in Clean mode.", { p, _ -> p.cleanSolved >= 10 }),
    DAILY("Commuter", "Solve a daily cube.", { _, r -> r.daily }),
    STREAK_7("On fire", "Solve the daily cube 7 days in a row.", { p, _ -> p.dailyStreak >= 7 }),
    BIG("Grand central", "Win on a 14×14 cube or bigger.", { _, r -> r.n >= 14 }),
    LEVEL_25("Long haul", "Reach player level 25.", { p, _ -> playerLevel(p.xp).first >= 25 }),
    PAR("On par", "Win in par or fewer taps.", { _, r -> r.atPar }),
    WEEKLY("Weekender", "Finish a weekly challenge.", { _, r -> r.weekly }),
    PACK("Collector", "Finish every level in a puzzle pack.", { p, _ -> PACKS.any { p.packSolved(it) >= it.levels.size } }),
    // Badges are stored by name, so new ones go at the end and old names never change.
    DEMOLITION("Demolition", "Clear 10 arrows with one bomb.", { _, r -> r.maxBlast >= 10 }),
    CHAIN("Chain reaction", "Set off 3 bombs in one chain.", { _, r -> r.maxChain >= 3 }),
    ENDLESS_10("End of the line", "Clear 10 cubes in one endless run.", { _, r -> r.endless >= 10 }),
    FULL_MONTH("Every day this month", "Solve every daily cube of a month, on the day or from the archive.", { p, _ -> p.fullMonth() }),
    ADVENT("Advent calendar", "Open all 24 doors of an advent calendar.", { p, _ -> p.adventDone }),
    SERIES("Full set", "Finish all ten cubes of a monthly series.", { p, _ -> p.seriesStamps.isNotEmpty() }),
    GOLDS("First class", "Hold 10 gold medals on campaign levels.", { p, _ -> p.medals.count { it == '0' + Medals.GOLD } >= 10 }),
    // The silly ones ([silly]): You → Fun hides them.
    MIND_THE_GAP("Mind the gap", "Bump the same arrow three times. Win anyway.", { _, r -> r.sameBumps >= 3 }),
    SCENIC("Scenic route", "Win with at least twice the taps it takes.", { _, r -> r.par >= 5 && r.taps >= 2 * r.par }),
    LAST_CALL("Mind the closing doors", "Win with three seconds or less on the clock.", { _, r -> r.secsLeft in 0..3 }),
    BOSS("Taking it up with management", "Win a boss cube.", { _, r -> r.boss }),
    HYDRA("Two heads, one plan", "Win a level on Hydra.", { _, r -> r.diff == Difficulty.HYDRA }),
    HERCULES("Hercules", "A perfect run on Hydra.", { _, r -> r.perfect && r.diff == Difficulty.HYDRA }),
    SPEEDRUN("Non-stop service", "Finish a speedrun.", { p, _ -> p.speedrunDone });

    val silly get() = this in MIND_THE_GAP..BOSS

    val title get() = tr(titleEn)
    val blurb get() = tr(blurbEn)
}

class Theme(
    val name: String, val bg: Int, val face: Int, val ink: Int, val accent: Int, val text: Int, val panel: Int,
    /** Per-face transit-line colours used when "lines per side" is on, indexed by face (+x,-x,+y,-y,+z,-z). */
    val tints: IntArray = LINE_COLORS,
) {
    /** [name] is the colourway as data (badges and settings know it by that); [title] is what a screen shows. */
    val title get() = tr(name)
    val onAccent get() = if (Color.luminance(accent) > 0.45f) Color.rgb(14, 27, 61) else Color.WHITE
    val muted get() = mix(text, bg, 0.38f)
    val hairline get() = mix(text, bg, 0.82f)
    val tile get() = mix(bg, Color.BLACK, 0.35f)
    val isLight get() = Color.luminance(bg) > 0.5f
}

/** Transit-line colours: blue, green, red, yellow, violet, orange. */
val LINE_COLORS = intArrayOf(
    Color.rgb(31, 79, 191), Color.rgb(11, 122, 87), Color.rgb(200, 49, 43),
    Color.rgb(214, 160, 0), Color.rgb(107, 63, 160), Color.rgb(226, 98, 27),
)

/** Colourways of the signage system; the first is the house look. */
val THEMES = listOf(
    Theme("Signal", Color.rgb(14, 27, 61), Color.rgb(31, 79, 191), Color.rgb(244, 246, 251), Color.rgb(255, 199, 44), Color.rgb(244, 246, 251), Color.rgb(23, 42, 87)),
    Theme("Platform", Color.rgb(9, 37, 30), Color.rgb(11, 122, 87), Color.rgb(244, 246, 251), Color.rgb(255, 199, 44), Color.rgb(240, 247, 243), Color.rgb(15, 54, 44)),
    Theme("Metro", Color.rgb(38, 13, 15), Color.rgb(200, 49, 43), Color.rgb(250, 244, 240), Color.rgb(255, 199, 44), Color.rgb(250, 240, 236), Color.rgb(58, 22, 25)),
    Theme("Night line", Color.rgb(11, 11, 13), Color.rgb(31, 32, 38), Color.rgb(255, 176, 32), Color.rgb(255, 176, 32), Color.rgb(236, 236, 240), Color.rgb(24, 24, 28)),
    Theme("Daylight", Color.rgb(233, 237, 245), Color.WHITE, Color.rgb(14, 27, 61), Color.rgb(31, 79, 191), Color.rgb(14, 27, 61), Color.WHITE),
    // Bright and clean: white cube, ink-black arrows on a pale sky ground.
    Theme("Arcade", Color.rgb(220, 232, 246), Color.WHITE, Color.rgb(21, 23, 28), Color.rgb(47, 140, 255), Color.rgb(28, 36, 64), Color.WHITE),
    Theme("Candy", Color.rgb(255, 228, 240), Color.WHITE, Color.rgb(58, 29, 92), Color.rgb(122, 60, 255), Color.rgb(58, 29, 92), Color.WHITE),
    Theme("Lavender", Color.rgb(234, 230, 251), Color.rgb(250, 249, 255), Color.rgb(43, 35, 80), Color.rgb(108, 76, 245), Color.rgb(43, 35, 80), Color.WHITE),
    Theme("Ocean", Color.rgb(6, 42, 58), Color.rgb(14, 90, 115), Color.rgb(232, 251, 255), Color.rgb(62, 230, 193), Color.rgb(226, 246, 250), Color.rgb(10, 56, 74)),
    Theme("Sunset", Color.rgb(43, 16, 53), Color.rgb(242, 120, 75), Color.rgb(255, 247, 240), Color.rgb(255, 209, 102), Color.rgb(255, 238, 230), Color.rgb(62, 26, 72)),
    Theme("Forest", Color.rgb(19, 38, 27), Color.rgb(233, 226, 207), Color.rgb(30, 58, 42), Color.rgb(242, 165, 65), Color.rgb(236, 232, 218), Color.rgb(27, 52, 38)),
    Theme("Mono", Color.rgb(17, 17, 17), Color.rgb(237, 237, 237), Color.rgb(17, 17, 17), Color.WHITE, Color.rgb(240, 240, 240), Color.rgb(32, 32, 32)),
    // Accessibility, free for everyone: black and white at full contrast, and Okabe–Ito line colours that stay
    // distinct with every common colour-vision deficiency.
    Theme("Contrast", Color.BLACK, Color.WHITE, Color.BLACK, Color.rgb(255, 212, 0), Color.WHITE, Color.rgb(28, 28, 28), intArrayOf(
        Color.rgb(0, 114, 178), Color.rgb(0, 158, 115), Color.rgb(213, 94, 0), Color.rgb(240, 228, 66), Color.rgb(86, 180, 233), Color.rgb(230, 159, 0))),
    // Road to 1,000: opens for everyone once Cubit has 1,000 ranked players (Prefs.goalReached).
    Theme("Gold", Color.rgb(26, 20, 8), Color.rgb(201, 154, 38), Color.rgb(255, 248, 225), Color.rgb(255, 214, 102), Color.rgb(250, 240, 210), Color.rgb(42, 33, 14)),
    // The advent calendar's: holly green, a white cube and berry-red highlights. Earned with the ADVENT badge.
    Theme("Holly", Color.rgb(12, 40, 28), Color.rgb(246, 244, 238), Color.rgb(18, 52, 36), Color.rgb(226, 58, 62), Color.rgb(240, 246, 240), Color.rgb(20, 56, 40)),
    // First class, for ten gold medals: a wine-red carriage, cream upholstery and brass fittings.
    Theme("Velvet", Color.rgb(38, 10, 22), Color.rgb(244, 234, 216), Color.rgb(74, 18, 40), Color.rgb(226, 180, 86), Color.rgb(248, 238, 226), Color.rgb(58, 18, 34)),
    // A finished monthly series: an old card ticket, cream on petrol blue with an orange punch mark.
    Theme("Ticket", Color.rgb(14, 42, 50), Color.rgb(250, 240, 214), Color.rgb(16, 46, 56), Color.rgb(255, 128, 66), Color.rgb(244, 240, 226), Color.rgb(22, 58, 68)),
)

/** The colourway Road to 1,000 opens. */
const val GOLD_THEME = "Gold"

/** Arrow colour override; 0 means "use the colourway's arrows". */
val ARROW_COLORS = intArrayOf(0, Color.WHITE, Color.rgb(255, 199, 44), Color.rgb(92, 214, 255), Color.rgb(14, 27, 61), Color.rgb(140, 240, 160))

/** One finished run. The detail fields are 0/empty for runs saved before they existed. */
data class ScoreEntry(
    val name: String, val score: Int, val label: String, val difficulty: String, val time: Long,
    val arrows: Int = 0, val ms: Long = 0, val mistakes: Int = 0, val size: Int = 0, val powerups: List<String> = emptyList(), val playerLevel: Int = 0,
    /** Server run id (global board) for fetching its replay. */
    val run: String = "",
    /** Local runs keep their cube and taps so they can be watched back. */
    val spec: LevelSpec? = null, val moves: List<LongArray> = emptyList(),
    /** The player's friend code, sent only when they have a public profile to open. */
    val code: String = "",
    /** Run by Cubit's developer (board rows only). */
    val dev: Boolean = false,
)

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("cubit", Context.MODE_PRIVATE)
    /** The level in progress, in a small file of its own: it's rewritten after every move, and the main file carries every saved score. */
    private val live = ctx.getSharedPreferences("cubit_run", Context.MODE_PRIVATE)
    private val app = ctx.applicationContext
    /** Lighter effects: no arrow shadows, no idle pulsing, fewer particles. On by default for older, weaker phones. */
    var liteEffects: Boolean get() = sp.getBoolean("liteEffects", isLowEndDevice(app)); set(v) = sp.edit().putBoolean("liteEffects", v).apply()

    var level: Int get() = sp.getInt("level", 1); set(v) = sp.edit().putInt("level", v).apply()
    var xp: Int get() = sp.getInt("xp", 0); set(v) = sp.edit().putInt("xp", v).apply()
    /** The medal of every campaign level, a character each (see [Medals]). */
    var medals: String get() = sp.getString("medals", "")!!; set(v) = sp.edit().putString("medals", v).apply()
    /** The language the player picked (I18n.LANGS), or null to follow the phone. */
    var language: String? get() = sp.getString(I18n.PREF, null); set(v) { sp.edit().apply { if (v == null) remove(I18n.PREF) else putString(I18n.PREF, v) }.commit() }
    var hints: Int get() = sp.getInt("hints", 5); set(v) = sp.edit().putInt("hints", v).apply()
    var name: String get() = sp.getString("name", "Player")!!; set(v) = sp.edit().putString("name", v).apply()
    var difficulty: Difficulty
        get() = Difficulty.entries.getOrElse(sp.getInt("diff", Difficulty.NORMAL.ordinal)) { Difficulty.NORMAL }
        set(v) = sp.edit().putInt("diff", v.ordinal).apply { if (v != Difficulty.CLEAN) putInt("lastMode", v.ordinal) }.apply()
    /** Whether a mode was ever picked. A new player starts on Easy; anyone from before 1.12 keeps what they had. */
    val modePicked: Boolean get() = sp.contains("diff")
    /** The offer to step up from an easy mode, made once, a few levels in. */
    var stepUpAsked: Boolean get() = sp.getBoolean("stepUpAsked", false); set(v) = sp.edit().putBoolean("stepUpAsked", v).apply()
    /** The first tap on an arrow shows its way out, a second tap sends it (You → Accessibility). */
    var carefulTaps: Boolean get() = sp.getBoolean("carefulTaps", false); set(v) = sp.edit().putBoolean("carefulTaps", v).apply()
    /** Progress on the three goals of UTC day [day], one number per goal. A new day starts from nothing. */
    fun goalProgress(day: Int): IntArray = runCatching { JSONObject(sp.getString("goals", "{}")) }.getOrNull()
        ?.takeIf { it.optInt("d", -1) == day }?.optJSONArray("p")?.let { a -> IntArray(3) { a.optInt(it) } } ?: IntArray(3)
    fun setGoalProgress(day: Int, p: IntArray) = sp.edit().putString("goals", JSONObject().put("d", day).put("p", JSONArray(p.toList())).toString()).apply()
    /** Days on which all three goals were done. */
    var goalDays: Int get() = sp.getInt("goalDays", 0); set(v) = sp.edit().putInt("goalDays", v).apply()
    /** The mode Clean switches back to. */
    val lastMode: Difficulty get() = Difficulty.entries.getOrElse(sp.getInt("lastMode", Difficulty.NORMAL.ordinal)) { Difficulty.NORMAL }
    var themeIndex: Int get() = sp.getInt("theme", 0).coerceIn(THEMES.indices); set(v) = sp.edit().putInt("theme", v).apply()
    var arrowColor: Int get() = sp.getInt("arrowColor", 0).coerceIn(ARROW_COLORS.indices); set(v) = sp.edit().putInt("arrowColor", v).apply()
    var tintSides: Boolean get() = sp.getBoolean("tint", false); set(v) = sp.edit().putBoolean("tint", v).apply()
    var sideMarkers: Boolean get() = sp.getBoolean("markers", false); set(v) = sp.edit().putBoolean("markers", v).apply()
    /** A faint dot on every empty cell, to follow an arrow's way out by. */
    var gridDots: Boolean get() = sp.getBoolean("gridDots", false); set(v) = sp.edit().putBoolean("gridDots", v).apply()
    var sound: Boolean get() = sp.getBoolean("sound", true); set(v) = sp.edit().putBoolean("sound", v).apply()
    /** Full clear: every arrow has to go and the pink one leaves last. Off: free the pink arrow. */
    var fullClear: Boolean get() = sp.getBoolean("fullClear", false); set(v) = sp.edit().putBoolean("fullClear", v).apply()
    var tutorialDone: Boolean get() = sp.getBoolean("tutorialDone", false); set(v) = sp.edit().putBoolean("tutorialDone", v).apply()
    /** Accessibility: mirrors the in-game controls for left thumbs. */
    var leftHanded: Boolean get() = sp.getBoolean("leftHanded", false); set(v) = sp.edit().putBoolean("leftHanded", v).apply()
    /** Accessibility: a stripe down the pink arrow so it doesn't depend on colour. */
    var markTarget: Boolean get() = sp.getBoolean("markTarget", false); set(v) = sp.edit().putBoolean("markTarget", v).apply()
    /** A level in progress or an endless run between cubes (JSON written by MainActivity), or null. Older versions kept it
     *  in the main file, where it's still read until the next save moves it. */
    var savedRun: String?
        get() = live.getString("savedRun", null) ?: sp.getString("savedRun", null)
        set(v) { live.edit().putString("savedRun", v).apply(); if (sp.contains("savedRun")) sp.edit().remove("savedRun").apply() }
    var weeklyDone: Int get() = sp.getInt("weeklyDone", -1); set(v) = sp.edit().putInt("weeklyDone", v).apply()
    var parWins: Int get() = sp.getInt("parWins", 0); set(v) = sp.edit().putInt("parWins", v).apply()
    /** Update check: on by default, once a day, against GitHub releases. */
    var autoUpdate: Boolean get() = sp.getBoolean("autoUpdate", true); set(v) = sp.edit().putBoolean("autoUpdate", v).apply()
    var updateCheckedDay: Int get() = sp.getInt("updDay", -1); set(v) = sp.edit().putInt("updDay", v).apply()
    var latestVersion: String? get() = sp.getString("updLatest", null); set(v) = sp.edit().putString("updLatest", v).apply()
    /** The one-time "help Cubit onto Google Play" ask on the home screen (GitHub build only) was answered or closed. */
    var testerAsked: Boolean get() = sp.getBoolean("testerAsked", false); set(v) = sp.edit().putBoolean("testerAsked", v).apply()
    /** The one-time "the tester invitation may be in your spam folder" card (GitHub build only) was read or closed. */
    var testerMailNoted: Boolean get() = sp.getBoolean("testerMailNoted", false); set(v) = sp.edit().putBoolean("testerMailNoted", v).apply()
    var dismissedVersion: String? get() = sp.getString("updDismissed", null); set(v) = sp.edit().putString("updDismissed", v).apply()
    /** Evening reminder while a daily streak is alive and today's cube isn't done. Opt-in. */
    var reminderHour: Int get() = sp.getInt("remindHour", 19); set(v) = sp.edit().putInt("remindHour", v).apply()
    var streakReminder: Boolean get() = sp.getBoolean("remind", false); set(v) = sp.edit().putBoolean("remind", v).apply()
    /** The win sheet has offered the daily reminder once (after a first daily solve); it doesn't ask twice. */
    var reminderAsked: Boolean get() = sp.getBoolean("remindAsked", false); set(v) = sp.edit().putBoolean("remindAsked", v).apply()
    /** Day whose "yesterday's cube" card was already shown or dismissed. */
    /** Most cubes cleared in one endless run. */
    var endlessBest: Int get() = sp.getInt("endlessBest", 0); set(v) = sp.edit().putInt("endlessBest", v).apply()
    /** Past daily cubes solved from the archive (they don't count toward the streak). */
    var archiveDays: Set<Int>
        get() = (sp.getStringSet("archiveDays", null) ?: emptySet()).mapNotNull { it.toIntOrNull() }.toSet()
        set(v) = sp.edit().putStringSet("archiveDays", v.sortedDescending().take(400).map { "$it" }.toHashSet()).apply()
    /** Best daily endless run, and the day it was on (only today's counts as "today's best"). */
    var dailyEndlessBest: Int get() = sp.getInt("dEndBest", 0); set(v) = sp.edit().putInt("dEndBest", v).apply()
    var dailyEndlessDay: Int get() = sp.getInt("dEndDay", -1); set(v) = sp.edit().putInt("dEndDay", v).apply()
    /** Fastest speedrun on random cubes, in ms (0: none yet). */
    var speedBest: Long get() = sp.getLong("speedBest", 0); set(v) = sp.edit().putLong("speedBest", v).apply()
    /** Fastest time on a day's own three cubes, and the day it was on (only today's counts). */
    var speedDayBest: Long get() = sp.getLong("speedDayBest", 0); set(v) = sp.edit().putLong("speedDayBest", v).apply()
    var speedDay: Int get() = sp.getInt("speedDay", -1); set(v) = sp.edit().putInt("speedDay", v).apply()
    val speedrunDone get() = speedBest > 0 || speedDayBest > 0
    /** The time to beat: today's ([day]) or on random cubes (null). 0 if there's none yet. */
    fun speedBestFor(day: Int?) = if (day == null) speedBest else if (speedDay == day) speedDayBest else 0L
    /** Keeps [ms] if it's the fastest yet; true if it is. */
    fun addSpeedrun(day: Int?, ms: Long): Boolean {
        val best = speedBestFor(day)
        if (best in 1..ms) return false
        if (day == null) speedBest = ms else { speedDay = day; speedDayBest = ms }
        return true
    }
    /** Music loudness, 0 to 100. */
    var musicVolume: Int get() = sp.getInt("musicVol", 100); set(v) = sp.edit().putInt("musicVol", v.coerceIn(0, 100)).apply()
    /** Opt-in public profile page, tied to the friend code. */
    var publicProfile: Boolean get() = sp.getBoolean("public", false); set(v) = sp.edit().putBoolean("public", v).apply()

    /** True once every daily cube of some whole month (since the first daily) is solved, on the day or later. */
    fun fullMonth(): Boolean {
        val done = dailyDays + archiveDays
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = FIRST_DAILY * 86_400_000L
        val today = utcDay()
        while (true) {
            cal.set(java.util.Calendar.DAY_OF_MONTH, 1)
            val first = (cal.timeInMillis / 86_400_000L).toInt()
            val last = first + cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH) - 1
            if (last > today) return false
            if ((maxOf(first, FIRST_DAILY)..last).all { it in done } && first >= FIRST_DAILY) return true
            cal.add(java.util.Calendar.MONTH, 1)
        }
    }

    /**
     * Everything on this phone as one code, for moving to a new phone: every setting, all progress, and the rankings
     * token (so the board still knows you). Gzipped JSON in URL-safe base64. With a full board of saved runs it runs
     * past 100,000 characters, so it also goes out as a file.
     */
    fun backup(): String {
        val o = JSONObject()
        for ((k, v) in sp.all) o.put(k, when (v) {
            is String -> JSONArray().put("s").put(v); is Int -> JSONArray().put("i").put(v); is Long -> JSONArray().put("l").put(v)
            is Boolean -> JSONArray().put("b").put(v); is Float -> JSONArray().put("f").put(v.toDouble())
            is Set<*> -> JSONArray().put("set").put(JSONArray(v.map { it.toString() })); else -> continue
        })
        val bytes = java.io.ByteArrayOutputStream().also { b -> java.util.zip.GZIPOutputStream(b).use { it.write(o.toString().toByteArray()) } }.toByteArray()
        return BACKUP_PREFIX + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE)
    }

    /** Replaces everything with a [backup]. Unless it says [Restored.DONE], nothing changed. */
    fun restore(code: String): Restored {
        val payload = backupPayload(code) ?: return Restored.UNREADABLE
        val o = try {
            val raw = android.util.Base64.decode(payload, android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE)
            JSONObject(java.util.zip.GZIPInputStream(raw.inputStream()).use { String(it.readBytes()) })
        } catch (e: java.io.EOFException) {
            return Restored.CUT_SHORT // the data stops part-way: only the start of the code came through
        } catch (e: Exception) {
            return Restored.UNREADABLE
        }
        val e = sp.edit().clear(); mine = null
        for (k in o.keys()) {
            val a = o.optJSONArray(k) ?: continue
            when (a.optString(0)) {
                "s" -> e.putString(k, a.getString(1)); "i" -> e.putInt(k, a.getInt(1)); "l" -> e.putLong(k, a.getLong(1))
                "b" -> e.putBoolean(k, a.getBoolean(1)); "f" -> e.putFloat(k, a.getDouble(1).toFloat())
                "set" -> e.putStringSet(k, a.getJSONArray(1).let { s -> (0 until s.length()).map { s.getString(it) }.toHashSet() })
            }
        }
        if (!e.commit()) return Restored.UNREADABLE
        live.edit().clear().apply() // a level saved on this phone doesn't belong to the restored progress
        return Restored.DONE
    }

    /** The version whose "What's new" was last shown (fresh installs start on theirs, so only updates show it). */
    var seenVersion: String? get() = sp.getString("seenVersion", null); set(v) = sp.edit().putString("seenVersion", v).apply()
    /** Plain cubes: just the arrows and the cube (no bombs, locks, two-way arrows or wormholes). */
    var plainCubes: Boolean get() = sp.getBoolean("plain", false); set(v) = sp.edit().putBoolean("plain", v).apply()
    /** The one-time invitation to the online features (1.7) has been shown. */
    /** The first Ko-fi ask on the win sheet has been shown. */
    var koFiNudged: Boolean get() = sp.getBoolean("kofi", false); set(v) = sp.edit().putBoolean("kofi", v).apply()
    /** No more Ko-fi asks: the player said so, or has chipped in. */
    var koFiOff: Boolean get() = sp.getBoolean("kofiOff", false); set(v) = sp.edit().putBoolean("kofiOff", v).apply()
    /** What the result sheet has asked so far (see [Asks]). */
    val askState get() = AskState(sp.getInt("kofiDay", AskState.NEVER), koFiOff, koFiNudged, sp.getInt("moodDay", AskState.NEVER),
        sp.getInt("levelAskDay", AskState.NEVER), sp.getStringSet("levelsAsked", emptySet())!!)
    fun asked(a: Ask, day: Int, level: Int?) = sp.edit().apply {
        when (a) {
            Ask.KOFI, Ask.RATE -> putBoolean("kofi", true).putInt("kofiDay", day)
            Ask.MOOD -> putInt("moodDay", day)
            Ask.LEVEL -> putInt("levelAskDay", day).putStringSet("levelsAsked", sp.getStringSet("levelsAsked", emptySet())!! + "$level")
        }
    }.apply()
    /** The board's news as last fetched (GET /v1/news): the open poll and what the Support page says. */
    var news: String? get() = sp.getString("news", null); set(v) = sp.edit().putString("news", v).apply()
    /** The day [news] was last fetched. */
    var newsDay: Int get() = sp.getInt("newsDay", -1); set(v) = sp.edit().putInt("newsDay", v).apply()
    // You → Fun: each part of Cubit's character has its own switch.
    var funTitle: Boolean get() = sp.getBoolean("funTitle", true); set(v) = sp.edit().putBoolean("funTitle", v).apply()
    var funLoading: Boolean get() = sp.getBoolean("funLoading", true); set(v) = sp.edit().putBoolean("funLoading", v).apply()
    var funNews: Boolean get() = sp.getBoolean("funNews", true); set(v) = sp.edit().putBoolean("funNews", v).apply()
    var funMoods: Boolean get() = sp.getBoolean("funMoods", true); set(v) = sp.edit().putBoolean("funMoods", v).apply()
    var funBadges: Boolean get() = sp.getBoolean("funBadges", true); set(v) = sp.edit().putBoolean("funBadges", v).apply()
    var funSeasons: Boolean get() = sp.getBoolean("funSeasons", true); set(v) = sp.edit().putBoolean("funSeasons", v).apply()
    var story: Boolean get() = sp.getBoolean("story", true); set(v) = sp.edit().putBoolean("story", v).apply()
    var bosses: Boolean get() = sp.getBoolean("bosses", true); set(v) = sp.edit().putBoolean("bosses", v).apply()
    var allFun: Boolean
        get() = funTitle || funLoading || funNews || funMoods || funBadges || funSeasons || story || bosses
        set(v) { funTitle = v; funLoading = v; funNews = v; funMoods = v; funBadges = v; funSeasons = v; story = v; bosses = v; if (!v) exitStyle = ExitStyle.SLIDE }
    /** Whether [Habits] may be counted, and the day they last were (or that this version first ran). */
    var countHabits: Boolean get() = sp.getBoolean("countHabits", true); set(v) = sp.edit().putBoolean("countHabits", v).apply()
    var habitsDay: Int get() = sp.getInt("habitsDay", 0); set(v) = sp.edit().putInt("habitsDay", v).apply()
    var funSeen: Boolean get() = sp.getBoolean("funSeen", false); set(v) = sp.edit().putBoolean("funSeen", v).apply()
    var exitStyle: ExitStyle get() = ExitStyle.entries.getOrElse(sp.getInt("exitStyle", 0)) { ExitStyle.SLIDE }; set(v) = sp.edit().putInt("exitStyle", v.ordinal).apply()
    val golds get() = medals.count { it == '0' + Medals.GOLD }
    /** The badges on show, without the silly ones when they're switched off. */
    val badges get() = Achievement.entries.filter { funBadges || !it.silly }
    val badgesGot get() = badges.count { it.name in achievements }
    /** The level the story was last told for, and the last boss introduced. */
    var storySeen: Int get() = sp.getInt("storySeen", 0); set(v) = sp.edit().putInt("storySeen", v).apply()
    var bossSeen: Int get() = sp.getInt("bossSeen", 0); set(v) = sp.edit().putInt("bossSeen", v).apply()
    /** How many puzzles on a shape ([Form]) are done. */
    fun formDone(key: String) = sp.getInt("form_$key", 0)
    fun setFormDone(key: String, n: Int) = sp.edit().putInt("form_$key", n).apply()
    /** The last poll voted in. */
    var pollDone: String? get() = sp.getString("pollDone", null); set(v) = sp.edit().putString("pollDone", v).apply()
    /** The first Hydra cube explains its arrows once. */
    var hydraSeen: Boolean get() = sp.getBoolean("hydraSeen", false); set(v) = sp.edit().putBoolean("hydraSeen", v).apply()
    /** A version before 1.15 explained bombs, two-way arrows and wormholes. No longer set: see [lessonsMet]. */
    var bombSeen: Boolean get() = sp.getBoolean("bombSeen", false); set(v) = sp.edit().putBoolean("bombSeen", v).apply()
    /** The first special arrows met outside the campaign explain themselves once. */
    var arrowsSeen: Boolean get() = sp.getBoolean("arrowsSeen", false); set(v) = sp.edit().putBoolean("arrowsSeen", v).apply()
    var summarySeen: Int get() = sp.getInt("summarySeen", -1); set(v) = sp.edit().putInt("summarySeen", v).apply()
    fun packSolved(p: Pack) = sp.getInt("pack_" + p.name, 0)
    fun setPackSolved(p: Pack, n: Int) = sp.edit().putInt("pack_" + p.name, n).apply()
    var music: Boolean get() = sp.getBoolean("music", true); set(v) = sp.edit().putBoolean("music", v).apply()
    /** UTC day of the last solved daily cube. */
    var dailyDone: Int get() = sp.getInt("dailyDone", -1); set(v) = sp.edit().putInt("dailyDone", v).apply()
    var dailyStreak: Int get() = sp.getInt("dailyStreak", 0); set(v) = sp.edit().putInt("dailyStreak", v).apply()
    /** Longest daily streak ever (kept from 1.7.4; before that, the current one is the best we know of). */
    var bestStreak: Int get() = maxOf(sp.getInt("bestStreak", 0), dailyStreak); set(v) = sp.edit().putInt("bestStreak", v).apply()
    var totalArrows: Int get() = sp.getInt("totalArrows", 0); set(v) = sp.edit().putInt("totalArrows", v).apply()
    var noPowerupStreak: Int get() = sp.getInt("noPuStreak", 0); set(v) = sp.edit().putInt("noPuStreak", v).apply()
    var cleanSolved: Int get() = sp.getInt("cleanSolved", 0); set(v) = sp.edit().putInt("cleanSolved", v).apply()
    var achievements: Set<String> get() = sp.getStringSet("ach", emptySet())!!; set(v) = sp.edit().putStringSet("ach", HashSet(v)).apply()
    /** Earned by finishing a weekly challenge; each one covers a missed day of the daily streak. Up to [MAX_FREEZES]. */
    var streakFreezes: Int get() = sp.getInt("freezes", 0); set(v) = sp.edit().putInt("freezes", v.coerceIn(0, MAX_FREEZES)).apply()
    /** Freezes earned now cover days missed from now on: a streak that has already lapsed stays lapsed, where it used to
     *  come back to life once a later freeze made up the difference. */
    fun addFreezes(n: Int, today: Int) { if (liveStreak(today) == 0) dailyStreak = 0; streakFreezes = streakFreezes + n }
    /** The streak as it stands today: it lapses once more whole days pass without a daily solve than freezes cover. */
    fun liveStreak(today: Int) = if (today - 1 - dailyDone <= streakFreezes) dailyStreak else 0
    /** Best daily-cube score and the day it was set. */
    var dailyBest: Int get() = sp.getInt("dailyBest", 0); set(v) = sp.edit().putInt("dailyBest", v).apply()
    var dailyBestDay: Int get() = sp.getInt("dailyBestDay", -1); set(v) = sp.edit().putInt("dailyBestDay", v).apply()
    /** Every UTC day whose daily cube was solved here, for the calendar in Stats. */
    var dailyDays: Set<Int>
        get() = (sp.getStringSet("dailyDays", null) ?: emptySet()).mapNotNull { it.toIntOrNull() }.toSet() + listOfNotNull(dailyDone.takeIf { it >= 0 })
        set(v) = sp.edit().putStringSet("dailyDays", v.sortedDescending().take(400).map { "$it" }.toHashSet()).apply()

    /** Per-mode record: wins, losses, mistakes in wins, total win seconds, fastest win seconds (0 = none yet). */
    fun stats(d: Difficulty): IntArray = runCatching { JSONObject(sp.getString("stats", "{}")).optJSONArray(d.name) }.getOrNull()
        ?.let { a -> IntArray(5) { a.optInt(it) } } ?: IntArray(5)
    fun recordRun(d: Difficulty, won: Boolean, mistakes: Int, secs: Int) {
        val all = runCatching { JSONObject(sp.getString("stats", "{}")) }.getOrElse { JSONObject() }
        val s = stats(d)
        if (won) { s[0]++; s[2] += mistakes; s[3] += secs; s[4] = if (s[4] == 0) secs.coerceAtLeast(1) else minOf(s[4], secs.coerceAtLeast(1)) } else s[1]++
        sp.edit().putString("stats", all.put(d.name, JSONArray(s.toList())).toString()).apply()
    }

    /** Friend codes added in Rankings → Friends, and this install's own code once the board has issued it. */
    var friends: Set<String> get() = sp.getStringSet("friends", emptySet())!!; set(v) = sp.edit().putStringSet("friends", HashSet(v)).apply()
    var friendCode: String? get() = sp.getString("friendCode", null); set(v) = sp.edit().putString("friendCode", v).apply()
    /** Friends removed while the board couldn't be reached: removed there on the next sync, so it can't hand them back. */
    var friendsToDrop: Set<String> get() = sp.getStringSet("friendsToDrop", emptySet())!!; set(v) = sp.edit().putStringSet("friendsToDrop", HashSet(v)).apply()
    /** Cubit reached its player goal (Road to 1,000): the Gold colourway is open for good. */
    var goalReached: Boolean get() = sp.getBoolean("goalReached", false); set(v) = sp.edit().putBoolean("goalReached", v).apply()
    /** The friend who invited this player has been told to the board (or there was none to tell). */
    var inviteSent: Boolean get() = sp.getBoolean("inviteSent", false); set(v) = sp.edit().putBoolean("inviteSent", v).apply()
    /** The league week whose result was last shown, so it shows once. */
    /** Advent doors solved, per calendar year (Advent.kt). */
    fun adventDoors(year: Int): Set<Int> = sp.getStringSet("advent$year", emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()
    fun addAdventDoor(year: Int, door: Int) {
        val all = adventDoors(year) + door
        sp.edit().putStringSet("advent$year", all.map { "$it" }.toHashSet()).apply()
        if (all.size >= Advent.DOORS) adventDone = true
    }
    /** Cubes solved in a monthly series (Series.kt), by the month's id (202701). */
    fun seriesDone(id: Int): Set<Int> = sp.getStringSet("series$id", emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()
    /** Marks cube [i] of month [id] solved. True when that finished the month: its stamp is new. */
    fun addSeriesCube(id: Int, i: Int): Boolean {
        val all = seriesDone(id) + i
        sp.edit().putStringSet("series$id", all.map { "$it" }.toHashSet()).apply()
        if (all.size < Series.CUBES || "$id" in seriesStamps) return false
        seriesStamps = seriesStamps + "$id"
        return true
    }
    /** The months whose series was finished, as ids. One stamp each. */
    var seriesStamps: Set<String> get() = sp.getStringSet("seriesStamps", emptySet())!!; set(v) = sp.edit().putStringSet("seriesStamps", HashSet(v)).apply()
    /** Lessons (Lessons.kt) finished, by name. */
    /** The [Lesson]s the campaign needn't bring up: done, or explained by an older version. */
    val lessonsMet get() = if (bombSeen) lessonsDone + listOf(Lesson.BOMBS, Lesson.TWO_WAY, Lesson.WORMHOLES).map { it.name } else lessonsDone
    var lessonsDone: Set<String> get() = sp.getStringSet("lessons", emptySet())!!; set(v) = sp.edit().putStringSet("lessons", HashSet(v)).apply()

    /** Which of a door's candidates won (Advent.pick), once worked out, so it's only built once. */
    fun adventPick(year: Int, door: Int): Int = sp.getInt("adventPick${year}_$door", -1)
    fun setAdventPick(year: Int, door: Int, k: Int) = sp.edit().putInt("adventPick${year}_$door", k).apply()
    /** The last year whose Cubit Wrapped was opened, so the home card stops shouting. */
    var wrappedSeen: Int get() = sp.getInt("wrappedSeen", 0); set(v) = sp.edit().putInt("wrappedSeen", v).apply()
    var adventDone: Boolean get() = sp.getBoolean("adventDone", false); set(v) = sp.edit().putBoolean("adventDone", v).apply()
    var leagueSeen: Int get() = sp.getInt("leagueSeen", 0); set(v) = sp.edit().putInt("leagueSeen", v).apply()
    /** Friend requests already shown on the home screen, so each one shows there once. */
    var requestsSeen: Set<String> get() = sp.getStringSet("requestsSeen", emptySet())!!; set(v) = sp.edit().putStringSet("requestsSeen", HashSet(v.toList().takeLast(200))).apply()

    /** Cubes saved from the win sheet into "My pack", which can be shared as a link. */
    var myPack: List<LevelSpec>
        get() = (sp.getString("myPack", "") ?: "").split(";").mapNotNull { s -> s.split(".").takeIf { it.size in 3..4 }?.let { f ->
            runCatching { LevelSpec(f[0].toInt(), f[1].toInt(), f[2].toLong()).let { if (f.size == 4) it.copy(special = f[3] == "1") else it } }.getOrNull() } }
        // A fourth field says whether the cube has special arrows; without it, the size decides (as before 1.7.4).
        set(v) = sp.edit().putString("myPack", v.takeLast(30).joinToString(";") { "${it.n}.${it.maxLen}.${it.seed}.${if (it.special) 1 else 0}" }).apply()
    /** Packs opened from someone's link, as their payloads. */
    var sharedPacks: List<String>
        get() = runCatching { JSONArray(sp.getString("sharedPacks", "[]")) }.getOrElse { JSONArray() }.let { a -> (0 until a.length()).map { a.getString(it) } }
        set(v) = sp.edit().putString("sharedPacks", JSONArray(v.takeLast(20)).toString()).apply()
    /** Built-in packs, then My pack (if it has cubes), then shared ones. */
    fun allPacks(): List<Pack> = PACKS + listOfNotNull(myPack.takeIf { it.isNotEmpty() }?.let { Pack(MY_PACK, "Cubes you saved from the win sheet.", it) }) +
        sharedPacks.mapNotNull { Links.parsePack(it) }
    var haptics: Boolean get() = sp.getBoolean("haptics", true); set(v) = sp.edit().putBoolean("haptics", v).apply()
    var thickness: Int get() = sp.getInt("thick", 5); set(v) = sp.edit().putInt("thick", v).apply()
    var freeSize: Int get() = sp.getInt("freeSize", 5); set(v) = sp.edit().putInt("freeSize", v).apply()
    var freeLen: Int get() = sp.getInt("freeLen", 6); set(v) = sp.edit().putInt("freeLen", v).apply()
    var solved: Int get() = sp.getInt("solved", 0); set(v) = sp.edit().putInt("solved", v).apply()
    /** Global rankings: off means nothing is posted or fetched. Asked once on first launch. */
    var postOnline: Boolean get() = sp.getBoolean("online", false); set(v) = sp.edit().putBoolean("online", v).apply()
    /** Anonymous crash reports to Cubit's server, sent only while [postOnline] is on too (CrashReports). */
    var crashReports: Boolean get() = sp.getBoolean("crashReports", true); set(v) = sp.edit().putBoolean("crashReports", v).apply()
    /** First-launch setup finished. Key bumped when the setup grew, so existing installs see the new one once. */
    var onboarded: Boolean get() = sp.getBoolean("setup2", false); set(v) = sp.edit().putBoolean("setup2", v).apply()
    /** Bearer token the leaderboard issued to this install ("<device>.<secret>"); null until first ranked run. */
    var lbToken: String? get() = sp.getString("lbToken", null); set(v) = sp.edit().putString("lbToken", v).apply()

    val theme get() = if (ownLook) mine ?: (lookColors?.let { Looks.theme(it) }?.also { mine = it } ?: THEMES[themeIndex]) else THEMES[themeIndex]
    private var mine: Theme? = null

    /** The colours of the player's own look (see [Looks]), as they picked them; null until they build one. */
    var lookColors: IntArray?
        get() = sp.getString("look", null)?.let { Looks.decode(it)?.colors }
        set(v) { sp.edit().apply { if (v == null) remove("look") else putString("look", Looks.encode(Look(v))) }.apply(); mine = null }
    /** Whether the player's own look is on, in place of the colourway [themeIndex] names. */
    var ownLook: Boolean get() = sp.getBoolean("look_on", false) && sp.contains("look"); set(v) = sp.edit().putBoolean("look_on", v).apply()
    /** How round the corners are (an index into [Looks.CORNERS]) and the lettering (see [Fonts.use]); with any colourway. */
    var corners: Int get() = sp.getInt("corners", 1).coerceIn(Looks.CORNERS.indices); set(v) = sp.edit().putInt("corners", v).apply()
    var lettering: Int get() = sp.getInt("lettering", 0).coerceIn(0, Looks.FONTS - 1); set(v) = sp.edit().putInt("lettering", v).apply()


    fun scores(): List<ScoreEntry> {
        val arr = runCatching { JSONArray(sp.getString("scores", "[]")) }.getOrElse { JSONArray() }
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val pu = o.optJSONArray("p") ?: JSONArray()
            ScoreEntry(o.optString("n"), o.optInt("s"), o.optString("l"), o.optString("d"), o.optLong("t"),
                o.optInt("a"), o.optLong("ms"), o.optInt("m"), o.optInt("z"), (0 until pu.length()).map { pu.getString(it) }, o.optInt("lv"),
                // Runs kept before 1.7.4 have no "lk": their special cubes had locked arrows.
                spec = if (o.has("sn")) LevelSpec(o.getInt("sn"), o.getInt("sl"), o.getLong("ss"), o.optBoolean("sp"), o.optBoolean("sb"),
                    if (o.has("lk")) o.optBoolean("lk") else o.optBoolean("sb"), hydra = o.optBoolean("hy")) else null,
                moves = o.optJSONArray("mv")?.let { mv -> (0 until mv.length()).map { val m = mv.getJSONArray(it); longArrayOf(m.getLong(0), m.getLong(1)) } } ?: emptyList())
        }
    }

    /** Keeps the top 50; returns the 1-based rank of the new entry, or 0 if it didn't make the board. */
    fun addScore(e: ScoreEntry): Int {
        val all = (scores() + e).sortedByDescending { it.score }.take(50)
        val arr = JSONArray()
        all.forEach {
            arr.put(JSONObject().put("n", it.name).put("s", it.score).put("l", it.label).put("d", it.difficulty).put("t", it.time)
                .put("a", it.arrows).put("ms", it.ms).put("m", it.mistakes).put("z", it.size).put("p", JSONArray(it.powerups)).put("lv", it.playerLevel)
                .apply { it.spec?.let { s -> put("sn", s.n).put("sl", s.maxLen).put("ss", s.seed).put("sp", s.lap).put("sb", s.special).put("lk", s.locks).put("hy", s.hydra) } }
                .put("mv", JSONArray().apply { it.moves.forEach { m -> put(JSONArray().put(m[0]).put(m[1])) } }))
        }
        sp.edit().putString("scores", arr.toString()).apply()
        return all.indexOf(e) + 1
    }

    fun resetProgress() {
        sp.edit().remove("level").remove("xp").remove("hints").remove("scores").remove("solved")
            .remove("dailyDone").remove("dailyStreak").remove("bestStreak").remove("totalArrows").remove("noPuStreak").remove("cleanSolved").remove("ach")
            .remove("weeklyDone").remove("parWins").remove("freezes").remove("dailyBest").remove("dailyBestDay").remove("dailyDays").remove("stats")
            .remove("endlessBest").remove("archiveDays").remove("dEndBest").remove("dEndDay").remove("savedRun")
            .apply { allPacks().forEach { remove("pack_" + it.name) } }
            .apply { sp.all.keys.filter { it == "lessons" || it == "medals" || it.startsWith("series") }.forEach { remove(it) } }.apply()
        live.edit().clear().apply()
    }
}

const val MAX_FREEZES = 2
const val MY_PACK = "My pack"

/** XP needed to go from player level k to k+1. */
fun xpForLevel(k: Int) = 100 + 60 * (k - 1)

/** Returns (playerLevel, xpIntoLevel, xpNeededForNext). */
fun playerLevel(totalXp: Int): Triple<Int, Int, Int> {
    var k = 1; var rest = totalXp
    while (rest >= xpForLevel(k)) { rest -= xpForLevel(k); k++ }
    return Triple(k, rest, xpForLevel(k))
}

/** Older or weaker phones, or the system set to remove animations: those get [Prefs.liteEffects] unless the player turns it off. */
fun isLowEndDevice(ctx: Context): Boolean {
    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    val mem = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    val noAnim = android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    return am.isLowRamDevice || mem.totalMem < 3L shl 30 || Runtime.getRuntime().availableProcessors() <= 4 || noAnim
}
