package com.cubit.game

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** [public]: the player has a public profile, which [code] opens. On the board the code comes only with one. */
data class GlobalPlayer(val name: String, val xp: Int, val level: Int, val cleanRuns: Int, val code: String = "", val public: Boolean = false,
                        /** Cubit's developer (the server sets it): a DEV tag on their name. */
                        val dev: Boolean = false)
/** A player's public profile page (GET /v1/profile/{code}). Badges and the daily numbers come from their phone. */
class PublicProfile(val code: String, val name: String, val level: Int, val xp: Int, val runs: Int, val cleanRuns: Int, val endlessBest: Int,
                    val since: Long, val badges: List<String>, val streak: Int, val solved: Int, val dailySolved: Int, val best: List<ScoreEntry>,
                    /** World Cubes they helped clear, and ones they freed themselves. */
                    val worldCubes: Int = 0, val worldWins: Int = 0, val dev: Boolean = false)
/** [total] is every ranked player, where [players] lists only the top of the board. */
data class GlobalBoard(val players: List<GlobalPlayer>, val scores: List<ScoreEntry>, val total: Int = players.size)
data class RunResult(val status: String, val score: Int, val xp: Int, val rank: Int)
/** The World Cube as the server has it: which cube, its recipe, and the arrows cleared since version [v] was asked for. */
class WorldState(val id: Int, val spec: LevelSpec, val v: Int, val removed: List<Int>, val left: Int, val arrows: Int, val players: Int,
                 val top: List<Pair<String, Int>>, val lastId: Int, val lastWinner: String?)
/** One row of an endless board: a player and the most cubes they cleared in one run. */
data class EndlessEntry(val name: String, val level: Int, val cubes: Int, val code: String = "")
/** Someone who added you as a friend and waits to be added back. */
data class FriendRequest(val code: String, val name: String, val level: Int)
/** What adding a friend on the board did: [name] is theirs, [mutual] when they had added you already. [error] is set
 *  (and nothing was added) when the board said no, such as for a code nobody has. */
class FriendAdd(val name: String, val mutual: Boolean, val error: String? = null)
/** One row of a day's speedrun board: a player and their best time, bumps included. */
data class SpeedEntry(val name: String, val level: Int, val ms: Long, val bumps: Int, val code: String = "")

/** A ranked endless run's next cube: the server's run id, the lives carried in and the seconds bought. */
/** One cube of a ranked endless run. [k] says which (from 0): the server may be a cube behind when a result never
 *  reached it, and without [k] it checked every later cube against the wrong one. */
class EndlessCube(val id: String, val lives: Int, val bonusSec: Int, val k: Int)

/**
 * Client for the Cubit leaderboard (server/). Ranked runs are verified server-side: the app opens a run, records
 * every tap, and the server replays them against the same generated cube. Callbacks run on the main thread;
 * null means the request failed (see [lastError]).
 */
object Net {
    private const val BASE = "https://cubit-lb-api.taymaerz.de"
    private val io = Executors.newSingleThreadExecutor()
    /** Starting and finishing ranked runs get their own lane: queued behind friends, league or board calls, a run's
     *  start reached the server seconds late, its clock fell behind the phone's, and the run was held for review. */
    private val runs = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    /** Why the last request failed, shown in Rankings so connection problems are diagnosable on the phone. */
    @Volatile var lastError: String? = null
    /** The last failure was a lookup that never left the phone: no connection, or the app's network access is off
     *  (GrapheneOS "Network" permission, per-app firewalls). */
    @Volatile var noNetwork = false

    private class HttpError(val code: Int, msg: String) : Exception(msg)

    fun fetch(done: (GlobalBoard?) -> Unit) = io.execute {
        val b = call { parseBoard(JSONObject(request("GET", "/v1/leaderboard", null, null))) }
        main.post { done(b) }
    }

    /** One week's challenge board. */
    fun weekly(week: Int, done: (List<ScoreEntry>?) -> Unit) = io.execute {
        val b = call { parseBoard(JSONObject(request("GET", "/v1/weekly/$week", null, null))).scores }
        main.post { done(b) }
    }

    /** One day's daily-cube board (same run format as the best runs). */
    fun daily(day: Int, done: (List<ScoreEntry>?) -> Unit) = io.execute {
        val b = call { parseBoard(JSONObject(request("GET", "/v1/daily/$day", null, null))).scores }
        main.post { done(b) }
    }

    /** Opens a ranked run; registers this install first if it has no token yet. Done gets the run id. */
    fun startRun(p: Prefs, spec: LevelSpec, campaignLevel: Int?, dailyDay: Int?, difficulty: String, fullClear: Boolean, week: Int? = null,
                 endless: EndlessCube? = null, done: (String?) -> Unit) {
        val name = p.name
        runs.execute {
            val id = call {
                val body = JSONObject().put("difficulty", difficulty).put("name", name).put("goal", if (fullClear) "all" else "pink")
                if (endless != null) body.put("mode", "endless").put("endless", endless.id).put("k", endless.k).put("lives", endless.lives).put("bonusSec", endless.bonusSec)
                else if (week != null) body.put("mode", "weekly").put("week", week)
                else if (dailyDay != null) body.put("mode", "daily").put("day", dailyDay).put("seed", spec.seed) // 1.10.1+: says which daily cube (see dailySpec)
                else if (campaignLevel != null) body.put("mode", "campaign").put("level", campaignLevel)
                else body.put("mode", "free").put("n", spec.n).put("maxLen", spec.maxLen).put("seed", spec.seed)
                if (spec.hasSpecial) body.put("special", true) // the server only plays special arrows where the app does
                if (spec.hasSpecial && !spec.locks) body.put("noLocks", true) // 1.7.4+: no locked arrows (a resumed older run keeps them)
                body.put("app", BuildConfig.VERSION_CODE) // 1.12+: only counted in the server's anonymous totals, never kept with the player
                JSONObject(authed(p, "POST", "/v1/runs", body.toString())).getString("run")
            }
            main.post { done(id) }
        }
    }

    /** Sends the run's taps as [arrow, ms] pairs; the server replays them and returns the verified result. */
    fun finishRun(p: Prefs, run: String, moves: List<LongArray>, done: (RunResult?) -> Unit) {
        val arr = JSONArray()
        moves.forEach { arr.put(JSONArray().put(it[0]).put(it[1])) }
        val body = JSONObject().put("moves", arr).toString()
        runs.execute {
            val r = call {
                val o = JSONObject(authed(p, "POST", "/v1/runs/$run/finish", body))
                RunResult(o.optString("status"), o.optInt("score"), o.optInt("xp"), o.optInt("rank"))
            }
            main.post { done(r) }
        }
    }

    /** Opens a ranked speedrun on [day]'s three cubes. Done gets the run id. */
    fun startSpeedrun(p: Prefs, day: Int, done: (String?) -> Unit) {
        val body = JSONObject().put("mode", "speedrun").put("day", day).put("difficulty", Difficulty.ZEN.label).put("name", p.name).put("app", BuildConfig.VERSION_CODE).toString()
        runs.execute { val id = call { JSONObject(authed(p, "POST", "/v1/runs", body)).getString("run") }; main.post { done(id) } }
    }

    /** Sends a speedrun's taps, cube by cube. The server works out the time; no time is sent. */
    fun finishSpeedrun(p: Prefs, run: String, cubes: List<List<LongArray>>, done: (RunResult?) -> Unit) {
        val arr = JSONArray()
        cubes.forEach { c -> arr.put(JSONArray().apply { c.forEach { put(JSONArray().put(it[0]).put(it[1])) } }) }
        val body = JSONObject().put("cubes", arr).toString()
        runs.execute {
            val r = call { JSONObject(authed(p, "POST", "/v1/runs/$run/finish", body)).let { RunResult(it.optString("status"), it.optInt("score"), it.optInt("xp"), it.optInt("rank")) } }
            main.post { done(r) }
        }
    }

    /** One day's fastest speedruns. */
    fun speedruns(day: Int, done: (List<SpeedEntry>?) -> Unit) = io.execute {
        val r = call {
            val a = JSONObject(request("GET", "/v1/speedrun/$day", null, null)).getJSONArray("players")
            (0 until a.length()).map { a.getJSONObject(it) }.map { SpeedEntry(it.optString("name"), it.optInt("level"), it.optLong("ms"), it.optInt("bumps"), it.optString("code")) }
        }
        main.post { done(r) }
    }

    /** Opens a ranked endless run (the day's shared one if [daily]). Done gets its id and seed. */
    fun endlessStart(p: Prefs, daily: Boolean, done: (Pair<String, Long>?) -> Unit) = io.execute {
        val r = call {
            val o = JSONObject(authed(p, "POST", "/v1/endless", JSONObject().put("daily", daily).toString()))
            o.getString("id") to o.getString("seed").toLong()
        }
        main.post { done(r) }
    }

    /** The World Cube; with [id] and [since], only what's been cleared on it since that version. */
    fun world(id: Int?, since: Int, done: (WorldState?) -> Unit) = io.execute {
        val r = call {
            val o = JSONObject(request("GET", "/v1/world" + (id?.let { "?id=$it&since=$since" } ?: ""), null, null))
            val rm = o.getJSONArray("removed"); val top = o.optJSONArray("top") ?: JSONArray(); val last = o.optJSONObject("last")
            WorldState(o.getInt("id"), LevelSpec(o.getInt("n"), o.getInt("maxLen"), o.getString("seed").toLong(), special = true), o.getInt("v"),
                (0 until rm.length()).map { rm.getInt(it) }, o.getInt("left"), o.getInt("arrows"), o.getInt("players"),
                (0 until top.length()).map { top.getJSONObject(it).let { t -> t.optString("name") to t.optInt("arrows") } },
                last?.optInt("id") ?: 0, last?.optString("winner"))
        }
        main.post { done(r) }
    }

    /** One tap on the World Cube. Done gets the server's answer: ok, what it cleared, and won when it freed the pink one. */
    fun worldTap(p: Prefs, id: Int, arrow: Int, done: (JSONObject?) -> Unit) = io.execute {
        val r = call { JSONObject(authed(p, "POST", "/v1/world/tap", JSONObject().put("id", id).put("arrow", arrow).toString())) }
        main.post { done(r) }
    }

    /** Endless board: everyone's best run, or one day's daily endless runs. */
    fun endless(day: Int?, done: (List<EndlessEntry>?) -> Unit) = io.execute {
        val r = call {
            val a = JSONObject(request("GET", "/v1/endless" + (day?.let { "/$it" } ?: ""), null, null)).getJSONArray("players")
            (0 until a.length()).map { a.getJSONObject(it) }.map { EndlessEntry(it.optString("name"), it.optInt("level"), it.optInt("cubes"), it.optString("code")) }
        }
        main.post { done(r) }
    }

    /** Turns this player's public page on (with what it shows) or off. Done gets whether it's on. */
    fun setProfile(p: Prefs, public: Boolean, done: (Boolean?) -> Unit = {}) {
        val body = JSONObject().put("public", public).put("badges", JSONArray(p.achievements.sorted())).put("streak", p.liveStreak(utcDay()))
            .put("solved", p.solved).put("dailySolved", p.dailyDays.size + p.archiveDays.size).toString()
        io.execute {
            val r = call { JSONObject(authed(p, "POST", "/v1/me/profile", body)).getBoolean("public") }
            main.post { done(r) }
        }
    }

    /** A public profile by friend code; null if there's none (or it was switched off). */
    fun profile(code: String, done: (PublicProfile?) -> Unit) = io.execute {
        val r = call {
            val o = JSONObject(request("GET", "/v1/profile/$code", null, null))
            val b = o.optJSONArray("badges") ?: JSONArray()
            PublicProfile(o.getString("code"), o.optString("name"), o.optInt("level"), o.optInt("xp"), o.optInt("runs"), o.optInt("cleanRuns"),
                o.optInt("endlessBest"), o.optLong("since"), (0 until b.length()).map { b.getString(it) }, o.optInt("streak"), o.optInt("solved"),
                o.optInt("dailySolved"), parseBoard(JSONObject().put("scores", o.optJSONArray("best") ?: JSONArray())).scores,
                o.optInt("worldCubes"), o.optInt("worldWins"), o.optBoolean("dev"))
        }
        main.post { done(r) }
    }

    /** This install's friend code (registering first if needed); stored in [Prefs.friendCode]. */
    fun me(p: Prefs, done: (String?) -> Unit) = io.execute {
        val code = call { JSONObject(authed(p, "GET", "/v1/me", null)).getString("code").also { p.friendCode = it } }
        main.post { done(code) }
    }

    /** Players behind these friend codes, each with their best run (null if none yet). Unknown codes are left out. */
    fun friends(codes: Collection<String>, done: (List<Pair<GlobalPlayer, ScoreEntry?>>?) -> Unit) = io.execute {
        val r = call {
            val a = JSONObject(request("GET", "/v1/friends?codes=" + codes.joinToString(","), null, null)).getJSONArray("friends")
            (0 until a.length()).map { a.getJSONObject(it) }.map { f ->
                val best = f.optJSONObject("best")?.let { parseBoard(JSONObject().put("scores", JSONArray().put(it))).scores.first() }
                GlobalPlayer(f.optString("name"), f.optInt("xp"), f.optInt("level"), f.optInt("cleanRuns"), f.optString("code"), f.optBoolean("public"), f.optBoolean("dev")) to best
            }
        }
        main.post { done(r) }
    }

    /** Adds a friend on the board, which leaves them a request to add you back (or accepts theirs). Null when the
     *  board couldn't be reached; a [FriendAdd.error] when it refused. */
    fun addFriend(p: Prefs, code: String, done: (FriendAdd?) -> Unit) = io.execute {
        var refused: String? = null
        val r = call {
            try {
                val o = JSONObject(authed(p, "POST", "/v1/friends/$code", null))
                FriendAdd(o.getJSONObject("friend").optString("name"), o.optBoolean("mutual"))
            } catch (e: HttpError) {
                if (e.code == 400 || e.code == 404) { refused = e.message; null } else throw e
            }
        }
        main.post { done(r ?: refused?.let { FriendAdd("", false, it) }) }
    }

    /** Removes a friend on the board, or ignores their request. Done gets whether the board heard it. */
    fun dropFriend(p: Prefs, code: String, done: (Boolean) -> Unit = {}) = io.execute {
        val ok = call { authed(p, "DELETE", "/v1/friends/$code", null) } != null
        main.post { done(ok) }
    }

    /** The board's copy of your friends, the requests waiting for you (newest first), and your friends' week. */
    fun myFriends(p: Prefs, done: (FriendSync?) -> Unit) = io.execute {
        val r = call {
            val o = JSONObject(authed(p, "GET", "/v1/me/friends", null))
            fun arr(k: String) = (o.optJSONArray(k) ?: JSONArray()).let { a -> (0 until a.length()).map { a.get(it) } }
            FriendSync(arr("friends").map { it as String }.toSet(),
                arr("requests").map { it as JSONObject }.map { FriendRequest(it.getString("code"), it.optString("name"), it.optInt("level")) },
                arr("feed").map { it as JSONObject }.map { FeedItem(it.optString("code"), it.optString("name"), it.optString("kind"), it.optString("label"),
                    it.optInt("score"), it.optLong("ms"), it.optInt("level"), it.optLong("at")) })
        }
        main.post { done(r) }
    }

    /** A signed-in request whose answer only matters as "done" or why not. Done gets null on success, else the reason. */
    private fun act(p: Prefs, method: String, path: String, body: JSONObject?, done: (String?) -> Unit) = io.execute {
        var why: String? = null
        val o = call {
            try { JSONObject(authed(p, method, path, body?.toString())) } catch (e: HttpError) { if (e.code in 400..499 && e.code != 401) { why = e.message; null } else throw e }
        }
        main.post { if (o != null) done(null) else done(why ?: "Can't reach the board (${lastError ?: "offline"})") }
    }

    /** Tells the board which friend brought you to Cubit; you both get a reward once you've finished a ranked run. */
    fun invitedBy(p: Prefs, code: String, done: (String?) -> Unit) = act(p, "POST", "/v1/me/invited-by/$code", null, done)

    /** Invite rewards waiting for you (each is 2 hints and a streak freeze), handed over once; and how many you invited. */
    fun claimRewards(p: Prefs, done: (Pair<Int, Int>?) -> Unit) = io.execute {
        val r = call { JSONObject(authed(p, "POST", "/v1/me/rewards", null)).let { it.optInt("rewards") to it.optInt("invited") } }
        main.post { done(r) }
    }

    /** Your league this week. */
    fun league(p: Prefs, done: (LeagueState?) -> Unit) = io.execute {
        val r = call {
            val o = JSONObject(authed(p, "GET", "/v1/me/league", null))
            val t = o.getJSONArray("tiers"); val ps = o.getJSONArray("players"); val last = o.optJSONObject("last")
            LeagueState(o.getInt("week"), o.optInt("tier"), (0 until t.length()).map { t.getString(it) }, o.optLong("ends"), o.optInt("move", 3),
                (0 until ps.length()).map { ps.getJSONObject(it) }.map { LeagueRow(it.optString("name"), it.optInt("level"), it.optInt("xp"), it.optString("code"), it.optBoolean("me"), it.optBoolean("dev")) },
                last?.optInt("week") ?: 0, last?.optInt("rank") ?: 0, last?.optInt("of") ?: 0, last?.optString("move").orEmpty(), last?.optInt("tier") ?: 0)
        }
        main.post { done(r) }
    }

    private fun cubeOf(o: JSONObject) = CommunityCube(o.optString("id"), o.optString("title"), o.optString("author"),
        LevelSpec(o.getInt("n"), o.getInt("maxLen"), o.getLong("seed"), special = o.optBoolean("special")),
        o.optInt("arrows"), o.optInt("par"), o.optInt("likes"), o.optInt("wins"), o.optBoolean("liked"), o.optBoolean("won"), o.optBoolean("mine"),
        o.optString("state"), o.optBoolean("featured"), o.optLong("authorMs"), o.optDouble("rating", 0.0), o.optInt("votes"), o.optInt("myRating"), o.optBoolean("dev"))

    /** Community cubes: [sort] "top" or "new", or your own with [mine]. Works signed out too (no liked/won marks). */
    fun cubes(p: Prefs, sort: String, page: Int, mine: Boolean, done: (CubePage?) -> Unit) = io.execute {
        val r = call {
            val path = "/v1/cubes?sort=$sort&page=$page" + if (mine) "&mine=1" else ""
            val o = JSONObject(if (p.lbToken != null) authed(p, "GET", path, null) else request("GET", path, null, null))
            val a = o.getJSONArray("cubes")
            CubePage((0 until a.length()).map { cubeOf(a.getJSONObject(it)) }, o.optInt("total"), o.optInt("page"), o.optInt("size", 30))
        }
        main.post { done(r) }
    }

    fun publishCube(p: Prefs, title: String, s: LevelSpec, done: (String?) -> Unit) =
        act(p, "POST", "/v1/cubes", JSONObject().put("title", title).put("n", s.n).put("maxLen", s.maxLen).put("seed", s.seed).put("special", s.special), done)
    fun likeCube(p: Prefs, id: String, on: Boolean, done: (String?) -> Unit) = act(p, if (on) "POST" else "DELETE", "/v1/cubes/$id/like", null, done)
    fun rateCube(p: Prefs, id: String, rating: Int, done: (String?) -> Unit) = act(p, "POST", "/v1/cubes/$id/rate", JSONObject().put("rating", rating), done)
    fun reportCube(p: Prefs, id: String, done: (String?) -> Unit) = act(p, "POST", "/v1/cubes/$id/report", null, done)
    fun removeCube(p: Prefs, id: String, done: (String?) -> Unit) = act(p, "DELETE", "/v1/cubes/$id", null, done)

    /** Ranked players on the board and the community goal, for Road to 1,000. */
    fun stats(done: (Pair<Int, Int>?) -> Unit) = io.execute {
        val r = call { JSONObject(request("GET", "/v1/stats", null, null)).let { it.getInt("players") to it.optInt("goal", PLAYER_GOAL) } }
        main.post { done(r) }
    }

    /** A board run's cube, taps, and whether it was a full clear (pink arrow last), for watching it back. */
    fun replay(run: String, done: (Triple<LevelSpec, List<LongArray>, Boolean>?) -> Unit) = io.execute {
        val r = call {
            val o = JSONObject(request("GET", "/v1/runs/$run/replay", null, null))
            val mv = o.getJSONArray("moves")
            Triple(LevelSpec(o.getInt("n"), o.getInt("maxLen"), o.getLong("seed"), o.optBoolean("lap"), o.optBoolean("special"),
                locks = o.optBoolean("special") && !o.optBoolean("noLocks"), hydra = o.optBoolean("hydra")), (0 until mv.length()).map { val m = mv.getJSONArray(it); longArrayOf(m.getLong(0), m.getLong(1)) }, o.optBoolean("all"))
        }
        main.post { done(r) }
    }

    /** A plain GET to a store's public API, for the update check (StoreUpdates). Null if it can't be reached. */
    fun get(url: String, done: (String?) -> Unit) = io.execute {
        val body = call {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 6000; c.readTimeout = 8000
                c.setRequestProperty("Accept", "application/json"); c.setRequestProperty("User-Agent", "Cubit")
                if (c.responseCode != 200) throw HttpError(c.responseCode, "HTTP ${c.responseCode}")
                c.inputStream.bufferedReader().use { it.readText() }
            } finally { c.disconnect() }
        }
        main.post { done(body) }
    }

    /** True when version [a] is newer than [b], comparing dotted numbers ("1.10.0" > "1.9.2"). */
    fun newer(a: String, b: String) = Versions.newer(a, b)

    private val registering = Any()

    // Runs on the io or runs thread; registering is one at a time so two first calls can't make two players.
    private fun authed(p: Prefs, method: String, path: String, body: String?): String {
        val token = p.lbToken ?: synchronized(registering) {
            p.lbToken ?: JSONObject(request("POST", "/v1/register", JSONObject().put("name", p.name).toString(), null))
                .getString("token").also { p.lbToken = it }
        }
        try {
            return request(method, path, body, token)
        } catch (e: HttpError) {
            if (e.code == 401) p.lbToken = null // server forgot us (or data reset): re-register next time
            throw e
        }
    }

    /** An anonymous crash report (CrashReports): no token, so it can't be tied to the player. */
    fun crash(body: String, done: (Boolean) -> Unit) = io.execute { done(runCatching { request("POST", "/v1/crash", body, null) }.isSuccess) }

    /** What a player tells us: a message, an answer or a vote (server/feedback.go). Like a crash report it goes without
     *  the token, so it can't be tied to the player. Done gets null, or why it didn't arrive. */
    private fun tell(path: String, body: JSONObject, done: (String?) -> Unit) = io.execute {
        val ok = call { request("POST", path, body.toString(), null) } != null
        val why = lastError ?: "?"
        main.post { done(if (ok) null else why) }
    }
    fun feedback(kind: String, text: String, contact: String, model: String, done: (String?) -> Unit) =
        tell("/v1/feedback", JSONObject().put("kind", kind).put("text", text).put("contact", contact).put("version", BuildConfig.VERSION_NAME)
            .put("android", android.os.Build.VERSION.SDK_INT).put("model", model).put("lang", I18n.lang), done)
    fun mood(mood: Int) = tell("/v1/mood", JSONObject().put("mood", mood).put("version", BuildConfig.VERSION_NAME)) {}
    fun levelVote(level: Int, vote: Int, won: Boolean) = tell("/v1/levelvote", JSONObject().put("level", level).put("vote", vote).put("won", won)) {}
    fun habits(report: JSONObject, done: (String?) -> Unit) = tell("/v1/habits", report, done)
    fun pollVote(poll: String, choice: Int, done: (String?) -> Unit) = tell("/v1/poll", JSONObject().put("poll", poll).put("choice", choice), done)

    /** The open poll and what the Support page says, as JSON. */
    fun news(done: (String?) -> Unit) = io.execute {
        val r = call { request("GET", "/v1/news", null, null).also { JSONObject(it) } }
        main.post { done(r) }
    }

    private fun <T> call(f: () -> T): T? = runCatching(f).onSuccess { lastError = null; noNetwork = false }
        .onFailure { lastError = it.message ?: it.javaClass.simpleName; noNetwork = it is java.net.UnknownHostException }.getOrNull()

    private fun request(method: String, path: String, body: String?, token: String?): String {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method; c.connectTimeout = 6000; c.readTimeout = 8000
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true; c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            if (c.responseCode !in 200..299) {
                val msg = runCatching { JSONObject(c.errorStream.bufferedReader().readText()).optString("error") }.getOrNull()
                throw HttpError(c.responseCode, msg?.ifEmpty { null } ?: "HTTP ${c.responseCode}")
            }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    private fun parseBoard(o: JSONObject): GlobalBoard {
        fun arr(k: String) = o.optJSONArray(k) ?: JSONArray()
        val players = arr("players").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { GlobalPlayer(it.optString("name"), it.optInt("xp"), it.optInt("level"), it.optInt("cleanRuns"), it.optString("code"), it.optString("code").isNotEmpty(), dev = it.optBoolean("dev")) } }
        val scores = arr("scores").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map {
            val pu = it.optJSONArray("powerups") ?: JSONArray()
            ScoreEntry(it.optString("name"), it.optInt("score"), it.optString("label"), it.optString("difficulty"), it.optLong("time"),
                it.optInt("arrows"), it.optLong("ms"), it.optInt("mistakes"), it.optInt("size"), (0 until pu.length()).map { i -> pu.getString(i) }, it.optInt("level"), run = it.optString("run"), code = it.optString("code"), dev = it.optBoolean("dev"))
        } }
        return GlobalBoard(players, scores, maxOf(o.optInt("total"), players.size))
    }
}
