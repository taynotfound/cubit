package com.cubit.game

// Kept apart from Prefs.kt, which needs Android to load, so the tests can run these on a plain JVM.

/** What came of [Prefs.restore]. */
enum class Restored { DONE, CUT_SHORT, UNREADABLE }

/** Every backup code starts with this. */
const val BACKUP_PREFIX = "CUBIT1:"

/**
 * The base64 part of the backup code in [text], or null if there's none. The code may sit anywhere in what was
 * pasted (a mail with a greeting before it, say). Line breaks a mail app put into the long line are taken out;
 * a blank line or a space ends the code, so a signature after it isn't read as part of it. A code cut off
 * part-way keeps what came through, so [Prefs.restore] can say it's incomplete.
 */
fun backupPayload(text: String): String? {
    val start = text.indexOf(BACKUP_PREFIX)
    if (start < 0) return null
    val out = StringBuilder(text.length - start)
    var i = start + BACKUP_PREFIX.length
    scan@ while (i < text.length) {
        val ch = text[i]
        when {
            ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_' -> { if (out.endsWith('=')) break@scan; out.append(ch); i++ }
            ch == '=' -> { out.append(ch); i++ }
            ch == '\r' || ch == '\n' -> {
                var breaks = 0
                while (i < text.length && (text[i] == '\r' || text[i] == '\n')) { if (text[i] == '\n') breaks++; i++ }
                if (breaks > 1) break@scan
            }
            else -> break@scan
        }
    }
    // Cut off at an odd place, a code ends in one stray character that base64 can't read at all: drop it, so the
    // rest reads as the incomplete code it is.
    if (out.length % 4 == 1) out.setLength(out.length - 1)
    return out.takeIf { it.isNotEmpty() }?.toString()
}
