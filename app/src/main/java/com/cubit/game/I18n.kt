package com.cubit.game

import android.content.Context
import java.util.Locale

/**
 * Cubit in other languages. The English text in the code is the key: tr("Door {0} is open", door) looks the sentence
 * up in the language's table (assets/i18n/de.tsv and so on, one "English<TAB>translation" a line) and puts the
 * arguments in. A sentence with no translation stays English, so a missing line never breaks a screen.
 *
 * Text that is kept or sent as data stays English: a round's label ("Level 12 · full clear"), a mode's name on the
 * board, a pack's name in the settings file. [trLabel] and a plain tr(name) translate those where they are shown.
 */
object I18n {
    /** The languages Cubit speaks, by code, each under its own name. */
    val LANGS = listOf("en" to "English", "de" to "Deutsch", "es" to "Español", "fr" to "Français", "pt" to "Português", "ru" to "Русский", "tr" to "Türkçe",
        "ja" to "日本語", "ko" to "한국어", "zh" to "简体中文", "zh-TW" to "繁體中文")

    /** Names that keep their plain capitals in Turkish, where an "i" otherwise becomes "İ". */
    private val NAMES = listOf("Cubit", "Twist", "F-Droid", "GitHub", "Ko-fi", "Discord", "Android")

    /** [s] in capitals the way the language writes them: Turkish has a dotted capital İ, which plain upper-casing loses. */
    fun upper(s: String): String {
        if (lang != "tr") return s.uppercase()
        var out = s.uppercase(locale)
        for (n in NAMES) out = out.replace(n.uppercase(locale), n.uppercase())
        return out
    }
    /** Where the choice is kept (in Cubit's settings file): a code, or nothing for the phone's language. */
    const val PREF = "lang"

    /** Words that reach a screen as data rather than from a tr call in the code: the fixed parts of a round's label,
     *  and the leagues as the server names them. Each has a line in every table. */
    val WORDS = listOf("full clear", "How to play", "Playtest", "Community", "Lesson", "Shape", "Your cube", "Bronze", "Silver", "Gold", "Platinum", "Diamond")

    var lang = "en"; private set
    private var table: Map<String, String> = emptyMap()
    val locale: Locale get() = when (lang) { "en" -> Locale.ENGLISH; "zh" -> Locale.SIMPLIFIED_CHINESE; "zh-TW" -> Locale.TRADITIONAL_CHINESE; else -> Locale(lang) }

    /** The language to use: the player's choice, or else the first of the phone's languages that Cubit speaks (a phone
     *  set to Japanese, then German, gets German), or else English. */
    fun pick(choice: String?, system: List<String>) = LANGS.map { it.first }.let { all -> choice?.takeIf { it in all } ?: system.firstOrNull { it in all } ?: "en" }

    /** The phone's languages in the owner's order. On Android 13 and later this starts with the one picked for Cubit
     *  in the system's settings, if any. */
    fun system(ctx: Context): List<String> = ctx.resources.configuration.locales.let { l -> (0 until l.size()).map { code(l[it].language, l[it].script, l[it].country) } }

    /** A phone language as one of Cubit's codes. Chinese comes in two scripts: Traditional for Taiwan, Hong Kong and Macau. */
    fun code(language: String, script: String, country: String) =
        if (language == "zh" && (script == "Hant" || (script.isEmpty() && country in setOf("TW", "HK", "MO")))) "zh-TW" else language

    /** Loads the table for the chosen language. Called before any screen is built (ShareProvider.onCreate), and again
     *  when the language is changed. */
    fun init(ctx: Context) {
        val want = pick(ctx.getSharedPreferences("cubit", 0).getString(PREF, null), system(ctx))
        if (want == lang && (table.isNotEmpty() || want == "en")) return
        table = if (want == "en") emptyMap()
            else runCatching { ctx.assets.open("i18n/$want.tsv").bufferedReader().useLines { parse(it) } }.getOrDefault(emptyMap())
        lang = want
    }

    /** For tests: [lines] as the table of [code]. */
    fun use(code: String, lines: Sequence<String>) { lang = code; table = parse(lines) }

    /** One "English<TAB>translation" a line; \n, \t and \\ are written out, and so is a space at either end of a
     *  text (\s), which an editor would otherwise trim away. Lines without a tab (notes) are skipped. */
    fun parse(lines: Sequence<String>): Map<String, String> {
        val out = HashMap<String, String>()
        for (l in lines) { val cut = l.indexOf('\t'); if (cut > 0) out[unescape(l.substring(0, cut))] = unescape(l.substring(cut + 1)) }
        return out
    }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val b = StringBuilder(s.length); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) { b.append(when (s[i + 1]) { 'n' -> '\n'; 't' -> '\t'; 's' -> ' '; else -> s[i + 1] }); i += 2 } else { b.append(c); i++ }
        }
        return b.toString()
    }

    fun has(key: String) = key in table
    fun text(key: String) = table[key] ?: key

    private val rules = listOf<Pair<Regex, (MatchResult) -> String>>(
        Regex("Speedrun (\\d+ \\w{3})") to { m -> tr("Speedrun") + " " + date(m.groupValues[1]) },
        Regex("Level (\\d+)") to { m -> tr("Level {0}", m.groupValues[1]) },
        Regex("Daily (\\d+ \\w{3})") to { m -> tr("Daily {0}", date(m.groupValues[1])) },
        Regex("Week of (\\d+ \\w{3})") to { m -> tr("Week of {0}", date(m.groupValues[1])) },
        Regex("Free (\\d+×\\d+)") to { m -> tr("Free {0}", m.groupValues[1]) },
        Regex("Advent door (\\d+)") to { m -> tr("Advent door {0}", m.groupValues[1]) },
        Regex("(\\w+) series (\\d+)") to { m -> tr("{0} series {1}", tr(m.groupValues[1]), m.groupValues[2]) },
        Regex("Daily endless (\\d+)") to { m -> tr("Daily endless {0}", m.groupValues[1]) },
        Regex("Endless (\\d+)") to { m -> tr("Endless {0}", m.groupValues[1]) },
        Regex("(.+)'s challenge") to { m -> tr("{0}'s challenge", m.groupValues[1]) },
        Regex("Cube of (.+)") to { m -> tr("Cube of {0}", m.groupValues[1]) },
        // A puzzle pack's cube: the pack's name is translated, a player's own pack name isn't in the table and stays.
        Regex("(.+) (\\d+/\\d+)") to { m -> text(m.groupValues[1]) + " " + m.groupValues[2] },
    )

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    /** "5 Dec", as labels carry it, in this language's order and month names. */
    fun date(d: String): String {
        val (day, mon) = d.split(' ').let { it[0] to MONTHS.indexOf(it.getOrElse(1) { "" }) }
        if (lang == "en" || mon < 0) return d
        val cal = java.util.Calendar.getInstance().apply { clear(); set(2024, mon, day.toIntOrNull() ?: 1) }
        return java.text.SimpleDateFormat(when (lang) { "de" -> "d. MMM"; "zh", "zh-TW", "ja" -> "M月d日"; "ko" -> "M월 d일"; else -> "d MMM" }, locale).format(cal.time)
    }

    /** A month and its year as a heading ("December 2026"), or short ("Dec 2026"), the way this language writes it. */
    fun monthYear(short: Boolean = false) = java.text.SimpleDateFormat(
        when (lang) { "zh", "zh-TW", "ja" -> "yyyy年M月"; "ko" -> "yyyy년 M월"; else -> if (short) "MMM yyyy" else "LLLL yyyy" }, locale)

    /**
     * A round's label as it is shown. Labels are made and kept in English ("Daily 5 Dec · full clear"), because they
     * are saved with scores and sent to the boards, where everyone reads the same one; this puts one into the
     * player's language, part by part.
     */
    fun label(l: String): String {
        if (lang == "en") return l
        val parts = l.split(" · ")
        // "Community · <a cube's name>": the name is someone's own words and stays as written.
        if (parts[0] == "Community" || parts[0] == "Playtest") return (listOf(text(parts[0])) + parts.drop(1)).joinToString(" · ")
        return parts.joinToString(" · ") { part ->
            if (has(part)) return@joinToString text(part)
            for ((rx, f) in rules) rx.matchEntire(part)?.let { return@joinToString f(it) }
            part
        }
    }
}

/** [key] in the player's language, with {0}, {1}… replaced by [args]. See [I18n]. */
fun tr(key: String, vararg args: Any?): String {
    val s = I18n.text(key)
    if (args.isEmpty() || '{' !in s) return s
    val b = StringBuilder(s.length + 16); var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '{' && i + 2 < s.length && s[i + 1].isDigit() && s[i + 2] == '}') { b.append(args.getOrNull(s[i + 1] - '0')); i += 3 } else { b.append(c); i++ }
    }
    return b.toString()
}

/** A round's label ("Level 12 · full clear"), which is kept in English, in the player's language. */
fun trLabel(label: String) = I18n.label(label)

/** In capitals, the way the language in use writes them. */
fun String.caps() = I18n.upper(this)
