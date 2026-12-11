package com.cubit.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.random.Random

class BackupTest {
    /** A code shaped like [Prefs.backup]'s, with [size] bytes of hard-to-squeeze JSON inside (saved runs are mostly numbers). */
    private fun code(size: Int, seed: Int = 1): String {
        val r = Random(seed)
        val json = buildString { append("{\"scores\":[\"s\",\""); while (length < size) append(r.nextLong()).append(','); append("\"]}") }
        val gz = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(json.toByteArray()) } }.toByteArray()
        return BACKUP_PREFIX + Base64.getUrlEncoder().encodeToString(gz)
    }

    /** What [Prefs.restore] does with a payload, with the JDK's base64 standing in for Android's. */
    private fun unpack(payload: String) = GZIPInputStream(Base64.getUrlDecoder().decode(payload).inputStream()).use { String(it.readBytes()) }

    @Test fun longCodeReadsWhole() {
        val c = code(300_000)
        assertTrue("a full board of runs makes a code far past 5,000 characters", c.length > 100_000)
        assertEquals(c.removePrefix(BACKUP_PREFIX), backupPayload(c))
        assertTrue(unpack(backupPayload(c)!!).startsWith("{\"scores\""))
    }

    @Test fun codeIsFoundInWhatWasPasted() {
        val c = code(2_000)
        val body = c.removePrefix(BACKUP_PREFIX)
        // A greeting before it, line breaks a mail app put in, and a signature after it.
        val wrapped = body.chunked(76).joinToString("\r\n")
        assertEquals(body, backupPayload("My Cubit backup:\n$BACKUP_PREFIX$wrapped\n\n-- \nSent from my phone"))
        assertEquals(body, backupPayload("  $c  "))
        assertEquals(body, backupPayload("$c Kind regards"))
    }

    @Test fun paddingEndsTheCode() {
        assertEquals("QUJDRA==", backupPayload("${BACKUP_PREFIX}QUJDRA==\nKind regards"))
    }

    @Test fun noCodeIsNull() {
        assertNull(backupPayload("hello"))
        assertNull(backupPayload(BACKUP_PREFIX))
        assertNull(backupPayload("CUBIT1 QUJD"))
    }

    @Test fun codeCutOffAt5000ReadsAsIncomplete() {
        // What Android 14's single-line field did to a long code: it kept the first 5,000 characters.
        val cut = code(300_000).take(5_000)
        val payload = backupPayload(cut)!!
        assertEquals(5_000 - BACKUP_PREFIX.length - 1, payload.length) // one stray character dropped
        try { unpack(payload); throw AssertionError("a cut-off code must not read") } catch (e: EOFException) { /* CUT_SHORT */ }
    }

    @Test fun codeCutAnywhereReadsAsIncomplete() {
        val c = code(20_000, seed = 7)
        for (keep in listOf(BACKUP_PREFIX.length + 20, 1_001, 1_002, 1_003, 1_004, c.length - 3)) {
            try { unpack(backupPayload(c.take(keep))!!); throw AssertionError("cut at $keep must not read") } catch (e: EOFException) { /* CUT_SHORT */ }
        }
    }
}
